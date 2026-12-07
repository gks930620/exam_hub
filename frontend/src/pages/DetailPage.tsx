import { useEffect, useState } from 'react';
import { Link, useParams } from 'react-router-dom';
import { examApi } from '../api/exams';
import { fmtAt as fmt } from '../lib/format';
import { roundLabel } from '../lib/status';
import ExamInfo from '../components/ExamInfo';
import { useAuth, useRequireLogin } from '../auth';
import type { DetailResponse, ScheduleStatus } from '../api/types';
import Icon from '../components/Icon';

const TYPE_LABEL: Record<string, string> = { WRITTEN: '필기', PRACTICAL: '실기' };

/** 회차 상태 배지 — 원문(CANCELED)을 그대로 내지 않는다. ACTIVE·DONE 은 배지가 없다. */
const STATUS_BADGE: Partial<Record<ScheduleStatus, { label: string; tone: string }>> = {
  CANCELED: { label: '취소됨', tone: 'k-badge--err' },
  PENDING_REVIEW: { label: '확인 중', tone: 'k-badge--warn' },
};

// 시험 상세: 다음 이벤트를 히어로로(페이지당 하나) + 연간 회차 표 + 관심 토글.
export default function DetailPage() {
  // 두 주소로 들어온다 — `/cert/338` 과 `/cert/by-slug/용접기술사`.
  // 뒤쪽은 공유용이다. 받은 사람이 링크만 보고 무슨 시험인지 알 수 있다.
  const { id, slug } = useParams();
  const { me } = useAuth();
  const requireLogin = useRequireLogin();
  const [d, setD] = useState<DetailResponse | null>(null);
  const [err, setErr] = useState<string | null>(null);

  useEffect(() => {
    const load = slug ? examApi.detailBySlug(slug) : examApi.detail(Number(id));
    load.then(setD).catch((e: Error) => setErr(e.message));
  }, [id, slug]);

  async function toggle() {
    if (!d) return;
    // 비로그인이면 부르지 않는다 — 어차피 401 이고, 그 401 은 화면에 빨간 줄로만 남는다
    if (!me) {
      requireLogin();
      return;
    }
    try {
      if (d.favorited) await examApi.removeFavorite(d.id);
      else await examApi.addFavorite(d.id);
      setD({ ...d, favorited: !d.favorited });
      setErr(null);
    } catch (e) {
      setErr(e instanceof Error ? e.message : '관심 등록에 실패했습니다.');
    }
  }

  // 주소가 틀렸을 때 서버 용어("파라미터 타입이 올바르지 않습니다: id")를 그대로 보여 주면
  // 사용자는 자기가 뭘 할 수 있는지 모른다. 돌아갈 길을 준다.
  if (err && !d) {
    return (
      <div className="k-empty state">
        <span className="big">그 시험을 찾을 수 없어요</span>
        주소가 잘못됐거나 목록에서 빠진 시험입니다.
        <div className="empty-actions">
          <Link className="k-btn k-btn--secondary k-btn--sm" to="/">시험 찾기로</Link>
        </div>
      </div>
    );
  }
  // 첫 로딩은 스켈레톤 — 제목·히어로·표 자리를 먼저 잡아 내용이 뜰 때 화면이 튀지 않게 한다(설계 05 §8)
  if (!d) {
    return (
      <div className="detail-skeleton" role="status" aria-label="시험 정보 불러오는 중">
        <div className="k-skeleton sk-title" />
        <div className="k-skeleton sk-hero" />
        {Array.from({ length: 4 }, (_, i) => <div className="k-skeleton sk-row" key={i} />)}
      </div>
    );
  }

  // "다음 회차 미정"은 살아 있는 회차가 전부 지났을 때다 — 취소된 회차만 있으면 "지났다"가 아니라 "없다"
  const active = d.schedules.filter((s) => s.status === 'ACTIVE');
  const pastOnly = active.length > 0 && !d.nextEvent && !d.rolling;
  // 소개 한 줄이 큐넷 시험과목에서 온 것이고("시험과목 — …") 아래 '시험 정보' 표에 과목이 있으면
  // 같은 과목이 화면에 두 번 나온다(2026-12-07 브라우저로 확인). 그럴 땐 소개 칸을 겹쳐 그리지 않는다.
  // 카드에서는 그 한 줄이 유일한 설명이라 그대로 쓴다 — 겹치는 것은 상세뿐이다.
  const summaryRepeatsSubjects =
    !!d.summary && d.summary.startsWith('시험과목 — ') && !!d.examInfo?.subjects;

  return (
    <>
      {/* 좁은 화면에서는 버튼이 제목 아래 줄로 내려간다 — 잘리지 않게 */}
      <div className="page-header">
        <div className="page-header__text">
          <h1>{d.name}</h1>
          <p>{[d.category, d.agency].filter(Boolean).join(' · ')}</p>
        </div>
        <div className="page-header__actions">
          <button className={`k-btn ${d.favorited ? 'k-btn--secondary' : 'k-btn--primary'}`} onClick={toggle}
                  aria-pressed={me ? d.favorited : undefined}>
            <Icon name="star" size={18} filled={!!me && d.favorited} />
            {!me ? '로그인하고 등록' : d.favorited ? '등록됨' : '관심 등록'}
          </button>
          {/* 원본 확인 — 화면 맨 밑 작은 글씨였다(2026-11-27 사용자 지적).
              우리가 아무리 잘 모아도 최종 확인은 시행처에서 해야 하는데, 그 길이 안 보이면
              사용자는 우리 날짜를 그대로 믿거나 검색을 처음부터 다시 한다.
              글자는 주소가 아니라 <b>시행처 이름</b>이다 — 주소만 보고는 누를지 판단이 안 된다. */}
          {d.officialUrl && (
            <a className="k-btn k-btn--secondary" href={d.officialUrl} target="_blank" rel="noreferrer noopener">
              <Icon name="external" size={18} />
              {d.officialSite ? `${d.officialSite}에서 원본 확인` : '시행처에서 원본 확인'}
            </a>
          )}
        </div>
      </div>

      {/* 시험별 페이지가 아니라 목록으로 보낼 때는 거기서 뭘 해야 하는지 같이 말한다 —
          목록에 떨어뜨려 놓고 입을 닫으면 사용자가 메뉴를 뒤진다 */}
      {d.officialUrl && d.officialHint && (
        <p className="k-help official-hint">{d.officialHint}</p>
      )}

      {err && <div className="k-alert k-alert--err" role="alert">{err}</div>}

      {/* 폐지·개칭·제외된 시험 — 검색엔 없지만 옛 북마크·공유 링크로 들어온다.
          여기서 "일정이 확인되면 알려 드립니다"라고 하면 올 일이 없는 것을 약속하는 셈이다. */}
      {d.hiddenReason && (
        <div className="k-alert k-alert--warn" role="status">
          <b>{d.hiddenReason}</b>
          {d.supersededBy && (
            <> <Link to={`/?q=${encodeURIComponent(d.supersededBy)}`}>새 이름으로 찾기</Link></>
          )}
        </div>
      )}

      {/* 지키지 못할 약속을 하지 않는다 — 상시시험엔 알릴 마감이 없고, 일정 없는 시험은 확인돼야 알릴 수 있다 */}
      {!d.hiddenReason && !d.favorited && (
        <p className="fineprint detail-note">
          {d.rolling
            ? <>등록해 두면 <b>내 시험</b>에 모아 볼 수 있습니다.</>
            : active.length === 0
              ? <>등록해 두면 <b>내 시험</b>에 모아 두고, 일정이 확인되면 알려 드립니다.</>
              // 지난 회차뿐이면 "접수 시작·마감 알림"은 아직 없는 접수를 약속하는 셈이다 — 다음 회차를 약속한다
              : pastOnly
                ? <>등록해 두면 <b>내 시험</b>에 모아 두고, 다음 회차가 확인되는 대로 알려 드립니다.</>
                : <>등록해 두면 <b>내 시험</b>과 캘린더에 뜨고, 원서접수 시작·마감에 알림을 보내 드립니다.</>}
        </p>
      )}

      {pastOnly && (
        <div className="k-alert k-alert--warn">
          {/* 약속("확인되는 대로 알려 드립니다")은 위 안내문이 한다 — 여기는 사실만(§19-6) */}
          <b>다음 회차 미정</b> — 등록된 일정은 모두 지났습니다.
        </div>
      )}

      {/* 시험 소개 — 예전에는 이 자리에 D-day 띠가 있었다(2026-11-27 사용자 결정으로 걷어냄).
          같은 날짜가 띠와 표에 두 번 나왔고, 띠만 봐서는 그 회차의 접수·시험·발표를 한꺼번에
          볼 수 없었다. 날짜는 아래 표 한 곳이 맡고, 이 자리는 <b>이게 무슨 시험인가</b>를 말한다 —
          이름이 비슷한 시험에 잘못 접수하지 않게.
          받아 둔 설명이 없으면 띠를 만들지 않는다. 지어낸 설명은 틀린 접수로 이어진다. */}
      {d.summary && !summaryRepeatsSubjects && (
        <section className="exam-about" aria-label="시험 소개">
          <h2>어떤 시험인가요</h2>
          <p>{d.summary}</p>
        </section>
      )}

      {/* 날짜만으로는 '이 시험 볼까'를 정할 수 없다 — 일정표보다 먼저 둔다.
          ⚠️ '연간 일정' 제목 <b>아래</b>에 두지 않는다. 예전엔 일정 분기 안에 있어서 제목과 표 사이에
          이 블록이 끼었고(제목은 위에, 표는 한 화면 아래에), 회차가 없는 시험에서는 아예 안 보였다
          — 일정이 없을수록 이 정보가 더 필요한데도(2026-12-07 브라우저로 확인). */}
      <ExamInfo info={d.examInfo} />

      <div className="section-head">
        <h2>연간 일정</h2>
        <span className="more">{d.schedules.length}회차</span>
      </div>

      {d.schedules.length === 0 ? (
        d.rolling ? (
          <div className="k-empty state">
            <span className="big">상시시험입니다</span>
            원하는 날짜를 골라 신청하는 방식이라 정해진 회차·접수 마감이 없습니다.
            시행처에서 바로 예약하세요.
          </div>
        ) : (
          <div className="k-empty state">
            <span className="big">
              {d.hiddenReason ? '앞으로 일정이 없습니다' : '아직 일정이 확인되지 않았습니다'}
            </span>
            {/* "등록해 두면 알려 드립니다"는 위 안내문이 이미 말했다 — 같은 약속을 두 번 하지 않는다(§19-6)
                숨긴 시험에는 "공고가 나오면 채워진다"고 하지 않는다 — 나올 공고가 없다 */}
            {d.hiddenReason ? '이 시험은 목록에서 빠졌습니다. 사유는 위에 있습니다.' : '시행처 공고가 나오면 채워집니다.'}
          </div>
        )
      ) : (
        <>
          {/* 표는 가로 스크롤 래퍼 안에만 둔다 — 390px 에서 표가 화면 밖으로 나갔다.
              래퍼는 회색 판(카드)이다 — 흰 바탕에 선만 있는 표는 면이 안 갈린다(설계 05 §19-3) */}
      <div className="k-card k-card--flush k-tablewrap">
            <table className="k-table data-table">
              <thead>
                <tr>
                  <th>회차</th>
                  <th>접수</th>
                  <th>시험</th>
                  <th>발표</th>
                </tr>
              </thead>
              <tbody>
                {d.schedules.map((s) => {
                  const badge = STATUS_BADGE[s.status];
                  return (
                    <tr key={s.id} className={s.status === 'CANCELED' ? 'is-canceled' : undefined}>
                      <td className="round">
                        {/* 구분은 그 시험이 필기·실기를 실제로 따로 치를 때만 — 없는 구분을 지어내지 않는다 */}
                        {roundLabel(s.year, s.round)}
                        {d.splitsByExamType && <> · {TYPE_LABEL[s.examType] ?? s.examType}</>}
                        {badge && <> <span className={`k-badge ${badge.tone}`}>{badge.label}</span></>}
                      </td>
                      <td className="nowrap">{s.regStartAt ? `${fmt(s.regStartAt)} ~ ${fmt(s.regEndAt)}` : '-'}</td>
                      <td className="nowrap">
                        {s.examStartDate
                          ? s.examStartDate + (s.examEndDate && s.examEndDate !== s.examStartDate ? ` ~ ${s.examEndDate}` : '')
                          : '-'}
                      </td>
                      <td className="nowrap">{s.resultDate ?? '-'}</td>
                    </tr>
                  );
                })}
              </tbody>
            </table>
          </div>
        </>
      )}

      {/* 여기는 <b>수집 기록</b>이다 — "출처"는 위의 원본 확인 버튼이 맡는다(2026-11-27).
          그전에는 이 작은 글씨가 출처의 전부였고, 거기 적힌 주소는 큐넷 일정 2,469건이
          전부 `q-net.or.kr/` — 홈페이지 뿌리였다. 눌러도 자기 시험을 다시 찾아야 하는 주소를
          "출처"라고 적어 둔 셈이라, 주소는 빼고 <b>언제 받은 값인가</b>만 남겼다. */}
      {d.collectedAt && (
        <p className="fineprint">
          이 일정은 {fmt(d.collectedAt)} 에 받아 온 값입니다.
          <br />최종 일정은 시행처에서 확인하세요.
        </p>
      )}
    </>
  );
}
