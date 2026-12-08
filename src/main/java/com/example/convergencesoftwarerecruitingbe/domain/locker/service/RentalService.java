package com.example.convergencesoftwarerecruitingbe.domain.locker.service;

import com.example.convergencesoftwarerecruitingbe.domain.locker.dto.request.ApplicationDecisionRequest;
import com.example.convergencesoftwarerecruitingbe.domain.locker.dto.response.RentalHistoryResponse;
import com.example.convergencesoftwarerecruitingbe.domain.locker.dto.response.RentalPhoneListResponse;
import com.example.convergencesoftwarerecruitingbe.domain.locker.dto.response.RentalResponse;
import com.example.convergencesoftwarerecruitingbe.domain.locker.entity.Application;
import com.example.convergencesoftwarerecruitingbe.domain.locker.entity.Rental;
import com.example.convergencesoftwarerecruitingbe.domain.locker.entity.SystemConfig;
import com.example.convergencesoftwarerecruitingbe.domain.locker.enums.PhoneListScope;
import com.example.convergencesoftwarerecruitingbe.domain.locker.enums.RentalStatus;
import com.example.convergencesoftwarerecruitingbe.domain.locker.enums.ReturnReason;
import com.example.convergencesoftwarerecruitingbe.domain.locker.repository.RentalSpecification;
import com.example.convergencesoftwarerecruitingbe.domain.locker.event.ApplicationApprovedEvent;
import com.example.convergencesoftwarerecruitingbe.domain.locker.event.ApplicationRejectedEvent;
import com.example.convergencesoftwarerecruitingbe.domain.locker.event.SemesterClosedEvent;
import com.example.convergencesoftwarerecruitingbe.domain.locker.repository.ApplicationRepository;
import com.example.convergencesoftwarerecruitingbe.domain.locker.repository.RentalRepository;
import com.example.convergencesoftwarerecruitingbe.domain.locker.repository.SystemConfigRepository;
import jakarta.persistence.EntityNotFoundException;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.domain.Specification;
import org.springframework.web.server.ResponseStatusException;

import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.regex.Pattern;

@Service
@Slf4j
@RequiredArgsConstructor
public class RentalService {

    private static final Pattern MOBILE_PHONE_PATTERN = Pattern.compile("^01[016789]\\d{7,8}$");

    private final RentalRepository rentalRepository;
    private final ApplicationRepository applicationRepository;
    private final SystemConfigRepository systemConfigRepository;
    private final ApplicationEventPublisher applicationEventPublisher;

    @Transactional
    public RentalResponse approveApplication(Long applicationId, String adminId) {
        Application application = applicationRepository.findById(applicationId)
                .orElseThrow(() -> new EntityNotFoundException("Application not found: " + applicationId));

        SystemConfig config = systemConfigRepository.findFirstByOrderByCreatedAtDesc()
                .orElseThrow(() -> new EntityNotFoundException("SystemConfig not found"));

        application.approve(adminId);
        application.getLocker().markInUse();

        Rental rental = Rental.fromApplication(application, config.getRentalEndDate());
        Rental saved = rentalRepository.save(rental);

        applicationEventPublisher.publishEvent(new ApplicationApprovedEvent(
                application.getId(),
                application.getEmail(),
                application.getApplicantName(),
                application.getLocker().getNumber()
        ));

        return RentalResponse.from(saved);
    }

    @Transactional
    public void rejectApplication(Long applicationId, ApplicationDecisionRequest request, String adminId) {
        Application application = applicationRepository.findById(applicationId)
                .orElseThrow(() -> new EntityNotFoundException("Application not found: " + applicationId));

        application.reject(request.getDecisionReason(), adminId);
        application.getLocker().makeEmpty();

        applicationEventPublisher.publishEvent(new ApplicationRejectedEvent(
                application.getId(),
                application.getEmail(),
                application.getApplicantName(),
                request.getDecisionReason()
        ));
    }

