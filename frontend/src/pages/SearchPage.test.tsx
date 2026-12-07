import { describe, expect, it, vi, beforeEach } from 'vitest';
import { act, fireEvent, render, screen, waitFor } from '@testing-library/react';
import { MemoryRouter, useLocation } from 'react-router-dom';
import SearchPage from './SearchPage';
import { examApi } from '../api/exams';
import * as auth from '../auth';
import type { BrowseResponse } from '../api/types';

/**
 * 시험 찾기 — <b>일정이 없는 시험도 목록에 나와야 한다</b>는 계약을 못 박는다.
 *
 * 예전에는 일정이 있어야 시험이 존재하는 구조라 대부분의 시험이 화면에서 사라졌다.
 * 이 테스트가 깨지면 그 회귀다.
 *
 * <p>검색어·분류·쪽은 URL 에 산다 — 상세를 보고 돌아와도, 링크를 공유해도 같은 화면이어야 한다.
 */
function item(over: Partial<Record<string, unknown>> = {}) {
  return {
    id: 1, name: '정보처리기사', slug: '정보처리기사',
    series: 'TECHNICIAN', seriesLabel: '기사',
    category: '국가기술자격-정보통신', agency: '한국산업인력공단',
    favorited: false, hasSchedule: true,
    // 카드 상태는 서버가 준다. 픽스처는 null 로 두어 hasSchedule/rolling 로 유도되게 한다
    scheduleState: null, nextLabel: null, nextAt: null, nextDday: null, nextBadge: null, lastExamDate: null, rolling: false,
    ...over,
  };
}

function page(items: ReturnType<typeof item>[], over: Partial<BrowseResponse> = {}): BrowseResponse {
  return { items, page: 0, size: 48, totalElements: items.length, totalPages: 1, ...over };
}

/** 주소창을 들여다보는 표식 — 검색어·쪽이 URL 에 실제로 쓰였는지 본다. */
function LocationProbe() {
  const l = useLocation();
  return <div data-testid="loc">{l.search}</div>;
}

function paramsOf(): URLSearchParams {
  return new URLSearchParams(screen.getByTestId('loc').textContent ?? '');
}

function renderAt(path = '/') {
  return render(
    <MemoryRouter initialEntries={[path]}>
      <SearchPage />
      <LocationProbe />
    </MemoryRouter>
  );
}

