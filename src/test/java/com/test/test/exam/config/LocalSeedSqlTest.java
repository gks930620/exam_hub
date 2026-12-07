package com.test.test.exam.config;

import com.test.test.exam.collect.DemoDataProvider;
import com.test.test.exam.domain.Certificate;
import com.test.test.exam.domain.CertificateLifecycle;
import com.test.test.exam.domain.NotificationScheduleStatus;
import com.test.test.exam.domain.ScheduleProvenance;
import com.test.test.exam.domain.ScheduleStatus;
import com.test.test.exam.domain.Series;
import com.test.test.exam.repository.CertificateDetailRepository;
import com.test.test.exam.repository.CertificateRepository;
import com.test.test.exam.repository.ExamScheduleRepository;
import com.test.test.exam.repository.NotificationScheduleRepository;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.data.domain.PageRequest;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.web.servlet.MockMvc;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * 로컬·운영이 함께 쓰는 시드 {@code seed_exams.sql} 이 성한지.
 *
 * <p>로컬 DB 는 인메모리라 <b>기동할 때마다 비어 있고</b>, 이 파일 하나가 화면에 보이는 전부를 만든다.
 * 운영도 첫 배포에 이 파일로 뜬다. 깨진 걸 "서버 켜 보니 아무것도 없다"로 알아차리면 늦다.
 *
 * <p>여기서만 로컬과 같은 조건({@code seed.from-sql=true})으로 띄운다 — 다른 통합테스트는
 * 기본값 false 라 {@link ExamDataInitializer} 가 만드는 데모 10종을 그대로 쓴다.
 *
 * <p><b>행 수를 박아 둔 이유</b>: 시드를 다시 만들면 이 숫자가 바뀐다. 바뀌는 건 정상이고,
 * 그때 이 테스트가 실패하면서 "시드가 갈렸다"는 사실을 알려 주는 것이 목적이다.
 * 숫자만 고치지 말고 <b>왜 달라졌는지</b> 확인하고 고친다.
 */
// ⚠️ 시드를 쓰는 테스트는 **자기 DB 이름**을 가져야 한다.
// 테스트 전체가 같은 인메모리 DB(testdb)를 ddl-auto=create-drop 으로 공유한다. 컨텍스트가
// 새로 뜰 때마다 표를 지우고 다시 만들기 때문에, 시드를 넣어 둔 컨텍스트의 데이터가
// 다른 테스트가 뜨는 순간 통째로 날아간다(실행 순서에 따라 되다 안 되다 한다 — 실측).
@SpringBootTest(properties = {"seed.from-sql=true", "spring.datasource.url=jdbc:h2:mem:seeddb_local;MODE=MySQL;DB_CLOSE_DELAY=-1;DB_CLOSE_ON_EXIT=FALSE"})
@AutoConfigureMockMvc(addFilters = false)
@ActiveProfiles("test")
class LocalSeedSqlTest {

    /**
     * 우리가 만든 '우산 이름' → 큐넷이 실제로 시행하는 <b>대표</b> 종목.
     *
     * <p>대표를 고른 기준은 "그 시험을 보려는 사람이 가장 먼저 닿는 것"이다 —
     * 지도사류는 모두가 치르는 <b>1차공통</b>, 행정사·경비지도사는 응시자가 가장 많은 <b>일반</b>,
     * 청소년지도사는 대졸 기준인 <b>2급</b>, 관광통역안내사는 <b>영어</b>, 용접기능사는 <b>피복아크</b>.
     *
     * <p>⚠️ 값은 <b>실제로 있는 시험의 정확한 이름</b>이어야 한다 —
     * {@code lifecycle_rows_point_at_real_exams} 가 없는 이름을 가리키면 깨뜨린다.
     */
    private static final Map<String, String> UMBRELLA_TO_REPRESENTATIVE = new LinkedHashMap<>();

