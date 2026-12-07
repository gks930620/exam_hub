package com.test.test.exam.web.dto;

import com.test.test.exam.common.TimeUtil;
import com.test.test.exam.domain.Certificate;
import com.test.test.exam.domain.CertificateDetail;
import com.test.test.exam.domain.ExamSchedule;
import com.test.test.exam.service.NextEvent;
import lombok.AllArgsConstructor;
import lombok.Getter;
import lombok.NoArgsConstructor;

import java.util.List;

/**
 * 자격증 관련 REST 응답 DTO 묶음 (설계 05 §2-1, §2-2).
 *
 * <p><b>DTO 는 record 가 아니라 class 다</b>(코드 컨벤션 §0). 여기는 전부 응답이라
 * {@code @Setter} 가 없다 — 서버가 만들어 내보내기만 하고 받아 채울 일이 없다.
 */
public final class CertificateDtos {

    private CertificateDtos() {
    }

    /**
     * GET /api/certificates, /popular, /browse 결과 아이템.
     * {@code hasSchedule=false} 는 "시험은 있는데 일정이 아직 없음" — 화면에서 '일정 미정'으로 표기한다.
     */
    @Getter
    @NoArgsConstructor
    @AllArgsConstructor
    public static class Item {
        private Long id;
        private String name;
        private String slug;
        private String series;
        private String seriesLabel;
        private String category;
        private String agency;
        private boolean favorited;
        private boolean hasSchedule;
        /** 상시·예약제 — "일정"이 없는 시험. 화면은 '일정 미정' 대신 '상시시험'을 보여준다 */
        private boolean rolling;
        /**
         * 카드가 보여줄 상태 — UPCOMING(앞으로 일정 있음) | PAST_ONLY(남은 일정이 전부 지남 = 다음 회차 미정)
         * | NONE(일정 없음) | ROLLING(상시). "일정 있음"만으로는 지난 일정만 남은 시험이
         * 멀쩡해 보여서 사용자가 지난 날짜를 믿게 된다.
         */
        private String scheduleState;
        /** UPCOMING 일 때 대표 이벤트(사용자 화면과 매니저 화면이 같은 계산을 쓴다) */
        private String nextLabel;
        private String nextAt;
        private Integer nextDday;
        private String nextBadge;
        /** PAST_ONLY 일 때 마지막 시험일 */
        private String lastExamDate;
        /**
         * 다음 일정이 <b>시행처에서 확인된 날짜인가.</b> 추정치면 false — 카드가 "추정"을 붙인다.
         * 상세 표에만 표시하던 때는 카드만 보는 사람에게 닿지 않았다(2026-09-21).
         */
        private boolean nextConfirmed;
        /**
         * <b>이게 무슨 시험인가</b> 한 줄. 이름이 비슷한 시험을 잘못 고르는 것을 막는 자리다 —
         * 분류·시행처·등급이 모두 같아 카드로는 구별이 안 되는 쌍이 실제로 9개 있다
         * (차량기술사/철도차량기술사, 위생사/치과위생사 …, 2026-11-27 실측).
         *
         * <p><b>지어내지 않는다.</b> 큐넷에서 받아 둔 관련학과를 그대로 쓰고, 안 받은 시험은
         * {@code null} 이다. 시험을 잘못 알려 주는 것은 안 알려 주는 것보다 나쁘다 —
         * 그 때문에 엉뚱한 시험에 접수하면 다음 회차까지 반년을 기다린다.
         */
        private String summary;

        public static Item of(Certificate c, boolean favorited) {
            return of(c, favorited, true);
        }

        public static Item of(Certificate c, boolean favorited, boolean hasSchedule) {
            return of(c, favorited, hasSchedule, null, null, null);
        }

        public static Item of(Certificate c, boolean favorited, boolean hasSchedule,
                              String scheduleState, NextEvent next, String lastExamDate) {
            return of(c, favorited, hasSchedule, scheduleState, next, lastExamDate, null);
        }

        public static Item of(Certificate c, boolean favorited, boolean hasSchedule,
                              String scheduleState, NextEvent next, String lastExamDate,
                              String summary) {
            boolean upcoming = next != null && next.isPresent();
            return new Item(
                    c.getId(), c.getName(), c.getSlug(),
                    c.getSeries().name(), c.getSeries().getLabel(),
                    c.getCategory(),
                    c.getAgency(), favorited, hasSchedule, c.isRollingAdmission(),
                    scheduleState,
                    upcoming ? next.label() : null,
                    upcoming ? TimeUtil.format(next.at()) : null,
                    upcoming ? (int) next.dday() : null,
                    upcoming ? next.badge().name() : null,
                    lastExamDate,
                    !upcoming || next.confirmed(),
                    summary);
        }
    }

