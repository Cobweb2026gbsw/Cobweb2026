import {useEffect,useRef,useState} from 'react';
import {Link,useLocation,useNavigate,useParams} from 'react-router-dom';
import {useAuth} from '../context/AuthContext';
import {api} from '../lib/api';
import {ProtocolError} from '../lib/errors';
import useApiData,{useMutationGuard} from '../lib/useApiData';
import {FILE_NAMES,sourceBytes,starterCode} from '../lib/problemModel';
import {preferredLanguage,rememberLanguage} from '../lib/editorLanguagePreference';
import useProblemDrafts from '../lib/useProblemDrafts';
import {draftOwner} from '../lib/problemDraftCache';
import {useLoginPreparation} from '../context/LoginReturnContext';
import {problemTrail,problemUrl,problemQuestionsUrl,rememberProblem,neighborDestination,neighborRequest} from '../lib/problemNavigation';
import {markGuestDraft, returningGuestDraft, finishGuestDraftReturn} from '../lib/guestDraftReturn';
import CodeEditor from '../components/CodeEditor';
import ProblemStatement from '../components/ProblemStatement';
import StudyAssist from '../components/StudyAssist';
import ProblemAttribution from '../components/ProblemAttribution';
import ProblemWorkspace from '../components/ProblemWorkspace';
import SubmissionFeedback from '../components/SubmissionFeedback';
import TestRunPanel from '../components/TestRunPanel';
import './common.css';
import './ProblemDetail.css';

const isSubmissionId=id=>Number.isSafeInteger(id)&&id>0;

