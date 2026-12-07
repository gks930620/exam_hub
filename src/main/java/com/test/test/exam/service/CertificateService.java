package com.test.test.exam.service;

import com.test.test.common.exception.BusinessRuleException;
import com.test.test.common.exception.EntityNotFoundException;
import com.test.test.exam.common.LikeQuery;
import com.test.test.exam.common.TimeUtil;
import com.test.test.exam.domain.Certificate;
import com.test.test.exam.domain.CertificateDetail;
import com.test.test.exam.domain.ExamSchedule;
import com.test.test.exam.domain.ScheduleStatus;
import com.test.test.exam.repository.CertificateRepository;
import com.test.test.exam.repository.CertificateDetailRepository;
import com.test.test.exam.repository.ExamScheduleRepository;
import com.test.test.exam.repository.UserFavoriteRepository;
import com.test.test.exam.web.dto.CertificateDtos;
import lombok.RequiredArgsConstructor;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageRequest;
import org.springframework.data.domain.Pageable;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.text.Collator;
import java.time.LocalDateTime;
import java.util.Collections;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.stream.Collectors;

/**
 * 시험 검색/인기/상세 조회 (설계 05 §2-1, §2-2).
 * 조회는 항상 DB만 바라본다 (외부 API 실시간 호출 없음 — NFR-02/아키텍처 1-1).
 */
@Service
@RequiredArgsConstructor
public class CertificateService {

    private static final String NOT_FOUND = "시험을 찾을 수 없습니다.";
    private static final int SEARCH_LIMIT = 30;
    private static final int POPULAR_LIMIT = 10;
    /** 한 번에 가져갈 수 있는 최대 개수 — 과대 요청(DoS) 방어. */
    private static final int MAX_BROWSE_SIZE = 100;
    /** 한 번에 고를 수 있는 분류 수. 실제 분류는 35개 — 화면은 절대 넘지 않는다. */
    private static final int MAX_CATEGORY_FILTERS = 50;
    /** 소개 한 줄의 길이 상한 — 카드에서는 어차피 한 줄로 잘리고, 상세에서 두 줄을 넘지 않게 한다 */
    private static final int SUMMARY_MAX = 120;
    /** 다가오는 시험 칸이 한 번에 가져갈 수 있는 수 — 화면은 6장을 쓴다 */
    private static final int MAX_UPCOMING_SIZE = 24;
    /** 다가오는 시험 칸에 넣는 사건 — 사용자가 <b>지금 할 일이 있는</b> 것만 */
    private static final Set<CardBadge> ACTIONABLE =
            Set.of(CardBadge.REG_OPEN, CardBadge.REG_UPCOMING, CardBadge.EXAM_UPCOMING);
    /** 관련학과 칸에 적혀 오지만 시험 소개로는 쓸 수 없는 말 — 응시 자격을 적은 것이다 */
    private static final java.util.regex.Pattern NOT_A_DESCRIPTION =
            java.util.regex.Pattern.compile("응시\\s*가능|제한\\s*없|해당\\s*없|없음");
    /**
     * 다가오는 일정이 없는 시험을 정렬에서 <b>맨 뒤</b>로 보내는 값.
     * 실제 일정이 이 날짜를 넘을 일은 없다 — 넘으면 그건 데이터가 잘못된 것이다.
     */
    private static final LocalDateTime FAR_FUTURE = LocalDateTime.of(9999, 12, 31, 0, 0);
    /**
     * 상세에 보여줄 회차 상태. 취소 회차는 <b>남긴다</b>(status 로 구분) — 접수해 둔 사람이 알아야 한다.
     * 보류(PENDING_REVIEW)는 매니저가 확인하기 전이라 사용자에게 보내지 않는다.
     */
    private static final List<ScheduleStatus> USER_VISIBLE = List.of(ScheduleStatus.ACTIVE, ScheduleStatus.CANCELED);

    private final CertificateRepository certificateRepository;
    private final ExamScheduleRepository examScheduleRepository;
    private final CertificateDetailRepository certificateDetailRepository;
    private final UserFavoriteRepository userFavoriteRepository;
    private final DdayService ddayService;
    private final OfficialSourceResolver officialSourceResolver;