    @Getter
    @NoArgsConstructor
    @AllArgsConstructor
    public static class SearchResponse {
        private List<Item> items;
    }

    /** GET /api/certificates/browse — 전체 둘러보기(페이징) */
    @Getter
    @NoArgsConstructor
    @AllArgsConstructor
    public static class BrowseResponse {
        private List<Item> items;
        private int page;
        private int size;
        private long totalElements;
        private int totalPages;
    }

    /** GET /api/certificates/stats — 첫 화면 지표 타일. 비로그인도 본다 */
    @Getter
    @NoArgsConstructor
    @AllArgsConstructor
    public static class StatsResponse {
        private long totalExams;
        private long withSchedule;
        /** 지금 접수 중 */
        private long registrationOpen;
        /** 7일 안에 접수 시작 */
        private long openingWithin7Days;
        /** 상시·예약제 — "못 얻은 데이터" 안에 포함돼 있다. 화면이 "상시 N 포함"으로 푼다 */
        private long rolling;
    }

    /** GET /api/certificates/categories — 필터용 분류 목록 */
    @Getter
    @NoArgsConstructor
    @AllArgsConstructor
    public static class CategoryItem {
        private String name;
        private long count;
    }

    @Getter
    @NoArgsConstructor
    @AllArgsConstructor
    public static class CategoryResponse {
        private List<CategoryItem> items;
    }

    /** GET /api/certificates/{id} 상세 */
    @Getter
    @NoArgsConstructor
    @AllArgsConstructor
    public static class DetailResponse {
        private Long id;
        private String name;
        private String category;
        private String agency;
        /**
         * 이 일정을 어느 주소에서 읽었나 — <b>수집 기록</b>이다. 사람이 보러 갈 곳이 아니다.
         * 큐넷 API 로 받은 일정은 이 값이 사이트 뿌리라 눌러도 쓸모가 없다.
         * 사람이 갈 곳은 아래 {@code officialUrl} 이다.
         */
        private String sourceUrl;
        /**
         * <b>시행처의 이 시험 페이지.</b> 사용자가 원본을 확인하는 곳 — {@code OfficialSourceResolver} 가 정한다.
         * 붙일 것이 없으면 null.
         */
        private String officialUrl;
        /** 그게 어디인지(시행처 이름). 링크 글자로 주소를 노출하면 누를지 판단이 안 된다 */
        private String officialSite;
        /** 시험별 페이지가 아니라 사이트로 보낼 때, 그 안에서 어디를 봐야 하는지. 아니면 null */
        private String officialHint;
        /** <b>이게 무슨 시험인가</b> 한 줄 — 카드의 {@code Item.summary} 와 같은 값이다 */
        private String summary;
        private String collectedAt;
        private boolean favorited;
        /** 상시·예약제 — 일정 표 대신 "원하는 날짜에 신청" 안내를 보여준다 */
        private boolean rolling;
        private EventDto nextEvent;
        /**
         * 이 시험이 필기·실기를 <b>따로</b> 치르는가 — 화면이 구분을 보여줄지 정하는 값.
         *
         * <p>화면이 회차 목록만 보고 정하면 연도 필터에 흔들린다(그 해에 실기가 없으면 사라진다).
         * 판단은 연도로 거르기 전 전체로 해야 해서 서버가 정해 내려준다.
         */
        private boolean splitsByExamType;
        /**
         * 날짜가 아닌 정보 — 응시료·시험과목·검정방법·합격기준. <b>없으면 null</b>.
         *
         * <p>큐넷 시험만 채워진다. 비큐넷은 이 정보를 어디서 얻을지 아직 조사된 바가 없어서
         * 비어 있는 것이 정상이다 — 화면이 빈 칸을 만들지 않도록 통째로 null 을 준다.
         */
        private ExamInfoDto examInfo;
        /**
         * 폐지·개칭·제외로 <b>목록에서 뺀 시험의 사유</b>. 살아 있는 시험이면 null.
         *
         * <p>검색에는 안 나오지만 <b>옛 북마크와 공유 링크로는 들어온다.</b> 그 화면이
         * "일정이 확인되면 알려 드립니다"라고 하면 거짓 약속이다 — 올 일정이 없다.
         * 내 시험 화면은 이미 같은 값을 쓰고 있었는데(`FavoriteService`) 상세 계약에만 빠져 있었다.
         */
        private String hiddenReason;
        /** 개칭이면 새 이름. 화면이 "새 이름으로 가기"를 걸 수 있다. 그 외에는 null */
        private String supersededBy;
        private List<ScheduleDto> schedules;
    }

