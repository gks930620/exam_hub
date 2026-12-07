import { useEffect, useMemo, useRef, useState } from 'react';
import { Link, useSearchParams } from 'react-router-dom';
import { examApi } from '../api/exams';
import { scheduleStateOf } from '../lib/status';
import { useAuth, useRequireLogin } from '../auth';
import type { BrowseResponse, CategoryItem, CertItem } from '../api/types';
import Icon from '../components/Icon';
import Pagination from '../components/Pagination';
import CardStatus from '../components/CardStatus';

// 시험 찾기: 전체 목록을 기본으로 보여준다. 일정이 아직 없는 시험도 함께 나온다('일정 미정').
//
// 검색어·분류·쪽은 URL(q·cat·page)에 산다 — 상세를 보고 돌아와도, 링크를 공유해도 같은 화면이다.
// 한 쪽 48개(서버 상한 100) + 번호 페이징. 24개씩 "더 보기"를 35번 누르던 것을 바꿨다.
const PAGE_SIZE = 48;
const DEBOUNCE_MS = 300;

/**
 * 상태로 좁히기 — 이 서비스의 약속이 "접수 마감을 놓치지 않게"인데, 그전에는 841종을
 * 인기순으로 훑는 길밖에 없었다. 2026-09-22 실측으로 232종이 접수 중이고 그중 6종이 그 주에
 * 마감이었는데 그 6종을 찾을 방법이 없었다.
 *
 * <b>칩에 숫자를 달지 않는다.</b> 분류나 검색어를 같이 걸면 전체 기준 숫자와 목록 수가 어긋난다 —
 * 두 숫자가 다르면 어느 쪽을 믿어야 할지 알 수 없다. 숫자는 목록 머리글 한 곳에만 둔다.
 *
 * 정렬을 따로 고르게 하지도 않는다. 상태가 이미 무엇이 급한지를 담고 있어서
 * 서버가 접수 중이면 마감순, 곧 접수면 시작순으로 준다(설계 05 §19-6 덜어내기).
 */
const STATE_CHIPS = [
  { value: '', label: '전체' },
  { value: 'OPEN', label: '지금 접수 중' },
  { value: 'SOON', label: '곧 접수 시작' },
] as const;

type Patch = { q?: string | null; cat?: string | string[] | null; state?: string | null; page?: number | null };

/**
 * 분류 묶음 — 접두어("국가기술자격-건설" → "국가기술자격")로 묶은 단위.
 * 세부가 하나뿐이면 묶었다는 말이 무의미하므로 그 이름을 그대로 쓴다(금융, 사무-IT …).
 */
type CatGroup = { key: string; label: string; leaves: CategoryItem[]; count: number };

