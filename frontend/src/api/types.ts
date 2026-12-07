// 백엔드 DTO(설계 05 / CertificateDtos·FavoriteDtos·MeDtos)와 1:1 대응.

/** 카드가 어느 상태인가 — UPCOMING | PAST_ONLY(다음 회차 미정) | NONE | ROLLING(상시) */
export type ScheduleState = 'UPCOMING' | 'PAST_ONLY' | 'NONE' | 'ROLLING';

/**
 * 서버 CardBadge 코드 — REG_OPEN | REG_UPCOMING | EXAM_UPCOMING | EXAM_ONGOING | RESULT_PENDING | NONE.
 * 늘 수 있는 값이라 string 으로 받고, 화면 어휘는 lib/status.ts 가 정한다.
 * EXAM_ONGOING 은 dday 0, 시각은 시험 <b>종료일</b> 00:00 이다.
 * RESULT_PENDING 은 시험이 끝나고 합격자 발표만 남은 상태 — 시각은 발표일 00:00 이라 날짜만 쓴다.
 */
export type CardBadge = string;

/** 회차 상태(도메인 ScheduleStatus). 공개 상세에는 ACTIVE·CANCELED 만 오고, 매니저 목록에는 PENDING_REVIEW 도 온다 */
export type ScheduleStatus = 'ACTIVE' | 'PENDING_REVIEW' | 'CANCELED' | 'DONE';

export interface CertItem {
  id: number;
  name: string;
  slug: string;
  series: string;
  seriesLabel: string;
  category: string | null;
  agency: string;
  favorited: boolean;
  /** false = 시험은 등록돼 있으나 일정이 아직 없음 (화면에 '일정 미정' 표기) */
  hasSchedule: boolean;
  /** 상시·예약제 — '일정'이 없는 시험. '일정 미정'이 아니라 '상시시험'으로 보여준다 */
  rolling: boolean;
  scheduleState: ScheduleState | null;
  nextLabel: string | null;
  nextAt: string | null;
  nextDday: number | null;
  nextBadge: CardBadge | null;
  lastExamDate: string | null;
  /** 다음 일정이 시행처에서 확인된 날짜인가. false 면 우리가 추정한 값이라 화면이 '추정' 을 붙인다 */
  nextConfirmed?: boolean;
  /**
   * 이게 무슨 시험인가 한 줄(관련학과). 이름이 비슷한 시험을 잘못 고르지 않게 카드에 싣는다.
   * 아직 받아 둔 시험에만 있다 — 없으면 null 이고, 그 자리는 비워 둔다(지어내지 않는다).
   */
  summary?: string | null;
}

export interface BrowseResponse {
  items: CertItem[];
  page: number;
  size: number;
  totalElements: number;
  totalPages: number;
}

export interface CategoryItem {
  name: string;
  count: number;
}

export interface CategoryResponse {
  items: CategoryItem[];
}

export interface ScheduleDto {
  id: number;
  year: number;
  round: number;
  examType: string; // WRITTEN | PRACTICAL
  regStartAt: string | null;
  regEndAt: string | null;
  examStartDate: string | null;
  examEndDate: string | null;
  resultDate: string | null;
  status: ScheduleStatus;
  /** 이 날짜를 어디서 얻었나 */
  provenance?: string | null;
  provenanceLabel?: string | null;
  /** 시행처에서 확인된 값인가. false 면 추정치라 경고해야 한다 */
  confirmed?: boolean;
}

export interface EventDto {
  /** 상세용 어휘 — `REG_OPEN / REG_CLOSING / EXAM / RESULT` */
  type: string;
  /**
   * 카드와 **같은 코드**(`CardBadge`) — 시각 표기 규약(`eventAtLabel`)은 이 어휘로 쓰여 있다.
   *
   * `type` 을 넘기면 규약이 조용히 안 먹어서 히어로가 뜻 없는 `00:00` 을 찍는다(2026-11-14 실측).
   */
  badge: string;
  label: string;
  dday: number;
  at: string;
}