function DetailPage({dark}){
  const params=useParams(),number=params.id??params.number,gid=params.gid;const navigate=useNavigate(),location=useLocation(),{user,epoch,loading}=useAuth();
  const problem=useApiData(`/api/problems/${number}`),catalog=useApiData('/api/languages');
  const [language,setLanguage]=useState(''),[codes,setCodes]=useState({}),[error,setError]=useState(''),[busy,setBusy]=useState(false);
  const [submission,setSubmission]=useState(null),flight=useRef(false),guard=useMutationGuard(number,epoch);
  const drafts=useProblemDrafts({problem:problem.data,number,user,loading,epoch});
  const trail=problemTrail(location,number),owner=loading?'':draftOwner(user);
  const [guestDraft, setGuestDraft] = useState(null);
  const [panel, setPanel] = useState('statement'), [returnNotice, setReturnNotice] = useState('');
  const returnHandled = useRef(false), returnFocus = useRef(null);

  function applyGuestDraft(saved, useGuest) {
    for (const [id, source] of Object.entries(saved.codes)) {
      if (!useGuest && saved.conflicts?.includes(id)) continue;
      setCodes(previous => ({...previous, [id]:source}));
      drafts.change(id, source);
    }
    drafts.flush();
    finishGuestDraftReturn();
    setGuestDraft(null);
    setReturnNotice(useGuest ? '로그인 전 작성한 풀이를 이어갑니다.' : '겹치는 언어는 기존 계정 풀이를 유지했습니다.');
  }

  useEffect(() => {
    if (!drafts.ready || returnHandled.current) return;
    const saved = returningGuestDraft(location.search, problem.data, owner);
    if (!saved) return;
    returnHandled.current = true;
    setLanguage(saved.language);
    const conflicts = Object.keys(saved.codes).filter(id => Object.hasOwn(drafts.codes, id) && drafts.codes[id] !== saved.codes[id]);
    setPanel(conflicts.length ? 'code' : saved.panel);
    if (conflicts.length) setGuestDraft({...saved, conflicts});
    else if (Object.keys(saved.codes).length) applyGuestDraft(saved, true);
    else {
      finishGuestDraftReturn();
      setReturnNotice('로그인했습니다. 이어서 문제를 풀어보세요.');
    }
  }, [drafts.ready, location.search, problem.data, owner]);

  useEffect(() => {
    if (guestDraft || returnNotice) {
      returnFocus.current?.focus({preventScroll:true});
      returnFocus.current?.scrollIntoView?.({block:'center', behavior:'instant'});
    }
  }, [guestDraft, returnNotice, panel]);
  const back = gid ? `/groups/${gid}` : trail.from;
  const backLabel = gid ? '그룹으로' : trail.fromChapter ? '챕터 목록' : '문제 목록';
  const problemReturn = gid ? location.pathname + location.search : problemUrl(number, trail.origin);
  const neighbor = useApiData(!gid && problem.data?.canLinkInForum && !trail.next
    ? neighborRequest(number, trail.from, trail.byChapter) : null);
  const nextLink = trail.next ? problemUrl(trail.next, trail.from)
    : neighborDestination(neighbor.data, trail.from, trail.byChapter);
  useEffect(() => {
    if (problem.data && !gid) rememberProblem(owner, number, trail.origin);
  }, [problem.data, gid, owner, number, trail.origin]);
  useEffect(()=>{setCodes({});setLanguage('');setError('');setBusy(false);setSubmission(null);},[number,epoch]);
  useEffect(()=>{if(problem.data)setLanguage(old=>preferredLanguage(problem.data.languages||[],old));},[problem.data]);
  const allowed=(catalog.data||[]).filter(l=>problem.data?.languages?.includes(l.id));
  // 미작성 언어만 공개 시작 코드를 사용합니다. 빈 문자열도 사용자가 쓴 초안이므로
  // 지운 코드를 자동으로 되살리거나 언어 변경 시 다른 언어의 풀이를 덮지 않습니다.
  const code=Object.prototype.hasOwnProperty.call(codes,language)?codes[language]:Object.prototype.hasOwnProperty.call(drafts.codes,language)?drafts.codes[language]:starterCode(problem.data,language);
  const changeCode=value=>{setCodes(previous=>({...previous,[language]:value}));drafts.change(language,value);};
  function prepareLogin(from, options) {
    if (loading) { setError('로그인 정보를 확인 중입니다. 잠시 후 다시 시도해 주세요.'); return null; }
    if (user || !problem.data || !language) return {from};
    drafts.flush();
    const pendingCodes = {...drafts.codes, ...codes};
    const saved = markGuestDraft({
      from, problem:problem.data, language,
      panel:options?.panel ?? (Object.keys(pendingCodes).length ? 'code' : panel), codes:pendingCodes,
    });
    if (saved) return {from:saved};
    if (Object.keys(pendingCodes).length && !window.confirm('작성한 코드를 보관하지 못했습니다. 먼저 코드를 복사해 주세요. 저장하지 않고 로그인 화면으로 이동할까요?')) return null;
    return {from};
  }
  useLoginPreparation(location.pathname, prepareLogin);
  function requestLogin() {
    const state = prepareLogin(location.pathname + location.search + location.hash, {panel:'code'});
    if (state) navigate('/login', {state});
  }
  async function submit(showSubmissionResult){
    if(busy||flight.current)return;
    const current=guard();setError('');
    if(!user){
      requestLogin();
      return;
    }
    showSubmissionResult();
    if(!code.trim()){setError('풀이 코드를 입력하세요.');return;}
    if(sourceBytes(code)>65536){setError('코드는 UTF-8 64 KiB 이하여야 합니다.');return;}
    const payload=Object.freeze({problemNumber:Number(number),language,sourceCode:code});
    rememberLanguage(language);flight.current=true;setBusy(true);setSubmission(null);
    try {
      const id=await api('/api/submissions','POST',payload);
      if(!isSubmissionId(id))throw new ProtocolError(undefined,{requestMayHaveCompleted:true});
      if(current())setSubmission({id,recovered:false});
    } catch(failure) {
      if(!current()||failure.stale)return;
      if(failure.requestMayHaveCompleted===true) {
        try {
          const id=await api('/api/submissions/recover','POST',payload);
          if(!current())return;
          if(isSubmissionId(id)) {
            setSubmission({id,recovered:true});
            return;
          }
        } catch {
          // 확인할 수 없으면 원래 접수 오류를 표시합니다.
        }
      }
      if(current()){setError(failure.message);setBusy(false);}
    }
    finally{flight.current=false;}
  }
  const p=problem.data;
  const submissionResult=<>
    {error&&<p className="cw-status-message error" role="alert">{error}</p>}
    {submission && <SubmissionFeedback dark={dark} id={submission.id} recovered={submission.recovered}
      onPendingChange={setBusy}
      nextAction={!gid && <Link className="cw-btn primary" to={nextLink || back} state={trail.state}>
        {nextLink ? '다음 문제 풀기' : trail.fromChapter ? '챕터 목록' : '목록에서 다음 문제 찾기'}
      </Link>}/>}
    {!submission&&!error&&<p className="cw-hint cw-test-empty" role={busy?'status':undefined}>
      {busy?'코드를 제출하고 있습니다…':'제출한 코드의 채점 결과가 여기에 표시됩니다.'}
    </p>}
  </>;
  return <main className={`cw-page pd-page ${dark?'dark':'light'}`}><div className="cw-wrap">
    <header className="cw-head">
      <div>
        <p className="cw-eyebrow">PROBLEM / {number}</p>
        <h1 className="cw-title">{p ? `${number}. ${p.problem_title}` : problem.error ? '문제를 불러오지 못했어요' : '문제 불러오는 중…'}</h1>
        <ProblemAttribution problem={p} showReward/>
      </div>
      <div className="cw-head-actions">
        <Link className="cw-btn" to={back} state={!gid && !trail.fromChapter && trail.origin ? {focusProblem:number} : undefined}>{backLabel}</Link>
        {user && p && <Link className="cw-btn" to={`/issues?problem=${number}`}
          state={{problemReturn, problemState: trail.state}}>문제 오류 신고</Link>}
        {!gid && p?.canLinkInForum && <Link className="cw-btn" to={problemQuestionsUrl(number, trail.origin)} state={trail.state}>
          이 문제의 질문{p.questionCount != null && ` (${p.questionCount})`}
        </Link>}
        {p && !gid && nextLink && <Link className="cw-btn" to={nextLink} state={trail.state}>다음 문제</Link>}
        {neighbor.error && <button type="button" className="cw-btn" onClick={neighbor.reload}>다음 문제 다시 찾기</button>}
      </div>
    </header>
    {(problem.error||catalog.error)&&<div className="cw-card"><p className="cw-status-message error" role="alert">{problem.error||catalog.error}</p><button type="button" className="cw-btn" onClick={()=>{if(problem.error)problem.reload();if(catalog.error)catalog.reload();}}>다시 시도</button></div>}
    {/* 언어가 정해지기 전에 편집하면 언어 키가 없는 초안이 생길 수 있어 준비 후에만 엽니다. */}
    {p&&language&&<ProblemWorkspace activePanel={panel} onPanelChange={setPanel} statement={<ProblemStatement problem={p} language={language}>
      {user && !gid && p.hintsAvailable && <StudyAssist kind="hints" id={number}/>}
    </ProblemStatement>}><div className="pd-side">
      <TestRunPanel problem={p} number={number} language={language} code={code} disabled={busy||Boolean(guestDraft)||loading} onLoginRequired={requestLogin} submissionResult={submissionResult}
        renderSubmitAction={({testing,showSubmissionResult})=><button className="cw-btn primary" type="button"
          disabled={busy||testing||loading||Boolean(guestDraft)||!language||!code.trim()} onClick={()=>submit(showSubmissionResult)}>
          {busy?'채점 중…':user?'제출 및 채점':'로그인 후 제출'}
        </button>}
        renderLayout={({actions,panel:resultPanel})=><>
      <section className="cw-card pd-workspace">
        {guestDraft && <div className="pd-guest-draft" ref={returnFocus} tabIndex={-1} role="region" aria-label="이어갈 풀이 선택">
          <p>로그인 전 풀이와 이 브라우저에 저장된 계정 풀이가 달라요.</p>
          <p className="cw-hint">겹치는 언어 · {guestDraft.conflicts.map(id => allowed.find(item => item.id === id)?.label || id).join(', ')}. 어느 풀이를 이어갈까요?</p>
          <div className="pd-guest-actions">
            <button type="button" className="cw-btn primary" onClick={() => applyGuestDraft(guestDraft, true)}>로그인 전 풀이 이어쓰기</button>
            <button type="button" className="cw-btn" onClick={() => applyGuestDraft(guestDraft, false)}>기존 계정 풀이 사용</button>
          </div>
        </div>}
        {!guestDraft && returnNotice && panel === 'code' && <p className="cw-hint pd-return-notice" ref={returnFocus} tabIndex={-1} role="status">{returnNotice}</p>}
        <div className="pd-toolbar"><label className="pd-lang">언어<select id="pd-lang" name="language" className="cw-select" value={language} disabled={busy||Boolean(guestDraft)} onChange={event=>{setLanguage(event.target.value);rememberLanguage(event.target.value);}}>{allowed.map(item=><option value={item.id} key={item.id}>{item.label}</option>)}</select></label>{actions}</div>
        <CodeEditor value={code} onChange={changeCode} language={language} fileName={FILE_NAMES[language]} disabled={busy||Boolean(guestDraft)} id="source"/>
        <p className="cw-hint" role="status">{({pending:'초안 저장 중…',saved:'이 브라우저에 초안을 저장했습니다.',restored:'이 브라우저의 저장 초안을 복원했습니다.',reset:'현재 언어의 저장 초안을 삭제했습니다.',storage:'브라우저 저장소를 사용할 수 없어 자동 저장하지 못했습니다. 코드를 별도로 복사해 주세요.',size:'64 KiB를 초과해 현재 변경은 저장되지 않았습니다. 마지막으로 저장한 초안은 유지됩니다.'})[drafts.status]||(!drafts.enabled?'인증 정보 확인 중에는 자동 저장을 기다립니다.':'')}</p>
      </section>
      <section className="cw-card pd-result">{resultPanel}</section>
        </>}/>
    </div></ProblemWorkspace>}
  </div></main>;
}
export default function ProblemDetail(props){const params=useParams(),{epoch,user,loading}=useAuth();return <DetailPage key={`${params.id??params.number}:${params.gid??''}:${epoch}:${loading?'loading':draftOwner(user)||'unverified'}`} {...props}/>;}