export default function SearchPage() {
  const { me } = useAuth();
  const requireLogin = useRequireLogin();
  const [params, setParams] = useSearchParams();
  const q = (params.get('q') ?? '').trim();
  // 분류는 여럿 걸린다 — `?cat=금융&cat=어학-영어`. 하나뿐인 옛 링크도 그대로 열린다.
  // 빈 값은 걷어낸다: 마지막 칩을 끄는 순간 주소에 `cat=` 만 남으면 서버가 0건을 준다.
  //
  // ⚠️ 글자열을 먼저 만들고 배열을 그것으로부터 만든다(그 반대가 아니다). getAll 은 내용이 같아도
  // 매번 새 배열이라, 그걸 아래 useEffect 의 의존성에 바로 넣으면 렌더마다 목록을 다시 불러온다.
  const catKey = params.getAll('cat').map((c) => c.trim()).filter(Boolean).join('\u0000');
  const cats = useMemo(() => (catKey ? catKey.split('\u0000') : []), [catKey]);
  const state = params.get('state') ?? '';
  // 주소는 사람이 보는 것이라 1부터, 서버는 0부터
  const page = Math.max(0, (Number(params.get('page')) || 1) - 1);

  const [input, setInput] = useState(q);
  /** 고를 수 있는 분류 전부(개수 많은 순) — 칩을 그릴 재료다. 고른 것은 주소(`cats`)에 있다. */
  const [catalog, setCatalog] = useState<CategoryItem[]>([]);
  const [catalogFailed, setCatalogFailed] = useState(false);
  /** 다가오는 시험 — 검색창 위 칸. 못 불러오면 비워 둔다(덤이 본체를 막지 않는다) */
  const [upcoming, setUpcoming] = useState<CertItem[]>([]);
  const [data, setData] = useState<BrowseResponse | null>(null);
  // 히어로의 "시험 N종"은 전체 개수다 — 조건 없이 조회했을 때만 알 수 있다
  const [grandTotal, setGrandTotal] = useState<number | null>(null);
  const [loading, setLoading] = useState(true);
  const [err, setErr] = useState<string | null>(null);
  /** 지금 서버에 보내 둔 관심 토글 — 같은 시험에 두 번 보내지 않는다 */
  const [pending, setPending] = useState<Set<number>>(new Set());
  const seq = useRef(0);
  const debounce = useRef<number>();
  const listTop = useRef<HTMLDivElement>(null);

  useEffect(() => {
    examApi.categories().then((r) => setCatalog(r.items)).catch(() => setCatalogFailed(true));
    examApi.upcoming(6).then((r) => setUpcoming(r.items)).catch(() => setUpcoming([]));
  }, []);

  // 뒤로가기 등으로 주소가 바뀌면 입력칸을 맞춘다
  useEffect(() => { setInput(q); }, [q]);
  useEffect(() => () => window.clearTimeout(debounce.current), []);

  useEffect(() => {
    // 요청은 순서대로 돌아오지 않는다 — 먼저 보낸 느린 응답이 나중에 와서 새 결과를 덮으면 안 된다
    const my = ++seq.current;
    setLoading(true);
    examApi.browse({ query: q || undefined, categories: cats, state: state || undefined, page, size: PAGE_SIZE })
      .then((r) => {
        if (my !== seq.current) return;
        setData(r);
        setErr(null);
        if (!q && cats.length === 0 && !state) setGrandTotal(r.totalElements);
      })
      .catch((e: unknown) => {
        if (my !== seq.current) return;
        setErr(e instanceof Error ? e.message : '목록을 불러오지 못했습니다.');
      })
      .finally(() => { if (my === seq.current) setLoading(false); });
  }, [q, cats, state, page]);

  function update(patch: Patch, replace = false) {
    setParams((prev) => {
      const next = new URLSearchParams(prev);
      for (const [k, v] of Object.entries(patch)) {
        // 분류만 여러 값을 가진다 — set 은 하나로 덮으므로 지우고 다시 쌓는다
        if (Array.isArray(v)) {
          next.delete(k);
          for (const one of v) if (one) next.append(k, one);
        } else if (v == null || v === '') {
          next.delete(k);
        } else {
          next.set(k, String(v));
        }
      }
      return next;
    }, { replace });
  }

  /**
   * 고른 분류를 <b>서버가 준 순서</b>(개수 많은 순)로 줄 세운다.
   * 누른 순서대로 쌓으면 같은 선택이 매번 다른 주소가 되어, 링크를 공유했을 때
   * 같은 화면인데 주소가 달라 보이고 서버·브라우저 캐시도 매번 빗나간다.
   */
  function orderedCategories(selected: Set<string>): string[] {
    const rank = new Map(catalog.map((c, i) => [c.name, i]));
    return [...selected].sort((a, b) => (rank.get(a) ?? Number.MAX_SAFE_INTEGER) - (rank.get(b) ?? Number.MAX_SAFE_INTEGER));
  }

  /** 분류 하나를 켜거나 끈다. */
  function toggleCategory(name: string) {
    const on = new Set(cats);
    if (on.has(name)) on.delete(name);
    else on.add(name);
    update({ cat: orderedCategories(on), page: null });
  }

  /**
   * 묶음 칩 — 세부를 <b>전부</b> 켜거나 전부 끈다.
   * 하나라도 켜져 있으면 끄는 쪽이다(부분 선택 상태에서 다시 누르면 "지우기"가 자연스럽다).
   */
  function toggleGroup(g: CatGroup) {
    const names = g.leaves.map((l) => l.name);
    const anyOn = names.some((n) => cats.includes(n));
    const on = new Set(cats);
    for (const n of names) {
      if (anyOn) on.delete(n);
      else on.add(n);
    }
    update({ cat: orderedCategories(on), page: null });
  }

  // 검색어는 디바운스해서 주소에 쓴다(글자마다 뒤로가기 기록이 쌓이지 않게 replace). 지우면 바로.
  function onInput(value: string) {
    setInput(value);
    window.clearTimeout(debounce.current);
    const next = value.trim();
    debounce.current = window.setTimeout(
      () => update({ q: next || null, page: null }, true),
      next ? DEBOUNCE_MS : 0,
    );
  }

  function goPage(p: number) {
    update({ page: p === 0 ? null : p + 1 });
    listTop.current?.scrollIntoView?.({ block: 'start' });
  }

  // 별을 두 번 빠르게 누르면 같은 요청이 두 번 날아간다. 서버는 둘째를 409 로 막지만(이미 처리됨),
  // 화면에 굳이 빨간 줄을 띄울 일이 아니다 — 보낸 동안은 아예 안 보낸다.
  async function toggle(c: CertItem) {
    if (!me) {
      requireLogin();
      return;
    }
    if (pending.has(c.id)) {
      return;
    }
    setPending((prev) => new Set(prev).add(c.id));
    try {
      if (c.favorited) await examApi.removeFavorite(c.id);
      else await examApi.addFavorite(c.id);
      setData((prev) => prev && ({
        ...prev, items: prev.items.map((x) => (x.id === c.id ? { ...x, favorited: !x.favorited } : x)),
      }));
      setErr(null);
    } catch (e) {
      setErr(e instanceof Error ? e.message : '관심 등록에 실패했습니다.');
    } finally {
      setPending((prev) => {
        const next = new Set(prev);
        next.delete(c.id);
        return next;
      });
    }
  }

  const total = data?.totalElements ?? 0;

  return (
    <>
      {/* 다가오는 시험 — 검색창보다 먼저(2026-11-27 사용자 결정).
          목록의 기본 순서를 인기순·가나다순으로 돌리면서 "급한 것"을 보여 주는 일이 이 칸으로 왔다.
          ⚠️ 좁히는 중에도 감추지 않는다. 처음엔 감췄는데, 검색창에 첫 글자를 치는 순간 이 칸이 사라지면서
          치고 있던 검색창이 위로 튀어 올랐다(2026-12-07 브라우저로 확인) — 자리가 흔들리는 쪽이 더 나쁘다.
          없으면 칸을 만들지 않는다. */}
      {upcoming.length > 0 && (
        <section className="upcoming" aria-label="다가오는 시험">
          <div className="section-head">
            <h2>다가오는 시험</h2>
            <span className="more">접수·시험이 가까운 순</span>
          </div>
          <div className="upcoming-row">
            {upcoming.map((c) => (
              <Link key={c.id} to={`/cert/by-slug/${encodeURIComponent(c.slug)}`} className="k-card k-card--hover upcoming-card">
                <strong>{c.name}</strong>
                <CardStatus state={scheduleStateOf(c)} badge={c.nextBadge} label={c.nextLabel} at={c.nextAt}
                            dday={c.nextDday} lastExamDate={c.lastExamDate} confirmed={c.nextConfirmed} inlineDday compact />
              </Link>
            ))}
          </div>
        </section>
      )}


      {/* 킷 문법: 히어로 띠에 큰 제목 하나 + 할 일(검색). 숫자는 목록 API 가 준 전체 개수 — 지어내지 않는다 */}
      <section className="k-hero search-hero">
        <h1>
          {grandTotal != null
            ? `시험 ${grandTotal.toLocaleString()}종, 접수 마감을 놓치지 않게`
            : '시험 일정, 접수 마감을 놓치지 않게'}
        </h1>
        {/* 제목이 이미 "접수 마감을 놓치지 않게"라고 말했다 — 같은 말을 두 번 하지 않는다(설계 05 §19-6) */}
        <p>큐넷·국시원·어학까지 한곳에서 찾고, 관심 등록해 두면 알려 드립니다.</p>
        <div className="search-row">
          <div className="searchbar">
            <span className="ico" aria-hidden="true"><Icon name="search" size={18} /></span>
            <input
              className="k-input"
              placeholder="시험명 검색 (예: 정보처리기사, 토익, 한국사)"
              value={input}
              onChange={(e) => onInput(e.target.value)}
              aria-label="시험명 검색"
              // 검색어는 주소(URL)에 실린다. 아주 길면 톰캣이 스프링보다 먼저 거절하면서
              // 우리 화면이 아니라 톰캣 HTML 오류 페이지를 보여 준다 — 화면에서는 그 길이가 안 되게 막는다.
              // (주소창에 직접 붙여 넣는 경로는 여전히 남는다 — 그건 서버 쪽 숙제다)
              maxLength={100}
            />
          </div>
          {/* 분류 조회가 죽어도 목록은 나온다 — 대신 칩 줄이 왜 비었는지는 말해 준다 */}
          {catalogFailed && (
            <span className="k-help k-help--err" role="alert">분류를 불러오지 못했습니다 — 검색은 됩니다</span>
          )}
        </div>
      </section>

      {/* 같은 칩을 다시 누르면 전체로 — 끄는 법을 따로 배우지 않아도 된다 */}
      <div className="state-chips" role="group" aria-label="상태로 좁히기">
        {STATE_CHIPS.map((c) => (
          <button key={c.value || 'all'} type="button" className="k-chip"
                  aria-pressed={state === c.value}
                  onClick={() => update({ state: (state === c.value ? null : c.value) || null, page: null })}>
            {c.label}
          </button>
        ))}
      </div>

      <CategoryFilter catalog={catalog} selected={cats}
                      onToggleLeaf={toggleCategory} onToggleGroup={toggleGroup}
                      onClear={() => update({ cat: null, page: null })} />

      {err && <div className="k-alert k-alert--err" role="alert">{err}</div>}

      <div className="k-section list-head" ref={listTop}>
        <h2>{headingFor(q, cats, state)} <span className="more">{total.toLocaleString()}개</span></h2>
      </div>

      {/* 첫 로딩은 스켈레톤으로 자리를 미리 잡는다 — 한 화면분(6장)만. 48개를 다 깔면 화면이 맥동한다(설계 05 §8) */}
      {loading && !data && (
        <div className="card-grid" role="status" aria-label="시험 목록 불러오는 중">
          {Array.from({ length: 6 }, (_, i) => (
            <div className="k-skeleton card-skeleton" key={i} />
          ))}
        </div>
      )}

      {!loading && data && data.items.length === 0
        && <EmptyResult q={q} cats={cats} state={state} total={total} page={page} onReset={update} />}

      {data && data.items.length > 0 && (
        // 다시 불러오는 동안 목록은 남고 흐려진다 — 자리가 흔들리면 어디를 보고 있었는지 잃는다
        <div className="card-grid" aria-busy={loading}>
          {data.items.map((c) => (
            <div className="k-card k-card--hover exam-card" key={c.id}>
              <div className="top">
                {/* 이름으로 연다 — 주소창에 `/cert/by-slug/정보처리기사` 가 남아서
                    복사해 보내면 받는 사람이 무슨 시험인지 안다. 숫자 주소(`/cert/1`)도 계속 열린다.
                    내 시험·캘린더는 공유하는 화면이 아니라 숫자 그대로 둔다(그쪽 DTO 에 slug 가 없다). */}
                <Link to={`/cert/by-slug/${encodeURIComponent(c.slug)}`} className="grow">
                  <h3>{c.name}</h3>
                  {/* 등급을 같이 적는다 — "전기기사"를 찾다가 "전기산업기사"에 접수하는 일이
                      이 한 글자에서 갈린다. '기타'는 적지 않는다(아무 말도 안 하는 값이다) */}
                  <p className="sub">
                    {[c.category, c.seriesLabel === '기타' ? null : c.seriesLabel, c.agency]
                      .filter(Boolean).join(' · ')}
                  </p>
                  {/* 무슨 시험인가 한 줄. 받아 둔 시험에만 있고, 없으면 줄을 만들지 않는다 —
                      분류·시행처·등급이 전부 같아 이름만으로는 구별이 안 되는 쌍이 9개 있다 */}
                  {c.summary && <p className="exam-summary">{c.summary}</p>}
                </Link>
                <button
                  className="star"
                  data-on={c.favorited}
                  onClick={() => toggle(c)}
                  disabled={pending.has(c.id)}
                  aria-label={c.favorited ? '관심 해제' : '관심 등록'}
                  aria-pressed={c.favorited}
                >
                  <Icon name="star" size={22} filled={c.favorited} />
                </button>
              </div>
              {/* 목록은 "어떤 시험인지 고르는" 화면이다 — 회차·구분·시각은 상세에서 본다.
                  여기 남는 건 언제쯤인지 한 줄뿐이고, 그래서 카드 841장의 줄이 전부 맞는다. */}
              <div className="foot">
                <CardStatus state={scheduleStateOf(c)} badge={c.nextBadge} label={c.nextLabel} at={c.nextAt}
                            dday={c.nextDday} lastExamDate={c.lastExamDate} confirmed={c.nextConfirmed} inlineDday compact />
              </div>
            </div>
          ))}
        </div>
      )}

      {data && (
        <div className="pager-row">
          <Pagination page={page} totalPages={data.totalPages} onChange={goPage} />
        </div>
      )}
    </>
  );
}

