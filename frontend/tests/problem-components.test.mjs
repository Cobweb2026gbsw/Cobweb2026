import test from 'node:test';
import assert from 'node:assert/strict';
import {createRequire} from 'node:module';
import path from 'node:path';
import {fileURLToPath} from 'node:url';
import {readFileSync} from 'node:fs';
import {build} from 'esbuild';
import {JSDOM} from 'jsdom';
import {installEditorDom,editorValue,setEditorValue,selectEditor} from './editor-dom.mjs';
import {NetworkError} from '../src/lib/errors.js';
const require=createRequire(import.meta.url),root=path.resolve(path.dirname(fileURLToPath(import.meta.url)),'..');
const dom=new JSDOM('<!doctype html><html><body></body></html>',{url:'http://localhost:8080/'});
dom.window.scrollTo=()=>{};
Object.defineProperty(globalThis,'navigator',{value:dom.window.navigator,configurable:true});
for(const key of ['window','document','HTMLElement','Event','InputEvent','KeyboardEvent','MutationObserver'])globalThis[key]=dom.window[key];
installEditorDom(dom.window);
globalThis.IS_REACT_ACT_ENVIRONMENT=true;
const React=require('react'),{render,fireEvent,waitFor,cleanup,act}=require('@testing-library/react'),{MemoryRouter,Routes,Route,useLocation,useNavigate}=require('react-router-dom');
window.CobwebCodeEditor=require('../../src/main/resources/static/code-editor.js');
const modules=new Map();
async function component(name){
  if(modules.has(name))return modules.get(name);
  const result=await build({entryPoints:[path.join(root,'src',name)],bundle:true,write:false,platform:'node',format:'cjs',packages:'external',jsx:'automatic',loader:{'.css':'empty'},plugins:[{name:'test-contracts',setup(builder){
    builder.onResolve({filter:/(?:^|\/)api(?:\.js)?$/},()=>({path:'api',namespace:'contract'}));
    builder.onResolve({filter:/\/context\/AuthContext(?:\.jsx)?$/},()=>({path:'auth',namespace:'contract'}));
    builder.onLoad({filter:/.*/,namespace:'contract'},args=>({contents:args.path==='api'?'export const api=(...args)=>globalThis.__problemApi(...args); export const getSessionEpoch=()=>globalThis.__problemSession;':'export const useAuth=()=>globalThis.__problemAuth;'}));
  }}]});
  const module={exports:{}};new Function('require','module','exports',result.outputFiles[0].text)(require,module,module.exports);modules.set(name,module.exports.default);return module.exports.default;
}
const tick=()=>new Promise(resolve=>setTimeout(resolve,0));
function reset(){cleanup();window.localStorage.clear();globalThis.__problemSession=0;globalThis.__problemAuth={epoch:0,user:{username:'alice'},permissions:{canCreate:true,canManage:true}};}
function route(Page,url='/problems/1000',pattern='/problems/:id'){
  return React.createElement(MemoryRouter,{initialEntries:[url],future:{v7_startTransition:true,v7_relativeSplatPath:true}},React.createElement(Routes,null,React.createElement(Route,{path:pattern,element:React.createElement(Page,{dark:true})}),React.createElement(Route,{path:'/submissions/:id',element:React.createElement('p',null,'real-result-route')})));
}

test('controlled editor uses four spaces, Enter indentation, ShiftTab outdent and Esc focus escape',async()=>{
  reset();const Editor=await component('components/CodeEditor.jsx');
  function Harness(){const [value,setValue]=React.useState('def sol():');return React.createElement(Editor,{value,onChange:setValue,language:'PYTHON'});}
  const view=render(React.createElement(Harness)),area=view.getByRole('textbox');act(()=>selectEditor(area,editorValue(area).length));
  fireEvent.keyDown(area,{key:'Enter'});assert.equal(editorValue(area),'def sol():\n    ');
  fireEvent.keyDown(area,{key:'Tab'});assert.equal(editorValue(area),'def sol():\n        ');
  fireEvent.keyDown(area,{key:'Tab',shiftKey:true});assert.equal(editorValue(area),'def sol():\n    ');
  fireEvent.keyDown(area,{key:'Escape'});assert.equal(fireEvent.keyDown(area,{key:'Tab'}),true);assert.equal(editorValue(area),'def sol():\n    ');
  fireEvent.keyDown(area,{key:'Enter',isComposing:true,keyCode:229});assert.equal(editorValue(area),'def sol():\n    ');cleanup();
});

test('contest capture protection can remove the explicit copy action',async()=>{
  reset();const Editor=await component('components/CodeEditor.jsx');const view=render(React.createElement(Editor,{value:'private answer',onChange:()=>{},allowCopy:false}));
  assert.equal(view.queryByRole('button',{name:'코드 복사'})===null,true);assert.equal(view.getByRole('textbox').hasAttribute('allowcopy'),false);cleanup();
});

