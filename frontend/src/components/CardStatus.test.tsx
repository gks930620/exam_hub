import { describe, expect, it } from 'vitest';
import { render, screen } from '@testing-library/react';
import CardStatus from './CardStatus';

/**
 * <b>지어낸 날짜를 확정처럼 보여주지 않는다.</b>
 *
 * <p>시행처 일정을 못 구한 시험에는 시드가 추정 날짜를 넣는다(APPROX). 그 값이 카드에서
 * <b>확신 있는 D-day</b> 로 보이면 사용자는 그 날을 믿고 준비하다 진짜 마감을 놓친다 —
 * 일정을 안 알려 주는 것보다 나쁘다.
 *
 * <p>2026-09-21 실측: 상세 표에만 "시행처 확인 필요"가 있었고, 정작 사람들이 보는 카드에는
 * 아무 표시가 없었다. 19종이 그 상태였다.
 */
describe('CardStatus — 추정 날짜 표시', () => {
  const base = {
    state: 'UPCOMING' as const,
    badge: 'REG_UPCOMING',
    label: '1회 필기 접수 시작',
    at: '2026-10-17T10:00',
    dday: 26,
    lastExamDate: null,
  };

  it('확인된 날짜에는 아무것도 붙이지 않는다', () => {
    render(<CardStatus {...base} confirmed inlineDday compact />);

    expect(screen.queryByText('추정')).toBeNull();
    expect(screen.getByText(/접수 예정/)).toBeTruthy();
  });

  it('추정 날짜면 카드에 "추정"이 붙는다', () => {
    render(<CardStatus {...base} confirmed={false} inlineDday compact />);

    const mark = screen.getByText('추정');
    expect(mark).toBeTruthy();
    expect(mark.getAttribute('title')).toContain('시행처');
  });

  /** 내 시험 카드는 배지가 없고 문장 한 줄이다 — 거기에도 붙어야 한다 */
  it('내 시험 카드(문장형)에도 붙는다', () => {
    render(<CardStatus {...base} badgeFallback="접수 예정" confirmed={false} plain />);

    expect(screen.getByText('추정')).toBeTruthy();
  });

  /** 값을 안 주면 확정으로 본다 — 기존 호출부가 조용히 "추정"으로 바뀌면 안 된다 */
  it('confirmed 를 안 주면 표시하지 않는다', () => {
    render(<CardStatus {...base} inlineDday compact />);

    expect(screen.queryByText('추정')).toBeNull();
  });

  it('일정이 없는 상태에는 추정 표시가 나오지 않는다', () => {
    render(<CardStatus state="NONE" badge={null} label={null} at={null} dday={null}
                       lastExamDate={null} confirmed={false} compact />);

    expect(screen.queryByText('추정')).toBeNull();
    expect(screen.getByText('일정 미정')).toBeTruthy();
  });
});

/**
 * <b>경고색은 사용자가 할 일이 있을 때만 쓴다.</b>
 *
 * <p>2026-11-14 실측: 첫 화면 48장 중 <b>29장(60%)이 주황</b>이었다 — 다음 회차 미정 17 ·
 * 일정 미정 12. 정작 사용자가 지금 할 수 있는 일인 '접수 중'(초록)은 <b>1장</b>이라 그 속에
 * 묻혔다. 경고색을 가장 흔하고 가장 할 일 없는 상태에 다 써 버린 것이다.
 *
 * <p>'미정'은 경고가 아니라 <b>정보의 부재</b>다. 시행처가 다음 회차를 아직 공고하지 않은 것은
 * 우리 잘못도 사용자 잘못도 아니고 사용자가 고칠 수 있는 것도 없다 — 색 없이 글자로만 말한다.
 *
 * <p>이 테스트가 깨지면 숫자만 맞추지 말고 <b>색이 무슨 뜻인지</b>를 먼저 정한다(§19-4).
 */
describe('CardStatus — 배지 색은 역할이 있다', () => {
  const nothing = { badge: null, label: null, at: null, dday: null, lastExamDate: null };

  function badgeOf(el: HTMLElement): HTMLElement {
    const found = el.closest('.k-badge');
    expect(found).toBeTruthy();
    return found as HTMLElement;
  }

  it("'일정 미정'은 경고색이 아니다", () => {
    render(<CardStatus state="NONE" {...nothing} compact />);

    const badge = badgeOf(screen.getByText('일정 미정'));
    expect(badge.classList.contains('k-badge--warn')).toBe(false);
    expect(badge.classList.contains('badge-neutral')).toBe(true);
  });

  it("'다음 회차 미정'도 경고색이 아니다", () => {
    render(<CardStatus state="PAST_ONLY" {...nothing} compact />);

    const badge = badgeOf(screen.getByText('다음 회차 미정'));
    expect(badge.classList.contains('k-badge--warn')).toBe(false);
    expect(badge.classList.contains('badge-neutral')).toBe(true);
  });

  /** 지금 할 수 있는 일 하나만 색을 갖는다 — 그래서 눈에 들어온다 */
  it("'접수 중'만 초록을 갖는다", () => {
    const { unmount } = render(
      <CardStatus state="UPCOMING" {...nothing} badge="REG_OPEN" label="1회 필기" compact />);
    expect(badgeOf(screen.getByText(/접수 중/)).classList.contains('k-badge--ok')).toBe(true);
    unmount();

    // 나머지 예정 상태는 강조색 하나(인디고)로 — 초록을 나눠 쓰지 않는다
    render(<CardStatus state="UPCOMING" {...nothing} badge="EXAM_UPCOMING" label="1회 필기" compact />);
    const upcoming = badgeOf(screen.getByText(/시험 예정/));
    expect(upcoming.classList.contains('k-badge--ok')).toBe(false);
    expect(upcoming.classList.contains('k-badge--point')).toBe(true);
  });
});