/**
 * 0건 문구는 3분기다(설계 05 §8). 한 문구로 뭉치면 <b>사용자가 고칠 수 있는 게 있는지</b>를 알 수 없다.
 *
 * <p>검색어가 있으면 오타를 스스로 발견하도록 작은따옴표로 되읽어 주고, 분류만 걸렸으면 그 분류를 말한다.
 * 조건이 하나도 없는데 0건인 것은 <b>사용자가 고칠 수 있는 게 없는 상태</b>라 "초기화"를 권하면 거짓 안내가 된다.
 */
function EmptyResult({ q, cats, state, total, page, onReset }: {
  q: string;
  cats: string[];
  state: string;
  total: number;
  page: number;
  onReset: (patch: Patch) => void;
}) {
  const stateLabel = STATE_CHIPS.find((c) => c.value === state && c.value)?.label ?? null;
  const hasCat = cats.length > 0;

  // 조건은 없는데 총계는 있다 = 그 쪽에 카드가 없는 것이다(북마크·필터 지운 뒤 남은 page).
  // "잠시 뒤 다시 열어 보세요"라고 하면 기다리게 되는데, 기다려도 안 바뀐다.
  if (!q && !hasCat && !state && total > 0 && page > 0) {
    return (
      <div className="k-empty state">
        <span className="big">{page + 1}쪽에는 시험이 없어요</span>
        전체 {total.toLocaleString()}개 중 그 쪽은 비어 있습니다.
        <div className="empty-actions">
          <button className="k-btn k-btn--secondary k-btn--sm"
                  onClick={() => onReset({ page: null })}>첫 쪽으로</button>
        </div>
      </div>
    );
  }

  if (!q && !hasCat && !state) {
    return (
      <div className="k-empty state">
        <span className="big">아직 준비 중이에요</span>
        시험 목록을 불러왔지만 보여 드릴 것이 없습니다. 잠시 뒤 다시 열어 보세요.
      </div>
    );
  }

  // 왜 0건인지를 <b>걸린 조건 전부</b>로 말한다. 하나만 집어 말하면 거짓이 된다 —
  // '접수 중 ∩ 금융' 이 0건일 때 "분류 '금융' 에는 아직 없습니다"라고 했는데 금융은 22종 있었다.
  // 분류를 여럿 고를 수 있게 되면서 이름을 다 늘어놓으면 문장이 길어진다 —
  // 하나면 이름으로, 여럿이면 개수로 말한다(무엇을 골랐는지는 위 칩이 눌린 채로 보여 준다).
  const catLabel = cats.length === 1 ? `분류 ‘${cats[0]}’` : `분류 ${cats.length}개`;
  const why: string[] = [];
  if (q) why.push(`‘${q}’`);
  if (hasCat) why.push(catLabel);
  if (stateLabel) why.push(`‘${stateLabel}’`);

  return (
    <div className="k-empty state">
      <span className="big">{q ? `‘${q}’ 검색 결과가 없어요` : '조건에 맞는 시험이 없어요'}</span>
      {why.length > 1
        ? `${why.join(' + ')} 를 모두 만족하는 시험이 없습니다. 조건을 하나 풀어 보세요.`
        : stateLabel
          ? `지금 ‘${stateLabel}’ 인 시험이 없습니다. 시행처 공고가 나오면 생깁니다.`
          : hasCat
            ? `${catLabel} 에는 아직 없습니다.`
            : '다른 이름으로 찾아보세요.'}
      <div className="empty-actions">
        {q && (
          <button className="k-btn k-btn--secondary k-btn--sm"
                  onClick={() => onReset({ q: null, page: null })}>검색어 지우기</button>
        )}
        {hasCat && (
          <button className="k-btn k-btn--secondary k-btn--sm"
                  onClick={() => onReset({ cat: null, page: null })}>분류 초기화</button>
        )}
        {state && (
          <button className="k-btn k-btn--secondary k-btn--sm"
                  onClick={() => onReset({ state: null, page: null })}>전체 보기</button>
        )}
      </div>
    </div>
  );
}