test('problem statement shows persisted tags and only safe HTTP/HTTPS source links',async()=>{
  reset();const Statement=await component('components/ProblemStatement.jsx');const view=render(React.createElement(Statement,{problem:{tags:['BFS','<script>literal</script>'],sourceName:'공식 출처',sourceUrl:'https://example.com/problems/1000'}}));
  const link=view.getByRole('link',{name:'공식 출처'});assert.equal(link.href,'https://example.com/problems/1000');assert.equal(link.target,'_blank');assert.equal(link.rel,'noopener noreferrer');assert.equal(view.getByRole('list',{name:'문제 태그'}).children.length,2);assert.equal(view.container.querySelector('script')===null,true);
  view.rerender(React.createElement(Statement,{problem:{sourceUrl:'http://example.com/source'}}));assert.equal(view.getByRole('link',{name:'http://example.com/source'}).href,'http://example.com/source');
  for(const sourceUrl of ['javascript:alert(1)','data:text/html,<script>alert(1)</script>','//example.com/source','https://user:secret@example.com/source','https://example.com/\nsource']){
    view.rerender(React.createElement(Statement,{problem:{sourceName:'출처 이름은 보존',sourceUrl}}));assert.equal(view.queryByRole('link')===null,true);assert.match(view.container.textContent,/출처 이름은 보존/);
  }
  cleanup();
});

test('problem content is a labelled keyboard-scrollable panel with independently bounded height',async()=>{
  reset();const Statement=await component('components/ProblemStatement.jsx'),css=readFileSync(new URL('../src/components/ProblemStatement.css',import.meta.url),'utf8');
  const view=render(React.createElement('div',null,React.createElement('style',null,css),React.createElement(Statement,{problem:{description:'문제 본문',inputDescription:'입력 안내',outputDescription:'출력 안내',constraints:'제한 안내',tags:['탐색']}})));
  const panel=view.getByRole('article',{name:'문제 설명 스크롤 영역'});assert.equal(panel.tabIndex,0);act(()=>panel.focus());assert.equal(document.activeElement,panel);
  const style=window.getComputedStyle(panel);assert.equal(style.overflow,'auto');assert.equal(style.overscrollBehaviorY,'contain');assert.equal(style.scrollbarGutter,'stable');assert.match(style.height,/clamp/);
  // jsdom의 CSS 산술 직렬화는 calc를 포함한 clamp를 재배열하므로 정확한 경계는 원본 규칙으로 검사합니다.
  assert.match(css,/height:\s*clamp\(600px,\s*calc\(100dvh \+ 240px\),\s*1200px\)/);
  for(const text of ['문제 본문','입력 안내','출력 안내','제한 안내','탐색'])assert.ok(panel.textContent.includes(text));
  assert.match(css,/@media\s*\(max-width:\s*1100px\)/);assert.match(css,/65dvh/);cleanup();
});

test('problem detail uses requested real problem and posts exact submission DTO',async()=>{
  reset();const Page=await component('pages/ProblemDetail.jsx'),calls=[];
  globalThis.__problemApi=async(path,method='GET',body)=>{calls.push({path,method,body});if(path==='/api/languages')return [{id:'PYTHON',label:'Python',modes:['STDIN','FUNCTION']},{id:'DART',label:'Dart',modes:['STDIN','FUNCTION']}];if(path==='/api/submissions')return 77;if(path==='/api/submissions/77')return {id:77,status:'ACCEPTED',score:100,cases:[{status:'ACCEPTED',execution_time_ms:1}]};return {problem_number:10828,problem_title:'실제 스택 문제',description:'본문',execution_mode:'STDIN',rank_type:'ELITE',rank_int:5,time_limit_ms:1000,memory_limit_mb:256,languages:['PYTHON','DART'],examples:[]};};
  const view=render(route(Page,'/problems/10828'));await waitFor(()=>view.getByRole('heading',{name:'10828. 실제 스택 문제'}));
  assert.ok(calls.some(c=>c.path==='/api/problems/10828'));assert.equal(view.getByLabelText('언어').options.length,2);
  const testButton=view.getByRole('button',{name:'테스트 및 실행'}),submitButton=view.getByRole('button',{name:'제출 및 채점'});
  assert.equal(testButton.parentElement,submitButton.parentElement);assert.equal(testButton.parentElement.firstElementChild,testButton);assert.equal(submitButton.parentElement.lastElementChild,submitButton);
  assert.doesNotMatch(view.container.textContent,/작성 코드는 이 브라우저에 계정·문제·언어별로 최대 30일|UTF-8 · Spaces: 4|함수 반환값을 채점합니다/);
  act(()=>setEditorValue(view.getByRole('textbox',{name:'풀이 코드'}),'print(1)'));fireEvent.click(view.getByRole('button',{name:'제출 및 채점'}));await waitFor(()=>view.getByText('정답입니다. 해결 완료로 기록되었습니다.'));
  assert.equal(view.queryByText('real-result-route'),null);assert.equal(editorValue(view.getByRole('textbox',{name:'풀이 코드'})),'print(1)');assert.ok(view.getByRole('heading',{name:'10828. 실제 스택 문제'}));
  assert.deepEqual(calls.find(c=>c.path==='/api/submissions'),{path:'/api/submissions',method:'POST',body:{problemNumber:10828,language:'PYTHON',sourceCode:'print(1)'}});cleanup();
});