    /** 첫 화면 지표 — 킷의 지표 타일에 들어간다. 상시·예약제는 일정이 없으니 자연히 안 세진다. */
    @Transactional(readOnly = true)
    public CertificateDtos.StatsResponse stats() {
        LocalDateTime now = TimeUtil.now();
        return new CertificateDtos.StatsResponse(
                certificateRepository.countVisible(),
                certificateRepository.countVisibleWithSchedule(),
                examScheduleRepository.countCertificatesWithOpenRegistration(now),
                examScheduleRepository.countCertificatesWithRegistrationOpening(now, now.plusDays(7)),
                certificateRepository.countVisibleRolling());
    }

    /** 시험명 부분 일치 검색. query 2자 미만이면 400. */
    @Transactional(readOnly = true)
    public CertificateDtos.SearchResponse search(String query, Long memberId) {
        if (query == null || query.trim().length() < 2) {
            throw new BusinessRuleException("검색어는 2자 이상 입력하세요.");
        }
        // 와일드카드를 글자로 막는다. browse 는 2026-09-23 에 고쳤는데 이쪽만 남아 있었다 —
        // query=%% 가 30건, '정_처리' 가 정보처리기사를 돌려줬다(2026-11-14 실측).
        List<Certificate> results = certificateRepository.searchByName(
                LikeQuery.escape(query.trim()), PageRequest.of(0, SEARCH_LIMIT));
        return new CertificateDtos.SearchResponse(toItems(results, memberId));
    }

    /**
     * 전체 둘러보기 — 검색어·분류 선택, 페이징.
     * <p>검색({@link #search})과 달리 <b>검색어 없이도</b> 볼 수 있고, <b>일정이 없는 시험도 포함</b>한다.
     * 시험이 존재한다는 사실 자체가 사용자에게 정보이고, 관심 등록해 두면 일정이 붙는 순간 알림이 간다.
     */
    @Transactional(readOnly = true)
    public CertificateDtos.BrowseResponse browse(String query, List<String> categories,
                                                 int page, int size, Long memberId) {
        return browse(query, categories, null, page, size, memberId);
    }

    /**
     * @param state 무엇만 볼지. {@code null} 이면 전체(인기순) — 예전과 같다.
     *              {@code OPEN}·{@code SOON} 이면 그 상태만, 그리고 <b>급한 것부터</b> 나온다.
     *              정렬을 따로 고르게 하지 않는 이유는 상태가 이미 무엇이 급한지를 담고 있어서다.
     */
    @Transactional(readOnly = true)
    public CertificateDtos.BrowseResponse browse(String query, List<String> categories, BrowseState state,
                                                 int page, int size, Long memberId) {
        if (page < 0) {
            throw new BusinessRuleException("page 는 0 이상이어야 합니다.");
        }
        if (size < 1 || size > MAX_BROWSE_SIZE) {
            throw new BusinessRuleException("size 는 1~" + MAX_BROWSE_SIZE + " 사이여야 합니다.");
        }

        // 조건 없음을 빈 문자열로 표현한다. (":param IS NULL" 관용구는 Hibernate 가
        //  파라미터 타입을 못 잡아 조건 전체가 어긋난다 — 실제로 분류 필터가 빈 결과를 냈다)
        // 사용자가 친 %·_ 는 글자 그대로 찾는다. 안 막으면 % 하나가 전체 목록을 부르고,
        // 사용자는 걸렀다고 믿는데 안 걸러진 목록을 본다(2026-09-23 QA 실측).
        String q = LikeQuery.escape(blankToEmpty(query));
        // 분류는 여럿 걸 수 있다(합집합). 레포지토리에 빈 리스트를 주면 IN () 가 되어 SQL 이 깨지므로
        // "조건 없음"은 플래그로 알리고 리스트는 자리만 채운다 — 레포지토리 주석 참고.
        List<String> cats = normalizeCategories(categories);
        String filterCategory = cats.isEmpty() ? "" : "Y";
        List<String> catParam = cats.isEmpty() ? List.of("") : cats;
        LocalDateTime now = TimeUtil.now();

        // 상태를 고르면 정렬도 따라간다. 상태별 질의는 ORDER BY 를 자기가 들고 있어서
        // Pageable 에 Sort 를 얹지 않는다(얹으면 두 정렬이 겹쳐 순서가 어긋난다).
        Page<Certificate> found;
        if (state == BrowseState.OPEN) {
            found = certificateRepository.browseOpen(q, filterCategory, catParam, now, PageRequest.of(page, size));
        } else if (state == BrowseState.SOON) {
            found = certificateRepository.browseSoon(q, filterCategory, catParam, now,
                    now.plusDays(BrowseState.SOON_DAYS), PageRequest.of(page, size));
        } else {
            // 기본(상태 안 고름) = 홈 화면. 가까운 일정부터 — 아래 메서드가 설명한다.
            return browseByNearestEvent(q, filterCategory, catParam, page, size, memberId);
        }

        return new CertificateDtos.BrowseResponse(
                toItems(found.getContent(), memberId),
                found.getNumber(), found.getSize(),
                found.getTotalElements(), found.getTotalPages());
    }

