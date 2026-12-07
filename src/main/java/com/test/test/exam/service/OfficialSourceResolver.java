package com.test.test.exam.service;

import com.test.test.exam.admin.DataSourceCatalog;
import com.test.test.exam.domain.Certificate;
import com.test.test.exam.domain.ExamSchedule;
import lombok.AllArgsConstructor;
import lombok.Getter;
import org.springframework.stereotype.Component;

import java.net.URI;
import java.util.List;

/**
 * <b>이 시험의 원본은 어디서 보나.</b> 시행처의 <b>그 시험 페이지</b>를 찾아 준다.
 *
 * <p><b>왜 필요했나</b>(2026-11-27 사용자 지적). 그전에는 출처가 일정 한 건의
 * {@code ExamSchedule.sourceUrl} 이었고, 큐넷 API 로 받은 일정은 그 값이 전부
 * {@code https://www.q-net.or.kr/} — <b>홈페이지 뿌리</b>였다(2,948건 중 2,469건, 84%).
 * 거기로 보내면 사용자는 사이트에 도착해서 자기 시험을 처음부터 다시 찾는다.
 * "출처를 밝혔다"는 형식만 남고 <b>확인할 수 있게 해 주겠다는 약속은 안 지킨 것</b>이다.
 *
 * <p><b>왜 종목코드로 주소를 만들 수 있나.</b> 우리 {@code sourceCode} 가 큐넷 {@code jmCd} 와
 * 같은 값이다(정보처리기사 = 1320, 한식조리기능사 = 7910, 실측). 그래서 종목별 상세 주소를
 * 코드만으로 만들 수 있다.
 *
 * <p>⚠️ <b>국가전문자격에는 이 규칙을 쓰지 않는다.</b> 2026-11-27 에 세 종목을 실제로 열어 봤는데
 * 기사(1320)·기능사(7910)는 종목명·시행기관이 제대로 찍혔지만, 공인중개사(9630)는 빵부스러기가
 * <b>다른 시험</b>을 가리켰고 큐넷 메뉴 자체가 전문자격을 다른 사이트로 보내고 있었다.
 * 확인되지 않은 규칙으로 112종을 보내면 그중 몇은 엉뚱한 페이지를 본다 —
 * 엉뚱한 시험 정보를 보여 주는 것은 출처가 없는 것보다 나쁘다. 그래서 전문자격은
 * 시행처 사이트 + "어디를 보라"는 안내로 둔다(확인되면 여기 한 줄만 고치면 된다).
 */
@Component
public class OfficialSourceResolver {

    /**
     * 큐넷 종목별 상세정보. {@code jmCd} 뒤에 종목코드를 붙인다.
     * 실측 2026-11-27 — 1320·7910 모두 200 + 종목명·시행기관 확인.
     */
    static final String QNET_ITEM_URL = "https://www.q-net.or.kr/crf005.do?id=crf00503&jmCd=";

    /** 종목별 주소를 만들어도 되는 분류 — 확인한 범위만. */
    private static final String VERIFIED_QNET_CATEGORY_PREFIX = "국가기술자격";

    private static final String QNET_SITE_NAME = "큐넷(한국산업인력공단)";

    /**
     * 국가전문자격 목록. 전문자격은 <b>종목코드로 주소를 만들 수 없다</b> —
     * 큐넷이 전문자격마다 {@code gId} 로 된 <b>별도 사이트</b>를 두고 있고(공인중개사 gId=08,
     * 감정평가사 gId=60, 실측) 우리는 jmCd 만 갖고 있어서 그 번호를 모른다.
     *
     * <p>그래서 <b>이름을 고르면 그 시험 사이트로 가는 목록</b>으로 보낸다. 2026-11-27 실측 —
     * 제목이 "국가전문자격 목록"이고 37개 종목이 각자 자기 사이트로 링크돼 있다.
     * 홈페이지 뿌리로 보내는 것과 달리 <b>한 번만 더 누르면</b> 원본에 닿는다.
     */
    static final String QNET_PROFESSIONAL_LIST_URL = "https://www.q-net.or.kr/crf005.do?id=crf00502";

    private static final String QNET_PROFESSIONAL_HINT = "목록에서 시험 이름을 누르면 그 시험의 사이트로 갑니다";

    private static final String HRDK = "한국산업인력공단";

    /**
     * @param url  사용자가 눌러서 갈 곳. 붙일 것이 없으면 {@code null} — 없는 것을 꾸미지 않는다.
     * @param site 어디인지(시행처 이름). 링크 글자가 주소가 아니라 <b>이름</b>이어야 누를지 판단된다.
     * @param hint 그 사이트에서 <b>어디를 봐야 하나.</b> 시험별 페이지가 아니라 사이트로 보낼 때만 채운다 —
     *             사이트 첫 화면에 떨어뜨리고 입을 닫으면 사용자가 메뉴를 뒤진다.
     */
    @Getter
    @AllArgsConstructor
    public static class Resolved {
        private final String url;
        private final String site;
        private final String hint;