    static {
        UMBRELLA_TO_REPRESENTATIVE.put("경영지도사", "경영지도사(1차공통)");
        UMBRELLA_TO_REPRESENTATIVE.put("기술지도사", "기술지도사(1차공통)");
        UMBRELLA_TO_REPRESENTATIVE.put("행정사", "일반행정사");
        UMBRELLA_TO_REPRESENTATIVE.put("경비지도사", "일반경비지도사");
        UMBRELLA_TO_REPRESENTATIVE.put("청소년지도사", "2급 청소년지도사");
        UMBRELLA_TO_REPRESENTATIVE.put("산업보건지도사", "산업보건지도사(산업위생공학)");
        UMBRELLA_TO_REPRESENTATIVE.put("관광통역안내사", "관광통역안내사(영어)");
        UMBRELLA_TO_REPRESENTATIVE.put("용접기능사", "피복아크용접기능사");
    }

    @Autowired
    private MockMvc mockMvc;

    @Autowired
    private CertificateRepository certificateRepository;

    @Autowired
    private ExamScheduleRepository examScheduleRepository;

    @Autowired
    private NotificationScheduleRepository notificationScheduleRepository;

    @Autowired
    private CertificateDetailRepository certificateDetailRepository;

    @Test
    @DisplayName("시드가 네 표를 모두 채운다")
    void seed_fills_every_table() {
        assertEquals(870, certificateRepository.count(), "시험 마스터");
        assertEquals(3130, examScheduleRepository.count(), "회차 일정");
        assertEquals(15848, notificationScheduleRepository.count(), "알림 예약");
        assertEquals(615, certificateDetailRepository.count(), "응시료·시험과목 등 상세");
    }

    @Test
    @DisplayName("화면이 쓰는 집계가 시드만으로 나온다")
    void stats_come_from_the_seed_alone() throws Exception {
        mockMvc.perform(get("/api/certificates/stats"))
                .andExpect(status().isOk())
                // 841 → 833: 큐넷이 분야·급수로 쪼개 시행하는 시험의 '우산 이름' 8종을 빼냈다
                // (2026-11-23). 아래 umbrella_rows_are_not_empty_cards 가 그 8종을 지킨다.
                // 833 → 827: 시행처 일정을 확인할 길이 없는 6종을 목록에서 뺐다(2026-11-27 사용자 결정 —
                // "알아보든가 아예 제거하든가"). 재경관리사·회계관리 1·2급(일정 조회가 로그인 요구),
                // AFPK·CFP(사이트 접속 불가), 한국사능력검정(기본)(접속 대기열). 사유는 각 행의 lifecycle_note.
                // 827 → 811: 공무원 채용시험 16종을 뺐다(같은 날 사용자 결정 — "이 서비스는 자격증 시험만 다룬다").
                // 아래 only_certification_exams_are_listed 가 다시 들어오는 것을 막는다.
                .andExpect(jsonPath("$.totalExams").value(807))  // 811 → 807: 시험이 없는 자격 4종(한국어교원 2·3급, 보육교사, MOS Master)
                // 34 → 37: 전산회계운용사 1·2·3급이 상시검정이라는 것을 시행처 페이지에서 확인했다
                // (2026-11-23). 아래 rolling_exams_are_marked_rolling 이 그 셋을 지킨다.
                // 37 → 36: MOS Master 를 뺐다(2026-11-27) — 시험이 아니라 다른 과목을 따면 주는 인증이다
                .andExpect(jsonPath("$.rolling").value(36));
    }