    @Transactional
    public RentalResponse returnRental(Long rentalId, ReturnReason reason) {
        Rental rental = rentalRepository.findById(rentalId)
                .orElseThrow(() -> new EntityNotFoundException("Rental not found: " + rentalId));

        rental.returnLocker(reason);
        rental.getLocker().makeEmpty();

        return RentalResponse.from(rental);
    }

    @Transactional(readOnly = true)
    public List<RentalResponse> getActiveRentals() {
        return rentalRepository.findAllByReturnedAtIsNull()
                .stream()
                .map(RentalResponse::from)
                .toList();
    }

    @Transactional(readOnly = true)
    public List<RentalResponse> getExpiringRentals(int days) {
        LocalDate today = LocalDate.now();
        LocalDate endDate = today.plusDays(days);

        return rentalRepository.findExpiringRentals(today, endDate)
                .stream()
                .map(RentalResponse::from)
                .toList();
    }

    @Transactional(readOnly = true)
    public RentalPhoneListResponse getPhoneList(PhoneListScope scope, int days) {
        if (days < 1) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "days는 1 이상이어야 합니다");
        }

        LocalDate today = LocalDate.now();
        List<Rental> rentals = scope == PhoneListScope.EXPIRING
                ? rentalRepository.findExpiringRentals(today, today.plusDays(days))
                : rentalRepository.findAllActiveWithLocker();

        List<Rental> sorted = rentals.stream()
                .sorted(Comparator.comparing(rental -> rental.getLocker().getNumber()))
                .toList();

        Set<String> seen = new HashSet<>();
        List<RentalPhoneListResponse.Recipient> recipients = new ArrayList<>();
        List<RentalPhoneListResponse.InvalidPhone> invalid = new ArrayList<>();

        for (Rental rental : sorted) {
            Integer lockerNumber = rental.getLocker().getNumber();
            String digits = rental.getRenterPhone().replaceAll("\\D", "");

            if (!MOBILE_PHONE_PATTERN.matcher(digits).matches()) {
                invalid.add(new RentalPhoneListResponse.InvalidPhone(lockerNumber, rental.getRenterName(), rental.getRenterPhone()));
            } else if (seen.add(digits)) {
                recipients.add(new RentalPhoneListResponse.Recipient(lockerNumber, rental.getRenterName(), digits));
            }
        }

        return RentalPhoneListResponse.builder()
                .count(recipients.size())
                .recipients(recipients)
                .invalid(invalid)
                .build();
    }

    @Transactional(readOnly = true)
    public Page<RentalHistoryResponse> findRentalHistory(
            LocalDate from, LocalDate to,
            Long lockerId, String studentIdHash,
            RentalStatus status, Pageable pageable
    ) {
        Specification<Rental> spec = Specification.where(RentalSpecification.fetchJoins());

        if (from != null) {
            spec = spec.and(RentalSpecification.rentalEndDateAfterOrEqual(from));
        }
        if (to != null) {
            spec = spec.and(RentalSpecification.rentalStartDateBeforeOrEqual(to));
        }
        if (lockerId != null) {
            spec = spec.and(RentalSpecification.lockerIdEquals(lockerId));
        }
        if (studentIdHash != null) {
            spec = spec.and(RentalSpecification.studentIdHashEquals(studentIdHash));
        }
        if (status != null) {
            spec = spec.and(RentalSpecification.statusEquals(status));
        }

        return rentalRepository.findAll(spec, pageable).map(RentalHistoryResponse::from);
    }

    @Transactional
    public int autoReturnAll() {
        LocalDateTime now = LocalDateTime.now();
        int count = rentalRepository.returnAllActiveRentals(now, ReturnReason.AUTO_END);

        log.info("자동 반납 처리: {} 건", count);
        applicationEventPublisher.publishEvent(new SemesterClosedEvent(count, now));

        return count;
    }
}