    /**
     * 기본 정렬 — <b>다가오는 일정이 가까운 시험부터</b> (2026-11-22 사용자 결정).
     *
     * <p>그전엔 {@code favoriteCount DESC, name ASC} 였다. 그런데 관심 등록이 아직 0 이라
     * <b>사실상 가나다순</b>이었고, 첫 48장 중 <b>37장이 '미정'</b>이었다(실측 2026-11-14).
     * 접수 마감을 놓치지 않게 해 주겠다는 서비스의 첫 화면이 "ㄱ 으로 시작하는 시험 48개,
     * 대부분 일정 없음" 이었던 것이다.
     *
     * <p><b>왜 SQL ORDER BY 가 아니라 자바에서 정렬하나.</b> 카드가 보여주는 사건은 단순한
     * MIN(날짜)이 아니다 — {@link DdayService#computeNextEvent} 는 <b>접수 중 → 시험 진행 중 →
     * 그 외</b> 순으로 먼저 고르기 때문에, 접수 중인 회차가 있으면 그게 더 멀어도 그것을 보여준다.
     * SQL 에서 {@code MIN(...)} 으로 정렬하면 <b>정렬 키와 화면에 찍히는 날짜가 서로 다른 사건</b>이
     * 되어 "가까운 순" 인데 D-19 뒤에 D-3 이 오는 목록이 된다. 날짜 타입도 섞여 있다
     * (접수는 {@code LocalDateTime}, 시험·발표는 {@code LocalDate}) — CASE 로 엮으면 H2·MySQL
     * 양쪽에서 같게 도는지를 매번 의심해야 한다. 그래서 <b>화면과 같은 계산기</b>를 쓴다.
     *
     * <p>값은 조건에 맞는 시험을 <b>전부</b> 읽어서 정렬하고 손으로 쪽을 나눈다. 870종·회차 3천여 건
     * 규모라 질의 두 번으로 끝나고, 무엇보다 <b>정렬 키와 카드의 D-day 가 어긋날 수 없다.</b>
     * (시험이 수만 종으로 늘면 다음 사건 시각을 열로 들고 있어야 한다 — 그때 다시 본다.)
     */
    private CertificateDtos.BrowseResponse browseByNearestEvent(
            String q, String filterCategory, List<String> categories, int page, int size, Long memberId) {

        List<Certificate> all = certificateRepository
                .browse(q, filterCategory, categories, Pageable.unpaged()).getContent();
        Map<Long, List<ExamSchedule>> byCert = schedulesOf(all);

        Map<Long, DdayService.ScheduleSummary> summaries = new HashMap<>();
        for (Certificate c : all) {
            summaries.put(c.getId(), ddayService.summarize(c, byCert.getOrDefault(c.getId(), List.of())));
        }

        // ① 다가오는 일정이 있는 것 먼저 ② 그 사건이 가까운 순 ③ 나머지는 예전 순서 그대로
        //    (미정·상시끼리는 관심 많은 순 → 가나다순. 이 꼬리는 바꿀 이유가 없었다)
        // ⚠️ 마지막에 id 를 넣는 이유: 이 질의에는 ORDER BY 가 없어서 DB 가 주는 순서를 믿을 수 없다.
        //    앞 네 기준이 모두 같은 두 행의 앞뒤가 요청마다 뒤집히면 <b>같은 시험이 두 쪽에 나오거나
        //    한 쪽에서 사라진다</b>(손으로 쪽을 나누므로). id 는 유일하니 여기서 순서가 확정된다.
        // 기본 순서 = <b>관심 등록이 많은 순 → 가나다순</b>(2026-11-27 사용자 결정).
        // 11월 22일에 "다가오는 일정이 가까운 순"으로 바꿨었는데, 그러면 목록이 날마다 통째로
        // 뒤섞여 어제 본 시험을 오늘 같은 자리에서 못 찾는다. 급한 것을 보여 주는 일은
        // 따로 만든 칸(upcoming)이 맡고, 목록은 늘 같은 자리에 있게 한다.
        // ⚠️ 가나다순은 Collator 로 — String 의 기본 비교는 유니코드 순이라 영문·숫자로 시작하는
        //    시험(AWS·3D프린터)과 한글이 사람이 기대하는 순서로 안 섞인다.
        // ⚠️ 마지막에 id — 앞 기준이 모두 같은 두 행의 앞뒤가 요청마다 뒤집히면 같은 시험이
        //    두 쪽에 나오거나 한 쪽에서 사라진다(손으로 쪽을 나누므로).
        Collator korean = Collator.getInstance(Locale.KOREAN);
        List<Certificate> sorted = all.stream()
                .sorted(Comparator
                        .comparing((Certificate c) -> favoriteCountOf(c), Comparator.reverseOrder())
                        .thenComparing(Certificate::getName, korean)
                        .thenComparing(Certificate::getId))
                .toList();

        // 쪽 나눔을 손으로 한다 — page 가 커도 넘치지 않게 long 으로 센다
        long fromL = (long) page * size;
        int from = (int) Math.min(fromL, sorted.size());
        int to = (int) Math.min(fromL + size, sorted.size());
        List<Certificate> slice = sorted.subList(from, to);

        int totalPages = (int) Math.ceil((double) sorted.size() / size);
        Set<Long> favoriteIds = favoriteIdsOf(memberId);

        // ⚠️ 설명도 여기서 꿰야 한다. 이 메서드가 <b>기본 정렬(= 첫 화면)</b> 경로라
        //    toItems() 만 고치면 상세에는 설명이 보이고 목록에는 안 보인다(실제로 그랬다).
        //    쪽에 실릴 48장만 조회한다 — 833종 전부 읽을 이유가 없다.
        Map<Long, String> summaryTexts = summariesOf(slice);

        List<CertificateDtos.Item> items = slice.stream()
                .map(c -> toItem(c, favoriteIds.contains(c.getId()), summaries.get(c.getId()),
                        summaryTexts.get(c.getId())))
                .collect(Collectors.toList());

        return new CertificateDtos.BrowseResponse(items, page, size, sorted.size(), totalPages);
    }