export interface DetailResponse {
  id: number;
  name: string;
  category: string | null;
  agency: string;
  /** 이 일정을 어디서 읽었나 — 수집 기록이다. 사람이 보러 갈 곳은 officialUrl 이다 */
  sourceUrl: string | null;
  /** 시행처의 이 시험 페이지 — 사용자가 원본을 확인하는 곳. 없으면 null */
  officialUrl: string | null;
  /** 그게 어디인지(시행처 이름) */
  officialSite: string | null;
  /** 시험별 페이지가 아니라 목록·사이트로 보낼 때, 거기서 뭘 해야 하는지 */
  officialHint: string | null;
  summary: string | null;
  collectedAt: string | null;
  favorited: boolean;
  /** 상시·예약제 — 일정 표 대신 "원하는 날짜에 신청" 안내를 보여준다 */
  rolling: boolean;
  nextEvent: EventDto | null;
  /**
   * 이 시험이 필기·실기를 따로 치르는가 — 구분을 보여줄지 정한다.
   * 회차 목록만 보고 정하면 연도 필터에 흔들리므로(그 해에 실기가 없으면 사라진다) 서버가 정해 준다.
   */
  splitsByExamType: boolean;
  /** 날짜가 아닌 정보 — 아직 안 받은 시험은 null 이고 그게 정상이다 */
  examInfo: ExamInfo | null;
  /**
   * 폐지·개칭·제외로 목록에서 뺀 시험의 사유. 살아 있는 시험이면 null.
   *
   * 검색에는 안 나오지만 **옛 북마크와 공유 링크로는 들어온다** — 그 화면이
   * "일정이 확인되면 알려 드립니다"라고 하면 올 일이 없는 것을 약속하는 셈이다.
   */
  hiddenReason: string | null;
  /** 개칭이면 새 이름. 그 외에는 null */
  supersededBy: string | null;
  schedules: ScheduleDto[];
}

/**
 * 시험의 날짜가 아닌 정보 — 응시료·시험과목·검정방법·합격기준.
 *
 * 큐넷이 덩어리 글로 줘서 못 가르는 칸이 있다. 그때는 null 이고 `acquisitionRaw` 만 남는다 —
 * 억지로 채운 값은 틀린 값이고, 틀린 응시료는 없는 응시료보다 나쁘다.
 */
export interface ExamInfo {
  /** 필기 응시료(원). 모르면 null — 0 이 아니다 */
  feeWritten: number | null;
  feePractical: number | null;
  feeRaw: string | null;
  /** 관련학과. <b>응시자격이 아니다</b> */
  relatedMajor: string | null;
  subjects: string | null;
  examMethod: string | null;
  passStandard: string | null;
  acquisitionRaw: string | null;
  collectedAt: string | null;
}

export interface FavoriteCard {
  certificateId: number;
  name: string;
  badge: CardBadge;
  badgeLabel: string;
  eventLabel: string;
  /** 다가오는 이벤트가 없으면 null (EXAM_ONGOING 이면 시험 종료일 00:00) */
  eventAt: string | null;
  /** 다가오는 이벤트가 없으면 null — 그때 D-0 을 그리면 거짓말이다 */
  dday: number | null;
  scheduleState: ScheduleState;
  /** PAST_ONLY 일 때 "마지막 시험 {날짜}" 로 보여준다 */
  lastExamDate: string | null;
  /**
   * 폐지·개칭으로 숨겨진 시험이면 그 사유(예: "폐지된 시험입니다", "이름이 바뀌었습니다 → 새 이름").
   * 카드는 남는다 — 사라지면 해제할 길이 없다. 이때 "일정이 확인되면 알려 드립니다"는 거짓말이다.
   */
  hiddenReason: string | null;
  /** 다음 일정이 시행처에서 확인된 날짜인가. false 면 우리가 추정한 값이라 화면이 '추정' 을 붙인다 */
  nextConfirmed?: boolean;
}

export interface FavoriteListResponse {
  items: FavoriteCard[];
}

export interface NotifySettings {
  notifyReg: boolean;
  notifyExam: boolean;
  notifyChange: boolean;
}

export interface CalendarEvent {
  date: string;
  type: string;
  certificateId: number;
  name: string;
  label: string;
}

export interface CalendarResponse {
  events: CalendarEvent[];
}

// ===== 계정 (설계 08) =====

export interface MeResponse {
  id: number;
  nickname: string;
  email: string | null;
  profileImage: string | null;
  /** 알림톡 수신 번호(숫자만). 없으면 카톡 알림을 못 받고 이메일로만 간다 */
  phoneNumber: string | null;
  /** 소셜 둘 + 매니저(LOCAL). 매니저는 소셜이 아니라 아이디·비밀번호로 들어온다 */
  provider: 'KAKAO' | 'GOOGLE' | 'LOCAL';
  role: 'USER' | 'ADMIN';
}

// ===== 커뮤니티 =====

export interface BoardItem {
  code: string;
  name: string;
  description: string;
}

