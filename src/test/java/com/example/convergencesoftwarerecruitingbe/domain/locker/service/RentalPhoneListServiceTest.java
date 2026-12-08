package com.example.convergencesoftwarerecruitingbe.domain.locker.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.BDDMockito.given;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;

import com.example.convergencesoftwarerecruitingbe.domain.locker.dto.response.RentalPhoneListResponse;
import com.example.convergencesoftwarerecruitingbe.domain.locker.entity.Application;
import com.example.convergencesoftwarerecruitingbe.domain.locker.entity.Locker;
import com.example.convergencesoftwarerecruitingbe.domain.locker.entity.Rental;
import com.example.convergencesoftwarerecruitingbe.domain.locker.enums.PhoneListScope;
import com.example.convergencesoftwarerecruitingbe.domain.locker.repository.ApplicationRepository;
import com.example.convergencesoftwarerecruitingbe.domain.locker.repository.RentalRepository;
import com.example.convergencesoftwarerecruitingbe.domain.locker.repository.SystemConfigRepository;
import com.example.convergencesoftwarerecruitingbe.global.common.Grade;
import com.example.convergencesoftwarerecruitingbe.global.common.Major;
import java.time.LocalDate;
import java.util.List;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.web.server.ResponseStatusException;

@ExtendWith(MockitoExtension.class)
class RentalPhoneListServiceTest {

    @Mock
    private RentalRepository rentalRepository;
    @Mock
    private ApplicationRepository applicationRepository;
    @Mock
    private SystemConfigRepository systemConfigRepository;
    @Mock
    private ApplicationEventPublisher applicationEventPublisher;

    private RentalService rentalService;

    @BeforeEach
    void setUp() {
        rentalService = new RentalService(
                rentalRepository, applicationRepository,
                systemConfigRepository, applicationEventPublisher
        );
    }

    private Rental createRental(int lockerNumber, String phone) {
        Locker locker = Locker.create(lockerNumber, 1, lockerNumber);
        Application application = Application.create(
                locker, "이름" + lockerNumber, "2024" + lockerNumber,
                phone, lockerNumber + "@test.com",
                Grade.GRADE_3, Major.CONVERGENCE_SOFTWARE, "000"
        );
        return Rental.fromApplication(application, LocalDate.now().plusDays(30));
    }

    @Test
    @DisplayName("하이픈이 섞인 번호는 숫자만 남기고 사물함 번호 순으로 정렬된다")
    void getPhoneList_normalizesAndSorts() {
        given(rentalRepository.findAllActiveWithLocker()).willReturn(List.of(
                createRental(12, "010-2222-3333"),
                createRental(3, "01011112222"),
                createRental(7, "010 4444 5555")
        ));

        RentalPhoneListResponse result = rentalService.getPhoneList(PhoneListScope.ACTIVE, 7);

        assertThat(result.getCount()).isEqualTo(3);
        assertThat(result.getRecipients())
                .extracting(r -> r.getLockerNumber() + ":" + r.getName() + ":" + r.getPhone())
                .containsExactly("3:이름3:01011112222", "7:이름7:01044445555", "12:이름12:01022223333");
        assertThat(result.getInvalid()).isEmpty();
    }

    @Test
    @DisplayName("표기만 다른 같은 번호는 한 번만 포함된다")
    void getPhoneList_removesDuplicates() {
        given(rentalRepository.findAllActiveWithLocker()).willReturn(List.of(
                createRental(1, "010-1234-5678"),
                createRental(2, "01012345678")
        ));

        RentalPhoneListResponse result = rentalService.getPhoneList(PhoneListScope.ACTIVE, 7);

        assertThat(result.getCount()).isEqualTo(1);
        assertThat(result.getRecipients().get(0).getLockerNumber()).isEqualTo(1);
    }

    @Test
    @DisplayName("형식이 올바르지 않은 번호는 invalid로 분리되고 원본이 유지된다")
    void getPhoneList_separatesInvalid() {
        given(rentalRepository.findAllActiveWithLocker()).willReturn(List.of(
                createRental(5, "010-12"),
                createRental(6, "02-123-4567"),
                createRental(8, "010-9999-0000")
        ));

        RentalPhoneListResponse result = rentalService.getPhoneList(PhoneListScope.ACTIVE, 7);

        assertThat(result.getCount()).isEqualTo(1);
        assertThat(result.getInvalid())
                .extracting(i -> i.getLockerNumber() + ":" + i.getName() + ":" + i.getRawPhone())
                .containsExactly("5:이름5:010-12", "6:이름6:02-123-4567");
    }

    @Test
    @DisplayName("EXPIRING은 오늘부터 days일 이내 만료 범위로 조회한다")
    void getPhoneList_expiringUsesDateRange() {
        LocalDate today = LocalDate.now();
        given(rentalRepository.findExpiringRentals(today, today.plusDays(3)))
                .willReturn(List.of(createRental(4, "010-1111-2222")));

        RentalPhoneListResponse result = rentalService.getPhoneList(PhoneListScope.EXPIRING, 3);

        assertThat(result.getCount()).isEqualTo(1);
        verify(rentalRepository).findExpiringRentals(today, today.plusDays(3));
    }

    @Test
    @DisplayName("days가 1 미만이면 400 예외가 발생하고 조회하지 않는다")
    void getPhoneList_rejectsInvalidDays() {
        assertThatThrownBy(() -> rentalService.getPhoneList(PhoneListScope.EXPIRING, 0))
                .isInstanceOf(ResponseStatusException.class);

        verifyNoInteractions(rentalRepository);
    }

    @Test
    @DisplayName("텍스트 응답은 한 줄에 전화번호만 담고 형식 오류는 맨 아래에 표시된다")
    void toPlainText_formatsLines() {
        given(rentalRepository.findAllActiveWithLocker()).willReturn(List.of(
                createRental(12, "010-2222-3333"),
                createRental(3, "010-1111-2222"),
                createRental(5, "010-12")
        ));

        String text = rentalService.getPhoneList(PhoneListScope.ACTIVE, 7).toPlainText();

        assertThat(text).isEqualTo("01011112222\n01022223333\n확인필요 5 이름5 010-12");
    }

    @Test
    @DisplayName("대여자가 없으면 빈 텍스트를 반환한다")
    void toPlainText_empty() {
        given(rentalRepository.findAllActiveWithLocker()).willReturn(List.of());

        RentalPhoneListResponse result = rentalService.getPhoneList(PhoneListScope.ACTIVE, 7);

        assertThat(result.getCount()).isZero();
        assertThat(result.toPlainText()).isEmpty();
    }
}