/**
 * 지금 무엇을 보고 있나 — 한 줄로. 좁힌 조건이 제목에 안 보이면 사용자는 목록이 왜 짧은지 모른다.
 * 숫자는 이 줄 하나가 들고 있다.
 *
 * <p>분류를 여럿 고를 수 있게 되면서(2026-11-27) 이름을 다 늘어놓으면 제목이 두 줄이 된다 —
 * 하나면 이름, 여럿이면 "분류 3개"다. 무엇을 골랐는지는 위에서 칩이 눌린 채로 말해 준다.
 */
function headingFor(q: string, cats: string[], state: string): string {
  const what = state === 'OPEN' ? '지금 접수 중'
    : state === 'SOON' ? '곧 접수 시작'
    : null;
  const cat = cats.length === 0 ? null
    : cats.length === 1 ? cats[0]
    : `분류 ${cats.length}개 선택`;
  if (q) return what ? `‘${q}’ 검색 결과 · ${what}` : `‘${q}’ 검색 결과`;
  if (cat) return what ? `${cat} · ${what}` : cat;
  return what ?? '전체 시험';
}

/**
 * 분류 필터 — <b>복수 선택 칩</b>(2026-11-27 사용자 요청. 그전엔 드롭다운으로 하나만 골랐다).
 *
 * <p><b>왜 두 단인가.</b> 분류는 35개이고 그중 15개가 `국가기술자격-*` 이다. 평평하게 늘어놓으면
 * 5줄이 되고(그래서 예전에 드롭다운으로 물렸다) 첫 줄이 전부 국가기술자격이라 어학·IT·금융이
 * 화면 밖으로 밀린다. 그래서 <b>1단은 묶음</b>(접두어)이고, 세부는 <b>고른 묶음 아래에만</b> 펼친다.
 * 아무것도 안 고르면 칩은 두 줄 안이라 카드가 접히지 않는다.
 *
 * <p>묶음을 누르면 그 세부가 <b>전부</b> 걸린다 — 그게 "국가기술자격을 보고 싶다"는 뜻이기 때문이다.
 * 거기서 세부 칩을 꺼서 좁힌다. 세부가 하나뿐인 묶음(금융·사무-IT…)은 묶었다는 말이 무의미하므로
 * 세부 줄을 내지 않고 이름을 그대로 쓴다.
 *
 * <p>개수는 <b>전체 기준</b>이다(검색어·상태를 같이 걸면 목록 수와 다르다). 그래서 목록 머리글의
 * 숫자가 유일한 "지금 몇 개"이고, 칩의 숫자는 "어디에 시험이 많은가"를 고를 때 쓰는 참고값이다 —
 * 드롭다운이 옵션에 달고 있던 것과 같은 수다.
 */