    /**
     * 다가오는 시험 — <b>지금 할 일이 있는</b> 사건만, 가까운 순으로 {@code size} 개.
     *
     * <p>넣는 것: 접수 중(마감이 다가온다) · 접수 예정 · 시험 예정.
     * 빼는 것: 합격 발표 예정 · 시험 진행 중 — 날짜는 가깝지만 <b>사용자가 할 수 있는 일이 없다.</b>
     * 이 칸의 쓸모는 "놓치면 안 되는 것"을 먼저 보여 주는 데 있다.
     *
     * <p>카드에 찍히는 날짜와 정렬 키가 같은 계산기({@link DdayService#summarize})에서 나오므로
     * "가까운 순"인데 D-19 뒤에 D-3 이 오는 일이 없다.
     */
    @Transactional(readOnly = true)
    public CertificateDtos.SearchResponse upcoming(int size, Long memberId) {
        if (size < 1 || size > MAX_UPCOMING_SIZE) {
            throw new BusinessRuleException("size 는 1~" + MAX_UPCOMING_SIZE + " 사이여야 합니다.");
        }
        List<Certificate> all = certificateRepository.browse("", "", Pageable.unpaged()).getContent();
        Map<Long, List<ExamSchedule>> byCert = schedulesOf(all);

        Map<Long, DdayService.ScheduleSummary> summaries = new HashMap<>();
        for (Certificate c : all) {
            summaries.put(c.getId(), ddayService.summarize(c, byCert.getOrDefault(c.getId(), List.of())));
        }

        List<Certificate> soonest = all.stream()
                .filter(c -> hasNext(summaries, c))
                .filter(c -> ACTIONABLE.contains(summaries.get(c.getId()).next().badge()))
                .sorted(Comparator
                        .comparing((Certificate c) -> nextAtOrFarFuture(summaries, c))
                        .thenComparing(Certificate::getName)
                        .thenComparing(Certificate::getId))
                .limit(size)
                .toList();

        Set<Long> favoriteIds = favoriteIdsOf(memberId);
        Map<Long, String> summaryTexts = summariesOf(soonest);
        return new CertificateDtos.SearchResponse(soonest.stream()
                .map(c -> toItem(c, favoriteIds.contains(c.getId()), summaries.get(c.getId()),
                        summaryTexts.get(c.getId())))
                .collect(Collectors.toList()));
    }