const submittedCode='print("같은 코드")  \n';

test('accepted submissions follow the active chapter through its last problem and back to the same chapter', async () => {
  reset();
  const Steps = await component('pages/Steps.jsx');
  const Detail = await component('pages/ProblemDetail.jsx');
  const rows = Array.from({length:5}, (_,i) => ({
    problem_number:1446+i, problem_title:'복합 최적화 연습 '+(i+1), reward_points:300,
    rank_type:'ABSOLUTE', rank_int:i===4?1:2, execution_mode:'STDIN', languages:['PYTHON'], examples:[],
    canLinkInForum:true,
  }));
  const submitted = [];
  globalThis.__problemApi = async (path,method,body) => {
    if (path === '/api/problems/chapter?level=6&chapter=4') return rows;
    if (path === '/api/languages') return [{id:'PYTHON',label:'Python',modes:['STDIN']}];
    if (path === '/api/problems/next?number=1449&chapter=true') return {number:1450,page:0};
    if (path === '/api/problems/next?number=1450&chapter=true') return null;
    if (path === '/api/submissions' && method === 'POST') { submitted.push(body.problemNumber); return submitted.length; }
    if (/^\/api\/submissions\/[12]$/.test(path)) return {status:'ACCEPTED',score:100,cases:[]};
    const problem = rows.find(p => path === '/api/problems/'+p.problem_number);
    assert.ok(problem, path);
    return problem;
  };
  const view = render(React.createElement(MemoryRouter, {initialEntries:['/steps?chapter=6-4']},
    React.createElement(Routes, null,
      React.createElement(Route, {path:'/steps',element:React.createElement(Steps)}),
      React.createElement(Route, {path:'/problems/:id',element:React.createElement(Detail)}))));
  fireEvent.click(await view.findByRole('link',{name:/1449 복합 최적화 연습 4/}));
  assert.equal((await view.findByRole('link',{name:'다음 문제',exact:true})).getAttribute('href'),'/problems/1450?from=%2Fsteps%3Fchapter%3D6-4');
  const questions = new URL(view.getByRole('link',{name:/이 문제의 질문/}).href);
  assert.equal(questions.searchParams.get('list'), '/steps?chapter=6-4');
  for (const number of [1449,1450]) {
    await view.findByRole('heading',{name:new RegExp('^'+number+'\\.')});
    const editor = await view.findByRole('textbox',{name:'풀이 코드'});
    act(() => setEditorValue(editor, 'print(1)'));
    fireEvent.click(view.getByRole('button',{name:'제출 및 채점'}));
    await view.findByText('정답입니다. 해결 완료로 기록되었습니다.');
    const feedback = view.getByRole('region',{name:'채점 결과'});
    const action = feedback.querySelector('a');
    assert.equal(action.getAttribute('href'),number === 1449 ? '/problems/1450?from=%2Fsteps%3Fchapter%3D6-4' : '/steps?chapter=6-4');
    assert.equal(action.textContent,number === 1449 ? '다음 문제 풀기' : '챕터 목록');
    fireEvent.click(action);
  }
  await view.findByRole('link',{name:/1450 복합 최적화 연습 5/});
  assert.equal(view.getByRole('button',{name:/6-4 · 복합 최적화/}).getAttribute('aria-expanded'),'true');
  assert.deepEqual(submitted,[1449,1450]);
  cleanup();
});
const uncertainPost=()=>new NetworkError({requestMayHaveCompleted:true});
async function submitFixture(handleSubmission){
  reset();
  const Page=await component('pages/ProblemDetail.jsx'),calls=[];
  globalThis.__problemApi=(path,method='GET',body)=>{
    calls.push({path,method,body});
    if(path==='/api/languages')return Promise.resolve([{id:'PYTHON',label:'Python',modes:['STDIN']}]);
    if(path==='/api/problems/1000')return Promise.resolve({
      problem_number:1000,problem_title:'제출 확인 문제',description:'본문',
      execution_mode:'STDIN',languages:['PYTHON'],examples:[],
    });
    return handleSubmission(path,method,body);
  };
  const view=render(route(Page));
  const editor=await view.findByRole('textbox',{name:'풀이 코드'});
  act(()=>setEditorValue(editor,submittedCode));
  await act(async()=>{
    fireEvent.click(view.getByRole('button',{name:'제출 및 채점'}));
    await tick();
  });
  return {Page,view,calls};
}

