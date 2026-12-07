import { describe, expect, it, vi, beforeEach } from 'vitest';
import { fireEvent, render, screen, waitFor } from '@testing-library/react';
import { MemoryRouter, Route, Routes } from 'react-router-dom';
import DetailPage from './DetailPage';
import * as auth from '../auth';
import { examApi } from '../api/exams';
import type { DetailResponse, MeResponse, ScheduleDto } from '../api/types';

/**
 * 시험 상세 — <b>비로그인이 관심 등록을 누르면 로그인으로 보낸다.</b>
 *
 * <p>예전에는 그냥 API 를 불러 401 을 받고 "요청 실패 (401)" 이라는 빨간 줄만 떴다.
 * 사용자는 무엇이 잘못됐는지도, 어디로 가야 하는지도 알 수 없었다 — 기능이 없는 것과 같았다.
 */
function detail(over: Partial<DetailResponse> = {}): DetailResponse {
  return {
    id: 2, name: '전기기사', category: '국가기술자격-전기전자', agency: '한국산업인력공단',
    sourceUrl: null, officialUrl: null, officialSite: null, officialHint: null, summary: null,
    collectedAt: null, favorited: false, rolling: false,
    nextEvent: null, splitsByExamType: true, examInfo: null,
    hiddenReason: null, supersededBy: null, schedules: [],
    ...over,
  };
}

function mockAuth(me: MeResponse | null) {
  vi.spyOn(auth, 'useAuth').mockReturnValue({
    me, loading: false,
    login: vi.fn(), loginWithToken: vi.fn(), logout: vi.fn(), refresh: vi.fn(),
  });
}

const MEMBER: MeResponse = {
  id: 1, nickname: '테스터', email: null, profileImage: null,
  phoneNumber: null, provider: 'KAKAO', role: 'USER',
};

/** 로그인 화면으로 갔는지 보려고 그 자리에 표식을 둔다. */
function renderDetail() {
  return render(
    <MemoryRouter initialEntries={['/cert/2']}>
      <Routes>
        <Route path="/cert/:id" element={<DetailPage />} />
        <Route path="/login" element={<div>로그인 화면</div>} />
      </Routes>
    </MemoryRouter>
  );
}

describe('DetailPage — 관심 등록', () => {
  beforeEach(() => {
    vi.restoreAllMocks();
    vi.spyOn(examApi, 'detail').mockResolvedValue(detail());
  });

  it('비로그인이면 버튼이 로그인하라고 말한다', async () => {
    mockAuth(null);
    renderDetail();

    await waitFor(() => expect(screen.getByText('전기기사')).toBeTruthy());
    expect(screen.getByRole('button', { name: /로그인/ })).toBeTruthy();
  });

  /** 401 을 받아 빨간 줄을 띄우는 대신, 갈 곳으로 보낸다. */
  it('비로그인이 누르면 API 를 부르지 않고 로그인으로 간다', async () => {
    mockAuth(null);
    const add = vi.spyOn(examApi, 'addFavorite');
    renderDetail();

    await waitFor(() => expect(screen.getByText('전기기사')).toBeTruthy());
    fireEvent.click(screen.getByRole('button', { name: /로그인/ }));

    await waitFor(() => expect(screen.getByText('로그인 화면')).toBeTruthy());
    expect(add).not.toHaveBeenCalled();
  });

  it('로그인 상태면 관심 등록을 부른다', async () => {
    mockAuth(MEMBER);
    const add = vi.spyOn(examApi, 'addFavorite').mockResolvedValue({ certificateId: 2 } as never);
    renderDetail();

    await waitFor(() => expect(screen.getByText('전기기사')).toBeTruthy());
    fireEvent.click(screen.getByRole('button', { name: /관심 등록/ }));

    await waitFor(() => expect(add).toHaveBeenCalledWith(2));
    await waitFor(() => expect(screen.getByRole('button', { name: /등록됨/ })).toBeTruthy());
  });

  it('이미 등록했으면 해제할 수 있다', async () => {
    mockAuth(MEMBER);
    vi.spyOn(examApi, 'detail').mockResolvedValue(detail({ favorited: true }));
    const remove = vi.spyOn(examApi, 'removeFavorite').mockResolvedValue(undefined as never);
    renderDetail();

    await waitFor(() => expect(screen.getByRole('button', { name: /등록됨/ })).toBeTruthy());
    fireEvent.click(screen.getByRole('button', { name: /등록됨/ }));

    await waitFor(() => expect(remove).toHaveBeenCalledWith(2));
  });
});