    private boolean hasNext(Map<Long, DdayService.ScheduleSummary> summaries, Certificate c) {
        DdayService.ScheduleSummary s = summaries.get(c.getId());
        return s != null && s.next().isPresent();
    }

    /**
     * 정렬 키. 다가오는 사건이 없으면 <b>맨 뒤</b>로 보낸다 — {@code null} 을 비교자에 넣으면
     * 터지므로 아주 먼 미래를 쓴다({@code LocalDateTime.MAX} 는 일부 비교에서 넘침이 걱정돼 쓰지 않는다).
     */
    private LocalDateTime nextAtOrFarFuture(Map<Long, DdayService.ScheduleSummary> summaries, Certificate c) {
        DdayService.ScheduleSummary s = summaries.get(c.getId());
        LocalDateTime at = (s == null || !s.next().isPresent()) ? null : s.next().at();
        return at != null ? at : FAR_FUTURE;
    }

    private int favoriteCountOf(Certificate c) {
        return c.getFavoriteCount() == null ? 0 : c.getFavoriteCount();
    }

    /** 분류 목록 + 각 분류의 종목 수 (필터 칩). */
    @Transactional(readOnly = true)
    public CertificateDtos.CategoryResponse categories() {
        List<CertificateDtos.CategoryItem> items = certificateRepository.countByCategory().stream()
                .map(row -> new CertificateDtos.CategoryItem((String) row[0], ((Number) row[1]).longValue()))
                .collect(Collectors.toList());
        return new CertificateDtos.CategoryResponse(items);
    }

    private String blankToEmpty(String s) {
        return (s == null || s.isBlank()) ? "" : s.trim();
    }

    /**
     * 고른 분류를 쓸 수 있는 꼴로 만든다 — 빈 값·중복을 걷어내고 개수에 상한을 둔다.
     *
     * <p>빈 값을 걷어내는 이유: 주소에 {@code cat=} 만 남는 일이 흔하다(마지막 칩을 끄는 순간,
     * 손으로 편집한 링크). 그것을 분류 이름으로 치면 <b>0건</b>이 되어 사용자는 목록이
     * 사라진 줄 안다. 빈 값은 "조건 없음"이다.
     *
     * <p>상한을 두는 이유: 주소는 누구나 손으로 쓸 수 있고, 분류 1만 개를 적어 보내면
     * {@code IN} 절이 그만큼 커진다. 실제 분류는 35개뿐이라 화면은 이 상한에 닿을 수 없다 —
     * 넘겨서 들어온 요청은 화면이 보낸 것이 아니므로 조용히 자르지 않고 400 으로 돌려준다.
     * (잘라서 처리하면 <b>사용자가 고른 것과 다른 조건의 목록</b>을 보여주게 된다)
     */
    private List<String> normalizeCategories(List<String> categories) {
        if (categories == null || categories.isEmpty()) {
            return List.of();
        }
        if (categories.size() > MAX_CATEGORY_FILTERS) {
            throw new BusinessRuleException("분류는 최대 " + MAX_CATEGORY_FILTERS + "개까지 고를 수 있습니다.");
        }
        return categories.stream()
                .filter(Objects::nonNull)
                .map(String::trim)
                .filter(s -> !s.isEmpty())
                .distinct()
                .toList();
    }