test('uncertain submission uses the exact verified record in the judge tab and never posts a second submission',async()=>{
  const {view,calls}=await submitFixture(async path=>{
    if(path==='/api/submissions')throw uncertainPost();
    if(path==='/api/submissions/recover')return 42;
    if(path==='/api/submissions/42')return {id:42,status:'ACCEPTED',score:100,reusedFromSubmissionId:31,cases:[]};
    throw Error('unexpected '+path);
  });
  const recorded=await view.findByRole('heading',{name:'제출 #42'});
  await view.findByText('정답입니다. 해결 완료로 기록되었습니다.');
  assert.equal(recorded.closest('[role=tabpanel]').hidden,false);
  assert.equal(view.getByRole('tab',{name:'채점 결과'}).getAttribute('aria-selected'),'true');
  assert.ok(view.getByText('이미 제출한 코드입니다. 기존 제출 기록을 표시합니다.'));
  assert.equal(view.queryByText(/기존 판정을 불러왔습니다/),null);
  assert.equal(view.queryByRole('alert'),null);
  const mutations=calls.filter(call=>call.method==='POST');
  assert.deepEqual(mutations.map(call=>call.path),['/api/submissions','/api/submissions/recover']);
  assert.equal(mutations[0].body,mutations[1].body);
  assert.ok(Object.isFrozen(mutations[0].body));
  assert.deepEqual(mutations[0].body,{problemNumber:1000,language:'PYTHON',sourceCode:submittedCode});
  cleanup();
});

test('no exact record or failed recovery keeps the original receipt uncertainty without claiming a duplicate',async()=>{
  for(const recovered of [async()=>null,async()=>{throw new NetworkError();}]){
    const {view,calls}=await submitFixture(async path=>{
      if(path==='/api/submissions')throw uncertainPost();
      if(path==='/api/submissions/recover')return recovered();
      throw Error('unexpected '+path);
    });
    assert.equal((await view.findByRole('alert')).textContent,uncertainPost().message);
    assert.equal(view.queryByText(/이미 제출한 코드/),null);
    assert.equal(view.getByRole('button',{name:'제출 및 채점'}).disabled,false);
    assert.deepEqual(calls.filter(call=>call.method==='POST').map(call=>call.path),['/api/submissions','/api/submissions/recover']);
    assert.equal(calls.some(call=>call.path.startsWith('/api/submissions/')&&call.method==='GET'),false);
    cleanup();
  }
});

test('malformed accepted receipt is verified with recovery, but a definite rejection is not',async()=>{
  let result=await submitFixture(async path=>{
    if(path==='/api/submissions')return {unexpected:'invalid ID'};
    if(path==='/api/submissions/recover')return 43;
    if(path==='/api/submissions/43')return {id:43,status:'WRONG_ANSWER',score:0,cases:[]};
    throw Error('unexpected '+path);
  });
  await result.view.findByText('이미 제출한 코드입니다. 기존 제출 기록을 표시합니다.');
  await result.view.findByText('오답');
  assert.equal(result.calls.filter(call=>call.path==='/api/submissions/recover').length,1);
  cleanup();
  result=await submitFixture(async()=>{throw new Error('공개된 문제만 제출할 수 있습니다.');});
  assert.equal((await result.view.findByRole('alert')).textContent,'공개된 문제만 제출할 수 있습니다.');
  assert.deepEqual(result.calls.filter(call=>call.method==='POST').map(call=>call.path),['/api/submissions']);
  cleanup();
});

test('a receipt recovered after an account switch cannot fetch or show the former submission',async()=>{
  let finishRecovery;
  const {Page,view,calls}=await submitFixture(async path=>{
    if(path==='/api/submissions')throw uncertainPost();
    if(path==='/api/submissions/recover')return new Promise(resolve=>{finishRecovery=resolve;});
    throw Error('unexpected '+path);
  });
  await waitFor(()=>assert.equal(typeof finishRecovery,'function'));
  globalThis.__problemSession=1;
  globalThis.__problemAuth={...globalThis.__problemAuth,epoch:1,user:{username:'bob'}};
  view.rerender(route(Page));
  await act(async()=>{finishRecovery(44);await tick();});
  assert.equal(view.queryByText(/이미 제출한 코드/),null);
  assert.equal(calls.some(call=>call.path==='/api/submissions/44'),false);
  assert.equal(view.getByRole('tab',{name:'테스트 케이스'}).getAttribute('aria-selected'),'true');
  cleanup();
});

test('late problem response is aborted/ignored and cannot enter a new route',async()=>{
  reset();const Page=await component('pages/ProblemDetail.jsx');let resolveOld;
  globalThis.__problemApi=path=>path==='/api/languages'?Promise.resolve([{id:'PYTHON',label:'Python',modes:['STDIN']}]) : new Promise(resolve=>{resolveOld=resolve;});
  const view=render(route(Page,'/problems/1000'));await act(tick);view.unmount();
  await act(async()=>{resolveOld({problem_number:1000,problem_title:'늦은 비공개 자료',languages:['PYTHON'],examples:[]});await tick();});
  assert.doesNotMatch(document.body.textContent,/늦은 비공개 자료/);cleanup();
});

