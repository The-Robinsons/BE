package com.example.convergencesoftwarerecruitingbe.domain.locker.dto.response;

import io.swagger.v3.oas.annotations.media.Schema;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Getter;

import java.util.ArrayList;
import java.util.List;

@Getter
@Builder
@AllArgsConstructor
@Schema(description = "반납 안내용 전화번호 목록 응답")
public class RentalPhoneListResponse {

    @Schema(description = "유효한 수신 번호 수", example = "37")
    private int count;

    @Schema(description = "수신 대상 (사물함 번호 순, 번호 중복 제거)")
    private List<Recipient> recipients;

    @Schema(description = "형식이 올바르지 않아 제외된 번호 (직접 확인 필요)")
    private List<InvalidPhone> invalid;

    public String toPlainText() {
        List<String> lines = new ArrayList<>();
        for (Recipient recipient : recipients) {
            lines.add(recipient.getPhone());
        }
        for (InvalidPhone item : invalid) {
            lines.add("확인필요 " + item.getLockerNumber() + " " + item.getName() + " " + item.getRawPhone());
        }
        return String.join("\n", lines);
    }

    @Getter
    @AllArgsConstructor
    @Schema(description = "수신 대상")
    public static class Recipient {

        @Schema(description = "사물함 번호", example = "12")
        private Integer lockerNumber;

        @Schema(description = "대여자 이름", example = "홍길동")
        private String name;

        @Schema(description = "숫자만 남긴 전화번호", example = "01012345678")
        private String phone;
    }

    @Getter
    @AllArgsConstructor
    @Schema(description = "형식 오류로 제외된 번호")
    public static class InvalidPhone {

        @Schema(description = "사물함 번호", example = "5")
        private Integer lockerNumber;

        @Schema(description = "대여자 이름", example = "홍길동")
        private String name;

        @Schema(description = "저장된 원본 값", example = "010-12")
        private String rawPhone;
    }
}
