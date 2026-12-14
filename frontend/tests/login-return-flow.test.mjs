import test from 'node:test';
import assert from 'node:assert/strict';
import {createRequire} from 'node:module';
import {build} from 'esbuild';
import {JSDOM} from 'jsdom';
import {installEditorDom, editorValue, setEditorValue} from './editor-dom.mjs';
import {draftContext, loadProblemDrafts, saveProblemDraft} from '../src/lib/problemDraftCache.js';

const dom = new JSDOM('<!doctype html><html><body></body></html>', {url:'http://localhost:5174/'});
for (const key of ['window','document','HTMLElement','Event','InputEvent','KeyboardEvent','MutationObserver','FormData']) globalThis[key] = dom.window[key];
Object.defineProperty(globalThis,'navigator',{value:dom.window.navigator,configurable:true});
installEditorDom(dom.window);
HTMLElement.prototype.scrollIntoView = function() {};
window.scrollBy = () => {};
globalThis.IS_REACT_ACT_ENVIRONMENT = true;
const require = createRequire(import.meta.url), React = require('react');
window.CobwebCodeEditor = require('../../src/main/resources/static/code-editor.js');
const {render,fireEvent,waitFor,cleanup,act} = require('@testing-library/react');
const {MemoryRouter,Routes,Route,useLocation,useNavigate} = require('react-router-dom');
const bundle = await build({
  stdin:{contents:"export {default as Page} from './src/pages/ProblemDetail.jsx';export {default as Header} from './src/components/Header.jsx';export {LoginReturnProvider} from './src/context/LoginReturnContext.jsx';export {default as Login} from './src/pages/Login.jsx';export {default as Signup} from './src/pages/Signup.jsx';export {default as PasswordReset} from './src/pages/PasswordReset.jsx';export {default as Callback} from './src/pages/OAuthCallBack.jsx';",resolveDir:process.cwd(),loader:'jsx'},
  bundle:true,write:false,platform:'node',format:'cjs',packages:'external',jsx:'automatic',loader:{'.css':'empty'},
  define:{'import.meta.env.BASE_URL':'"/"'},
  plugins:[{name:'login-fixture',setup(builder){
    builder.onResolve({filter:/(?:^|\/)api(?:\.js)?$/},()=>({path:'api',namespace:'fixture'}));
    builder.onResolve({filter:/\/context\/AuthContext(?:\.jsx)?$/},()=>({path:'auth',namespace:'fixture'}));
    builder.onResolve({filter:/oauthTransport(?:\.js)?$/},()=>({path:'oauth',namespace:'fixture'}));
    builder.onLoad({filter:/.*/,namespace:'fixture'},args=>({contents:args.path==='api'
      ? 'export const api=(...args)=>globalThis.__flowApi(...args);export const getSessionEpoch=()=>globalThis.__flowAuth.epoch;export const isStale=()=>false;export const waitForSessionCookies=async()=>{};'
      : args.path==='oauth' ? 'export const navigateOAuth=url=>{globalThis.__flowOAuth=url;};'
      : 'export const useAuth=()=>globalThis.__flowAuth;'}));
  }}],
});
const module={exports:{}};
new Function('require','module','exports',bundle.outputFiles[0].text)(require,module,module.exports);
const {Page,Header,LoginReturnProvider,Login,Signup,PasswordReset,Callback}=module.exports;
const problem = {problem_number:1000,problem_title:'로그인 복귀',execution_mode:'STDIN',languages:['PYTHON','JAVASCRIPT'],description:'설명',
  examples:[{input_text:'1',output_text:'1'}]};