test('result without source permission renders the system error without requesting private code',async()=>{
  reset();const Page=await component('pages/SubmissionResult.jsx'),calls=[];
  globalThis.__problemApi=async path=>{calls.push(path);return {id:42,status:'SYSTEM_ERROR',language:'DART',score:0,canReadOwnSource:false,cases:[{status:'SYSTEM_ERROR',execution_time_ms:0}]};};
  const view=render(React.createElement(MemoryRouter,{initialEntries:['/submissions/42'],future:{v7_startTransition:true,v7_relativeSplatPath:true}},React.createElement(Routes,null,React.createElement(Route,{path:'/submissions/:id',element:React.createElement(Page,{dark:true})}))));
  await waitFor(()=>view.getByRole('heading',{name:'시스템 오류'}));
  assert.equal(view.queryByRole('region',{name:'제출 #42 코드'}),null);
  assert.deepEqual(calls,['/api/submissions/42']);
  assert.doesNotMatch(view.container.textContent,/정답입니다|상위 18%|gcc 12/);cleanup();
});

test('new problem saves a real draft DTO without requiring invented score settings',async()=>{
  reset();const Page=await component('pages/ProblemEditor.jsx'),calls=[];
  const catalog=[{id:'PYTHON',label:'Python',modes:['STDIN','FUNCTION']},{id:'SQL',label:'SQL',modes:['SQL']},{id:'UMJUNSIK',label:'엄랭',modes:['STDIN']}];
  globalThis.__problemApi=async(path,method='GET',body)=>{calls.push({path,method,body});if(path==='/api/languages')return catalog;if(path==='/api/groups/mine')return [];if(path==='/api/problems'&&method==='POST')return 2001;throw Error('unexpected '+path);};
  const view=render(React.createElement(MemoryRouter,{initialEntries:['/problems/new'],future:{v7_startTransition:true,v7_relativeSplatPath:true}},React.createElement(Routes,null,React.createElement(Route,{path:'/problems/new',element:React.createElement(Page,{dark:true})}),React.createElement(Route,{path:'/problems/:id/edit',element:React.createElement('p',null,'saved-edit-route')}))));
  await waitFor(()=>view.getByRole('checkbox',{name:'엄랭'}));fireEvent.change(view.getByLabelText('문제 제목'),{target:{value:'실제 새 문제'}});fireEvent.change(view.getByLabelText('문제 설명 · Markdown'),{target:{value:'**본문**'}});
  fireEvent.click(view.getByRole('button',{name:'초안 저장'}));await waitFor(()=>view.getByText('saved-edit-route'));
  const body=calls.find(call=>call.path==='/api/problems'&&call.method==='POST').body;
  assert.equal(body.title,'실제 새 문제');assert.deepEqual(body.languages,['PYTHON','UMJUNSIK']);assert.deepEqual(body.tests,[{input:'',expected:''}]);assert.equal(body.compare,undefined);assert.equal(body.scoring,undefined);assert.deepEqual(body.referenceSolutions,[]);cleanup();
});

test('author starter rows are public, unique and removed together with deselected languages',async()=>{
  reset();const Page=await component('pages/ProblemEditor.jsx'),calls=[];
  const catalog=[{id:'PYTHON',label:'Python',modes:['STDIN','FUNCTION']},{id:'JAVASCRIPT',label:'JavaScript',modes:['STDIN','FUNCTION']}];
  globalThis.__problemApi=async(path,method='GET',body)=>{calls.push({path,method,body});if(path==='/api/languages')return catalog;if(path==='/api/groups/mine')return [];if(path==='/api/problems'&&method==='POST')return 2001;throw Error('unexpected '+path);};
  const view=render(React.createElement(MemoryRouter,{initialEntries:['/problems/new']},React.createElement(Routes,null,React.createElement(Route,{path:'/problems/new',element:React.createElement(Page,{dark:true})}),React.createElement(Route,{path:'/problems/:id/edit',element:React.createElement('p',null,'starter-saved')}))));
  await waitFor(()=>view.getByRole('checkbox',{name:'JavaScript'}));
  fireEvent.change(view.getByLabelText('문제 제목'),{target:{value:'공개 시작 코드 문제'}});fireEvent.change(view.getByLabelText('문제 설명 · Markdown'),{target:{value:'본문'}});
  fireEvent.click(view.getByRole('button',{name:'시작 코드 추가'}));
  const python=view.getByRole('textbox',{name:'공개 시작 코드 1'}),source='def sol(x: int, y: int):\n    pass\n';
  assert.match(editorValue(python),/import sys/);act(()=>setEditorValue(python,source));
  fireEvent.click(view.getByRole('button',{name:'시작 코드 추가'}));assert.equal(view.getByRole('button',{name:'시작 코드 추가'}).disabled,true);
  assert.equal(view.getByLabelText('시작 코드 1 언어').value,'PYTHON');assert.equal(view.getByLabelText('시작 코드 2 언어').value,'JAVASCRIPT');
  assert.equal(view.getByLabelText('시작 코드 1 언어').options.length,1);assert.match(view.container.textContent,/비공개 정답 코드나 테스트를 넣지 마세요/);
  fireEvent.click(view.getByRole('checkbox',{name:'JavaScript'}));assert.equal(view.queryByRole('textbox',{name:'공개 시작 코드 2'})===null,true);
  assert.equal(editorValue(view.getByRole('textbox',{name:'공개 시작 코드 1'})),source);
  fireEvent.click(view.getByRole('button',{name:'초안 저장'}));await waitFor(()=>view.getByText('starter-saved'));
  const body=calls.find(call=>call.path==='/api/problems'&&call.method==='POST').body;
  assert.deepEqual(body.starterCodes,[{language:'PYTHON',sourceCode:source}]);assert.deepEqual(body.referenceSolutions,[]);cleanup();
});