function sched(over: Partial<ScheduleDto> = {}): ScheduleDto {
  return {
    id: 1, year: 2026, round: 1, examType: 'WRITTEN',
    regStartAt: '2026-01-10T10:00', regEndAt: '2026-01-20T18:00',
    examStartDate: '2026-03-12', examEndDate: null, resultDate: null, status: 'ACTIVE',
    ...over,
  };
}

/**
 * 문구와 회차 표 — <b>지키지 못할 약속을 하지 않는다.</b>
 *
 * <p>상시시험에 "접수 마감에 알려 드린다"고 하거나, 취소된 회차를 멀쩡한 일정처럼 보여주면
 * 사용자가 그 말을 믿는다. 상태 원문(CANCELED)을 그대로 내는 것도 화면이 아니다.
 */
describe('DetailPage — 문구와 회차 표', () => {
  beforeEach(() => {
    vi.restoreAllMocks();
    mockAuth(null);
  });

  it('상시시험은 "모아 볼 수 있다"고 권한다', async () => {
    vi.spyOn(examApi, 'detail').mockResolvedValue(detail({ rolling: true }));
    renderDetail();

    expect(await screen.findByText(/모아 볼 수 있습니다/)).toBeTruthy();
    expect(screen.queryByText(/원서접수 시작·마감에 알림/)).toBeNull();
  });

  it('일정이 없으면 "확인되면 알려 드린다"고 권한다', async () => {
    vi.spyOn(examApi, 'detail').mockResolvedValue(detail({ schedules: [] }));
    renderDetail();

    expect(await screen.findByText(/일정이 확인되면 알려 드립니다/)).toBeTruthy();
    expect(screen.queryByText(/원서접수 시작·마감에 알림/)).toBeNull();
  });

  it('일정이 있으면 접수 알림을 약속한다', async () => {
    vi.spyOn(examApi, 'detail').mockResolvedValue(detail({
      schedules: [sched()], nextEvent: { type: 'REG_OPEN', badge: 'REG_OPEN', label: '1회 필기 접수 시작', dday: 3, at: '2026-01-10T10:00' },
    }));
    renderDetail();

    expect(await screen.findByText(/원서접수 시작·마감에 알림/)).toBeTruthy();
  });

  it('취소된 회차는 "취소됨"으로 보이고 영문 상태는 숨긴다', async () => {
    vi.spyOn(examApi, 'detail').mockResolvedValue(detail({ schedules: [sched({ status: 'CANCELED' })] }));
    renderDetail();

    expect(await screen.findByText('취소됨')).toBeTruthy();
    expect(screen.queryByText('CANCELED')).toBeNull();
    expect(document.querySelector('tr.is-canceled')).toBeTruthy();
    // 취소된 회차만 있으면 "지났다"가 아니라 "없다"다 — 다음 회차 미정 경고를 띄우지 않는다
    expect(screen.queryByText(/다음 회차 미정/)).toBeNull();
  });

  it('지난 회차만 남았으면 "다음 회차 미정"을 알린다', async () => {
    vi.spyOn(examApi, 'detail').mockResolvedValue(detail({ schedules: [sched()], nextEvent: null }));
    renderDetail();

    expect(await screen.findByText(/다음 회차 미정/)).toBeTruthy();
  });

  it('수집 시각은 사람이 읽는 표기로', async () => {
    vi.spyOn(examApi, 'detail').mockResolvedValue(detail({
      sourceUrl: 'https://www.q-net.or.kr', collectedAt: '2026-09-01T05:00:12',
    }));
    renderDetail();

    // 문구는 2026-11-27 에 "수집 …" 에서 "… 에 받아 온 값입니다" 로 바뀌었다(작은 글씨의 역할이
    // '출처'에서 '수집 기록'으로 옮겨가면서). 이 테스트가 지키는 것은 문구가 아니라
    // <b>시각을 사람이 읽는 꼴로 쓴다</b>는 것이다 — ISO 그대로 내보내면 안 된다.
    expect(await screen.findByText(/2026-09-01 05:00 에 받아 온 값/)).toBeTruthy();
    expect(document.body.textContent).not.toContain('T05:00');
  });

  // ── 원본 확인 (2026-11-27) ───────────────────────────────
  //
  // 사용자 지적: "api 로 얻은 데이터도 실제 시험주관 사이트 가서 원본 시험정보를 얻을 수 있어야 해."
  // 그전에는 화면 맨 밑 작은 글씨에 수집 주소를 적어 둔 것이 전부였고, 큐넷 일정은 그 값이
  // 홈페이지 뿌리라 눌러도 자기 시험을 처음부터 다시 찾아야 했다.

  it('시행처의 그 시험 페이지로 가는 버튼이 눈에 띄는 자리에 있다', async () => {
    vi.spyOn(examApi, 'detail').mockResolvedValue(detail({
      officialUrl: 'https://www.q-net.or.kr/crf005.do?id=crf00503&jmCd=1320',
      officialSite: '큐넷(한국산업인력공단)',
    }));
    renderDetail();

    const link = await screen.findByRole('link', { name: /큐넷\(한국산업인력공단\).*원본 확인|원본 확인/ });
    expect(link.getAttribute('href')).toBe('https://www.q-net.or.kr/crf005.do?id=crf00503&jmCd=1320');
    // 새 창으로 — 보던 자리를 잃지 않는다
    expect(link.getAttribute('target')).toBe('_blank');
    expect(link.getAttribute('rel')).toContain('noreferrer');
    // 작은 글씨(fineprint)가 아니라 눌리는 버튼이어야 한다
    expect(link.className).toContain('k-btn');
  });

  it('주소가 아니라 시행처 이름을 보여준다 — 주소만 보고는 누를지 판단이 안 된다', async () => {
    vi.spyOn(examApi, 'detail').mockResolvedValue(detail({
      officialUrl: 'https://www.cq.or.kr/qh_quagm03_001.do',
      officialSite: '한국방송통신전파진흥원(KCA)',
    }));
    renderDetail();

    expect(await screen.findByText(/한국방송통신전파진흥원\(KCA\)/)).toBeTruthy();
    expect(document.body.textContent).not.toContain('qh_quagm03_001.do');
  });

  it('목록으로 보낼 때는 거기서 뭘 해야 하는지 같이 말한다', async () => {
    vi.spyOn(examApi, 'detail').mockResolvedValue(detail({
      officialUrl: 'https://www.q-net.or.kr/crf005.do?id=crf00502',
      officialSite: '큐넷(한국산업인력공단)',
      officialHint: '목록에서 시험 이름을 누르면 그 시험의 사이트로 갑니다',
    }));
    renderDetail();

    expect(await screen.findByText(/목록에서 시험 이름을 누르면/)).toBeTruthy();
  });

  it('붙일 출처가 없으면 버튼을 만들지 않는다 — 빈 버튼이 더 나쁘다', async () => {
    vi.spyOn(examApi, 'detail').mockResolvedValue(detail({ officialUrl: null }));
    renderDetail();

    await screen.findByText('전기기사');
    expect(screen.queryByRole('link', { name: /원본 확인/ })).toBeNull();
  });

  it('무슨 시험인지 한 줄 설명을 보여준다', async () => {
    vi.spyOn(examApi, 'detail').mockResolvedValue(detail({
      summary: '대학의 전기공학, 전기제어공학 등 관련학과',
    }));
    renderDetail();

    expect(await screen.findByText('대학의 전기공학, 전기제어공학 등 관련학과')).toBeTruthy();
  });

  /** 390px 에서 표가 화면 밖으로 나갔다 — 표는 가로 스크롤 래퍼 안에만 둔다. */
  it('회차 표는 가로 스크롤 래퍼 안에 있다', async () => {
    vi.spyOn(examApi, 'detail').mockResolvedValue(detail({ schedules: [sched()] }));
    renderDetail();

    await screen.findByText('전기기사');
    expect(document.querySelector('.k-tablewrap > table')).toBeTruthy();
  });

  /**
   * 2026-09-22 전수 실측: 공개 841종 중 206종이 실기가 하나도 없는데 "필기"를 달고 있었다
   * (어학 47 · 국가전문자격 99 · 금융 19 · 보건의료 17 …). 토익스피킹 회차에 "필기"라고
   * 쓰는 건 그냥 틀린 말이다. 없는 구분을 지어내느니 안 쓰는 편이 낫다.
   */
  it('한 종류만 치르는 시험이면 회차에 구분을 붙이지 않는다', async () => {
    vi.spyOn(examApi, 'detail').mockResolvedValue(detail({
      splitsByExamType: false, schedules: [sched()],
    }));

    mockAuth(null);
    renderDetail();

    const cell = await screen.findByText(/2026년/);
    expect(cell.textContent).not.toContain('필기');
  });

  it('필기·실기를 둘 다 치르면 구분을 보여준다 — 접수일이 서로 다르다', async () => {
    vi.spyOn(examApi, 'detail').mockResolvedValue(detail({
      splitsByExamType: true, schedules: [sched()],
    }));

    mockAuth(null);
    renderDetail();

    const cell = await screen.findByText(/2026년/);
    expect(cell.textContent).toContain('필기');
  });
/**
   * 폐지·개칭된 시험은 검색에 안 나오지만 <b>옛 북마크·공유 링크로는 들어온다.</b>
   * 그 화면이 "일정이 확인되면 알려 드립니다"라고 하면 올 일이 없는 것을 약속하는 셈이다.
   * 내 시험 화면은 이미 사유를 보여주고 있었는데 상세 계약에만 빠져 있었다(2026-11-14 실측).
   */
  it("폐지된 시험은 사유를 말하고 일정을 약속하지 않는다", async () => {
    vi.spyOn(examApi, "detail").mockResolvedValue(detail({
      name: "도자기공예기능사",
      hiddenReason: "폐지된 시험입니다. 더 이상 일정이 없습니다.",
      schedules: [],
    }));
    mockAuth(null);
    renderDetail();

    await screen.findByText("도자기공예기능사");
    expect(screen.getByText(/폐지된 시험입니다/)).toBeTruthy();
    expect(screen.queryByText(/일정이 확인되면 알려 드립니다/)).toBeNull();
    expect(screen.queryByText(/시행처 공고가 나오면 채워집니다/)).toBeNull();
  });

  it("개칭된 시험은 새 이름으로 가는 길을 준다", async () => {
    vi.spyOn(examApi, "detail").mockResolvedValue(detail({
      name: "SQL개발자(SQLD)",
      hiddenReason: "'SQLD SQL 개발자'(으)로 이름이 바뀌었습니다. 새 이름으로 다시 등록해 주세요.",
      supersededBy: "SQLD SQL 개발자",
    }));
    mockAuth(null);
    renderDetail();

    await screen.findByText("SQL개발자(SQLD)");
    expect(screen.getByText("새 이름으로 찾기").getAttribute("href"))
      .toContain(encodeURIComponent("SQLD SQL 개발자"));
  });

  // ── D-day 띠를 걷어냈다 (2026-11-27 사용자 결정) ─────────────
  //
  // "최신 시험 정보는 표에 다 있어야 한다. 띠는 불필요하고, 그 자리에는 시험 설명이 있어야 한다."
  // 같은 날짜가 띠와 표에 두 번 나왔고, 띠만 보면 그 회차의 접수·시험·발표를 한꺼번에 볼 수 없었다.
  // (시각 표기 규약 `eventAtLabel` 은 카드가 계속 쓴다 — 그쪽 테스트가 지킨다)

  it("D-day 띠를 그리지 않는다 — 날짜는 표 한 곳에만 있다", async () => {
    vi.spyOn(examApi, "detail").mockResolvedValue(detail({
      schedules: [sched()],
      nextEvent: { type: "RESULT", badge: "RESULT_PENDING", label: "합격자 발표", dday: 27, at: "2026-12-11T00:00:00" },
    }));
    mockAuth(null);
    renderDetail();

    await screen.findByText("전기기사");
    expect(document.querySelector(".hero-dday")).toBeNull();
    expect(screen.queryByText("합격자 발표")).toBeNull();
    // 표는 그대로 있다
    expect(document.querySelector("table.data-table")).toBeTruthy();
  });

  it("그 자리에 시험 설명이 온다", async () => {
    vi.spyOn(examApi, "detail").mockResolvedValue(detail({
      summary: "대학의 전기공학, 전기제어공학 등 관련학과",
    }));
    mockAuth(null);
    renderDetail();

    const about = await screen.findByRole("region", { name: "시험 소개" });
    expect(about.textContent).toContain("대학의 전기공학, 전기제어공학 등 관련학과");
    // 띠(k-hero)가 아니다 — 머리글과 일정표 사이의 평범한 칸이다(사용자 지적: 디자인으로 띠에 넣으라는 게 아니었다)
    expect(about.className).not.toContain("k-hero");
  });

  it("설명이 없으면 빈 띠를 만들지 않는다 — 지어내지 않는다", async () => {
    vi.spyOn(examApi, "detail").mockResolvedValue(detail({ summary: null }));
    mockAuth(null);
    renderDetail();

    await screen.findByText("전기기사");
    expect(screen.queryByRole("region", { name: "시험 소개" })).toBeNull();
  });

  // ── 브라우저로 직접 보고 고친 것 (2026-12-07) ──────────────────
  // 테스트는 다 통과하고 있었는데 화면을 열어 보니 어긋나 있던 것들이다.

  const info = {
    feeWritten: 19400, feePractical: 22600, feeRaw: null,
    subjects: '- 필기 1. 소프트웨어설계 - 실기 : 정보처리 실무',
    examMethod: null, passStandard: null, relatedMajor: null,
    acquisitionRaw: null, trendRaw: null, collectedAt: '2026-11-27T20:03',
  };

  /** "연간 일정" 제목 바로 아래에 시험 정보가 끼어 있어서, 제목과 일정표가 한 화면 떨어져 있었다. */
  it("시험 정보는 '연간 일정' 제목보다 앞에 온다 — 제목과 표 사이에 끼지 않는다", async () => {
    vi.spyOn(examApi, "detail").mockResolvedValue(detail({ schedules: [sched()], examInfo: info as never }));
    mockAuth(null);
    renderDetail();

    await screen.findByText("전기기사");
    const heads = Array.from(document.querySelectorAll("h2")).map((h) => h.textContent ?? "");
    const iInfo = heads.findIndex((t) => t.includes("시험 정보"));
    const iSchedule = heads.findIndex((t) => t.includes("연간 일정"));
    expect(iInfo).toBeGreaterThanOrEqual(0);
    expect(iInfo).toBeLessThan(iSchedule);
  });

  /** 예전에는 회차가 있어야만 시험 정보가 보였다 — 일정이 없는 시험일수록 그 정보가 더 필요하다. */
  it("일정이 없어도 시험 정보는 보여 준다", async () => {
    vi.spyOn(examApi, "detail").mockResolvedValue(detail({ schedules: [], examInfo: info as never }));
    mockAuth(null);
    renderDetail();

    await screen.findByText("전기기사");
    expect(screen.getByText(/19,400원/)).toBeTruthy();
  });

  /** 소개가 시험과목에서 온 것이면 바로 아래 표에 같은 과목이 또 나온다 — 같은 말을 두 번 하지 않는다. */
  it("소개가 시험과목이고 아래 표에 과목이 있으면 소개 칸을 겹쳐 그리지 않는다", async () => {
    vi.spyOn(examApi, "detail").mockResolvedValue(detail({
      summary: "시험과목 — 필기 1. 소프트웨어설계 / 실기 : 정보처리 실무", examInfo: info as never,
    }));
    mockAuth(null);
    renderDetail();

    await screen.findByText("전기기사");
    expect(screen.queryByRole("region", { name: "시험 소개" })).toBeNull();
  });

  /** 추정 날짜는 서버가 아예 안 보낸다(보류). 화면도 "추정치입니다" 경고를 더는 그리지 않는다. */
  it("추정치 경고를 그리지 않는다", async () => {
    vi.spyOn(examApi, "detail").mockResolvedValue(detail({ schedules: [sched()] }));
    mockAuth(null);
    renderDetail();

    await screen.findByText("전기기사");
    expect(screen.queryByText(/추정치/)).toBeNull();
    expect(screen.queryByText("시행처 확인 필요")).toBeNull();
  });
});