function CategoryFilter({ catalog, selected, onToggleLeaf, onToggleGroup, onClear }: {
  catalog: CategoryItem[];
  selected: string[];
  onToggleLeaf: (name: string) => void;
  onToggleGroup: (g: CatGroup) => void;
  onClear: () => void;
}) {
  if (catalog.length === 0) {
    return null; // 재료가 없으면 아무것도 그리지 않는다 — 빈 줄이 자리만 잡는 것보다 낫다
  }
  const on = new Set(selected);
  const groups = groupCategories(catalog);

  return (
    <div className="cat-filter">
      <div className="cat-chips" role="group" aria-label="분류로 좁히기">
        <button type="button" className="k-chip" aria-pressed={on.size === 0} onClick={onClear}>
          전체 분류
        </button>
        {groups.map((g) => {
          const names = g.leaves.map((l) => l.name);
          const allOn = names.every((n) => on.has(n));
          const someOn = names.some((n) => on.has(n));
          return (
            <button key={g.key} type="button" className="k-chip"
                    // 일부만 걸렸으면 "눌림"이 아니다 — 묶음 전체가 걸린 것처럼 보이면 화면이 거짓말을 한다.
                    // 그 상태는 data-partial 로 따로 표시한다(테두리만 강조).
                    aria-pressed={allOn}
                    data-partial={someOn && !allOn ? 'true' : undefined}
                    onClick={() => onToggleGroup(g)}>
              {/* 개수는 전체 기준 참고값이라 읽히는 이름에서 뺀다 — 이름은 분류 그 자체여야 한다
                  ("국가기술자격 128" 이 아니라 "국가기술자격") */}
              {g.label}<i className="cnt" aria-hidden="true">{g.count}</i>
            </button>
          );
        })}
      </div>

      {/* 고른 묶음의 세부 — 묶음을 켠 다음 여기서 뺀다. 세부가 하나뿐인 묶음은 낼 줄이 없다 */}
      {groups.filter((g) => g.leaves.length > 1 && g.leaves.some((l) => on.has(l.name))).map((g) => (
        <div className="cat-chips cat-chips--leaf" key={g.key} role="group" aria-label={`${g.label} 세부 분류`}>
          <span className="cat-leaf-label">{g.label}</span>
          {g.leaves.map((l) => (
            <button key={l.name} type="button" className="k-chip"
                    aria-pressed={on.has(l.name)}
                    // 보이는 글자는 접두어를 떼서 짧게("건설"), 읽히는 이름은 온전하게("국가기술자격-건설").
                    // 칩 15개에 "국가기술자격-"을 열다섯 번 쓰면 줄만 늘고 읽는 데 도움이 안 된다.
                    aria-label={l.name}
                    onClick={() => onToggleLeaf(l.name)}>
              {leafLabel(g.key, l.name)}<i className="cnt" aria-hidden="true">{l.count}</i>
            </button>
          ))}
        </div>
      ))}
    </div>
  );
}