test('author explicitly creates the current FUNCTION ABI default but does not send read-only ABI metadata',async()=>{
  reset();const Page=await component('pages/ProblemEditor.jsx'),calls=[];
  const catalog=[{id:'PYTHON',label:'Python',modes:['STDIN','FUNCTION']},{id:'UMJUNSIK',label:'엄랭',modes:['STDIN']}];
  globalThis.__problemApi=async(path,method='GET',body)=>{calls.push({path,method,body});if(path==='/api/languages')return catalog;if(path==='/api/groups/mine')return [];if(path==='/api/problems'&&method==='POST')return 2001;throw Error('unexpected '+path);};
  const view=render(React.createElement(MemoryRouter,{initialEntries:['/problems/new']},React.createElement(Routes,null,React.createElement(Route,{path:'/problems/new',element:React.createElement(Page,{dark:true})}),React.createElement(Route,{path:'/problems/:id/edit',element:React.createElement('p',null,'function-starter-saved')}))));
  await waitFor(()=>view.getByRole('checkbox',{name:'엄랭'}));fireEvent.change(view.getByLabelText('실행 형식'),{target:{value:'FUNCTION'}});
  fireEvent.change(view.getByLabelText('문제 제목'),{target:{value:'함수 기본형 문제'}});fireEvent.change(view.getByLabelText('문제 설명 · Markdown'),{target:{value:'본문'}});
  fireEvent.click(view.getByRole('button',{name:'시작 코드 추가'}));
  assert.match(editorValue(view.getByRole('textbox',{name:'공개 시작 코드 1'})),/def sol\(matrix: list\[list\[int\]\], target: tuple\[int, int\]\)/);
  assert.equal(view.queryByRole('checkbox',{name:'엄랭'})===null,true);
  fireEvent.click(view.getByRole('button',{name:'초안 저장'}));await waitFor(()=>view.getByText('function-starter-saved'));
  const body=calls.find(call=>call.path==='/api/problems'&&call.method==='POST').body;
  assert.equal(body.executionMode,'FUNCTION');assert.equal(body.starterCodes.length,1);assert.equal(body.functionAbi,undefined);cleanup();
});

test('editable ordinary draft can change requested publication scope without changing its group',async()=>{
  reset();const Page=await component('pages/ProblemEditor.jsx'),calls=[];
  const starterCodes=[{language:'PYTHON',sourceCode:'def sol(x: int, y: int):\n    pass\n'}];
  globalThis.__problemApi=async(path,method='GET',body)=>{calls.push({path,method,body});if(path==='/api/languages')return [{id:'PYTHON',label:'Python',modes:['STDIN','FUNCTION']}];if(path==='/api/groups/mine')return [];if(method==='PUT')return null;return {number:2001,title:'초안',description:'본문',rankType:'INITIATE',rankInt:5,timeLimitMs:1000,memoryLimitMb:256,executionMode:'STDIN',visibility:'PUBLIC',currentVisibility:'PRIVATE',status:'DRAFT',groupId:null,canEdit:true,usedInContest:false,languages:['PYTHON'],examples:[],tests:[],tags:[],referenceSolutions:[],starterCodes};};
  const view=render(React.createElement(MemoryRouter,{initialEntries:['/problems/2001/edit']},React.createElement(Routes,null,React.createElement(Route,{path:'/problems/:id/edit',element:React.createElement(Page,{dark:true,mode:'edit'})}))));
  await waitFor(()=>assert.equal(view.getByLabelText('문제 제목').value,'초안'));
  const scope=view.getByLabelText('공개 범위');assert.equal(scope.disabled,false);fireEvent.change(scope,{target:{value:'PRIVATE'}});fireEvent.click(view.getByRole('button',{name:'초안 저장'}));
  await waitFor(()=>assert.ok(calls.some(call=>call.method==='PUT')));const payload=calls.find(call=>call.method==='PUT').body;assert.equal(payload.visibility,'PRIVATE');assert.equal(payload.groupId,null);assert.equal(payload.canEdit,undefined);assert.deepEqual(payload.starterCodes,starterCodes);cleanup();
});

function EditorHistory({Page}){
  const location=useLocation(),navigate=useNavigate();
  return React.createElement(React.Fragment,null,
    React.createElement('pre',{'data-testid':'history-state'},JSON.stringify(location.state)),
    React.createElement('button',{onClick:()=>navigate(-1)},'history-back'),React.createElement('button',{onClick:()=>navigate(1)},'history-forward'),
    React.createElement(Routes,null,React.createElement(Route,{path:'/problems/:id/edit',element:React.createElement(Page,{dark:true,mode:'edit'})}),React.createElement(Route,{path:'/problems/new',element:React.createElement(Page,{dark:true})})));
}
const cloneSource=()=>({number:1000,title:'그룹 원본',description:'비공개 그룹 본문',rankType:'ELITE',rankInt:5,timeLimitMs:1000,memoryLimitMb:256,executionMode:'STDIN',visibility:'GROUP',currentVisibility:'GROUP',status:'PUBLISHED',groupId:7,canEdit:false,usedInContest:true,languages:['PYTHON'],examples:[],tests:[{input:'private-test-input',expected:'private-test-answer'}],tags:['그룹'],referenceSolutions:[{language:'PYTHON',fileName:'main.py',sourceCode:'private-reference-source'}]});
function cloneApiSupport(path){if(path==='/api/languages')return [{id:'PYTHON',label:'Python',modes:['STDIN','FUNCTION']}];if(path==='/api/groups/mine')return [{id:7,groupName:'원본 그룹',permissions:['CREATE_PROBLEMS']}];return null;}

