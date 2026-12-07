import { describe, expect, it, vi, beforeEach } from 'vitest';
import { fireEvent, render, screen, waitFor, within } from '@testing-library/react';
import ScheduleEditorModal from './ScheduleEditorModal';
import { examApi } from '../api/exams';
import type { AdminScheduleRow } from '../api/types';

/**
 * 일정 넣기 모달 — 쓰던 내용을 묻지 않고 버리지 않고, 보류(PENDING_REVIEW) 회차는 왜 보류인지 말한다.
 */
function row(over: Partial<AdminScheduleRow> = {}): AdminScheduleRow {
  return {
    id: 9, certificateId: 1, certificateName: '국가직 9급', year: 2026, round: 1, examType: 'WRITTEN',
    regStartAt: '2026-01-10T10:00', regEndAt: '2026-01-20T18:00', examStartDate: '2026-03-12',
    examEndDate: null, resultDate: null, status: 'ACTIVE', sourceUrl: null, sourceConflict: null, ...over,
  };
}

function renderModal(onClose = vi.fn(), onSaved = vi.fn()) {
  render(<ScheduleEditorModal certificateId={1} name="국가직 9급" onClose={onClose} onSaved={onSaved} />);
  return { onClose, onSaved };
}

describe('ScheduleEditorModal', () => {
  beforeEach(() => {
    vi.restoreAllMocks();
    vi.spyOn(examApi, 'adminSchedules').mockResolvedValue([row()]);
  });

  it('열리면 첫 입력칸에 초점이 간다', async () => {
    renderModal();

    await waitFor(() => expect(document.activeElement).toBe(screen.getByLabelText('연도')));
  });

  it('접수 시각은 읽는 표기다', async () => {
    renderModal();

    expect(await screen.findByText(/2026-01-10 10:00/)).toBeTruthy();
    expect(document.body.textContent).not.toContain('T10:00');
  });

  it('보류 회차는 "보류" 배지와 푸는 법을 보여준다', async () => {
    vi.spyOn(examApi, 'adminSchedules').mockResolvedValue([row({ id: 10, round: 2, status: 'PENDING_REVIEW' })]);
    renderModal();

    const badge = await screen.findByText('보류');
    expect(badge.classList.contains('k-badge--warn')).toBe(true);
    expect(screen.getByText(/공고와 대조해 저장하면 풀립니다/)).toBeTruthy();
    expect(screen.queryByText('PENDING_REVIEW')).toBeNull();
  });

  /**
   * 회차를 취소했는데 위에 "저장했습니다. 알림 예약도 다시 만들었습니다."가 그대로 남아 있었다
   * (2026-12-07 브라우저로 확인). 방금 한 일은 취소인데 화면은 저장했다고 말한다 — 한 일을 말해야 한다.
   */
  it('회차를 취소하면 "저장했습니다"가 아니라 취소했다고 말한다', async () => {
    vi.spyOn(window, 'confirm').mockReturnValue(true);
    vi.spyOn(examApi, 'adminUpsertSchedule').mockResolvedValue(row());
    vi.spyOn(examApi, 'adminCancelSchedule').mockResolvedValue(undefined as never);
    renderModal();
    await screen.findByLabelText('연도');

    fireEvent.change(screen.getByLabelText('시험일'), { target: { value: '2026-03-12' } });
    fireEvent.click(screen.getByRole('button', { name: '저장' }));
    expect(await screen.findByText(/저장했습니다/)).toBeTruthy();

    fireEvent.click(screen.getByRole('button', { name: '취소' }));

    expect(await screen.findByText(/취소 처리했습니다/)).toBeTruthy();
    expect(screen.queryByText(/저장했습니다/)).toBeNull();
  });

  it('건드리지 않았으면 묻지 않고 닫힌다', async () => {
    const confirm = vi.spyOn(window, 'confirm');
    const { onClose } = renderModal();
    await screen.findByLabelText('연도');

    // 머리의 × 와 발의 [닫기] 둘 다 이름이 '닫기'다 — 발의 것을 누른다
    fireEvent.click(screen.getAllByRole('button', { name: '닫기' }).at(-1)!);

    expect(confirm).not.toHaveBeenCalled();
    expect(onClose).toHaveBeenCalledTimes(1);
  });

  it('입력 중이면 닫기 전에 묻고, 취소하면 남는다', async () => {
    const confirm = vi.spyOn(window, 'confirm').mockReturnValue(false);
    const { onClose } = renderModal();

    fireEvent.change(await screen.findByLabelText('시험일'), { target: { value: '2026-09-20' } });
    fireEvent.keyDown(window, { key: 'Escape' });

    expect(confirm).toHaveBeenCalledWith('입력 중인 내용이 있습니다. 닫을까요?');
    expect(onClose).not.toHaveBeenCalled();
  });

  /**
   * 수집은 매니저 값을 덮지 않는다 — 그래서 시행처가 날짜를 바꿔도 화면이 말해 주지 않으면
   * 옛 날짜로 D-day 와 알림이 계속 나간다(2026-09-08).
   */
  it('수집값이 다르면 시행처가 뭐라고 하는지 보여 준다', async () => {
    vi.spyOn(examApi, 'adminSchedules').mockResolvedValue([
      row({ sourceConflict: '접수 2026-03-02 10:00 ~ 2026-03-05 18:00 · 시험 2026-04-11' }),
    ]);
    renderModal();

    // 표 안의 배지와 아래 설명에 같은 낱말이 있으니 표 안에서 찾는다
    const table = await screen.findByRole('table');
    expect(within(table).getByText('수집값 다름')).toBeTruthy();
    expect(within(table).getByText(/시행처: 접수 2026-03-02/)).toBeTruthy();
    expect(screen.getByText(/사람이 넣은 값이 이깁니다/)).toBeTruthy();
  });
});