const scope=owner=>({owner,number:1000,context:draftContext(problem)});
const original='/problems/1000?from=%2Fproblems%3Fpage%3D3#source';
const area=view=>view.getByRole('textbox',{name:'풀이 코드'});
const theme={dark:true,setDark(){}};
let calls, location, navigate;
function Observer(){location=useLocation();navigate=useNavigate();return null;}
function mount(entry=original) {
  return render(React.createElement(MemoryRouter,{initialEntries:[entry]},
    React.createElement(LoginReturnProvider,null,
      React.createElement(Observer),React.createElement(Routes,null,
        React.createElement(Route,{path:'/problems/:id',element:React.createElement(React.Fragment,null,React.createElement(Header,theme),React.createElement(Page,theme))}),
        React.createElement(Route,{path:'/login',element:React.createElement(Login,theme)}),
        React.createElement(Route,{path:'/signup',element:React.createElement(Signup,theme)}),
        React.createElement(Route,{path:'/password-reset',element:React.createElement(PasswordReset,theme)}),
        React.createElement(Route,{path:'/oauth/callback',element:React.createElement(Callback,theme)}),
        React.createElement(Route,{path:'/dashboard',element:React.createElement('p',null,'내 활동')})))));
}
function acceptLogin() {globalThis.__flowAuth={...globalThis.__flowAuth,user:{id:1,username:'alice'},epoch:globalThis.__flowAuth.epoch+1};return true;}
async function signIn(view) {
  fireEvent.change(await view.findByLabelText('아이디'),{target:{value:'alice'}});
  fireEvent.click(view.getByRole('button',{name:'다음',exact:true}));
  fireEvent.change(view.getByLabelText('비밀번호'),{target:{value:'test-password'}});
  await act(async()=>{fireEvent.click(view.getByRole('button',{name:'로그인',exact:true}));});
}
async function write(view, code='guest-latest') {
  await waitFor(()=>area(view));
  fireEvent.click(view.getByRole('button',{name:'코드 작성',exact:true}));
  act(()=>setEditorValue(area(view),code));
}
test.beforeEach(()=>{
  cleanup();window.localStorage.clear();window.sessionStorage.clear();calls=[];
  globalThis.__flowOAuth=null;
  globalThis.__flowAuth={user:null,epoch:0,loading:false,permissions:{},sessionNotice:'',login:async()=>acceptLogin()};
  globalThis.__flowApi=async(path,method='GET')=>{
    calls.push([path,method]);
    if(path==='/api/languages')return [{id:'PYTHON',label:'Python'},{id:'JAVASCRIPT',label:'JavaScript'}];
    if(path==='/api/problems/1000')return problem;
    if(/\/api\/auth\/oauth\/.+\/authorize-url/.test(path))return {authorizeUrl:'https://provider.invalid/authorize'};
    throw Error('Unexpected request '+path);
  };
});
test.afterEach(()=>cleanup());
test.after(()=>dom.window.close());

for(const entry of ['header','test','submit']) test(entry+' login restores the latest edits, selected language and mobile code panel without executing anything',async()=>{
  const view=mount();await write(view,'python-before-login');
  fireEvent.change(view.getByRole('combobox',{name:'언어'}),{target:{value:'JAVASCRIPT'}});
  act(()=>setEditorValue(area(view),'javascript-latest'));
  fireEvent.click(entry==='header'?view.getByRole('link',{name:'로그인',exact:true}):view.getByRole('button',{name:entry==='test'?'로그인 후 테스트':'로그인 후 제출'}));
  await view.findByLabelText('아이디');
  const from=location.state.from,url=new URL(from,'https://cobweb.invalid');
  assert.equal(url.searchParams.get('from'),'/problems?page=3');assert.equal(url.hash,'#source');
  assert.doesNotMatch(from,/javascript-latest|python-before-login/);
  // Simulate another tab editing the guest cache. This tab's login snapshot must win.
  saveProblemDraft(scope('guest'),'JAVASCRIPT','other-tab-change');
  await signIn(view);
  await waitFor(()=>assert.equal(editorValue(area(view)),'javascript-latest'));
  assert.equal(view.getByRole('combobox',{name:'언어'}).value,'JAVASCRIPT');
  assert.ok(view.container.querySelector('.panel-code'));
  assert.equal(view.queryByRole('region',{name:'이어갈 풀이 선택'}),null);
  assert.equal(document.activeElement,view.getByText('로그인 전 작성한 풀이를 이어갑니다.'));
  fireEvent.change(view.getByRole('combobox',{name:'언어'}),{target:{value:'PYTHON'}});
  assert.equal(editorValue(area(view)),'python-before-login');
  assert.deepEqual(loadProblemDrafts(scope('user:1'),problem.languages).codes,{PYTHON:'python-before-login',JAVASCRIPT:'javascript-latest'});
  assert.equal(calls.some(([,method])=>method==='POST'),false);
  assert.equal(window.sessionStorage.getItem('cobweb.guest-draft-return.v1'),null);
});