test('clone history stores only its source number and rechecks permission on account and back/forward navigation',async()=>{
  reset();const Page=await component('pages/ProblemEditor.jsx'),calls=[];
  globalThis.__problemApi=async path=>{const support=cloneApiSupport(path);if(support)return support;calls.push({path,epoch:globalThis.__problemSession});if(globalThis.__problemSession!==0)throw Error('원본 접근 권한이 없습니다.');return cloneSource();};
  const tree=()=>React.createElement(MemoryRouter,{initialEntries:['/problems/1000/edit']},React.createElement(EditorHistory,{Page}));
  const view=render(tree());await waitFor(()=>view.getByRole('button',{name:'새 문제로 복제'}));fireEvent.click(view.getByRole('button',{name:'새 문제로 복제'}));
  await waitFor(()=>assert.equal(view.getByLabelText('문제 제목').value,'그룹 원본 복제'));
  assert.deepEqual(JSON.parse(view.getByTestId('history-state').textContent),{cloneNumber:1000});assert.equal(calls.filter(call=>call.path==='/api/problems/1000/edit').length,2);
  assert.equal(view.getByLabelText('그룹 문제로 추가').value,'7');assert.equal(view.getByLabelText('공개 범위').value,'GROUP');assert.equal(editorValue(view.getByLabelText('정답 코드 1')),'private-reference-source');
  globalThis.__problemSession=1;globalThis.__problemAuth={...globalThis.__problemAuth,epoch:1,user:{username:'bob'}};view.rerender(tree());
  await waitFor(()=>view.getByRole('alert'));assert.match(view.getByRole('alert').textContent,/원본 접근 권한/);assert.equal(view.queryByLabelText('문제 제목')===null,true);
  fireEvent.click(view.getByRole('button',{name:'history-back'}));await waitFor(()=>assert.ok(calls.filter(call=>call.epoch===1).length>=2));
  fireEvent.click(view.getByRole('button',{name:'history-forward'}));await waitFor(()=>assert.ok(calls.filter(call=>call.epoch===1).length>=3));
  assert.deepEqual(JSON.parse(view.getByTestId('history-state').textContent),{cloneNumber:1000});assert.doesNotMatch(view.container.textContent,/비공개 그룹 본문|private-test-input|private-test-answer|private-reference-source/);cleanup();
});

test('legacy clone payload is removed from history and cannot bypass a fresh denied source read',async()=>{
  reset();const Page=await component('pages/ProblemEditor.jsx');
  globalThis.__problemApi=async path=>{const support=cloneApiSupport(path);if(support)return support;throw Error('원본 접근 거부');};
  const view=render(React.createElement(MemoryRouter,{initialEntries:[{pathname:'/problems/new',state:{clone:cloneSource()}}]},React.createElement(EditorHistory,{Page})));
  await waitFor(()=>assert.deepEqual(JSON.parse(view.getByTestId('history-state').textContent),{cloneNumber:1000}));await waitFor(()=>view.getByRole('alert'));
  assert.doesNotMatch(view.container.textContent,/비공개 그룹 본문|private-test-input|private-test-answer|private-reference-source/);assert.equal(view.queryByLabelText('문제 제목')===null,true);cleanup();
});

test('late clone source from the previous account is discarded after the session epoch changes',async()=>{
  reset();const Page=await component('pages/ProblemEditor.jsx');let resolveOld;
  globalThis.__problemApi=path=>{const support=cloneApiSupport(path);if(support)return Promise.resolve(support);if(globalThis.__problemSession===0)return new Promise(resolve=>{resolveOld=resolve;});return Promise.reject(Error('새 계정 접근 거부'));};
  const tree=()=>React.createElement(MemoryRouter,{initialEntries:[{pathname:'/problems/new',state:{cloneNumber:1000}}]},React.createElement(EditorHistory,{Page}));
  const view=render(tree());await waitFor(()=>assert.equal(typeof resolveOld,'function'));
  globalThis.__problemSession=1;globalThis.__problemAuth={...globalThis.__problemAuth,epoch:1,user:{username:'bob'}};view.rerender(tree());await waitFor(()=>view.getByRole('alert'));
  await act(async()=>{resolveOld(cloneSource());await tick();});assert.equal(view.queryByLabelText('문제 제목')===null,true);assert.doesNotMatch(view.container.textContent,/비공개 그룹 본문|private-reference-source/);cleanup();
});