    /**
     * <b>상시검정은 "일정 미정"이 아니다.</b> 응시자가 원하는 주에 접수하는 방식이라 회차·마감이
     * 존재하지 않는다 — 그런 시험을 "일정 미정"으로 두면 ① 사용자는 오지 않을 날짜를 기다리고
     * ② 매니저 할 일 목록에 영원히 남아 ③ 자동 수집이 올 거라고 착각하게 된다.
     *
     * <p><b>전산회계운용사 1·2·3급</b>(2026-11-23 추가): 시행처 일정 페이지
     * ({@code license.korcham.net/co/examguide03.do?cd=0104&mm=41})에 <b>일정표가 아예 없고</b>,
     * 대신 상시검정 발표 방식이 적혀 있다 — "발표일 예시 — 2025년 1주차: 01.01~01.07, 합격 발표 01.21".
     * 주 단위 접수 + 2주 뒤 발표는 상시검정의 전형이다. 대조군인 유통관리사(정기)는 같은 주소에서
     * 연도 선택 폼과 2026년 회차 3건이 담긴 표를 준다.
     *
     * <p>⚠️ <b>비서·무역영어·상공회의소한자는 여기 넣지 않았다.</b> 그 페이지들도 표가 없지만,
     * "표가 없다"는 것은 상시의 <b>증거가 아니라 부재</b>일 뿐이다(올해 회차를 안 열었을 수도 있다).
     * 상시가 아닌 시험을 상시로 적으면 마감 알림이 영원히 안 가는, 반대 방향의 거짓 약속이 된다.
     * 그 셋은 시행처에 확인할 일로 남겼다 — `사용자_문서/00_할일.md`.
     */
    /**
     * <b>추정한 날짜는 사용자에게 보이지 않는다</b>(2026-11-27 사용자 결정).
     * "못 구했으면 아예 없거나, 구했으면 완벽한 날짜여야 한다."
     *
     * <p>그전에는 회차 패턴으로 계산한 날짜 26건을 "시행처 확인 필요" 딱지를 붙여 보여 줬다.
     * 딱지가 있어도 날짜가 화면에 있으면 사람은 그 날짜로 계획을 세운다.
     *
     * <p>지우지 않고 <b>보류(PENDING_REVIEW)</b>로 둔다 — 매니저가 공고와 대조해 저장하면
     * 확정으로 올라가고, 그때까지는 조회·알림 어디에도 나가지 않는다. 사용자 화면은 전부
     * ACTIVE 만 읽으므로 상태 하나로 모든 화면에서 같이 빠진다(화면마다 따로 거르지 않는다).
     */
    /**
     * <b>이 서비스는 자격증 시험만 다룬다</b>(2026-11-27 사용자 결정). 공무원 채용·교원 임용처럼
     * <b>사람을 뽑는 시험</b>은 자격을 주는 시험이 아니라서 목록에 두지 않는다.
     * 서비스 이름이 "모든 시험"이라 넣고 싶어지는데 — 그래서 여기서 막는다.
     */
    @Test
    @DisplayName("채용시험은 목록에 없다 — 자격증 시험만 다룬다")
    void only_certification_exams_are_listed() {
        List<String> recruiting = certificateRepository.findAll().stream()
                .filter(Certificate::isVisibleToUsers)
                .filter(c -> "공무원".equals(c.getCategory())
                        || c.getName().matches(".*(공개경쟁채용|공개채용|임용시험|간부후보생).*"))
                .map(Certificate::getName)
                .toList();

        assertTrue(recruiting.isEmpty(), "채용시험이 사용자 목록에 보인다: " + recruiting);
    }

    @Test
    @DisplayName("추정 날짜는 보류 상태다 — 사용자 화면에 나가지 않는다")
    void estimated_dates_are_never_active() {
        List<String> leaked = examScheduleRepository.findAll().stream()
                .filter(s -> s.getProvenance() == ScheduleProvenance.APPROX)
                .filter(s -> s.getStatus() == ScheduleStatus.ACTIVE)
                .map(s -> s.getCertificate().getName() + " " + s.getYear() + "년 " + s.getRound() + "회")
                .toList();

        assertTrue(leaked.isEmpty(), "추정 날짜가 사용자에게 보이는 상태(ACTIVE)다: " + leaked);
    }