export interface PostSummary {
  id: number;
  boardCode: string;
  boardName: string;
  title: string;
  authorName: string;
  authorId: number;
  viewCount: number;
  commentCount: number;
  createdAt: string;
}

export interface PostListResponse {
  items: PostSummary[];
  page: number;
  size: number;
  totalElements: number;
  totalPages: number;
}

export interface PostDetail {
  id: number;
  boardCode: string;
  boardName: string;
  title: string;
  content: string;
  authorName: string;
  authorImage: string | null;
  authorId: number;
  viewCount: number;
  commentCount: number;
  createdAt: string;
  updatedAt: string;
  /** 지금 로그인한 사람이 이 글의 주인인지 — 수정/삭제 버튼 노출 근거 */
  mine: boolean;
}

export interface CommentItem {
  id: number;
  content: string;
  authorName: string;
  authorImage: string | null;
  authorId: number;
  createdAt: string;
  mine: boolean;
}

// ===== 관리자 =====

export interface AdminScheduleRow {
  id: number;
  certificateId: number;
  certificateName: string;
  year: number;
  round: number;
  examType: string;
  regStartAt: string | null;
  regEndAt: string | null;
  examStartDate: string | null;
  examEndDate: string | null;
  resultDate: string | null;
  /** PENDING_REVIEW = 수집된 일정이 30일 넘게 움직여 보류 — 공고와 대조해 저장하면 풀린다 */
  status: ScheduleStatus;
  sourceUrl: string | null;
  /**
   * 수집이 본 날짜가 이 행과 다르면 그 내용. 매니저 값은 덮지 않되 시행처가 뭐라고 하는지는 보여 준다.
   * 다시 저장하면 풀린다(수집값이 여전히 다르면 다음 수집이 다시 세운다).
   */
  sourceConflict: string | null;
}

// ===== 매니저(운영자) =====

export interface ManagerLoginResponse {
  token: string;
}

/** 데이터가 어떻게 채워지는지 — 자동/수기 구분(매니저 화면). */
export type SourceMode = 'AUTO' | 'AUTO_PENDING' | 'MANUAL' | 'EXCLUDED';

export interface DataSourceRow {
  group: string;
  exams: string;
  mode: SourceMode;
  modeLabel: string;
  modeGuide: string;
  sourceName: string;
  /** 원본 사이트 — 매니저가 여기를 열어 확인한다 */
  sourceUrl: string;
  /** 그 사이트 안에서 어디를 봐야 하는지 */
  checkPath: string;
  frequency: string;
  note: string;
}

/** 수집 소스 하나의 건강 상태 — OK | FAILED | EMPTY(0건) | STALE(멈춤) | NEVER_RAN */
export type CollectHealthState = 'OK' | 'FAILED' | 'EMPTY' | 'STALE' | 'NEVER_RAN';

export interface CollectHealthRow {
  source: string;
  state: CollectHealthState;
  stateLabel: string;
  /** 매니저가 읽을 한 줄 — 무엇이 문제고 어디를 보면 되는지 */
  message: string;
  lastRunAt: string | null;
  fetched: number;
  consecutiveFailures: number;
  /** 손봐야 하는가 — 화면이 이 값으로 경고 띠를 띄우고 위로 올린다 */
  needsAttention: boolean;
  /** 눈으로 확인할 원본 주소. API·시드처럼 열어 볼 화면이 없으면 null */
  siteUrl: string | null;
}

export interface CollectHealthResponse {
  items: CollectHealthRow[];
  total: number;
  needsAttention: number;
}

/**
 * 알림 건강 — 약속이 지켜지고 있나.
 *
 * 성공률이 아니라 <b>도달</b>을 본다. 발송 체인의 마지막 LOG 채널은 서버 로그에 한 줄 찍고
 * 언제나 성공을 돌려주기 때문에, 성공률만 보면 아무도 못 받은 날도 100% 로 보인다.
 */
export interface NotificationHealth {
  /** 발송 시각이 지났는데 아직 안 나간 예약 — 발송이 막혔다는 신호 */
  overdue: number;
  /** 앞으로 나갈 대기 예약 */
  upcoming: number;
  /** 실제로 사람에게 닿은 건수(LOG 제외) */
  delivered: number;
  /** 성공으로 기록됐지만 서버 로그에만 찍힌 건수 — 받은 사람은 없다 */
  loggedOnly: number;
  failed: number;
  /** 알림이 걸려 있어야 할 회차 수 — 예약 0 이 정상인지 고장인지를 가른다 */
  armable: number;
  byChannel: Record<string, number>;
  message: string;
  needsAttention: boolean;
}