describe('SearchPage', () => {
  beforeEach(() => {
    // 관심 별표가 로그인 상태를 보게 되면서 필요해졌다(비로그인이면 로그인 화면으로 보낸다).
    vi.spyOn(auth, 'useAuth').mockReturnValue({
      me: null, loading: false,
      login: vi.fn(), loginWithToken: vi.fn(), logout: vi.fn(), refresh: vi.fn(),
    });
    // 다가오는 시험 칸은 기본으로 비워 둔다 — 그 칸을 보는 테스트만 채운다
    vi.spyOn(examApi, 'upcoming').mockResolvedValue({ items: [] });
    // 분류 칩은 접두어로 묶인다 — 묶음 칩(국가기술자격)과 단독 칩(금융)을 둘 다 가진 픽스처여야
    // 두 동작(묶음 = 세부 전부 / 단독 = 그것 하나)을 같은 화면에서 시험할 수 있다.
    vi.spyOn(examApi, 'categories').mockResolvedValue({
      items: [
        { name: '국가기술자격-건설', count: 105 },
        { name: '국가기술자격-정보통신', count: 23 },
        { name: '금융', count: 22 },
        { name: '어학-영어', count: 13 },
      ],
    });
  });

  it('전체 목록과 개수를 보여준다', async () => {
    vi.spyOn(examApi, 'browse').mockResolvedValue(page(
      [item(), item({ id: 2, name: '전기기사' })], { totalElements: 480, totalPages: 10 },
    ));

    renderAt();

    expect(await screen.findByText('정보처리기사')).toBeInTheDocument();
    expect(screen.getByText('전기기사')).toBeInTheDocument();
    expect(screen.getByText('480개')).toBeInTheDocument();
    // 한 쪽 48개 — 24개씩 35번 "더 보기"를 누르던 것을 번호 페이징으로 바꿨다
    expect(examApi.browse).toHaveBeenCalledWith({ query: undefined, categories: [], state: undefined, page: 0, size: 48 });
  });

  it('일정이 없는 시험은 "일정 미정"으로 표시된다', async () => {
    vi.spyOn(examApi, 'browse').mockResolvedValue(page([item({ id: 3, name: '국가직 9급 공개경쟁채용', hasSchedule: false })]));

    renderAt();

    expect(await screen.findByText('국가직 9급 공개경쟁채용')).toBeInTheDocument();
    expect(screen.getByText('일정 미정')).toBeInTheDocument();
  });

  it('일정이 있는 시험에는 "일정 미정"을 붙이지 않는다', async () => {
    vi.spyOn(examApi, 'browse').mockResolvedValue(page([item({ hasSchedule: true })]));

    renderAt();

    await screen.findByText('정보처리기사');
    expect(screen.queryByText('일정 미정')).not.toBeInTheDocument();
  });

  // ── 다가오는 시험 칸 (2026-11-27) ───────────────────────────
  //
  // 사용자 결정: 목록의 기본 순서는 날짜순이 아니라 인기순·가나다순으로 돌리고,
  // "날짜가 가까워지는 시험은 따로 공간을 마련해서 검색보다 먼저 보여 준다."

  describe('다가오는 시험', () => {
    const soon = [
      item({ id: 11, name: 'KBS한국어능력시험', slug: 'KBS한국어능력시험', scheduleState: 'UPCOMING',
        nextBadge: 'REG_OPEN', nextLabel: '94회 접수 마감', nextAt: '2026-12-04T18:00', nextDday: 7 }),
      item({ id: 12, name: '매경TEST', slug: '매경TEST', scheduleState: 'UPCOMING',
        nextBadge: 'EXAM_UPCOMING', nextLabel: '118회 시험', nextAt: '2026-12-05T00:00', nextDday: 8 }),
    ];

    beforeEach(() => {
      vi.spyOn(examApi, 'browse').mockResolvedValue(page([item()]));
    });

    it('검색창보다 먼저 보여 준다', async () => {
      vi.spyOn(examApi, 'upcoming').mockResolvedValue({ items: soon });
      renderAt();

      const region = await screen.findByRole('region', { name: '다가오는 시험' });
      expect(region.textContent).toContain('KBS한국어능력시험');
      expect(region.textContent).toContain('매경TEST');
      // 문서 순서로 검색창보다 앞이다
      const search = screen.getByLabelText('시험명 검색');
      expect(region.compareDocumentPosition(search) & Node.DOCUMENT_POSITION_FOLLOWING).toBeTruthy();
    });

    it('카드를 누르면 그 시험 상세로 간다', async () => {
      vi.spyOn(examApi, 'upcoming').mockResolvedValue({ items: soon });
      renderAt();

      const region = await screen.findByRole('region', { name: '다가오는 시험' });
      const link = region.querySelector('a[href*="/cert/by-slug/"]');
      expect(link?.getAttribute('href')).toBe(`/cert/by-slug/${encodeURIComponent('KBS한국어능력시험')}`);
    });

    /**
     * 처음엔 좁히는 중에 이 칸을 감췄다. 브라우저로 보니 검색창에 첫 글자를 치는 순간 칸이 사라지면서
     * <b>치고 있던 검색창이 위로 튀어 올랐다</b>(2026-12-07). 누른 칩도 손가락 밑에서 달아났다.
     * 자리가 흔들리는 것이 위에 여섯 장이 더 보이는 것보다 훨씬 나쁘다 — 늘 같은 자리에 둔다.
     */
    it('검색하거나 좁혀도 자리를 지킨다 — 치는 중에 검색창이 튀지 않는다', async () => {
      vi.spyOn(examApi, 'upcoming').mockResolvedValue({ items: soon });
      renderAt('/?q=토익&state=OPEN&page=2');

      expect(await screen.findByRole('region', { name: '다가오는 시험' })).toBeInTheDocument();
    });

    /** "분류 4개 47개" 처럼 숫자 두 개가 붙어 읽혔다 — 무엇의 개수인지 말을 붙인다. */
    it('분류를 여럿 고르면 머리글이 "분류 N개 선택"이라고 말한다', async () => {
      renderAt('/?cat=금융&cat=어학-영어');

      expect(await screen.findByRole('heading', { name: /분류 2개 선택/ })).toBeInTheDocument();
    });

    it('다가오는 시험이 없으면 빈 칸을 만들지 않는다', async () => {
      vi.spyOn(examApi, 'upcoming').mockResolvedValue({ items: [] });
      renderAt();

      await screen.findByText('정보처리기사');
      expect(screen.queryByRole('region', { name: '다가오는 시험' })).toBeNull();
    });

    /** 이 칸이 죽어도 목록과 검색은 살아 있어야 한다 — 덤으로 보여 주는 것이 본체를 막으면 안 된다. */
    it('불러오지 못해도 목록은 나온다', async () => {
      vi.spyOn(examApi, 'upcoming').mockRejectedValue(new Error('500'));
      renderAt();

      expect(await screen.findByText('정보처리기사')).toBeTruthy();
      expect(screen.queryByRole('region', { name: '다가오는 시험' })).toBeNull();
    });
  });

  // ── 카드의 한 줄 설명 (2026-11-27) ──────────────────────────
  //
  // 사용자 지적: "이름이 비슷한 시험이 있어서 잘못 응시할 수도 있잖아."
  // 분류·시행처·등급이 모두 같아 카드로는 구별이 안 되는 쌍이 실제로 9개 있다
  // (차량기술사/철도차량기술사, 위생사/치과위생사 …, 2026-11-27 실측).

  describe('카드 설명', () => {
    it('무슨 시험인지 한 줄로 알려준다', async () => {
      vi.spyOn(examApi, 'browse').mockResolvedValue(page([
        item({ summary: '대학의 기계공학, 금속공학 등 관련학과' }),
      ]));

      renderAt();

      expect(await screen.findByText('대학의 기계공학, 금속공학 등 관련학과')).toBeInTheDocument();
    });

    /** 등급이 섞이면 "전기기사" 를 찾다가 "전기산업기사" 에 접수한다 — 등급은 카드에 보여야 한다. */
    it('등급(기사·산업기사·기능사)을 카드에 적는다', async () => {
      vi.spyOn(examApi, 'browse').mockResolvedValue(page([
        item({ series: 'INDUSTRIAL', seriesLabel: '산업기사' }),
      ]));

      renderAt();

      await screen.findByText('정보처리기사');
      expect(screen.getByText(/산업기사/)).toBeInTheDocument();
    });

    /** 등급이 '기타'인 시험(어학·공무원 등)에 "기타"라고 적으면 아무 말도 안 한 것이다. */
    it('등급이 기타면 적지 않는다', async () => {
      vi.spyOn(examApi, 'browse').mockResolvedValue(page([
        item({ name: '토익', series: 'ETC', seriesLabel: '기타', category: '어학-영어', agency: 'YBM' }),
      ]));

      renderAt();

      await screen.findByText('토익');
      expect(screen.queryByText(/기타/)).toBeNull();
    });

    it('설명이 없으면 그 줄을 만들지 않는다 — 지어내지 않는다', async () => {
      vi.spyOn(examApi, 'browse').mockResolvedValue(page([item({ summary: null })]));

      renderAt();

      await screen.findByText('정보처리기사');
      expect(document.querySelector('.exam-summary')).toBeNull();
    });
  });

  // ── 분류 필터 (복수 선택 칩) ────────────────────────────────
  //
  // 2026-11-27 사용자 요청으로 드롭다운(하나만)에서 칩(여럿)으로 바뀌었다.
  // 드롭다운으로 둔 이유는 "분류 35개를 늘어놓으면 5줄"이어서였는데, 복수 선택은
  // 드롭다운이 할 수 없는 일이다. 대신 높이는 **접두어로 묶어** 줄인다 —
  // 1줄은 묶음(국가기술자격·어학·금융…), 세부는 고른 묶음 아래에만 펼친다.

  describe('분류 칩', () => {
    beforeEach(() => {
      vi.spyOn(examApi, 'browse').mockResolvedValue(page([item()]));
    });

    it('묶음 칩으로 보여준다 — 묶음은 접두어, 세부가 하나뿐이면 그 이름 그대로', async () => {
      renderAt();

      // 접두어가 같은 둘(건설·정보통신)은 '국가기술자격' 하나로 묶인다
      expect(await screen.findByRole('button', { name: '국가기술자격' })).toBeInTheDocument();
      // 세부가 하나뿐인 묶음은 묶었다는 말이 무의미하다 — 이름을 그대로 쓴다
      expect(screen.getByRole('button', { name: '어학-영어' })).toBeInTheDocument();
      expect(screen.getByRole('button', { name: '금융' })).toBeInTheDocument();
      // 세부는 아직 안 펼쳐진다 — 고르기 전에는 1줄이어야 한다
      expect(screen.queryByRole('button', { name: '국가기술자격-건설' })).toBeNull();
    });

    it('칩 둘을 누르면 둘 다 걸린다 — 합집합(또는)이다', async () => {
      renderAt();
      fireEvent.click(await screen.findByRole('button', { name: '금융' }));
      await waitFor(() => expect(paramsOf().getAll('cat')).toEqual(['금융']));

      fireEvent.click(screen.getByRole('button', { name: '어학-영어' }));

      await waitFor(() => expect(paramsOf().getAll('cat')).toEqual(['금융', '어학-영어']));
      expect(examApi.browse).toHaveBeenLastCalledWith(
        expect.objectContaining({ categories: ['금융', '어학-영어'] }));
    });

    it('같은 칩을 다시 누르면 풀린다 — 끄는 법을 따로 배우지 않아도 된다', async () => {
      renderAt('/?cat=금융');
      const chip = await screen.findByRole('button', { name: '금융' });
      await waitFor(() => expect(chip.getAttribute('aria-pressed')).toBe('true'));

      fireEvent.click(chip);

      await waitFor(() => expect(paramsOf().getAll('cat')).toEqual([]));
      expect(examApi.browse).toHaveBeenLastCalledWith(expect.objectContaining({ categories: [] }));
    });

    it('묶음을 누르면 세부가 전부 걸리고, 그 아래로 세부 칩이 펼쳐진다', async () => {
      renderAt();
      fireEvent.click(await screen.findByRole('button', { name: '국가기술자격' }));

      await waitFor(() => expect(paramsOf().getAll('cat'))
        .toEqual(['국가기술자격-건설', '국가기술자격-정보통신']));
      // 펼쳐진 세부 칩으로 다시 좁힐 수 있다
      const leaf = await screen.findByRole('button', { name: '국가기술자격-건설' });
      fireEvent.click(leaf);
      await waitFor(() => expect(paramsOf().getAll('cat')).toEqual(['국가기술자격-정보통신']));
    });

    it('묶음 일부만 걸려 있으면 묶음 칩은 "눌림"이 아니다 — 거짓말하지 않는다', async () => {
      renderAt('/?cat=국가기술자격-건설');

      const group = await screen.findByRole('button', { name: '국가기술자격' });
      await waitFor(() => expect(group.getAttribute('aria-pressed')).toBe('false'));
      expect(group.dataset.partial).toBe('true');
      // 일부라도 걸렸으면 세부는 펼쳐져 있어야 한다 — 무엇이 걸렸는지 보여야 한다
      expect(screen.getByRole('button', { name: '국가기술자격-건설' })).toBeInTheDocument();
    });

    it('주소의 cat 이 여럿이면 그 분류들로 찾고, 칩도 눌린 채로 시작한다', async () => {
      renderAt('/?cat=금융&cat=어학-영어');

      await waitFor(() => expect(examApi.browse).toHaveBeenCalledWith(
        expect.objectContaining({ categories: ['금융', '어학-영어'] })));
      expect((await screen.findByRole('button', { name: '금융' })).getAttribute('aria-pressed')).toBe('true');
      expect(screen.getByRole('button', { name: '어학-영어' }).getAttribute('aria-pressed')).toBe('true');
    });

    it('"전체 분류"를 누르면 모두 풀린다', async () => {
      renderAt('/?cat=금융&cat=어학-영어');

      fireEvent.click(await screen.findByRole('button', { name: '전체 분류' }));

      await waitFor(() => expect(paramsOf().getAll('cat')).toEqual([]));
    });

    it('분류를 바꾸면 첫 쪽으로 돌아간다 — 3쪽에 머물면 빈 화면을 본다', async () => {
      renderAt('/?page=4');
      await waitFor(() => expect(examApi.browse).toHaveBeenCalledWith(expect.objectContaining({ page: 3 })));

      fireEvent.click(await screen.findByRole('button', { name: '금융' }));

      await waitFor(() => expect(paramsOf().get('page')).toBeNull());
    });

    /** 분류 조회가 죽으면 칩을 그릴 재료가 없다 — 그래도 목록과 검색은 살아 있어야 한다. */
    it('분류를 못 불러와도 목록은 나온다', async () => {
      vi.spyOn(examApi, 'categories').mockRejectedValue(new Error('500'));

      renderAt();

      expect(await screen.findByText(/분류를 불러오지 못했습니다/)).toBeTruthy();
      expect(screen.getByText('정보처리기사')).toBeTruthy();
    });
  });

  /**
   * 0건 문구는 3분기다(설계 05 §8). 한 문구로 뭉치면 <b>사용자가 고칠 수 있는 게 있는지</b>를 알 수 없다 —
   * 조건 때문에 0건인 것과 목록이 통째로 빈 것은 할 일이 정반대다.
   */
  describe('0건', () => {
    beforeEach(() => {
      vi.spyOn(examApi, 'browse').mockResolvedValue(page([], { totalPages: 0 }));
    });

    it('검색어가 있으면 그 말을 되읽어 주고 지울 길을 준다', async () => {
      renderAt('/?q=없는시험');

      expect(await screen.findByText('‘없는시험’ 검색 결과가 없어요')).toBeInTheDocument();
      fireEvent.click(screen.getByRole('button', { name: '검색어 지우기' }));
      await waitFor(() => expect(paramsOf().get('q')).toBeNull());
    });

    it('분류만 걸렸으면 그 분류를 말하고 초기화 버튼을 준다', async () => {
      renderAt('/?cat=어학-영어');

      expect(await screen.findByText('조건에 맞는 시험이 없어요')).toBeInTheDocument();
      expect(screen.queryByRole('button', { name: '검색어 지우기' })).not.toBeInTheDocument();
      fireEvent.click(screen.getByRole('button', { name: '분류 초기화' }));
      await waitFor(() => expect(paramsOf().get('cat')).toBeNull());
    });

    /** 사용자가 고칠 수 있는 게 없는 상태다 — "초기화"를 권하면 거짓 안내가 된다. */
    it('조건이 하나도 없는데 0건이면 초기화를 권하지 않는다', async () => {
      renderAt();

      expect(await screen.findByText('아직 준비 중이에요')).toBeInTheDocument();
      expect(screen.queryByRole('button', { name: /초기화|지우기/ })).not.toBeInTheDocument();
    });
  });

  /** 상세와 같은 계약 — 비로그인은 401 대신 로그인 화면으로 간다. */
  it('비로그인이 별표를 누르면 API 를 부르지 않는다', async () => {
    vi.spyOn(examApi, 'browse').mockResolvedValue(page([item()]));
    const add = vi.spyOn(examApi, 'addFavorite');

    renderAt();
    await waitFor(() => expect(screen.getByText('정보처리기사')).toBeTruthy());
    fireEvent.click(screen.getByRole('button', { name: '관심 등록' }));

    expect(add).not.toHaveBeenCalled();
  });

  /** 상시시험에 "등록해 두면 알려드립니다"는 지키지 못할 약속이다 — 다른 말을 해야 한다. */
  it('상시시험은 "일정 미정"이 아니라 "상시시험"으로 보여준다', async () => {
    vi.spyOn(examApi, 'browse').mockResolvedValue(page([item({ name: 'CCNA', hasSchedule: false, rolling: true })]));

    renderAt();
    await waitFor(() => expect(screen.getByText('CCNA')).toBeTruthy());

    expect(screen.getByText('상시시험')).toBeTruthy();
    expect(screen.queryByText('일정 미정')).toBeNull();
  });

  /**
   * 목록은 <b>어떤 시험인지 고르는</b> 화면이다 — 회차·구분·시각은 상세의 몫이다(2026-09-10 사용자 판단).
   *
   * <p>설명 줄을 같이 실었을 때 카드 523장 중 86%가 두 줄로 접혔고, 배지를 어디에 맞춰도
   * 그리드가 들쭉날쭉했다. 줄이 맞는 목록은 정렬을 고쳐서가 아니라 <b>덜어내서</b> 나왔다.
   */
  it('목록 카드는 배지 한 줄만 남기고 회차·시각은 싣지 않는다', async () => {
    vi.spyOn(examApi, 'browse').mockResolvedValue(page([item({
      scheduleState: 'UPCOMING', nextBadge: 'REG_UPCOMING', nextLabel: '3회 실기 접수 시작',
      nextAt: '2026-09-21T10:00', nextDday: 11,
    })]));

    renderAt();
    await waitFor(() => expect(screen.getByText('정보처리기사')).toBeTruthy());

    expect(document.querySelector('.exam-card .k-badge')?.textContent).toBe('접수 예정 · D-11');
    expect(document.querySelector('.exam-card .when')).toBeNull();
    expect(screen.queryByText(/3회 실기/)).toBeNull();
    expect(screen.queryByText(/10:00/)).toBeNull();
  });

  // ── URL 동기화 ──────────────────────────────────────────────

  it('URL 의 q·cat·page 로 검색한다 — 공유한 링크, 상세에서 돌아온 뒤에도 같은 화면', async () => {
    vi.spyOn(examApi, 'browse').mockResolvedValue(page([item({ name: '토익' })], { totalElements: 13, totalPages: 1 }));

    renderAt('/?q=토익&cat=어학-영어&page=3');

    // cat 이 하나뿐인 옛 링크도 그대로 열린다 — 칩으로 바꾸면서 주소 규칙을 깨지 않았다
    await waitFor(() => expect(examApi.browse).toHaveBeenCalledWith({ query: '토익', categories: ['어학-영어'], page: 2, size: 48 }));
    expect((screen.getByLabelText('시험명 검색') as HTMLInputElement).value).toBe('토익');
    const chip = await screen.findByRole('button', { name: '어학-영어' });
    await waitFor(() => expect(chip.getAttribute('aria-pressed')).toBe('true'));
  });

  it('검색어를 치면 URL 에 q 가 붙고 첫 쪽부터 다시 찾는다', async () => {
    vi.spyOn(examApi, 'browse').mockResolvedValue(page([item()], { totalPages: 5 }));

    renderAt('/?page=2');
    await waitFor(() => expect(examApi.browse).toHaveBeenCalledWith(expect.objectContaining({ page: 1 })));

    fireEvent.change(screen.getByLabelText('시험명 검색'), { target: { value: '토익' } });

    await waitFor(() => expect(paramsOf().get('q')).toBe('토익'));
    expect(paramsOf().get('page')).toBeNull();
    await waitFor(() => expect(examApi.browse).toHaveBeenCalledWith({ query: '토익', categories: [], page: 0, size: 48 }));
  });

  it('쪽을 바꾸면 URL 에 page 가 붙고 그 쪽을 찾는다 — "더 보기"는 없다', async () => {
    vi.spyOn(examApi, 'browse').mockResolvedValue(page([item()], { totalElements: 845, totalPages: 18 }));

    renderAt();
    await waitFor(() => expect(document.querySelector('.pagination')).toBeTruthy());
    expect(screen.queryByText(/더 보기/)).toBeNull();

    fireEvent.click(screen.getByRole('button', { name: '2' }));

    await waitFor(() => expect(paramsOf().get('page')).toBe('2'));
    await waitFor(() => expect(examApi.browse).toHaveBeenCalledWith(expect.objectContaining({ page: 1 })));
  });

  /** 요청은 순서대로 돌아오지 않는다 — 먼저 보낸 느린 응답이 나중에 와서 새 결과를 덮으면 안 된다. */
  it('늦게 온 이전 응답은 버린다', async () => {
    let resolveFirst!: (v: BrowseResponse) => void;
    const first = new Promise<BrowseResponse>((res) => { resolveFirst = res; });
    const browse = vi.spyOn(examApi, 'browse')
      .mockImplementationOnce(() => first)
      .mockResolvedValue(page([item({ id: 2, name: '전기기사' })]));

    renderAt();
    await waitFor(() => expect(browse).toHaveBeenCalledTimes(1));
    fireEvent.click(await screen.findByRole('button', { name: '어학-영어' }));
    expect(await screen.findByText('전기기사')).toBeTruthy();

    await act(async () => {
      resolveFirst(page([item({ id: 1, name: '정보처리기사' })]));
      await Promise.resolve();
    });

    expect(screen.queryByText('정보처리기사')).toBeNull();
    expect(screen.getByText('전기기사')).toBeTruthy();
  });

  // ── 히어로 제목 ─────────────────────────────────────────────

  /** "시험 800종" 같은 지어낸 숫자를 쓰지 않는다 — 전체 개수는 목록 API 가 준다. */
  it('히어로 제목의 숫자는 전체 시험 수다', async () => {
    vi.spyOn(examApi, 'browse').mockResolvedValue(page([item()], { totalElements: 845, totalPages: 18 }));

    renderAt();

    await waitFor(() => expect(screen.getByRole('heading', { level: 1 }).textContent).toContain('845종'));
  });

  it('분류로 좁힌 채 들어오면 전체 수를 모르므로 숫자 없이 말한다', async () => {
    vi.spyOn(examApi, 'browse').mockResolvedValue(page([item()], { totalElements: 13, totalPages: 1 }));

    renderAt('/?cat=어학-영어');

    await screen.findByText('정보처리기사');
    const h1 = screen.getByRole('heading', { level: 1 }).textContent ?? '';
    expect(h1).not.toContain('13종');
    expect(h1).not.toContain('800');
    expect(h1).toContain('시험 일정, 접수 마감을 놓치지 않게');
  });


  /**
   * 이 서비스의 약속은 "접수 마감을 놓치지 않게"인데, 2026-09-22 실측으로 232종이 접수 중이고
   * 그중 6종이 그 주에 마감인데도 <b>그 6종을 찾을 방법이 없었다.</b> 841종을 인기순으로
   * 훑는 것이 전부였다. 서버는 그 숫자를 이미 세고 있었고 어느 화면도 부르지 않았다.
   */
  it('상태 칩으로 지금 접수 중인 것만 볼 수 있다', async () => {
    vi.spyOn(examApi, 'browse').mockResolvedValue(page([item()]));

    renderAt();
    await screen.findByText('정보처리기사');

    fireEvent.click(screen.getByRole('button', { name: /지금 접수 중/ }));

    await waitFor(() => expect(paramsOf().get('state')).toBe('OPEN'));
    expect(examApi.browse).toHaveBeenLastCalledWith(
      expect.objectContaining({ state: 'OPEN' }));
  });

  it('주소에 적힌 상태로 들어오면 그 칩이 눌린 채로 시작한다', async () => {
    vi.spyOn(examApi, 'browse').mockResolvedValue(page([item()]));

    renderAt('/?state=OPEN');
    await screen.findByText('정보처리기사');

    expect(screen.getByRole('button', { name: /지금 접수 중/ }))
      .toHaveAttribute('aria-pressed', 'true');
    expect(screen.getByRole('button', { name: /^전체$/ }))
      .toHaveAttribute('aria-pressed', 'false');
  });

  it('같은 칩을 다시 누르면 전체로 돌아온다', async () => {
    vi.spyOn(examApi, 'browse').mockResolvedValue(page([item()]));

    renderAt('/?state=OPEN');
    await screen.findByText('정보처리기사');

    fireEvent.click(screen.getByRole('button', { name: /지금 접수 중/ }));

    await waitFor(() => expect(paramsOf().get('state')).toBeNull());
  });

  /** 3쪽을 보다가 좁히면 결과가 3쪽보다 적을 수 있다 — 빈 화면이 뜬다. */
  it('상태를 바꾸면 첫 쪽으로 돌아간다', async () => {
    vi.spyOn(examApi, 'browse').mockResolvedValue(page([item()], { totalPages: 9 }));

    renderAt('/?page=3');
    await screen.findByText('정보처리기사');

    fireEvent.click(screen.getByRole('button', { name: /지금 접수 중/ }));

    await waitFor(() => expect(paramsOf().get('page')).toBeNull());
  });

  /** 칩에 숫자를 달면 분류를 고를 때 목록 수와 어긋난다 — 숫자는 목록 머리글 한 곳에만 둔다. */
  it('무엇을 보고 있는지 목록 머리글이 말해 준다', async () => {
    vi.spyOn(examApi, 'browse').mockResolvedValue(page([item()], { totalElements: 232 }));

    renderAt('/?state=OPEN');

    expect(await screen.findByRole('heading', { name: /지금 접수 중/ })).toBeInTheDocument();
    expect(screen.getByText('232개')).toBeInTheDocument();
  });
/**
   * 0건 문구가 <b>거짓 원인</b>을 말했다. '접수 중 ∩ 금융' 이 0건일 때
   * "분류 '금융' 에는 아직 없습니다"라고 했는데 금융 분류에는 22종이 있었다 —
   * 사용자는 분류를 풀어도 안 나올 거라 믿고 떠난다(2026-11-14 실측).
   */
  it("조건이 둘 이상이면 어느 하나를 범인으로 지목하지 않는다", async () => {
    vi.spyOn(examApi, "browse").mockResolvedValue(page([], { totalElements: 0 }));
    renderAt("/?state=OPEN&cat=금융");

    await screen.findByText("조건에 맞는 시험이 없어요");
    expect(screen.getByText(/모두 만족하는 시험이 없습니다/)).toBeTruthy();
    expect(screen.queryByText(/분류 ‘금융’ 에는 아직 없습니다/)).toBeNull();
    // 조건을 풀 수단을 둘 다 준다
    expect(screen.getByText("분류 초기화")).toBeTruthy();
    expect(screen.getByText("전체 보기")).toBeTruthy();
  });

  /** 상태 칩만 걸려 0건이면 "잠시 뒤 다시 열어 보세요"가 아니다 — 기다려도 안 바뀐다. */
  it("상태 칩만 걸려 0건이면 그 조건 때문이라고 말하고 전체 보기를 준다", async () => {
    vi.spyOn(examApi, "browse").mockResolvedValue(page([], { totalElements: 0 }));
    renderAt("/?state=SOON");

    await screen.findByText("조건에 맞는 시험이 없어요");
    expect(screen.getByText(/‘곧 접수 시작’ 인 시험이 없습니다/)).toBeTruthy();
    expect(screen.queryByText(/잠시 뒤 다시 열어 보세요/)).toBeNull();
    expect(screen.getByText("전체 보기")).toBeTruthy();
  });

  /** 범위 밖 쪽은 "전체 841개"라고 써 놓고 카드가 0장이었다 — 기다리라고 하면 안 된다. */
  it("범위 밖 쪽이면 그 쪽이 비었다고 말하고 첫 쪽으로 보낸다", async () => {
    vi.spyOn(examApi, "browse").mockResolvedValue(page([], { page: 98, totalElements: 841, totalPages: 18 }));
    renderAt("/?page=99");

    await screen.findByText("99쪽에는 시험이 없어요");
    expect(screen.getByText("첫 쪽으로")).toBeTruthy();
    expect(screen.queryByText(/잠시 뒤 다시 열어 보세요/)).toBeNull();
  });
/**
   * 공유한 링크가 읽히게 — `/cert/338` 은 받은 사람이 무슨 시험인지 모른다.
   * 숫자 주소도 계속 열린다(라우트 둘 다 있다). 2026-11-14 추가.
   */
  it("카드는 이름 주소로 연다 — 복사해 보내면 읽힌다", async () => {
    vi.spyOn(examApi, "browse").mockResolvedValue(page([item({ id: 7, name: "정보처리기사", slug: "정보처리기사" })]));
    renderAt();

    const link = await screen.findByRole("link", { name: /정보처리기사/ });
    expect(link.getAttribute("href")).toBe("/cert/by-slug/" + encodeURIComponent("정보처리기사"));
  });
});
