import {useEffect, useId, useState} from 'react';
import {Link} from 'react-router-dom';
import {useAuth} from '../context/AuthContext';
import {api, isStale} from '../lib/api';
import {rankLabel} from '../lib/problemModel';
import './RecommendedProblems.css';

const LIMIT = 5;
const INVALID = '추천 결과를 확인할 수 없습니다.';

/** 서버 응답을 화면에 쓸 수 있는 항목만 남깁니다. 형식이 다르면 null입니다. */
function readRecommendations(data) {
  if (!data || !Array.isArray(data.items)) return null;
  const items = data.items.filter(item => Number.isInteger(item?.number) && item.number > 0
    && typeof item.title === 'string' && item.title.trim()
    && Number.isFinite(item.solveProbability) && item.solveProbability >= 0 && item.solveProbability <= 1)
    .map(item => ({...item, tags: Array.isArray(item.tags) ? item.tags.filter(tag => typeof tag === 'string') : []}));
  const trained = data.model?.source === 'TRAINED';
  const samples = Number.isInteger(data.model?.trainingSamples) ? data.model.trainingSamples : 0;
  return {items, trained, samples};
}

/**
 * 로지스틱 회귀가 예측한 "첫 제출 정답 확률"로 고른 다음 문제입니다.
 * 대시보드와 같은 방식으로 계정이 바뀌면 이전 응답을 버리고 다시 불러옵니다.
 */
export default function RecommendedProblems() {
  const {epoch} = useAuth();
  const headingId = useId();
  const [state, setState] = useState({data: null, error: '', loading: true});
  const [revision, setRevision] = useState(0);
  useEffect(() => {
    const control = new AbortController();
    setState({data: null, error: '', loading: true});
    api(`/api/recommendations/problems?limit=${LIMIT}`, 'GET', null, {signal: control.signal})
      .then(response => {
        if (control.signal.aborted) return;
        const data = readRecommendations(response);
        setState(data ? {data, error: '', loading: false} : {data: null, error: INVALID, loading: false});
      })
      .catch(failure => {
        if (!control.signal.aborted && !isStale(failure)) setState({data: null, error: failure.message || INVALID, loading: false});
      });
    return () => control.abort();
  }, [epoch, revision]);

  const {data, error, loading} = state;
  return <section className="cw-card rp-card" aria-labelledby={headingId} aria-busy={loading}>
    <div className="rp-head">
      <h2 id={headingId} className="cw-card-title">AI 추천 문제 <small>풀 확률 예측 기반</small></h2>
      <Link to="/problems?solved=unsolved">안 푼 문제 전체 보기</Link>
    </div>
    {loading && <p className="rp-empty" role="status">추천 문제를 계산하고 있습니다…</p>}
    {error && <div className="rp-error" role="alert">
      <p>{error}</p>
      <button type="button" className="cw-btn sm" onClick={() => setRevision(value => value + 1)}>다시 시도</button>
    </div>}
    {data && (data.items.length
      ? <ul className="rp-list">{data.items.map(item => {
        const percent = Math.round(item.solveProbability * 100);
        return <li key={item.number}>
          <Link to={`/problems/${item.number}`}>
            <span className="cw-mono rp-number">{item.number}</span>
            <span className="rp-name">
              <strong title={item.title}>{item.title}</strong>
              {item.tags.length > 0 && <small>{item.tags.join(' · ')}</small>}
            </span>
            <span className="cw-badge mint">{rankLabel(item)}</span>
            <span className="rp-chance" aria-label={`예상 정답률 ${percent}%`}>
              <b>{percent}%</b>
              <span className="rp-meter" aria-hidden="true"><span style={{width: `${percent}%`}} /></span>
            </span>
          </Link>
        </li>;
      })}</ul>
      : <p className="rp-empty">추천할 수 있는 문제가 없습니다. 공개된 문제를 모두 해결했거나 아직 등록된 문제가 없어요.</p>)}
    {data && <p className="cw-hint rp-note">{data.trained
      ? `풀이 기록 ${data.samples.toLocaleString('ko-KR')}건으로 학습한 모델이 첫 제출에서 맞힐 확률을 예측해, 너무 쉽지도 어렵지도 않은 문제를 골랐어요.`
      : '아직 학습할 풀이 기록이 부족해 난이도와 내 풀이 이력을 중심으로 한 기본 규칙으로 골랐어요.'}</p>}
  </section>;
}