    /** 인기 시험 TOP 10 (관심 등록 수 기준). 폐지·개칭은 뺀다 — 검색과 같은 모집단. */
    @Transactional(readOnly = true)
    public CertificateDtos.SearchResponse popular(Long memberId) {
        List<Certificate> results = certificateRepository
                .findPopularVisible(PageRequest.of(0, POPULAR_LIMIT));
        return new CertificateDtos.SearchResponse(toItems(results, memberId));
    }

    /** 시험 상세 + 연간 회차 일정 + 다음 이벤트. */
    @Transactional(readOnly = true)
    public CertificateDtos.DetailResponse detail(Long id, Integer year, Long memberId) {
        Certificate cert = certificateRepository.findById(id)
                .orElseThrow(() -> new EntityNotFoundException(NOT_FOUND));
        return buildDetail(cert, year, memberId);
    }

    /** slug 로 상세 (공유 링크). */
    @Transactional(readOnly = true)
    public Certificate getBySlugOrThrow(String slug) {
        return certificateRepository.findBySlug(slug)
                .orElseThrow(() -> new EntityNotFoundException(NOT_FOUND));
    }

    @Transactional(readOnly = true)
    public CertificateDtos.DetailResponse buildDetail(Certificate cert, Integer year, Long memberId) {
        // 날짜가 하나도 없는 회차(연도·회차만)는 사용자에게 보여줄 것이 없다 — 카드·매니저와 같은 기준
        List<ExamSchedule> schedules = examScheduleRepository
                .findByCertificateIdAndStatusInOrderByExamStartDateAsc(cert.getId(), USER_VISIBLE)
                .stream().filter(ExamSchedule::hasAnyDate).toList();

        // 연도 필터 (생략 시 전체 노출 — 상세는 연간 아코디언)
        List<ExamSchedule> filtered = year == null
                ? schedules
                : schedules.stream().filter(s -> year.equals(s.getYear())).collect(Collectors.toList());

        // 다음 이벤트는 ACTIVE 회차만으로 계산한다(DdayService 가 걸러 준다)
        NextEvent next = ddayService.computeNextEvent(schedules);

        // 구분(필기/실기)을 보여줄지는 연도로 거르기 전 전체로 본다 —
        // 그 해에 실기가 없다고 구분이 사라지면 화면이 해마다 달라 보인다.
        boolean splitsByExamType = ExamSchedule.splitsByExamType(schedules);

        // 날짜가 아닌 정보(응시료·과목·합격기준). 아직 안 받은 시험은 null 이고 그게 정상이다.
        CertificateDetail detail = certificateDetailRepository.findByCertificateId(cert.getId()).orElse(null);
        CertificateDtos.ExamInfoDto examInfo = CertificateDtos.ExamInfoDto.from(detail);
        boolean favorited = memberId != null
                && userFavoriteRepository.existsByMemberIdAndCertificateId(memberId, cert.getId());

        String sourceUrl = filtered.stream()
                .map(ExamSchedule::getSourceUrl)
                .filter(u -> u != null && !u.isBlank())
                .findFirst().orElse(null);
        // 사람이 원본을 보러 갈 곳. 위 sourceUrl 은 "어디서 읽었나"(수집 기록)일 뿐이고,
        // 큐넷 API 로 받은 일정은 그 값이 사이트 뿌리라 눌러도 자기 시험을 다시 찾아야 한다.
        // 연도로 거르기 전 전체 일정을 넘긴다 — 올해 회차가 없다고 출처가 사라지면 안 된다.
        OfficialSourceResolver.Resolved official = officialSourceResolver.resolve(cert, schedules);
        String collectedAt = filtered.stream()
                .map(ExamSchedule::getCollectedAt)
                .filter(Objects::nonNull)
                .max(Comparator.naturalOrder())
                .map(TimeUtil::format)
                .orElse(null);

        List<CertificateDtos.ScheduleDto> scheduleDtos = filtered.stream()
                // 최신 회차가 맨 위(2026-11-27). 오래된 것부터 쌓으면 사람이 찾는 다음 시험이
                // 표 맨 아래에 온다. 같은 회차 안의 필기·실기 순서는 예전 그대로 둔다.
                .sorted(Comparator
                        .comparing(ExamSchedule::getYear, Comparator.reverseOrder())
                        .thenComparing(ExamSchedule::getRound, Comparator.reverseOrder())
                        .thenComparing(s -> s.getExamType().name()))
                .map(CertificateDtos.ScheduleDto::of)
                .collect(Collectors.toList());

        // 폐지·개칭으로 숨긴 시험도 옛 북마크·공유 링크로는 들어온다. 그 사실을 같이 내려줘야
        // 화면이 "일정이 확인되면 알려 드립니다" 같은 거짓 약속을 하지 않는다.
        String hiddenReason = cert.hiddenReason();
        return new CertificateDtos.DetailResponse(
                cert.getId(), cert.getName(), cert.getCategory(), cert.getAgency(), sourceUrl,
                official.getUrl(), official.getSite(), official.getHint(), summaryOf(cert, detail), collectedAt,
                favorited, cert.isRollingAdmission(), CertificateDtos.EventDto.of(next),
                splitsByExamType, examInfo, hiddenReason, cert.getSupersededBy(), scheduleDtos);
    }