    @Getter
    @NoArgsConstructor
    @AllArgsConstructor
    public static class EventDto {
        private String type;
        /**
         * 카드와 <b>같은 코드</b>({@code CardBadge}) — 화면이 시각 표기 규약을 공유하려면 이게 필요하다.
         *
         * <p>{@code type} 은 상세용 다른 어휘다({@code REG_OPEN/EXAM/RESULT}). 프런트의
         * {@code eventAtLabel} 은 badge 어휘로 쓰여 있어서, type 을 넘기면 규약이 조용히 안 먹는다 —
         * 상세 히어로가 "2026-11-28 00:00" 을 그대로 찍고 있었다(2026-11-14 실측, 351종).
         */
        private String badge;
        private String label;
        private long dday;
        private String at;

        public static EventDto of(NextEvent e) {
            if (e == null || !e.isPresent()) {
                return null;
            }
            return new EventDto(e.type(), e.badge().name(), e.label(), e.dday(), TimeUtil.format(e.at()));
        }
    }

    @Getter
    @NoArgsConstructor
    @AllArgsConstructor
    public static class ScheduleDto {
        private Long id;
        private int year;
        private int round;
        private String examType;
        private String regStartAt;
        private String regEndAt;
        private String examStartDate;
        private String examEndDate;
        private String resultDate;
        private String status;
        /** 이 날짜를 어디서 얻었나 — 추정치면 화면이 경고를 띄운다 */
        private String provenance;
        private String provenanceLabel;
        /** 시행처에서 확인된 값인가. false 면 "시행처 확인 필요" */
        private boolean confirmed;

        public static ScheduleDto of(ExamSchedule s) {
            return new ScheduleDto(
                    s.getId(),
                    s.getYear(),
                    s.getRound(),
                    s.getExamType().name(),
                    TimeUtil.format(s.getRegStartAt()),
                    TimeUtil.format(s.getRegEndAt()),
                    TimeUtil.format(s.getExamStartDate()),
                    TimeUtil.format(s.getExamEndDate()),
                    TimeUtil.format(s.getResultDate()),
                    s.getStatus().name(),
                    s.getProvenance() == null ? null : s.getProvenance().name(),
                    s.getProvenance() == null ? null : s.getProvenance().getLabel(),
                    // 판정은 도메인 한 곳에서 — 출처가 비면 확정으로 보지 않는다(ExamSchedule.isConfirmed)
                    s.isConfirmed());
        }
    }

    /**
     * 시험의 날짜가 아닌 정보.
     *
     * <p>큐넷이 이 정보를 구조화해서 주지 않아 원문을 갈라 담는다. <b>못 가른 칸은 null 이고
     * 원문({@code acquisitionRaw})은 남는다</b> — 화면이 조각이 없으면 원문을 보여주면 된다.
     * 억지로 채운 값은 틀린 값이고, 틀린 응시료는 없는 응시료보다 나쁘다.
     */
    @Getter
    @NoArgsConstructor
    @AllArgsConstructor
    public static class ExamInfoDto {
        /** 필기 응시료(원). 모르면 null — 0 이 아니다 */
        private Integer feeWritten;
        private Integer feePractical;
        /** 응시료 원문 — 숫자로 못 가른 시험이 있다 */
        private String feeRaw;
        /** 관련학과. <b>응시자격이 아니다</b> — 큐넷 API 에 응시자격은 없다 */
        private String relatedMajor;
        private String subjects;
        private String examMethod;
        private String passStandard;
        /** 취득방법 원문. 조각을 못 가른 시험은 이것만 있다 */
        private String acquisitionRaw;
        /** 언제 받아온 정보인지 — 오래된 값을 최신처럼 보여주지 않는다 */
        private String collectedAt;

        public static ExamInfoDto from(CertificateDetail d) {
            if (d == null || !d.hasAnything()) {
                return null;   // 보여줄 것이 없으면 화면이 칸을 만들지 않게 통째로 비운다
            }
            return new ExamInfoDto(
                    d.getFeeWritten(), d.getFeePractical(), d.getFeeRaw(),
                    d.getRelatedMajor(), d.getSubjects(), d.getExamMethod(),
                    d.getPassStandard(), d.getAcquisitionRaw(),
                    TimeUtil.format(d.getCollectedAt()));
        }
    }
}