for(const useGuest of [true,false]) test('different account drafts wait for a focused choice, use guest = '+useGuest,async()=>{
  saveProblemDraft(scope('user:1'),'PYTHON','account-python');
  const view=mount();await write(view,'guest-python');
  fireEvent.change(view.getByRole('combobox',{name:'언어'}),{target:{value:'JAVASCRIPT'}});
  act(()=>setEditorValue(area(view),'new-javascript'));
  fireEvent.click(view.getByRole('button',{name:'로그인 후 제출'}));await signIn(view);
  const prompt=await view.findByRole('region',{name:'이어갈 풀이 선택'});
  assert.equal(document.activeElement,prompt);assert.ok(view.container.querySelector('.panel-code'));
  assert.equal(view.getByRole('button',{name:'제출 및 채점'}).disabled,true);
  assert.equal(loadProblemDrafts(scope('user:1'),problem.languages).codes.PYTHON,'account-python');
  assert.equal(loadProblemDrafts(scope('guest'),problem.languages).codes.PYTHON,'guest-python');
  fireEvent.click(view.getByRole('button',{name:useGuest?'로그인 전 풀이 이어쓰기':'기존 계정 풀이 사용'}));
  await waitFor(()=>assert.equal(view.queryByRole('region',{name:'이어갈 풀이 선택'}),null));
  assert.equal(editorValue(area(view)),'new-javascript');
  fireEvent.change(view.getByRole('combobox',{name:'언어'}),{target:{value:'PYTHON'}});
  assert.equal(editorValue(area(view)),useGuest?'guest-python':'account-python');
  assert.equal(loadProblemDrafts(scope('guest'),problem.languages).codes.PYTHON,'guest-python');
  assert.equal(calls.some(([,method])=>method==='POST'),false);
});

test('identical and deliberately empty drafts restore without a false conflict',async()=>{
  saveProblemDraft(scope('user:1'),'PYTHON','');
  const view=mount();await write(view,'');
  fireEvent.click(view.getByRole('link',{name:'로그인',exact:true}));
  await signIn(view);
  await waitFor(()=>assert.equal(editorValue(area(view)),''));
  assert.equal(view.queryByRole('region',{name:'이어갈 풀이 선택'}),null);
  assert.equal(loadProblemDrafts(scope('user:1'),problem.languages).codes.PYTHON,'');
});

test('a failed login can retry without dropping the original destination or source',async()=>{
  let attempts=0;
  globalThis.__flowAuth.login=async()=>{if(++attempts===1)throw Error('비밀번호를 확인해 주세요.');return acceptLogin();};
  const view=mount();await write(view);
  fireEvent.click(view.getByRole('button',{name:'로그인 후 테스트'}));await signIn(view);
  await view.findByRole('alert');assert.equal(location.pathname,'/login');
  fireEvent.click(view.getByRole('button',{name:'로그인',exact:true}));
  await waitFor(()=>assert.equal(editorValue(area(view)),'guest-latest'));
});