    /**
     * 추정 날짜로 <b>알림이 나가면 안 된다.</b> 지어낸 날로 "내일 접수 시작입니다"라고 먼저 연락하는 것은
     * 화면에 틀린 날짜를 보여 주는 것보다 나쁘다 — 사용자가 찾아보지도 않았는데 우리가 틀린 말을 건다.
     * 2026-11-27 에 시드에서 이런 발송 대기가 36건 나왔다.
     */
    @Test
    @DisplayName("사용자에게 안 보이는 회차에는 발송 대기 알림이 없다")
    void no_notification_is_armed_for_a_hidden_round() {
        // 회차를 먼저 id 로 모은다 — 알림에서 회차로 건너가며 읽으면 세션 밖이라 지연 로딩이 터진다
        Set<Long> hidden = new HashSet<>();
        examScheduleRepository.findAll().stream()
                .filter(s -> s.getStatus() != ScheduleStatus.ACTIVE || s.getProvenance() == ScheduleProvenance.APPROX)
                .forEach(s -> hidden.add(s.getId()));

        List<Long> armed = notificationScheduleRepository.findAll().stream()
                .filter(n -> n.getStatus() == NotificationScheduleStatus.PENDING)
                .map(n -> n.getExamSchedule().getId())
                .filter(hidden::contains)
                .distinct()
                .toList();

        assertTrue(armed.isEmpty(), "보이지 않는 회차에 알림이 걸려 있다: " + armed);
    }

    @Test
    @DisplayName("상시검정인 시험은 '일정 미정'이 아니라 상시로 표시된다")
    void rolling_exams_are_marked_rolling() {
        Map<String, Certificate> byName = new HashMap<>();
        certificateRepository.findAll().forEach(c -> byName.put(c.getName(), c));

        List<String> bad = new ArrayList<>();
        for (String n : List.of("전산회계운용사 1급", "전산회계운용사 2급", "전산회계운용사 3급")) {
            Certificate c = byName.get(n);
            if (c == null) {
                bad.add(n + ": 시드에 없다");
                continue;
            }
            if (!c.isRollingAdmission()) {
                bad.add(n + ": 상시로 표시돼 있지 않다 — 사용자가 오지 않을 날짜를 기다린다");
            }
            if (!"대한상공회의소".equals(c.getAgency())) {
                bad.add(n + ": 시행처가 \"" + c.getAgency() + "\" 다 — 대한상공회의소여야 한다");
            }
        }
        assertTrue(bad.isEmpty(), "상시 표시가 안 됐다:\n  " + String.join("\n  ", bad));
    }