        static final Resolved NONE = new Resolved(null, null, null);
    }

    public Resolved resolve(Certificate cert, List<ExamSchedule> schedules) {
        if (cert == null) {
            return Resolved.NONE;
        }

        // ① 큐넷 국가기술자격 — 그 종목의 페이지로 바로 간다(544종)
        String code = cert.getSourceCode();
        String category = cert.getCategory();
        if (code != null && code.matches("[0-9]{4}")
                && category != null && category.startsWith(VERIFIED_QNET_CATEGORY_PREFIX)) {
            return new Resolved(QNET_ITEM_URL + code, QNET_SITE_NAME, null);
        }

        // ② 스크래퍼가 실제로 읽은 페이지 — 그 시험의 일정표가 있는 자리다.
        //    뿌리 주소(path 가 "/" 뿐)는 거른다. 그건 "사이트에 가 보라"는 말과 같다.
        String fromSchedule = deepScheduleUrl(schedules);
        if (fromSchedule != null) {
            return new Resolved(fromSchedule, agencyOrNull(cert), null);
        }

        // ③ 공단이 시행하는 전문자격 — 종목별 주소를 모르니 목록으로 보낸다(한 번 더 누르면 닿는다)
        if (squeeze(blankToNull(cert.getAgency()) == null ? "" : cert.getAgency()).contains(HRDK)) {
            return new Resolved(QNET_PROFESSIONAL_LIST_URL, QNET_SITE_NAME, QNET_PROFESSIONAL_HINT);
        }

        // ④ 시행처 사이트 — 매니저가 쓰는 수집 지도를 사용자에게도 쓴다.
        //    두 화면이 같은 출처를 보게 되어, 지도를 고치면 사용자 화면도 같이 맞는다.
        //    ⚠️ 뿌리 주소면 쓰지 않는다. 지도의 checkPath 도 쓰지 않는다 —
        //    그건 "공공데이터포털 API" 처럼 <b>매니저가 수집하는 방법</b>이라 사용자에게는 헛소리다.
        DataSourceCatalog.Entry entry = catalogEntryFor(cert.getAgency());
        if (entry != null && isDeepPage(entry.getSourceUrl())) {
            return new Resolved(entry.getSourceUrl(), entry.getSourceName(), null);
        }

        // 붙일 것이 없으면 없다고 한다. 홈페이지로 보내 놓고 "출처"라고 적는 것이
        //  바로 2026-11-27 에 지적받은 그 문제다.
        return Resolved.NONE;
    }

    /** 일정이 들고 있는 주소 중 <b>페이지</b>인 것 하나. 사이트 뿌리는 주소가 아니라 입구다. */
    private String deepScheduleUrl(List<ExamSchedule> schedules) {
        if (schedules == null) {
            return null;
        }
        return schedules.stream()
                .map(ExamSchedule::getSourceUrl)
                .filter(OfficialSourceResolver::isDeepPage)
                .findFirst()
                .orElse(null);
    }

    /**
     * 사이트 뿌리인가 그 안의 페이지인가. {@code https://a.kr/} 는 뿌리,
     * {@code https://a.kr/exam.do?cd=1} 은 페이지다.
     */
    static boolean isDeepPage(String url) {
        if (!notBlank(url)) {
            return false;
        }
        try {
            URI uri = URI.create(url.trim());
            String path = uri.getPath();
            boolean hasPath = path != null && path.length() > 1;
            boolean hasQuery = notBlank(uri.getQuery());
            return hasPath || hasQuery;
        } catch (IllegalArgumentException e) {
            return false; // 주소로 못 읽히면 사용자에게 보내지 않는다
        }
    }

    /**
     * 시행처 이름으로 수집 지도에서 찾는다. 이름이 글자까지 같지 않다 —
     * 지도는 "한국산업인력공단(큐넷)", 시험 데이터는 "한국산업인력공단" 처럼 한쪽이 더 길다.
     * 그래서 <b>한쪽이 다른 쪽을 품고 있으면</b> 같은 곳으로 본다.
     */
    private DataSourceCatalog.Entry catalogEntryFor(String agency) {
        if (!notBlank(agency)) {
            return null;
        }
        String a = squeeze(agency);
        return DataSourceCatalog.entries().stream()
                .filter(e -> notBlank(e.getSourceName()))
                .filter(e -> {
                    String s = squeeze(e.getSourceName());
                    return s.contains(a) || a.contains(s);
                })
                .findFirst()
                .orElse(null);
    }

    /** 공백·괄호를 지운 비교용 이름 — "한국산업인력공단(큐넷)" 과 "한국산업인력공단 "을 같게 본다. */
    private static String squeeze(String s) {
        return s.replaceAll("[\\s()（）]", "");
    }

    private String agencyOrNull(Certificate cert) {
        return blankToNull(cert.getAgency());
    }

    private static boolean notBlank(String s) {
        return s != null && !s.isBlank();
    }

    private static String blankToNull(String s) {
        return notBlank(s) ? s.trim() : null;
    }
}
