package com.test.test.integration;

import com.fasterxml.jackson.databind.JsonNode;
import com.test.test.exam.domain.CrawlLog;
import com.test.test.exam.repository.CrawlLogRepository;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.HttpHeaders;
import org.springframework.test.context.TestPropertySource;
import org.springframework.test.web.servlet.MvcResult;

import java.nio.charset.StandardCharsets;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * 수집 건강 화면({@code GET /api/admin/collect-health}) 통합테스트.
 *
 * <p><b>왜 이 테스트가 필요했나.</b> {@code CollectHealth.of} 단위 테스트는 촘촘히 있었다.
 * 그런데 {@code HealthService} 가 그것을 <b>어떻게 불러 쓰는지</b>를 보는 테스트가 없었고,
 * 두 조각이 각자 맞는데 <b>합친 자리에서 어긋났다</b>(2026-11-22 실측):
 *
 * <ul>
 *   <li>{@code CollectHealth.of} 는 <b>부분 수집 기록을 버린다</b> — 매니저가 종목 몇 개만 다시 받으면
 *       그 종목을 안 맡는 소스는 0건이 정상이라, 그 기록으로 고장을 판정하면 거짓 경보가 된다.</li>
 *   <li>그런데 {@code HealthService} 는 "이 DB 에 수집 기록이 하나라도 있나"({@code anyRunRecorded})를
 *       <b>부분 기록까지 세어서</b> 판단했다.</li>
 * </ul>
 *
 * <p>그래서 부분 수집을 한 번 돌리면 소스 22곳 전부가
 * <b>"다른 소스는 돌았는데 이 소스만 기록이 없습니다. 원본 사이트를 확인해 주세요."</b> 가 됐다 —
 * 방금 성공적으로 돈 소스까지 포함해서. 매니저는 사이트 22곳을 헛되이 열어 보게 된다.
 * 17:00 임박 재확인 배치가 매일 부분 수집으로 돌기 때문에 운영에서도 나는 일이다.
 *
 * <p><b>판정의 모집단은 한 곳에서만 정해져야 한다.</b> 두 곳이 서로 다른 모집단을 보면
 * 각각의 테스트는 통과하면서 합이 틀린다.
 */
// ⚠️ 두 가지 때문에 속성을 따로 준다.
//  ① 스크래퍼·큐넷 소스는 @ConditionalOnProperty 라 <b>테스트에서는 빈이 아예 안 뜬다</b>
//     (테스트 yml 이 main 을 통째로 가려서 scrape.enabled 기본값 true 가 안 들어온다).
//     소스가 0곳이면 이 화면은 빈 목록이고, 그래서 위 결함을 아무도 못 잡았다.
//     여기서는 목록에 <b>이름만</b> 올린다 — 건강 조회는 네트워크를 쓰지 않는다.
//  ② 속성 조합이 다르면 <b>새 스프링 컨텍스트</b>다. 다 같은 testdb 를 ddl-auto=create-drop 으로
//     쓰므로, 자기 DB 이름을 안 주면 이 컨텍스트가 뜨는 순간 다른 테스트의 데이터를 지운다.
@TestPropertySource(properties = {
        "scrape.enabled=true",
        "spring.datasource.url=jdbc:h2:mem:healthdb;MODE=MySQL;DB_CLOSE_DELAY=-1;DB_CLOSE_ON_EXIT=FALSE"
})
class CollectHealthApiIntegrationTest extends ApiIntegrationTestSupport {

    @Autowired
    private CrawlLogRepository crawlLogRepository;

    private JsonNode health() throws Exception {
        MvcResult res = mockMvc.perform(get("/api/admin/collect-health")
                        .header(HttpHeaders.AUTHORIZATION, bearer(newAdmin())))
                .andExpect(status().isOk())
                .andReturn();
        return objectMapper.readTree(res.getResponse().getContentAsString(StandardCharsets.UTF_8));
    }

    /** 목록에 실제로 올라온 소스 하나 — 이름을 박아 두면 소스가 바뀔 때 테스트만 깨진다. */
    private String someSource(JsonNode body) {
        JsonNode items = body.path("items");
        assertTrue(items.size() > 0, "네트워크 소스가 한 곳도 없다 — 이 검사가 아무것도 검증하지 않는다");
        return items.get(0).path("source").asText();
    }

    private void saveRun(String source, boolean partial, int fetched) {
        CrawlLog log = CrawlLog.start(source, partial);
        log.finishSuccess(fetched, 0, 0, 0, 0);
        crawlLogRepository.save(log);
    }

    /** 기록이 아예 없는 상태 — 기동 직후다(로컬은 매 기동, 운영은 첫 배포 날). */
    @Test
    @DisplayName("수집 기록이 없으면 손볼 곳도 없다 — 배치를 아직 안 돈 것은 고장이 아니다")
    void no_runs_at_all_is_not_an_alarm() throws Exception {
        JsonNode body = health();

        assertTrue(body.path("total").asInt() > 0,
                "네트워크 소스가 한 곳도 없다 — 이 검사가 아무것도 검증하지 않는다");
        assertEquals(0, body.path("needsAttention").asInt(),
                "한 번도 안 돈 것을 고장으로 셌다 — 매니저가 사이트를 헛되이 열어 본다");
    }

    /**
     * 매니저가 종목 몇 개만 다시 받은 상황({@code POST /api/admin/collect}).
     * 17:00 임박 재확인 배치도 같은 경로다.
     */
    @Test
    @DisplayName("부분 수집 기록만 있으면 '다른 소스는 돌았다'고 말하지 않는다")
    void partial_only_runs_raise_no_false_alarm() throws Exception {
        String source = someSource(health());
        saveRun(source, true, 12);

        JsonNode body = health();

        assertEquals(0, body.path("needsAttention").asInt(),
                "부분 수집 기록 하나 때문에 소스 전부가 '손봐야 함'이 됐다");
        for (JsonNode it : body.path("items")) {
            assertFalse(it.path("message").asText().contains("다른 소스는 돌았는데"),
                    it.path("source").asText() + " 에 거짓 경보가 붙었다: " + it.path("message").asText());
        }
    }

    /**
     * 전체 배치가 돌았는데 어떤 소스에만 기록이 없으면 그건 <b>의심할 일이다</b> —
     * 거짓 경보를 없애려고 진짜 경보까지 없애면 안 된다.
     */
    @Test
    @DisplayName("전체 배치가 돌았으면, 기록 없는 소스는 의심 대상이다")
    void a_full_batch_run_makes_missing_sources_suspicious() throws Exception {
        JsonNode first = health();
        String source = someSource(first);
        int total = first.path("total").asInt();
        saveRun(source, false, 2469);   // partial = false → 전체 배치

        JsonNode body = health();

        if (total > 1) {
            assertTrue(body.path("needsAttention").asInt() > 0,
                    "전체 배치가 돌았는데 기록 없는 소스를 아무도 의심하지 않는다");
        }

        boolean saw = false;
        for (JsonNode it : body.path("items")) {
            if (!source.equals(it.path("source").asText())) {
                continue;
            }
            saw = true;
            assertEquals("OK", it.path("state").asText(),
                    source + " 가 2,469건을 성공적으로 받았는데 OK 가 아니다");
            assertFalse(it.path("needsAttention").asBoolean(),
                    "방금 성공한 소스에 경보가 붙었다");
        }
        assertTrue(saw, source + " 가 목록에서 사라졌다 — 검사의 전제가 깨졌다");
    }
}