    private List<CertificateDtos.Item> toItems(List<Certificate> certs, Long memberId) {
        final Set<Long> favoriteIds = favoriteIdsOf(memberId);
        final Map<Long, List<ExamSchedule>> byCert = schedulesOf(certs);
        final Map<Long, String> summaries = summariesOf(certs);
        return certs.stream()
                .map(c -> toItem(c, favoriteIds.contains(c.getId()),
                        ddayService.summarize(c, byCert.getOrDefault(c.getId(), List.of())),
                        summaries.get(c.getId())))
                .collect(Collectors.toList());
    }

    /**
     * 카드에 실을 한 줄 설명 — 질의 한 번으로 묶어 온다(카드마다 조회하면 N+1, 한 쪽이 48장이다).
     *
     * <p>아직 받아 둔 시험이 50종뿐이라 대부분 비어 있다. 그게 정직한 상태다 —
     * 설명을 지어내면 사용자가 엉뚱한 시험에 접수하고 다음 회차까지 반년을 기다린다.
     */
    private Map<Long, String> summariesOf(List<Certificate> certs) {
        if (certs.isEmpty()) {
            return Map.of();
        }
        Map<Long, CertificateDetail> details = new HashMap<>();
        for (CertificateDetail d : certificateDetailRepository
                .findByCertificateIdIn(certs.stream().map(Certificate::getId).toList())) {
            details.put(d.getCertificate().getId(), d);
        }
        Map<Long, String> out = new HashMap<>();
        for (Certificate c : certs) {
            String summary = summaryOf(c, details.get(c.getId()));
            if (summary != null) {
                out.put(c.getId(), summary);
            }
        }
        return out;
    }

    /**
     * <b>이게 무슨 시험인가</b> 한 줄. 큐넷에서 받아 둔 <b>관련학과</b>를 쓴다 —
     * "대학의 기계공학, 금속공학 등 관련학과" 처럼 짧고, 무슨 분야인지를 바로 말해 준다.
     *
     * <p>왜 관련학과인가: 받아 둔 것 중 유일하게 한 줄에 들어가는 값이다. 시험과목은
     * 과목을 전부 늘어놓아 카드에 안 들어가고(용접기술사는 10과목), 출제경향·취득방법은
     * 수천 자 원문이다. 그것들은 상세 화면이 이미 표로 보여 준다.
     */
    private String summaryOf(Certificate cert, CertificateDetail detail) {
        // 시험에 직접 적어 둔 소개가 있으면 그것 — 큐넷이 아닌 시험은 이쪽뿐이다(Certificate.summary)
        if (cert != null && cert.getSummary() != null && !cert.getSummary().isBlank()) {
            return cert.getSummary().trim();
        }
        if (detail == null) {
            return null;
        }
        String major = detail.getRelatedMajor();
        // "모든 학과 응시가능" · "제한 없음" 은 관련학과 칸에 적힌 <b>응시 자격</b>이지 시험 소개가 아니다 —
        // 정보처리기사 카드에 그 한 줄이 소개로 나왔다(2026-11-27). 그럴 땐 시험과목으로 넘긴다.
        if (major != null && !major.isBlank() && !NOT_A_DESCRIPTION.matcher(major).find()) {
            return major.trim();
        }
        // 큐넷은 기능사에 관련학과를 안 적는다(615종 중 322종이 비어 있었다, 2026-11-27).
        // 그때는 시험과목으로 대신한다 — 무엇을 보는 시험인지를 그만큼 잘 말해 준다.
        return subjectsLine(detail.getSubjects());
    }