    /**
     * 큐넷이 <b>분야·급수·언어로 쪼개</b> 시행하는 시험에는, 우리가 멋대로 만든 '우산 이름' 행이
     * 같이 들어 있었다 — 그 행은 <b>영원히 일정이 안 들어온다.</b>
     *
     * <p><b>실측(2026-11-23)</b>: 우산 8종은 모두 회차 0 · 일정 미정인데, 그 아래 쪼갠 행 31개는
     * 전부 일정이 있었다(17개는 앞으로 일정까지). 사용자가 "용접기능사"를 검색하면
     * <b>9회차·12월 2일 시험이 잡혀 있는 피복아크용접기능사 옆에 빈 카드</b>가 같이 떴다.
     * "접수 마감을 놓치지 않게 해준다"는 약속을 스스로 깨는 화면이다.
     *
     * <p><b>왜 지우지 않고 RENAMED 로 두나.</b> {@link CertificateLifecycle} 이 적어 둔 그대로다 —
     * 지우면 그 이름으로 들어온 링크가 죽고, 관심 등록해 둔 사람에게 설명할 근거가 사라진다.
     * RENAMED + {@code supersededBy} 면 주소는 살아 있고 "'OOO'(으)로 이름이 바뀌었습니다"가 나온다.
     *
     * <p><b>검색은 손해를 안 본다</b>: 쪼갠 이름이 모두 우산 이름을 <b>부분 문자열로 품고</b> 있어
     * ("피복아크<b>용접기능사</b>", "2급 <b>청소년지도사</b>") 우산 행이 없어도 검색으로 다 찾힌다.
     * 이 테스트가 그것까지 확인한다.
     */
    @Test
    @DisplayName("큐넷이 쪼갠 시험에 '우산 이름' 빈 카드가 남아 있지 않다")
    void umbrella_rows_are_not_empty_cards() {
        Map<String, Certificate> byName = new HashMap<>();
        certificateRepository.findAll().forEach(c -> byName.put(c.getName(), c));

        List<String> bad = new ArrayList<>();
        for (Map.Entry<String, String> e : UMBRELLA_TO_REPRESENTATIVE.entrySet()) {
            String umbrella = e.getKey();
            String representative = e.getValue();

            Certificate u = byName.get(umbrella);
            if (u == null) {
                bad.add(umbrella + ": 행이 사라졌다 — 빼는 게 아니라 RENAMED 로 남겨야 한다(링크·관심등록)");
                continue;
            }
            if (u.getLifecycle() != CertificateLifecycle.RENAMED) {
                bad.add(umbrella + ": lifecycle 이 " + u.getLifecycle() + " 다 — RENAMED 여야 한다");
            }
            if (u.isVisibleToUsers()) {
                bad.add(umbrella + ": 아직 사용자 목록에 보인다 — 영원히 빈 카드다");
            }
            if (!representative.equals(u.getSupersededBy())) {
                bad.add(umbrella + ": supersededBy=" + u.getSupersededBy() + " — " + representative + " 여야 한다");
            }
            if (u.getLifecycleNote() == null || u.getLifecycleNote().isBlank()) {
                bad.add(umbrella + ": 왜 뺐는지가 없다 — 매니저 변천사 화면에 이유가 남아야 한다");
            }

            // 대체 대상이 '진짜 쓸 수 있는' 행인가 — 보이고, 일정이 실제로 있어야 한다.
            // (빈 카드를 숨기려고 또 다른 빈 카드를 가리키면 아무것도 나아지지 않는다)
            Certificate rep = byName.get(representative);
            if (rep == null) {
                bad.add(umbrella + " → " + representative + ": 그런 시험이 없다");
                continue;
            }
            if (!rep.isVisibleToUsers()) {
                bad.add(representative + ": 대체 대상인데 사용자에게 안 보인다");
            }
            boolean repHasSchedules = !examScheduleRepository
                    .findByCertificateIdInAndStatus(List.of(rep.getId()), ScheduleStatus.ACTIVE).isEmpty();
            if (!repHasSchedules) {
                bad.add(representative + ": 대체 대상인데 회차가 0 이다 — 빈 카드를 빈 카드로 바꿨을 뿐이다");
            }

            // 검색 발견성 — 우산 이름으로 찾으면 쪼갠 행들이 나와야 한다
            List<Certificate> hits = certificateRepository
                    .browse(umbrella, "", PageRequest.of(0, 50)).getContent();
            if (hits.isEmpty()) {
                bad.add(umbrella + ": 이 말로 검색했을 때 아무것도 안 나온다 — 발견성을 잃었다");
            }
            if (hits.stream().anyMatch(c -> c.getName().equals(umbrella))) {
                bad.add(umbrella + ": 검색 결과에 우산 행이 아직 섞여 있다");
            }
        }

        assertTrue(bad.isEmpty(), "우산 이름 정리가 안 됐다:\n  " + String.join("\n  ", bad));
    }

