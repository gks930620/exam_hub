package com.test.test.integration;

import com.fasterxml.jackson.databind.JsonNode;
import com.test.test.exam.domain.Certificate;
import com.test.test.exam.domain.CertificateDetail;
import com.test.test.exam.domain.ExamSchedule;
import com.test.test.exam.domain.ExamType;
import com.test.test.exam.domain.ScheduleProvenance;
import com.test.test.exam.domain.Series;
import com.test.test.exam.repository.CertificateDetailRepository;
import com.test.test.exam.repository.CertificateRepository;
import com.test.test.exam.repository.ExamScheduleRepository;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.HttpHeaders;
import org.springframework.test.context.TestPropertySource;
import org.springframework.test.web.servlet.MvcResult;

import java.nio.charset.StandardCharsets;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;
import java.util.Set;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * 시험 전체 둘러보기 API 통합테스트.
 *
 * <p><b>왜 필요한가</b>: 지금까지는 일정(ExamSchedule)이 수집돼야 자격증(Certificate)이 생기는 구조라
 * 일정을 못 구한 시험은 화면에 아예 나타나지 않았다. 마스터와 일정을 분리 적재하면
 * "시험은 보이는데 일정 미정" 상태가 가능해지고, 사용자는 그 시험을 검색·관심등록할 수 있다.
 *
 * <p>계약: 목록/검색/상세는 <b>일정 유무와 무관하게</b> 동작한다. 일정이 없으면 {@code hasSchedule=false},
 * 상세의 {@code nextEvent}는 null, {@code schedules}는 빈 배열이다.
 */
// 마스터 시드가 있어야 하는 테스트 — 지금은 seed_exams.sql 이 넣는다.
// ⚠️ 시드를 쓰는 테스트는 **자기 DB 이름**을 가져야 한다.
// 테스트 전체가 같은 인메모리 DB(testdb)를 ddl-auto=create-drop 으로 공유한다. 컨텍스트가
// 새로 뜰 때마다 표를 지우고 다시 만들기 때문에, 시드를 넣어 둔 컨텍스트의 데이터가
// 다른 테스트가 뜨는 순간 통째로 날아간다(실행 순서에 따라 되다 안 되다 한다 — 실측).
// 아래 속성은 CertificateBrowseIntegrationTest 와 **글자까지 같아야** 한다 —
// 같아야 스프링이 컨텍스트를 하나로 캐시해서 시드를 한 번만 넣고 서로 안 지운다.
@TestPropertySource(properties = {"seed.from-sql=true", "spring.datasource.url=jdbc:h2:mem:seeddb_api;MODE=MySQL;DB_CLOSE_DELAY=-1;DB_CLOSE_ON_EXIT=FALSE"})
class CertificateBrowseIntegrationTest extends ApiIntegrationTestSupport {

    // ===== 첫 화면 지표 =====