    /**
     * 시험과목 원문을 카드 한 줄로 다듬는다. 원문은
     * {@code "- 필기 : 떡제조 및 위생관리\n- 실기 : 떡제조 실무 2."} 처럼 줄바꿈·머리표·
     * 다음 항목 번호의 꼬리가 섞여 온다. <b>말을 바꾸지 않고</b> 모양만 고른다.
     */
    private String subjectsLine(String raw) {
        if (raw == null || raw.isBlank()) {
            return null;
        }
        String s = raw.replaceAll("&[a-zA-Z]+;", " ")      // &bull; 같은 HTML 엔티티 찌꺼기
                .replaceAll("\\s+", " ")
                .replaceAll("\\s*-\\s*(필기|실기|1차|2차|면접)", " / $1")   // 머리표를 구분자로
                // 머리표 없이 "필기 : … 실기 : …" 로 이어 붙여 온 원문도 있다 — 실기 앞에서 끊어 준다
                // (이미 "/" 가 붙어 있으면 그것까지 삼켜서 구분자가 두 번 찍히지 않게 한다)
                .replaceAll("\\s*(?:/\\s*)?(실기|2차|면접)\\s*:", " / $1 :")
                .replaceAll("^\\s*[-/·]+\\s*", "")
                .replaceAll("\\s+\\d+\\.\\s*$", "")       // 다음 항목 번호가 딸려 온 꼬리("… 2.")
                .trim();
        if (s.isEmpty()) {
            return null;
        }
        String line = "시험과목 — " + s;
        return line.length() <= SUMMARY_MAX ? line : line.substring(0, SUMMARY_MAX - 1).trim() + "…";
    }

    /** 내가 관심 등록한 시험 id — 비로그인이면 빈 집합(카드의 별이 전부 꺼진다). */
    private Set<Long> favoriteIdsOf(Long memberId) {
        return memberId == null
                ? Collections.emptySet()
                : Set.copyOf(userFavoriteRepository.findCertificateIdsByMemberId(memberId));
    }

    /**
     * 시험별 살아 있는 회차 — 질의 한 번으로 묶어 온다(카드마다 조회하면 N+1).
     */
    private Map<Long, List<ExamSchedule>> schedulesOf(List<Certificate> certs) {
        if (certs.isEmpty()) {
            return Map.of();
        }
        return examScheduleRepository.findByCertificateIdInAndStatus(
                        certs.stream().map(Certificate::getId).toList(), ScheduleStatus.ACTIVE)
                .stream().collect(Collectors.groupingBy(s -> s.getCertificate().getId()));
    }

    /**
     * 카드 한 장. "앞으로 일정이 있나 / 다 지났나 / 없나"는 내 시험·상세·매니저와
     * <b>같은</b> {@link DdayService#summarize} 가 정한다 — 화면마다 다르게 세면 숫자가 어긋난다.
     *
     * <p>요약을 <b>받아서</b> 쓴다(다시 계산하지 않는다). 기본 정렬은 이미 계산한 요약으로
     * 순서를 정하므로, 같은 요약을 그대로 넘겨야 <b>정렬한 날짜와 찍히는 날짜가 같다.</b>
     */
    private CertificateDtos.Item toItem(Certificate c, boolean favorited,
                                        DdayService.ScheduleSummary summary) {
        return toItem(c, favorited, summary, null);
    }

    private CertificateDtos.Item toItem(Certificate c, boolean favorited,
                                        DdayService.ScheduleSummary summary, String what) {
        return CertificateDtos.Item.of(
                c, favorited, summary.hasSchedule(),
                summary.state().name(), summary.next(), TimeUtil.format(summary.lastExamDate()), what);
    }
}