export interface NotificationHealthResponse {
  health: NotificationHealth;
  /** 지금 떠 있는 발송 채널 — LOG 뿐이면 실제 발송 수단이 없다 */
  liveChannels: string[];
  /** 발송 통계를 센 기간(일) */
  lookbackDays: number;
}

export interface DataMapResponse {
  coverage: {
    totalExams: number; withSchedule: number; withoutSchedule: number; rolling: number;
    /** 일정 없음의 이유별 — 수기 필수 / 큐넷 공고 전(자동) / 크롤링 예정(자동) */
    manualNeeded: number; announcementPending: number; crawlPlanned: number;
  };
  sources: DataSourceRow[];
}

/** 매니저 현황 — 시험을 어디에 둘 것인가 */
export type OverviewBucket = 'TODO' | 'WAITING' | 'OK' | 'ROLLING';
/** 매니저가 지금 해야 하는 일. REVIEW_MOVE = 수집된 일정이 30일 넘게 움직여 보류(PENDING_REVIEW)된 회차가 있음 */
export type OverviewAction =
  'FIRST_INPUT' | 'REVIEW_MOVE' | 'SOURCE_MISMATCH' | 'NEXT_ROUND' | 'VERIFY' | 'CHECK_SOURCE';

export interface OverviewRow {
  certificateId: number;
  certificateName: string;
  category: string | null;
  agency: string | null;
  scheduleCount: number;
  source: 'AUTO' | 'CRAWL_PLANNED' | 'MANUAL' | 'ROLLING';
  sourceLabel: string;
  freshness: 'NONE' | 'PAST_ONLY' | 'UPCOMING';
  needsReview: boolean;
  action: OverviewAction | null;
  actionLabel: string | null;
  waitingReason: string | null;
  waitingLabel: string | null;
  bucket: OverviewBucket;
  lastExamDate: string | null;
  lastLabel: string | null;
  daysSinceLast: number | null;
  nextLabel: string | null;
  nextAt: string | null;
  nextDday: number | null;
  nextBadge: CardBadge | null;
}

export interface OverviewResponse {
  items: OverviewRow[];
  totalElements: number;
  page: number;
  bucketCounts: Partial<Record<OverviewBucket, number>>;
  actionCounts: Partial<Record<OverviewAction, number>>;
  waitingCounts: Partial<Record<string, number>>;
}

/** 시험 변천사 — 폐지·개칭된 시험 */
export interface LifecycleRow {
  certificateId: number;
  name: string;
  category: string | null;
  /** EXCLUDED 는 폐지가 아니다 — 시험은 살아 있는데 우리가 일정을 못 구해 뺀 것 */
  lifecycle: 'RENAMED' | 'ABOLISHED' | 'UNVERIFIED' | 'EXCLUDED';
  lifecycleLabel: string;
  supersededBy: string | null;
  note: string | null;
}

export interface LifecycleResponse {
  items: LifecycleRow[];
  /** 확인이 필요한 건수 — "큐넷에 없다"만으로 폐지라 단정할 수 없다 */
  needsCheck: number;
}

/** GET /api/certificates/stats — 첫 화면 지표 타일 */
export interface StatsResponse {
  totalExams: number;
  withSchedule: number;
  registrationOpen: number;
  openingWithin7Days: number;
  /** 상시·예약제 — 일정 없음 안에 포함 */
  rolling: number;
}

/**
 * 확인 메일 한 통의 결과 — "내 주소로 진짜 오나".
 *
 * 주소에 오타가 하나 있으면 형식 검증은 통과하고 발송도 성공으로 기록되는데 메일만 사라진다.
 * 그래서 `delivered` 를 따로 둔다 — 로그 채널로 빠졌으면 보낸 것이 아니다.
 */
export interface TestNotificationResult {
  /** 실제로 쓰인 채널. LOG 면 사람에게 안 갔다 */
  channel: string;
  delivered: boolean;
  message: string;
}

/**
 * 내가 받은 알림 한 줄.
 *
 * `delivered` 는 성공이 아니라 <b>도달</b>이다 — 서버 로그로만 나간 건은 false 다.
 * 성공으로만 세면 아무도 못 받은 날도 100% 로 보인다.
 */
export interface NotificationHistoryItem {
  certificateName: string;
  /** 몇 회 무슨 시험인지. 회차도 구분도 없는 시험이면 빈 문자열 */
  round: string;
  eventLabel: string;
  sentAt: string;
  channel: string;
  delivered: boolean;
}