    /**
     * 시험 찾기 첫 화면의 지표 타일(킷 .k-stats). 전체 시험 / 일정 있는 시험 / 지금 접수 중 /
     * 7일 안에 접수 시작. 비로그인도 본다. 숫자는 서로 모순되면 안 된다 — 일정 있는 시험이
     * 전체보다 많거나, 접수 중이 일정 있는 시험보다 많으면 화면이 거짓말을 한다.
     */
    @Test
    void stats_are_public_and_consistent() throws Exception {
        MvcResult res = mockMvc.perform(get("/api/certificates/stats"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.totalExams").isNumber())
                .andExpect(jsonPath("$.withSchedule").isNumber())
                .andExpect(jsonPath("$.registrationOpen").isNumber())
                .andExpect(jsonPath("$.openingWithin7Days").isNumber())
                .andReturn();
        JsonNode j = objectMapper.readTree(res.getResponse().getContentAsString(StandardCharsets.UTF_8));
        long total = j.path("totalExams").asLong(), with = j.path("withSchedule").asLong();
        org.junit.jupiter.api.Assertions.assertTrue(total > 0, "시험이 하나도 없다");
        org.junit.jupiter.api.Assertions.assertTrue(with <= total, "일정 있는 시험이 전체보다 많다");
        org.junit.jupiter.api.Assertions.assertTrue(j.path("registrationOpen").asLong() <= with, "접수 중이 일정 있는 시험보다 많다");
        // 상시는 일정이 없으니 "못 얻은 데이터"(전체 - 일정 있음) 안에 들어 있어야 한다
        org.junit.jupiter.api.Assertions.assertTrue(j.path("rolling").asLong() <= total - with, "상시가 일정 없는 시험보다 많다");

        // 첫 화면과 매니저 데이터 지도는 같은 숫자를 말해야 한다 — 셈법이 둘이면 어느 한쪽은 거짓말이다
        JsonNode coverage = objectMapper.readTree(mockMvc.perform(get("/api/admin/data-map")
                        .header(HttpHeaders.AUTHORIZATION, bearer(newAdmin())))
                .andExpect(status().isOk()).andReturn()
                .getResponse().getContentAsString(StandardCharsets.UTF_8)).path("coverage");
        assertEquals(coverage.path("withSchedule").asLong(), with,
                "첫 화면의 '일정 있는 시험'과 데이터 지도의 withSchedule 이 다르다");
    }

    @Autowired
    private CertificateRepository certificateRepository;

    @Autowired
    private ExamScheduleRepository examScheduleRepository;

    @Autowired
    private CertificateDetailRepository certificateDetailRepository;

    private long statsWithSchedule() throws Exception {
        MvcResult res = mockMvc.perform(get("/api/certificates/stats"))
                .andExpect(status().isOk()).andReturn();
        return objectMapper.readTree(res.getResponse().getContentAsString(StandardCharsets.UTF_8))
                .path("withSchedule").asLong();
    }

    /** 연도·회차만 넣고 날짜가 없는 행은 일정이 아니다 — 매니저 화면과 사용자 카드가 이미 그렇게 센다. */
    @Test
    @DisplayName("첫 화면 지표의 '일정 있는 시험'은 날짜 있는 회차 기준이다")
    void stats_with_schedule_ignores_undated_rows() throws Exception {
        long before = statsWithSchedule();
        String unique = UUID.randomUUID().toString().substring(0, 8);
        Certificate cert = certificateRepository.save(Certificate.builder()
                .name("지표시험 " + unique).slug("지표시험-" + unique)
                .series(Series.ETC).agency("테스트시행처").category("테스트")
                .build());

        examScheduleRepository.save(ExamSchedule.builder()
                .certificate(cert).year(2099).round(1).examType(ExamType.WRITTEN)
                .provenance(ScheduleProvenance.MANUAL).build());
        assertEquals(before, statsWithSchedule(), "날짜 없는 회차가 '일정 있음'으로 세어졌다");

        examScheduleRepository.save(ExamSchedule.builder()
                .certificate(cert).year(2099).round(2).examType(ExamType.WRITTEN)
                .examStartDate(LocalDate.of(2099, 3, 1))
                .provenance(ScheduleProvenance.MANUAL).build());
        assertEquals(before + 1, statsWithSchedule(), "날짜 있는 회차를 넣었는데 지표가 안 는다");
    }

    // ===== 카드의 일정 상태 =====

    /**
     * "일정 있음"만으로는 남은 일정이 전부 지난 시험이 멀쩡해 보인다 — 사용자가 지난 날짜를 믿는다.
     * 카드는 UPCOMING / PAST_ONLY / NONE / ROLLING 을 구분해서 받는다.
     */
    @Test
    void browse_items_carry_schedule_state() throws Exception {
        MvcResult res = mockMvc.perform(get("/api/certificates/browse").param("size", "100"))
                .andExpect(status().isOk())
                .andReturn();
        JsonNode items = objectMapper.readTree(
                res.getResponse().getContentAsString(StandardCharsets.UTF_8)).path("items");
        java.util.Set<String> allowed = java.util.Set.of("UPCOMING", "PAST_ONLY", "NONE", "ROLLING");
        for (JsonNode it : items) {
            String state = it.path("scheduleState").asText("");
            org.junit.jupiter.api.Assertions.assertTrue(allowed.contains(state), "모르는 상태: " + state);
            if (!it.path("hasSchedule").asBoolean()) {
                org.junit.jupiter.api.Assertions.assertTrue(state.equals("NONE") || state.equals("ROLLING"),
                        "일정이 없는데 " + state + ": " + it.path("name").asText());
            }
            if (state.equals("UPCOMING")) {
                org.junit.jupiter.api.Assertions.assertFalse(it.path("nextLabel").asText("").isBlank(),
                        "앞으로 일정이 있다는데 무엇인지 없다: " + it.path("name").asText());
            }
        }
    }

    // ===== 전체 둘러보기 =====

    @Test
    void browse_returns_paged_items() throws Exception {
        mockMvc.perform(get("/api/certificates/browse").param("page", "0").param("size", "10"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.items").isArray())
                .andExpect(jsonPath("$.page").value(0))
                .andExpect(jsonPath("$.size").value(10))
                .andExpect(jsonPath("$.totalElements").isNumber())
                .andExpect(jsonPath("$.totalPages").isNumber());
    }

    /** 검색어 없이도 전체 목록을 볼 수 있어야 한다 — "시험이 없다"고 느끼게 만들던 원인. */
    @Test
    void browse_without_any_param_returns_first_page() throws Exception {
        mockMvc.perform(get("/api/certificates/browse"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.items[0].id").isNumber())
                .andExpect(jsonPath("$.items[0].name").exists())
                .andExpect(jsonPath("$.items[0].hasSchedule").exists());
    }

    // ===== 기본 정렬과 "다가오는 시험" (2026-11-27 사용자 결정) =====
    //
    // 11월 22일에 기본 정렬을 "다가오는 일정이 가까운 순"으로 바꿨었다. 그런데 그러면 목록이
    // 날마다 통째로 뒤섞여서 어제 본 시험을 오늘 같은 자리에서 못 찾는다. 그래서 둘로 갈랐다:
    //   - 목록(browse)의 기본 순서는 <b>인기순 → 가나다순</b> — 늘 같은 자리에 있다
    //   - 급한 것은 <b>따로 한 칸</b>(/upcoming) — 검색창보다 먼저 보여 준다

    /**
     * 목록의 기본 순서는 <b>관심 등록이 많은 순, 같으면 가나다순</b>이다.
     * 날짜가 순서에 끼어들면 안 된다 — 그건 "다가오는 시험" 칸의 일이다.
     */
    @Test
    @DisplayName("기본 정렬은 인기순, 같으면 가나다순 — 날짜로 뒤섞이지 않는다")
    void browse_default_order_is_popularity_then_name() throws Exception {
        JsonNode items = browsePage(0, 100).path("items");
        org.junit.jupiter.api.Assertions.assertTrue(items.size() > 10, "시드가 비었다");

        java.text.Collator ko = java.text.Collator.getInstance(java.util.Locale.KOREAN);
        Certificate prev = null;
        for (JsonNode it : items) {
            Certificate cur = certificateRepository.findById(it.path("id").asLong()).orElseThrow();
            if (prev != null) {
                int byFav = Integer.compare(cur.getFavoriteCount(), prev.getFavoriteCount());
                org.junit.jupiter.api.Assertions.assertTrue(byFav <= 0,
                        "관심이 더 많은 시험이 뒤에 있다: " + prev.getName() + " → " + cur.getName());
                if (byFav == 0) {
                    org.junit.jupiter.api.Assertions.assertTrue(ko.compare(prev.getName(), cur.getName()) <= 0,
                            "가나다순이 아니다: " + prev.getName() + " 다음에 " + cur.getName());
                }
            }
            prev = cur;
        }
    }

    /**
     * 급한 시험은 <b>따로</b> 준다 — 접수가 열려 있거나 곧 열리거나 시험이 다가오는 것만, 가까운 순으로.
     * 합격 발표·시험 진행 중은 넣지 않는다: 지금 할 수 있는 일이 없는 사건이다.
     */
    @Test
    @DisplayName("다가오는 시험은 가까운 순으로, 요청한 만큼만 온다")
    void upcoming_lists_nearest_actionable_events_first() throws Exception {
        MvcResult res = mockMvc.perform(get("/api/certificates/upcoming").param("size", "6"))
                .andExpect(status().isOk())
                .andReturn();
        JsonNode items = objectMapper.readTree(
                res.getResponse().getContentAsString(StandardCharsets.UTF_8)).path("items");

        org.junit.jupiter.api.Assertions.assertTrue(items.size() > 0 && items.size() <= 6,
                "다가오는 시험이 0건이거나 요청보다 많다: " + items.size());

        String prevAt = null;
        for (JsonNode it : items) {
            String badge = it.path("nextBadge").asText();
            org.junit.jupiter.api.Assertions.assertTrue(
                    List.of("REG_OPEN", "REG_UPCOMING", "EXAM_UPCOMING").contains(badge),
                    "지금 할 일이 없는 사건이 섞였다: " + it.path("name").asText() + " (" + badge + ")");
            String at = it.path("nextAt").asText();
            if (prevAt != null) {
                org.junit.jupiter.api.Assertions.assertTrue(prevAt.compareTo(at) <= 0,
                        "가까운 순이 아니다: " + prevAt + " 다음에 " + at);
            }
            prevAt = at;
        }
    }

    /** 누구나 주소를 칠 수 있다 — 한 번에 가져갈 수 있는 수에 상한이 있어야 한다. */
    @Test
    void upcoming_rejects_oversized_request() throws Exception {
        mockMvc.perform(get("/api/certificates/upcoming").param("size", "500"))
                .andExpect(status().isBadRequest());
    }

    /**
     * <b>시험이 없는 자격은 목록에 두지 않는다</b>(2026-11-27 사용자 결정 — "자격증이어도 시험이 없는 건 빼야지").
     * 서류 심사·과목 이수로 받는 자격에는 접수 기간도 시험일도 없다 — 이 서비스가 알려 줄 것이 없다.
     */
    @Test
    void qualifications_without_an_exam_are_not_listed() throws Exception {
        for (String name : List.of("한국어교원 2급", "한국어교원 3급", "보육교사", "MOS Master")) {
            MvcResult res = mockMvc.perform(get("/api/certificates/browse").param("query", name).param("size", "50"))
                    .andExpect(status().isOk()).andReturn();
            for (JsonNode it : objectMapper.readTree(
                    res.getResponse().getContentAsString(StandardCharsets.UTF_8)).path("items")) {
                if (name.equals(it.path("name").asText())) {
                    throw new AssertionError("시험이 없는 자격이 목록에 보인다: " + name);
                }
            }
        }
    }

    /**
     * ⚠️ 정렬을 바꿀 때 <b>쪽 수는 그대로여야 한다</b>. 자바에서 정렬하며 직접 쪼개게 되므로
     * 전체 개수·쪽 수를 서버가 다시 세는데, 거기서 틀리면 사용자가 마지막 쪽에서 빈 화면을 본다.
     */
    @Test
    @DisplayName("정렬이 바뀌어도 쪽 나눔은 성하다 — 같은 시험이 두 쪽에 겹쳐 나오지 않는다")
    void browse_paging_survives_the_new_order() throws Exception {
        JsonNode p0 = browsePage(0, 40);
        JsonNode p1 = browsePage(1, 40);

        assertEquals(p0.path("totalElements").asLong(), p1.path("totalElements").asLong(),
                "쪽마다 전체 개수가 다르게 온다");
        assertEquals(40, p0.path("items").size(), "첫 쪽이 요청한 만큼 안 왔다");

        java.util.Set<Long> ids = new java.util.HashSet<>();
        for (JsonNode it : p0.path("items")) {
            ids.add(it.path("id").asLong());
        }
        for (JsonNode it : p1.path("items")) {
            org.junit.jupiter.api.Assertions.assertTrue(ids.add(it.path("id").asLong()),
                    "같은 시험이 1쪽과 2쪽에 둘 다 있다: " + it.path("name").asText());
        }
        assertEquals(80, ids.size(), "두 쪽을 합쳤는데 80종이 아니다");
    }

    private JsonNode browsePage(int page, int size) throws Exception {
        MvcResult res = mockMvc.perform(get("/api/certificates/browse")
                        .param("page", String.valueOf(page)).param("size", String.valueOf(size)))
                .andExpect(status().isOk())
                .andReturn();
        return objectMapper.readTree(res.getResponse().getContentAsString(StandardCharsets.UTF_8));
    }

    /** 카드에 보여줄 <b>다가오는</b> 사건이 있나 — 미정·상시는 없다 */
    private boolean hasNextEvent(JsonNode item) {
        JsonNode at = item.path("nextAt");
        return !at.isMissingNode() && !at.isNull() && !at.asText().isBlank();
    }

    @Test
    void browse_filters_by_category() throws Exception {
        MvcResult all = mockMvc.perform(get("/api/certificates/browse").param("size", "100"))
                .andExpect(status().isOk())
                .andReturn();
        JsonNode items = objectMapper.readTree(all.getResponse().getContentAsString(StandardCharsets.UTF_8)).path("items");
        String category = null;
        for (JsonNode it : items) {
            if (!it.path("category").isNull() && !it.path("category").asText().isBlank()) {
                category = it.path("category").asText();
                break;
            }
        }
        if (category == null) {
            return; // 분류가 하나도 없으면 검증 생략(시드 구성에 따라)
        }

        MvcResult filtered = mockMvc.perform(get("/api/certificates/browse")
                        .param("category", category).param("size", "100"))
                .andExpect(status().isOk())
                .andReturn();
        JsonNode filteredItems = objectMapper.readTree(filtered.getResponse().getContentAsString(StandardCharsets.UTF_8)).path("items");

        if (filteredItems.size() == 0) {
            throw new AssertionError("분류 필터 결과가 비었다: " + category);
        }
        for (JsonNode it : filteredItems) {
            if (!category.equals(it.path("category").asText())) {
                throw new AssertionError("다른 분류가 섞였다: " + it.path("category").asText());
            }
        }
    }

    /**
     * <b>분류를 여럿 걸 수 있다</b> — 화면이 드롭다운(하나)에서 칩(복수 선택)으로 바뀌면서
     * 생긴 계약이다(2026-11-27 사용자 요청).
     *
     * <p>검증의 핵심은 <b>합집합</b>이다. "A 또는 B" 를 "A 이면서 B"(= 항상 0건)로 구현하거나,
     * IN 절이 깨져 <b>조건이 통째로 무시되고 전체가 돌아오는</b> 사고를 둘 다 잡는다 —
     * 후자가 특히 위험한데, 사용자는 걸렀다고 믿으면서 안 걸러진 목록을 본다.
     * 그래서 개수까지 본다: 두 분류를 각각 센 합과 같아야 한다.
     */
    @Test
    void browse_filters_by_several_categories() throws Exception {
        List<String> two = twoCategories();
        if (two.size() < 2) {
            return; // 분류가 둘도 안 되면 검증 생략(시드 구성에 따라)
        }
        String a = two.get(0);
        String b = two.get(1);

        long onlyA = browseTotal(get("/api/certificates/browse").param("category", a).param("size", "1"));
        long onlyB = browseTotal(get("/api/certificates/browse").param("category", b).param("size", "1"));

        MvcResult both = mockMvc.perform(get("/api/certificates/browse")
                        .param("category", a).param("category", b).param("size", "100"))
                .andExpect(status().isOk())
                .andReturn();
        JsonNode body = objectMapper.readTree(both.getResponse().getContentAsString(StandardCharsets.UTF_8));

        assertEquals(onlyA + onlyB, body.path("totalElements").asLong(),
                "분류 둘을 걸면 각각의 합집합이어야 한다 (A 또는 B): " + a + " + " + b);

        for (JsonNode it : body.path("items")) {
            String cat = it.path("category").asText();
            if (!a.equals(cat) && !b.equals(cat)) {
                throw new AssertionError("고르지 않은 분류가 섞였다: " + cat);
            }
        }
    }

    /**
     * 상태 칩(지금 접수 중 / 곧 접수 시작)과 분류 복수 선택은 <b>같이</b> 걸린다.
     * 상태별 질의는 별도 메서드라(browseOpen·browseSoon) 분류 쪽만 고치고 이쪽을 잊으면
     * "접수 중 + 어학" 이 접수 중 전체를 돌려준다.
     */
    @Test
    void browse_combines_several_categories_with_state() throws Exception {
        List<String> two = twoCategories();
        if (two.size() < 2) {
            return;
        }
        String a = two.get(0);
        String b = two.get(1);

        for (String state : List.of("OPEN", "SOON")) {
            long onlyA = browseTotal(get("/api/certificates/browse")
                    .param("state", state).param("category", a).param("size", "1"));
            long onlyB = browseTotal(get("/api/certificates/browse")
                    .param("state", state).param("category", b).param("size", "1"));

            MvcResult both = mockMvc.perform(get("/api/certificates/browse")
                            .param("state", state)
                            .param("category", a).param("category", b).param("size", "100"))
                    .andExpect(status().isOk())
                    .andReturn();
            JsonNode body = objectMapper.readTree(both.getResponse().getContentAsString(StandardCharsets.UTF_8));

            assertEquals(onlyA + onlyB, body.path("totalElements").asLong(),
                    state + " 에서도 분류는 합집합이어야 한다: " + a + " + " + b);

            for (JsonNode it : body.path("items")) {
                String cat = it.path("category").asText();
                if (!a.equals(cat) && !b.equals(cat)) {
                    throw new AssertionError(state + " 에 고르지 않은 분류가 섞였다: " + cat);
                }
            }
        }
    }

    /** 빈 분류 값은 "조건 없음"이다 — 주소에 {@code cat=} 만 남아도 0건이 되면 안 된다. */
    @Test
    void browse_treats_blank_category_as_no_filter() throws Exception {
        long all = browseTotal(get("/api/certificates/browse").param("size", "1"));

        assertEquals(all, browseTotal(get("/api/certificates/browse")
                .param("category", "").param("size", "1")), "cat= (빈 값) 은 전체여야 한다");
        assertEquals(all, browseTotal(get("/api/certificates/browse")
                .param("category", "   ").param("size", "1")), "공백만 있는 분류도 전체여야 한다");
    }

    /**
     * 분류 개수에 상한을 둔다. 주소는 누구나 손으로 쓸 수 있고, 분류 1만 개를 적어 보내면
     * IN 절이 그만큼 커진다. 실제 분류는 35개뿐이라 상한 50 은 화면이 절대 못 넘는 수다.
     */
    @Test
    void browse_rejects_too_many_categories() throws Exception {
        var req = get("/api/certificates/browse").param("size", "1");
        for (int i = 0; i < 51; i++) {
            req = req.param("category", "분류" + i);
        }
        mockMvc.perform(req).andExpect(status().isBadRequest());
    }

    /** 존재하지 않는 분류만 고르면 0건이다 — 조건이 무시돼 전체가 나오면 안 된다. */
    @Test
    void browse_with_unknown_categories_returns_nothing() throws Exception {
        mockMvc.perform(get("/api/certificates/browse")
                        .param("category", "없는분류A").param("category", "없는분류B").param("size", "10"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.totalElements").value(0));
    }

    /** 개수가 가장 많은 분류 둘 — 어느 시드에서도 비어 있지 않은 것을 고른다. */
    private List<String> twoCategories() throws Exception {
        MvcResult res = mockMvc.perform(get("/api/certificates/categories"))
                .andExpect(status().isOk())
                .andReturn();
        JsonNode items = objectMapper.readTree(res.getResponse().getContentAsString(StandardCharsets.UTF_8)).path("items");
        List<String> names = new ArrayList<>();
        for (JsonNode it : items) {
            String name = it.path("name").asText();
            if (!name.isBlank() && !names.contains(name)) {
                names.add(name);
            }
            if (names.size() == 2) {
                break;
            }
        }
        return names;
    }

    private long browseTotal(org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder req) throws Exception {
        MvcResult res = mockMvc.perform(req).andExpect(status().isOk()).andReturn();
        return objectMapper.readTree(res.getResponse().getContentAsString(StandardCharsets.UTF_8))
                .path("totalElements").asLong();
    }

    // ===== 출처: 시행처의 그 시험 페이지로 =====
    //
    // 2026-11-27 사용자 지적: "api 로 얻은 데이터도 실제 시험주관 사이트 가서 원본 시험정보를
    // 얻을 수 있어야 해." 그전에는 큐넷에서 받은 일정 2,469건이 전부 출처를
    // `https://www.q-net.or.kr/` — <b>홈페이지 뿌리</b>로 적혀 있었다. 거기로 보내면
    // 사용자는 사이트에 도착해서 자기 시험을 처음부터 다시 찾아야 한다. 출처가 아니라 변명이다.

    /**
     * 국가기술자격은 <b>그 종목의 페이지</b>로 간다. 우리 {@code sourceCode} 가 큐넷 {@code jmCd} 와
     * 같은 값이라(정보처리기사 1320 실측) 종목별 주소를 만들 수 있다.
     *
     * <p>주소 규칙은 2026-11-27 에 실제로 열어 확인했다 — jmCd=1320(기사)·7910(기능사) 모두
     * 200 에 종목명·시행기관이 찍혔다.
     */
    @Test
    void technical_qualification_links_to_its_own_page_at_qnet() throws Exception {
        Certificate target = certificateRepository.findAll().stream()
                .filter(c -> c.getCategory() != null && c.getCategory().startsWith("국가기술자격"))
                .filter(c -> c.getSourceCode() != null && c.getSourceCode().matches("[0-9]{4}"))
                .filter(c -> c.isVisibleToUsers())
                .findFirst().orElse(null);
        if (target == null) {
            return; // 시드 구성에 따라 없으면 생략
        }

        mockMvc.perform(get("/api/certificates/" + target.getId()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.officialUrl")
                        .value("https://www.q-net.or.kr/crf005.do?id=crf00503&jmCd=" + target.getSourceCode()))
                .andExpect(jsonPath("$.officialSite").exists());
    }

    /**
     * <b>뿌리 주소는 출처로 내보내지 않는다.</b> 이게 이 묶음의 핵심 회귀 방지선이다 —
     * 다시 `https://www.q-net.or.kr/` 가 내려가기 시작하면 여기서 깨진다.
     */
    @Test
    void a_site_root_is_never_served_as_the_official_link() throws Exception {
        List<Certificate> sample = certificateRepository.findAll().stream()
                .filter(Certificate::isVisibleToUsers)
                .limit(40)
                .toList();

        for (Certificate c : sample) {
            MvcResult res = mockMvc.perform(get("/api/certificates/" + c.getId()))
                    .andExpect(status().isOk())
                    .andReturn();
            JsonNode body = objectMapper.readTree(res.getResponse().getContentAsString(StandardCharsets.UTF_8));
            JsonNode url = body.path("officialUrl");
            if (url.isMissingNode() || url.isNull()) {
                continue; // 붙일 출처가 없는 시험은 null 이 정직하다
            }
            String u = url.asText();
            if (u.matches("https?://[^/]+/?")) {
                throw new AssertionError("출처가 사이트 뿌리다 — 사용자가 자기 시험을 다시 찾아야 한다: "
                        + c.getName() + " -> " + u);
            }
        }
    }

    /**
     * 국가전문자격에는 <b>종목별 주소를 붙이지 않는다.</b> 2026-11-27 확인에서 공인중개사(9630)는
     * 빵부스러기가 다른 시험을 가리켰고, 큐넷 메뉴 자체가 전문자격을 다른 사이트로 보냈다 —
     * <b>확인되지 않은 규칙</b>이다. 확인 못 한 것을 사용자에게 보내지 않는다.
     */
    @Test
    void professional_license_does_not_get_the_unverified_item_url() throws Exception {
        Certificate target = certificateRepository.findAll().stream()
                .filter(c -> "국가전문자격".equals(c.getCategory()))
                .filter(c -> c.getSourceCode() != null && c.getSourceCode().matches("[0-9]{4}"))
                .filter(Certificate::isVisibleToUsers)
                .findFirst().orElse(null);
        if (target == null) {
            return;
        }

        MvcResult res = mockMvc.perform(get("/api/certificates/" + target.getId()))
                .andExpect(status().isOk())
                .andReturn();
        JsonNode body = objectMapper.readTree(res.getResponse().getContentAsString(StandardCharsets.UTF_8));
        String url = body.path("officialUrl").asText("");
        if (url.contains("crf00503")) {
            throw new AssertionError("확인하지 않은 종목별 주소를 전문자격에 붙였다: "
                    + target.getName() + " -> " + url);
        }
    }

    // ===== 설명: 이름이 비슷한 시험을 잘못 고르지 않게 =====

    /**
     * 카드에 <b>한 줄 설명</b>이 실린다. "차량기술사 / 철도차량기술사" 처럼 분류·시행처·등급이
     * 모두 같아 카드로는 구별이 안 되는 쌍이 실제로 9개 있다(2026-11-27 실측).
     *
     * <p>설명은 <b>지어내지 않는다</b> — 큐넷에서 받아 둔 관련학과를 쓴다. 그래서 받아 둔
     * 시험에만 있고(지금 50종), 없으면 {@code null} 이다. 거짓 설명보다 빈 칸이 낫다.
     */
    @Test
    void items_carry_a_short_summary_when_we_actually_have_one() throws Exception {
        CertificateDetail withMajor = certificateDetailRepository.findAll().stream()
                .filter(d -> d.getRelatedMajor() != null && !d.getRelatedMajor().isBlank())
                // "모든 학과 응시가능" 같은 값은 응시 자격이지 소개가 아니라서 서비스가 건너뛴다 — 그건 아래 테스트가 본다
                .filter(d -> !d.getRelatedMajor().matches(".*(응시\\s*가능|제한\\s*없|해당\\s*없|없음).*"))
                .filter(d -> d.getCertificate().getSummary() == null)
                .findFirst().orElse(null);
        if (withMajor == null) {
            return;
        }
        Certificate cert = withMajor.getCertificate();

        // ① 상세에 실린다
        mockMvc.perform(get("/api/certificates/" + cert.getId()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.summary").value(withMajor.getRelatedMajor().trim()));

        // ② 목록 카드에도 실린다 — 고르는 화면이 여기다
        MvcResult res = mockMvc.perform(get("/api/certificates/browse")
                        .param("query", cert.getName()).param("size", "100"))
                .andExpect(status().isOk())
                .andReturn();
        JsonNode items = objectMapper.readTree(res.getResponse().getContentAsString(StandardCharsets.UTF_8)).path("items");
        boolean found = false;
        for (JsonNode it : items) {
            if (cert.getId().equals(it.path("id").asLong())) {
                found = true;
                assertEquals(withMajor.getRelatedMajor().trim(), it.path("summary").asText(),
                        "카드도 상세와 같은 설명을 보여야 한다");
            }
        }
        if (!found) {
            throw new AssertionError("검색으로 그 시험을 못 찾았다: " + cert.getName());
        }
    }

    /**
     * 큐넷은 기능사에는 관련학과를 안 적어 준다(받아 보니 615종 중 322종이 비어 있었다, 2026-11-27).
     * 그런 시험은 <b>시험과목</b>으로 대신한다 — "필기: 떡제조 및 위생관리 / 실기: 떡제조 실무" 는
     * 그 시험이 무엇인지를 관련학과만큼 잘 말해 준다. 지어낸 말이 아니라 큐넷이 준 값이다.
     */
    @Test
    void subjects_stand_in_when_related_major_is_missing() throws Exception {
        CertificateDetail d = certificateDetailRepository.findAll().stream()
                .filter(x -> x.getRelatedMajor() == null || x.getRelatedMajor().isBlank())
                .filter(x -> x.getSubjects() != null && !x.getSubjects().isBlank())
                .filter(x -> x.getCertificate().isVisibleToUsers())
                .filter(x -> x.getCertificate().getSummary() == null)
                .findFirst().orElse(null);
        if (d == null) {
            return;
        }

        MvcResult res = mockMvc.perform(get("/api/certificates/" + d.getCertificate().getId()))
                .andExpect(status().isOk()).andReturn();
        String summary = objectMapper.readTree(res.getResponse().getContentAsString(StandardCharsets.UTF_8))
                .path("summary").asText("");
        if (!summary.startsWith("시험과목")) {
            throw new AssertionError("관련학과가 없으면 시험과목으로 소개해야 한다: "
                    + d.getCertificate().getName() + " -> '" + summary + "'");
        }
        if (summary.contains("\n") || summary.length() > 140) {
            throw new AssertionError("카드 한 줄에 실을 수 없는 꼴이다: '" + summary + "'");
        }
    }

    /**
     * 관련학과 칸에 <b>응시 자격</b>이 적혀 오는 시험이 있다("모든 학과 응시가능").
     * 그걸 그대로 소개로 내면 정보처리기사 카드가 "모든 학과 응시가능" 한 줄이 된다(2026-11-27 실측) —
     * 무슨 시험인지는 한 글자도 말하지 않는다.
     */
    @Test
    void eligibility_text_is_not_served_as_a_description() throws Exception {
        List<Certificate> visible = certificateRepository.findAll().stream()
                .filter(Certificate::isVisibleToUsers).toList();
        for (CertificateDetail d : certificateDetailRepository.findAll()) {
            String major = d.getRelatedMajor();
            if (major == null || !major.matches(".*(응시\\s*가능|제한\\s*없).*")) {
                continue;
            }
            if (visible.stream().noneMatch(c -> c.getId().equals(d.getCertificate().getId()))) {
                continue;
            }
            MvcResult res = mockMvc.perform(get("/api/certificates/" + d.getCertificate().getId()))
                    .andExpect(status().isOk()).andReturn();
            String summary = objectMapper.readTree(res.getResponse().getContentAsString(StandardCharsets.UTF_8))
                    .path("summary").asText("");
            if (summary.equals(major.trim())) {
                throw new AssertionError("응시 자격을 시험 소개로 내보냈다: "
                        + d.getCertificate().getName() + " -> '" + summary + "'");
            }
            return; // 하나면 충분하다 — 규칙이 걸리는지를 보는 것이다
        }
    }

    /**
     * 큐넷이 아닌 시험은 받아 올 설명이 없어서 <b>우리가 한 줄 적어 둔다</b>(2026-11-27 사용자 결정 —
     * "매니저가 하나씩 쓰는 것보단 뭐라도 써 봐"). 그 값은 시험 자체({@code Certificate.summary})에 있고,
     * 카드와 상세가 같은 것을 보여 준다.
     */
    @Test
    void a_written_summary_on_the_exam_itself_is_served() throws Exception {
        String unique = UUID.randomUUID().toString().substring(0, 8);
        Certificate cert = certificateRepository.save(Certificate.builder()
                .name("설명시험 " + unique).slug("설명시험-" + unique)
                .series(Series.ETC).agency("테스트시행처").category("테스트")
                .summary("비즈니스 상황의 영어 듣기·읽기 능력을 평가하는 시험")
                .build());

        mockMvc.perform(get("/api/certificates/" + cert.getId()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.summary").value("비즈니스 상황의 영어 듣기·읽기 능력을 평가하는 시험"));

        mockMvc.perform(get("/api/certificates/browse").param("query", "설명시험 " + unique))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.items[0].summary").value("비즈니스 상황의 영어 듣기·읽기 능력을 평가하는 시험"));
    }

    /** 설명이 없는 시험은 <b>빈 채로</b> 온다 — 없는 것을 있는 것처럼 꾸미지 않는다. */
    @Test
    void summary_is_absent_when_we_have_no_detail() throws Exception {
        // 시드에서 고르지 않고 하나 만든다 — 이제 시드의 공개 시험은 전부 설명이 있어서
        // (큐넷은 받아 왔고 그 외는 적어 뒀다, 2026-11-27) "설명 없는 시험"을 시드에서 찾을 수 없다.
        // 지키려는 것은 그대로다: 받아 둔 것도 적어 둔 것도 없으면 설명은 비어서 온다.
        String unique = UUID.randomUUID().toString().substring(0, 8);
        Certificate bare = certificateRepository.save(Certificate.builder()
                .name("설명없는시험 " + unique).slug("설명없는시험-" + unique)
                .series(Series.ETC).agency("테스트시행처").category("테스트")
                .build());

        MvcResult res = mockMvc.perform(get("/api/certificates/" + bare.getId()))
                .andExpect(status().isOk())
                .andReturn();
        JsonNode body = objectMapper.readTree(res.getResponse().getContentAsString(StandardCharsets.UTF_8));
        JsonNode summary = body.path("summary");
        if (!summary.isMissingNode() && !summary.isNull() && !summary.asText().isBlank()) {
            throw new AssertionError("설명이 없는 시험에 설명이 붙었다: " + bare.getName() + " -> " + summary.asText());
        }
    }

    /**
     * 상세 표는 <b>최신 회차가 맨 위</b>다(2026-11-27 사용자 지적).
     * 그전에는 오래된 회차부터 쌓여서, 사람이 찾는 다음 시험이 표 맨 아래에 있었다 —
     * 회차가 많은 시험(토익 등)은 한참 내려야 보였다. D-day 띠를 걷어낸 뒤로는 표가
     * 날짜를 보는 유일한 자리라, 첫 줄이 가장 새 정보여야 한다.
     */
    @Test
    void detail_lists_the_latest_round_first() throws Exception {
        // 회차가 여럿인 시험을 넉넉히 훑는다 — 한 시험만 보면 우연히 맞을 수 있다
        int checked = 0;
        for (Certificate c : certificateRepository.findAll()) {
            if (!c.isVisibleToUsers() || checked >= 25) {
                continue;
            }
            MvcResult res = mockMvc.perform(get("/api/certificates/" + c.getId()))
                    .andExpect(status().isOk()).andReturn();
            JsonNode schedules = objectMapper.readTree(
                    res.getResponse().getContentAsString(StandardCharsets.UTF_8)).path("schedules");
            if (schedules.size() < 2) {
                continue;
            }
            checked++;
            long prev = Long.MAX_VALUE;
            for (JsonNode s : schedules) {
                long key = s.path("year").asLong() * 10_000 + s.path("round").asLong();
                if (key > prev) {
                    throw new AssertionError("최신 회차가 위가 아니다: " + c.getName()
                            + " — " + s.path("year").asInt() + "년 " + s.path("round").asInt() + "회가 더 오래된 회차 아래에 있다");
                }
                prev = key;
            }
        }
        if (checked == 0) {
            throw new AssertionError("회차가 둘 이상인 시험을 하나도 못 찾았다 — 검증이 안 됐다");
        }
    }

    @Test
    void browse_with_query_narrows_result() throws Exception {
        mockMvc.perform(get("/api/certificates/browse").param("query", "기사").param("size", "100"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.items").isArray());
    }

    @Test
    void browse_rejects_oversized_page() throws Exception {
        mockMvc.perform(get("/api/certificates/browse").param("size", "5000"))
                .andExpect(status().isBadRequest());
    }

    // ===== 분류 목록 =====

    @Test
    void categories_return_name_and_count() throws Exception {
        mockMvc.perform(get("/api/certificates/categories"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.items").isArray())
                .andExpect(jsonPath("$.items[0].name").exists())
                .andExpect(jsonPath("$.items[0].count").isNumber());
    }

    // ===== 일정 없는 시험도 정상 취급 =====

    /**
     * 일정이 하나도 없는 시험이 목록에 존재하고, 상세도 200 으로 열려야 한다.
     * (마스터 시드는 일정 없이 들어오므로 최소 한 건은 있어야 한다)
     */
    @Test
    void certificate_without_schedule_is_listed_and_detail_opens() throws Exception {
        // 일정 있는 시험이 앞쪽에 오므로 첫 페이지만 보면 못 찾는다 — 끝까지 넘겨 본다.
        // (한 페이지 상한이 100 이고 공개 시험이 841종이라 9쪽이면 전부 본다)
        Long idWithoutSchedule = null;
        for (int page = 0; page < 10 && idWithoutSchedule == null; page++) {
            MvcResult res = mockMvc.perform(get("/api/certificates/browse")
                            .param("size", "100").param("page", String.valueOf(page)))
                    .andExpect(status().isOk())
                    .andReturn();
            JsonNode items = objectMapper.readTree(
                    res.getResponse().getContentAsString(StandardCharsets.UTF_8)).path("items");
            if (!items.elements().hasNext()) {
                break;
            }
            for (JsonNode it : items) {
                if (!it.path("hasSchedule").asBoolean(true)) {
                    idWithoutSchedule = it.path("id").asLong();
                    break;
                }
            }
        }
        if (idWithoutSchedule == null) {
            throw new AssertionError("일정 없는 시험이 목록에 하나도 없다 — 마스터 시드가 적재되지 않았다");
        }

        mockMvc.perform(get("/api/certificates/{id}", idWithoutSchedule))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.id").value(idWithoutSchedule))
                .andExpect(jsonPath("$.nextEvent").doesNotExist())
                .andExpect(jsonPath("$.schedules").isArray())
                .andExpect(jsonPath("$.schedules").isEmpty());
    }
}