    /**
     * <b>큐넷 613종 목록에 없다는 것만으로 폐지라 단정하면 안 된다</b> —
     * {@link CertificateLifecycle#UNVERIFIED} 가 경고하는 함정이다(컴퓨터활용능력은 대한상공회의소
     * 시행이라 큐넷 목록에 없지만 멀쩡히 살아 있다).
     *
     * <p>그 함정에 이미 빠져 있었다: 비서 1·2·3급과 전산회계운용사 1·2·3급은 <b>대한상공회의소</b>,
     * 보세사는 <b>관세청</b> 시행인데 시행처가 전부 "한국산업인력공단"으로 적혀 있었다(2026-11-23 실측).
     * 그래서 매니저 화면이 "큐넷이 주는데 왜 안 오지"로 보이고, 실제로는 올 수 없는 데를 기다렸다.
     */
    @Test
    @DisplayName("시행처가 실제 시행 기관과 맞다 — 큐넷 소관이 아닌 것을 큐넷으로 두지 않는다")
    void agencies_name_the_real_administering_body() {
        Map<String, Certificate> byName = new HashMap<>();
        certificateRepository.findAll().forEach(c -> byName.put(c.getName(), c));

        Map<String, String> expected = new HashMap<>();
        for (String n : List.of("비서 1급", "비서 2급", "비서 3급",
                "전산회계운용사 1급", "전산회계운용사 2급", "전산회계운용사 3급")) {
            expected.put(n, "대한상공회의소");
        }
        expected.put("보세사", "관세청");

        List<String> wrong = new ArrayList<>();
        for (Map.Entry<String, String> e : expected.entrySet()) {
            Certificate c = byName.get(e.getKey());
            if (c == null) {
                wrong.add(e.getKey() + ": 시드에 없다");
                continue;
            }
            if (!e.getValue().equals(c.getAgency())) {
                wrong.add("%s: 시행처가 \"%s\" 다 — \"%s\" 여야 한다".formatted(
                        e.getKey(), c.getAgency(), e.getValue()));
            }
        }
        assertTrue(wrong.isEmpty(), "시행처가 틀렸다:\n  " + String.join("\n  ", wrong));
    }

    /**
     * 큐넷 613종 목록에 없고 시행처도 확인이 안 된 것은 <b>폐지로 단정하지 않고</b>
     * {@link CertificateLifecycle#UNVERIFIED}(확인 필요)로 둔다 — 매니저가 시행처를 보고 확정한다.
     * ABOLISHED 로 적어 버리면 살아 있는 시험을 "폐지됐습니다"라고 거짓 안내하게 된다.
     */
    @Test
    @DisplayName("폐지인지 모르는 것은 '확인 필요'로 두고, 폐지라고 단정하지 않는다")
    void unknown_is_marked_unverified_not_abolished() {
        Map<String, Certificate> byName = new HashMap<>();
        certificateRepository.findAll().forEach(c -> byName.put(c.getName(), c));

        List<String> bad = new ArrayList<>();
        for (String n : List.of("방송통신기능사", "정보통신기술사")) {
            Certificate c = byName.get(n);
            if (c == null) {
                bad.add(n + ": 시드에 없다");
                continue;
            }
            if (c.getLifecycle() != CertificateLifecycle.UNVERIFIED) {
                bad.add(n + ": lifecycle 이 " + c.getLifecycle() + " 다 — UNVERIFIED 여야 한다");
            }
            if (c.getLifecycleNote() == null || !c.getLifecycleNote().contains("613")) {
                bad.add(n + ": 무엇과 대조해서 '확인 필요'가 됐는지가 없다");
            }
        }
        assertTrue(bad.isEmpty(), "확인 필요 표시가 안 됐다:\n  " + String.join("\n  ", bad));
    }

    @Test
    @DisplayName("시드 뒤에 새 행을 넣어도 PK 가 충돌하지 않는다")
    void identity_counter_is_pushed_past_the_seed() {
        // 시드는 id 를 박아서 넣는다. 자동증가 카운터를 안 밀어 두면 다음 INSERT 가 1번부터 시작해
        // "Unique index or primary key violation" 으로 깨진다 — SqlSeedRunner 가 그걸 밀어 준다.
        Certificate saved = certificateRepository.save(Certificate.builder()
                .name("시드 뒤에 들어온 시험").slug("after-seed-" + System.nanoTime())
                .series(Series.ETC).agency("테스트")
                .build());

        assertTrue(saved.getId() > 870,
                "새 행의 id(" + saved.getId() + ")가 시드가 쓴 번호 뒤여야 한다");
    }

