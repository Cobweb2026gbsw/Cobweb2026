import {useEffect, useId, useRef, useState} from 'react';
import {api} from '../lib/api';
import {ProtocolError} from '../lib/errors';
import './StudyAssist.css';

/** 요청은 독자가 버튼을 눌렀을 때만 보낸다. 다음 힌트와 다시 열기는 이미 받은 결과를 사용한다. */
export default function StudyAssist({kind, id, version, onReload}) {
  const summary = kind === 'summary';
  const [items, setItems] = useState([]);
  const [visible, setVisible] = useState(0);
  const [busy, setBusy] = useState(false);
  const [error, setError] = useState(null);
  const [ineligible, setIneligible] = useState(false);
  const pending = useRef(null);
  const contentId = useId();
  useEffect(() => () => pending.current?.abort(), []);

  async function toggle() {
    if (pending.current) return;
    if (items.length) {
      setVisible(visible ? 0 : 1);
      return;
    }
    const request = new AbortController();
    pending.current = request;
    setBusy(true);
    setError(null);
    try {
      const data = summary
        ? await api(`/api/community/posts/${id}/summary`, 'POST', {version}, {signal:request.signal})
        : await api(`/api/problems/${id}/hints`, 'POST', null, {signal:request.signal});
      if (request.signal.aborted) return;
      if (summary && data?.eligible === false && data.version === version) {
        setIneligible(true);
        return;
      }
      const entries = summary ? [data?.summary] : data?.hints;
      if ((summary && data?.version !== version) || !Array.isArray(entries)
        || entries.length !== (summary ? 1 : 3) || entries.some(item => typeof item !== 'string' || !item.trim())) {
        throw new ProtocolError();
      }
      setItems(entries);
      setVisible(1);
    } catch (failure) {
      if (!request.signal.aborted && !failure.stale) setError(failure);
    } finally {
      pending.current = null;
      if (!request.signal.aborted) setBusy(false);
    }
  }

  const noun = summary ? '요약' : '힌트';
  if (ineligible) return <p className="cw-hint" role="status">요약할 수 있는 문장이 부족합니다.</p>;
  let label = summary ? 'AI 글 요약 보기' : 'AI 힌트 보기';
  if (busy) label = `${noun} 불러오는 중…`;
  else if (visible > 0) label = `${noun} 접기`;
  return <section className="cw-study-assist" aria-label={summary ? 'AI 게시글 요약' : 'AI 문제 힌트'}>
    {summary && error?.status === 409
      ? <button type="button" className="cw-btn sm" onClick={onReload}>게시글 새로고침</button>
      : <button type="button" className="cw-btn sm" disabled={busy} aria-expanded={visible > 0}
          aria-controls={contentId} onClick={toggle}>{label}</button>}
    {error && <p className="cw-error" role="alert">{error.message}</p>}
    <div id={contentId} aria-live="polite" aria-busy={busy}>
      {visible > 0 && (summary
        ? <p className="cw-study-text">{items[0]}</p>
        : <ol className="cw-study-hints">{items.slice(0, visible).map((hint, index) => <li key={index}>{hint}</li>)}</ol>)}
    </div>
    {visible > 0 && visible < items.length &&
      <button type="button" className="cw-btn sm cw-study-next" aria-controls={contentId}
        onClick={() => setVisible(visible + 1)}>다음 힌트 보기 ({visible + 1}/{items.length})</button>}
  </section>;
}