test('opening admin problem is read-only and cannot archive a contest-used question',async()=>{
  reset();const Page=await component('pages/ProblemReview.jsx'),calls=[];
  globalThis.__problemApi=async(path,method='GET',body)=>{calls.push({path,method,body});if(path.startsWith('/api/admin/problems?'))return [{problem_number:1000,problem_title:'시험 사용 문제',status:'PUBLISHED',visibility:'PUBLIC',author_username:'author'}];return {number:1000,title:'시험 사용 문제',status:'PUBLISHED',currentVisibility:'PUBLIC',usedInContest:true,canEdit:false,languages:['PYTHON'],tests:[{input:'private-input',expected:'private-answer'}],referenceSolutions:[],examples:[]};};
  const view=render(React.createElement(MemoryRouter,{initialEntries:['/admin/review'],future:{v7_startTransition:true,v7_relativeSplatPath:true}},React.createElement(Page,{dark:true})));
  await waitFor(()=>view.getByRole('button',{name:/#1000/}));fireEvent.click(view.getByRole('button',{name:/#1000/}));await waitFor(()=>view.getByText(/시험에 사용된 원본입니다/));
  assert.equal(view.queryByRole('link',{name:'편집기로 불러오기'})===null,true);assert.ok(calls.every(call=>call.method==='GET'));cleanup();
});

test('late admin mutation cannot replace a newly selected problem',async()=>{
  reset();const Page=await component('pages/ProblemReview.jsx');let release;
  const detail=number=>({number,title:`문제 ${number} 상세`,status:'PUBLISHED',currentVisibility:'PUBLIC',usedInContest:false,canEdit:false,languages:['PYTHON'],tests:[],referenceSolutions:[],examples:[]});
  globalThis.__problemApi=async(path,method='GET')=>{if(method==='PATCH')return new Promise(resolve=>{release=resolve;});if(path.startsWith('/api/admin/problems?'))return [1000,1001].map(number=>({problem_number:number,problem_title:`문제 ${number}`,status:'PUBLISHED',visibility:'PUBLIC'}));return detail(Number(path.split('/').at(-1)));};
  const view=render(React.createElement(MemoryRouter,{initialEntries:['/admin/review'],future:{v7_startTransition:true,v7_relativeSplatPath:true}},React.createElement(Page,{dark:true})));
  await waitFor(()=>view.getByRole('button',{name:/#1000/}));fireEvent.click(view.getByRole('button',{name:/#1000/}));await waitFor(()=>view.getByRole('heading',{name:'문제 1000 상세'}));fireEvent.click(view.getByRole('button',{name:'비공개로 전환'}));
  fireEvent.click(view.getByRole('button',{name:/#1001/}));await waitFor(()=>view.getByRole('heading',{name:'문제 1001 상세'}));await act(async()=>{release(null);await tick();});
  assert.ok(view.getByRole('heading',{name:'문제 1001 상세'}));assert.equal(view.queryByRole('heading',{name:'문제 1000 상세'})===null,true);assert.equal(view.getByRole('button',{name:'비공개로 전환'}).disabled,false);cleanup();
});

test('public practice reveals its three hints in order after a single explicit request', async () => {
  reset();
  const Page = await component('pages/ProblemDetail.jsx');
  const hints = ['데이터의 범위를 먼저 살펴보세요.', '반복되는 구간을 찾아보세요.', '구간 합의 차이를 비교하세요.'];
  const requests = [];
  globalThis.__problemApi = async (path, method, body) => {
    if (path === '/api/languages') return [{id:'PYTHON', label:'Python', modes:['STDIN']}];
    if (path === '/api/problems/1000') return {problem_number:1000,problem_title:'합 구하기',execution_mode:'STDIN',languages:['PYTHON'],examples:[],hintsAvailable:true};
    if (path.endsWith('/hints')) {requests.push({path,method,body});return {hints};}
    throw Error('unexpected ' + path);
  };
  const view = render(route(Page));
  const first = await view.findByRole('button', {name:'AI 힌트 보기'});
  assert.equal(requests.length, 0);
  fireEvent.click(first);
  await view.findByText(hints[0]);
  assert.equal(view.queryByText(hints[1]), null);
  fireEvent.click(view.getByRole('button', {name:'다음 힌트 보기 (2/3)'}));
  assert.ok(view.getByText(hints[1]));
  fireEvent.click(view.getByRole('button', {name:'다음 힌트 보기 (3/3)'}));
  assert.ok(view.getByText(hints[2]));
  fireEvent.click(view.getByRole('button', {name:'힌트 접기'}));
  assert.equal(view.queryByText(hints[0]), null);
  assert.deepEqual(requests,[{path:'/api/problems/1000/hints',method:'POST',body:null}]);
  cleanup();
  const group = render(route(Page, '/groups/2/problems/1000', '/groups/:gid/problems/:number'));
  await group.findByRole('textbox', {name:'풀이 코드'});
  assert.equal(group.queryByRole('button', {name:'AI 힌트 보기'}), null);
  cleanup();
});