    /**
     * 큐넷 수집은 이름이 아니라 <b>종목코드로 행을 찾는다</b>. 데모가 A 시험에 B 의 코드를 달아 두면
     * 수집이 그 행을 B 로 알고 <b>이름을 B 로 바꿔 버린다</b> — slug 은 안 바뀌므로
     * "이름은 B, slug 은 A" 인 행이 남는다. 2026-09-10 에 실제로 그랬다(산업안전기사에 2290).
     *
     * <p>예전엔 {@code seed/qnet_master.json} 과 대조했다. 시드가 SQL 하나가 된 뒤로는
     * 적재된 DB 가 곧 기준이다.
     */
    @Test
    @DisplayName("데모 시드의 종목코드는 시드에 적재된 그 시험의 코드와 같다")
    void demo_codes_match_the_seeded_master() {
        Map<String, String> codeByName = new HashMap<>();
        Map<String, String> nameByCode = new HashMap<>();
        certificateRepository.findAll().forEach(c -> {
            if (c.getSourceCode() != null && !c.getSourceCode().isBlank()) {
                codeByName.put(c.getName(), c.getSourceCode());
                nameByCode.put(c.getSourceCode(), c.getName());
            }
        });

        List<String> wrong = new ArrayList<>();
        for (DemoDataProvider.DemoCert cert : new DemoDataProvider().demoCertificates()) {
            String expected = codeByName.get(cert.name());
            if (expected == null) {
                continue;   // 시드에 없는 데모 종목 — 대조할 기준이 없다
            }
            if (!expected.equals(cert.sourceCode())) {
                wrong.add("%s 에 %s 를 달아 놨다 — 그건 %s 의 코드다(맞는 코드 %s)".formatted(
                        cert.name(), cert.sourceCode(),
                        nameByCode.getOrDefault(cert.sourceCode(), "(시드에 없는 코드)"), expected));
            }
        }
        assertTrue(wrong.isEmpty(),
                "데모 종목코드가 시드와 어긋난다. 수집이 이 행의 이름을 남의 이름으로 바꾼다:\n  "
                        + String.join("\n  ", wrong));
    }

    /**
     * 목록에서 뺀 시험({@link CertificateLifecycle#EXCLUDED})과 대체된 시험이 성한지.
     *
     * <p>예전엔 {@code certificate_lifecycle.json} 이 <b>이름으로</b> 시험을 찾아 상태를 입혔다 —
     * 한 글자만 달라도 조용히 아무 일도 안 일어나서, 뺐다고 믿은 시험이 그대로 남았다.
     * 이제는 상태가 행에 박혀 들어오므로 그 사고는 구조적으로 없다. 남은 위험은
     * <b>대체 대상이 실제로 있는가</b>와 <b>뺀 시험이 화면에 안 보이는가</b>다.
     */
    @Test
    @DisplayName("대체된 시험은 실제로 있는 시험을 가리키고, 뺀 시험은 공개 수에서 빠진다")
    void lifecycle_rows_point_at_real_exams() {
        Set<String> names = new HashSet<>();
        certificateRepository.findAll().forEach(c -> names.add(c.getName()));

        List<String> dangling = new ArrayList<>();
        long excluded = 0;
        for (Certificate c : certificateRepository.findAll()) {
            if (c.getLifecycle() == CertificateLifecycle.EXCLUDED) {
                excluded++;
            }
            String to = c.getSupersededBy();
            if (to != null && !to.isBlank() && !names.contains(to)) {
                dangling.add(c.getName() + " → " + to);
            }
        }

        assertTrue(dangling.isEmpty(),
                "없는 시험으로 대체됐다고 적혀 있다 — 화면이 빈 링크를 만든다: " + dangling);
        assertTrue(excluded > 0, "뺀 시험이 하나도 없다 — 이 검사가 아무것도 검증하지 않는다");
        assertTrue(excluded < certificateRepository.count(),
                "전부 빠졌다 — 시드가 잘못 만들어졌다");
    }
}