test('back from login keeps the latest guest code before the autosave debounce',async()=>{
  const view=mount();await write(view);
  fireEvent.click(view.getByRole('link',{name:'로그인',exact:true}));
  await view.findByLabelText('아이디');
  act(()=>navigate(-1));
  await waitFor(()=>assert.equal(editorValue(area(view)),'guest-latest'));
  assert.equal(globalThis.__flowAuth.user,null);
});

test('signup and password recovery detours retain the same problem snapshot',async()=>{
  const view=mount();await write(view);
  fireEvent.click(view.getByRole('link',{name:'가입',exact:true}));
  await view.findByRole('heading',{name:'회원가입'});
  fireEvent.click(view.getByRole('link',{name:/계정이 있으신가요/}));
  fireEvent.click(await view.findByRole('link',{name:'비밀번호 찾기'}));
  fireEvent.click(view.getByRole('link',{name:'로그인으로 돌아가기'}));
  await signIn(view);
  await waitFor(()=>assert.equal(editorValue(area(view)),'guest-latest'));
});

for(const provider of ['Google','GitHub','네이버']) test(provider+' callback restores the originating tab after a full page return',async()=>{
  const view=mount();await write(view);
  fireEvent.click(view.getByRole('link',{name:'로그인',exact:true}));
  fireEvent.click(await view.findByRole('button',{name:provider+' 로그인'}));
  await waitFor(()=>assert.equal(globalThis.__flowOAuth,'https://provider.invalid/authorize'));
  view.unmount();acceptLogin();
  const returned=mount('/oauth/callback');
  await waitFor(()=>assert.equal(editorValue(area(returned)),'guest-latest'));
  assert.ok(returned.container.querySelector('.panel-code'));
  assert.equal(window.sessionStorage.getItem('cobweb.oauth.return'),null);
  assert.equal(calls.some(([,method])=>method==='POST'),false);
});

test('a header login without edits retains the selected language and statement panel',async()=>{
  const view=mount();await waitFor(()=>area(view));
  fireEvent.change(view.getByRole('combobox',{name:'언어'}),{target:{value:'JAVASCRIPT'}});
  fireEvent.click(view.getByRole('link',{name:'로그인',exact:true}));await signIn(view);
  await waitFor(()=>assert.equal(view.getByRole('combobox',{name:'언어'}).value,'JAVASCRIPT'));
  assert.ok(view.container.querySelector('.panel-statement'));
});

test('a denied problem response after login never reveals the saved guest source',async()=>{
  const view=mount();await write(view);
  fireEvent.click(view.getByRole('link',{name:'로그인',exact:true}));
  const api=globalThis.__flowApi;
  globalThis.__flowApi=(path,...args)=>path==='/api/problems/1000'?Promise.reject(Object.assign(Error('접근 권한이 없습니다.'),{status:403})):api(path,...args);
  await signIn(view);await view.findByRole('alert');
  assert.equal(view.queryByRole('textbox',{name:'풀이 코드'}),null);
  assert.doesNotMatch(view.container.textContent,/guest-latest/);
});

test('storage failure asks before leaving and cancellation preserves the live editor',async()=>{
  const view=mount();await write(view);
  const descriptor=Object.getOwnPropertyDescriptor(window,'sessionStorage'),confirm=window.confirm;
  Object.defineProperty(window,'sessionStorage',{configurable:true,get(){throw Error('quota');}});
  let confirmations=0;window.confirm=()=>{confirmations++;return false;};
  try {
    fireEvent.click(view.getByRole('link',{name:'로그인',exact:true}));
    assert.equal(confirmations,1);assert.equal(location.pathname,'/problems/1000');
    assert.equal(editorValue(area(view)),'guest-latest');
  } finally {Object.defineProperty(window,'sessionStorage',descriptor);window.confirm=confirm;}
});

test('direct login without an origin still opens My Activity',async()=>{
  const view=mount('/login');await signIn(view);await view.findByText('내 활동');
  assert.equal(location.pathname,'/dashboard');
});