/** "국가기술자격-건설" → "건설". 묶음 줄이 이미 접두어를 말했으므로 두 번 쓰지 않는다. */
function leafLabel(groupKey: string, name: string): string {
  return name.startsWith(`${groupKey}-`) ? name.slice(groupKey.length + 1) : name;
}

/**
 * 분류를 접두어로 묶는다 — "국가기술자격-건설" 과 "국가기술자격-기계" 는 한 묶음.
 *
 * <p>접두어가 없는 것(금융·공무원·한자…)은 <b>저 혼자 한 묶음</b>이다. 예전에는 그것들을
 * "그 외" 하나로 몰았는데, 그러면 금융 22종과 한국어 2종이 같은 칩에 들어가 고를 수가 없다.
 *
 * <p>순서는 <b>종목 수가 많은 묶음부터</b>다. 서버가 개수 많은 순으로 주므로 그 순서를 그대로
 * 따르면 가나다순으로 다시 섞지 않아도 큰 묶음이 앞에 온다 — 사람이 찾는 것이 대개 거기 있다.
 */
function groupCategories(catalog: CategoryItem[]): CatGroup[] {
  const groups = new Map<string, CategoryItem[]>();
  for (const c of catalog) {
    const dash = c.name.indexOf('-');
    const key = dash > 0 ? c.name.slice(0, dash) : c.name;
    if (!groups.has(key)) groups.set(key, []);
    groups.get(key)!.push(c);
  }
  return [...groups.entries()]
    .map(([key, leaves]) => ({
      key,
      // 세부가 하나뿐이면 묶음 이름(접두어)만 보여 주면 무슨 시험인지 모른다 — 이름을 그대로 쓴다
      label: leaves.length === 1 ? leaves[0].name : key,
      leaves,
      count: leaves.reduce((sum, l) => sum + l.count, 0),
    }))
    .sort((a, b) => b.count - a.count);
}
