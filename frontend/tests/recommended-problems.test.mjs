import test from 'node:test';
import assert from 'node:assert/strict';
import {createRequire} from 'node:module';
import {build} from 'esbuild';
import {JSDOM} from 'jsdom';

const require=createRequire(import.meta.url);
const dom=new JSDOM('<!doctype html><html><head></head><body></body></html>',{url:'http://localhost:8080/'});
Object.defineProperty(globalThis,'navigator',{value:dom.window.navigator,configurable:true});
for(const name of ['window','document','HTMLElement','Event','MutationObserver'])globalThis[name]=dom.window[name];
globalThis.IS_REACT_ACT_ENVIRONMENT=true;
const React=require('react'),{render,cleanup,fireEvent}=require('@testing-library/react'),{MemoryRouter}=require('react-router-dom');

// 서버 호출과 로그인 상태만 대체하고 컴포넌트·모델 유틸은 실제 소스를 번들해 검증합니다.
async function load(entry){
  const result=await build({entryPoints:[entry],bundle:true,write:false,platform:'node',format:'cjs',packages:'external',jsx:'automatic',loader:{'.css':'empty'},plugins:[{name:'recommendation-contracts',setup(builder){
    builder.onResolve({filter:/\/context\/AuthContext(?:\.jsx)?$/},()=>({path:'auth',namespace:'fixture'}));
    builder.onResolve({filter:/\/lib\/api(?:\.js)?$/},()=>({path:'api',namespace:'fixture'}));
    builder.onLoad({filter:/.*/,namespace:'fixture'},args=>({contents:args.path==='auth'
      ?'export const useAuth=()=>({user:{username:"tester"},epoch:globalThis.__epoch});'
      :'export const isStale=error=>error?.stale===true||error?.name==="AbortError";export const api=(...args)=>globalThis.__api(...args);'}));
  }}]});
  const module={exports:{}};new Function('require','module','exports',result.outputFiles[0].text)(require,module,module.exports);
  return module.exports.default;
}
const RecommendedProblems=await load('src/components/RecommendedProblems.jsx');
const Dashboard=await load('src/pages/Dashboard.jsx');

const PATH='/api/recommendations/problems?limit=5';
const payload=(overrides={})=>({
  model:{source:'TRAINED',trainingSamples:1200,trainedAt:'2026-12-17T00:00:00Z'},
  items:[
    {number:1101,title:'두 수의 합',rankType:'SKILLED',rankInt:5,tags:['구현','수학'],solveProbability:0.654},
    {number:1102,title:'배열 뒤집기',rankType:'SKILLED',rankInt:4,tags:[],solveProbability:0.5},
  ],...overrides});
const mount=(Component=RecommendedProblems)=>render(React.createElement(MemoryRouter,null,React.createElement(Component,{dark:false})));
const deferred=()=>{let resolve,reject;const promise=new Promise((ok,fail)=>{resolve=ok;reject=fail;});return {promise,resolve,reject};};

test.beforeEach(()=>{globalThis.__epoch=0;});
test.afterEach(()=>cleanup());
test.after(()=>dom.window.close());

test('recommended problems show a loading status, then links with rank, tags and the predicted pass rate',async()=>{
  const pending=deferred(),calls=[];
  globalThis.__api=(path,method,body,options)=>{calls.push({path,method,body,signal:options?.signal});return pending.promise;};
  const view=mount();
  assert.equal((await view.findByRole('status')).textContent,'추천 문제를 계산하고 있습니다…');
  assert.equal(view.container.querySelector('section').getAttribute('aria-busy'),'true');
  pending.resolve(payload());
  const list=await view.findByRole('list');
  assert.deepEqual(calls.map(call=>[call.path,call.method,call.body]),[[PATH,'GET',null]]);
  const links=[...list.querySelectorAll('a')];
  assert.deepEqual(links.map(link=>link.getAttribute('href')),['/problems/1101','/problems/1102']);
  assert.match(links[0].textContent,/두 수의 합/);assert.match(links[0].textContent,/구현 · 수학/);
  assert.equal(links[0].querySelector('.cw-badge').textContent,'SKILLED 5');
  assert.equal(links[0].querySelector('[aria-label="예상 정답률 65%"]').textContent.includes('65%'),true);
  assert.equal(links[1].querySelector('.rp-name small'),null,'태그가 없으면 빈 줄을 만들지 않습니다.');
  assert.equal(view.queryByRole('status'),null);
  assert.equal(view.container.querySelector('section').getAttribute('aria-busy'),'false');
  assert.match(view.container.querySelector('.rp-note').textContent,/풀이 기록 1,200건으로 학습한 모델/);
});

test('a model without enough history is described as the default rule, not as a trained model',async()=>{
  globalThis.__api=async()=>payload({model:{source:'PRIOR',trainingSamples:12,trainedAt:'2026-12-17T00:00:00Z'}});
  const view=mount();await view.findByRole('list');
  const note=view.container.querySelector('.rp-note').textContent;
  assert.match(note,/기본 규칙/);assert.doesNotMatch(note,/학습한 모델/);
});

test('an empty recommendation list explains itself instead of rendering an empty list',async()=>{
  globalThis.__api=async()=>payload({items:[]});
  const view=mount();
  assert.match((await view.findByText(/추천할 수 있는 문제가 없습니다/)).textContent,/모두 해결/);
  assert.equal(view.queryByRole('list'),null);
});

test('a failed request shows the server message and retries on demand',async()=>{
  let attempts=0;
  globalThis.__api=async()=>{attempts++;if(attempts===1)throw Object.assign(new Error('서버가 바쁩니다.'),{status:503});return payload();};
  const view=mount();
  const alert=await view.findByRole('alert');
  assert.match(alert.textContent,/서버가 바쁩니다\./);
  fireEvent.click(view.getByRole('button',{name:'다시 시도'}));
  await view.findByRole('list');
  assert.equal(attempts,2);assert.equal(view.queryByRole('alert'),null);
});

test('a malformed response is rejected and unusable items are dropped rather than rendered',async()=>{
  globalThis.__api=async()=>[];
  let view=mount();
  assert.equal((await view.findByRole('alert')).textContent.includes('추천 결과를 확인할 수 없습니다.'),true);
  cleanup();
  globalThis.__api=async()=>payload({items:[
    {number:1101,title:'정상',rankType:'SKILLED',rankInt:5,tags:['구현',7,null],solveProbability:0.5},
    {number:0,title:'번호 없음',rankType:'SKILLED',rankInt:5,tags:[],solveProbability:0.5},
    {number:1103,title:'  ',rankType:'SKILLED',rankInt:5,tags:[],solveProbability:0.5},
    {number:1104,title:'확률 초과',rankType:'SKILLED',rankInt:5,tags:[],solveProbability:1.5},
    {number:1105,title:'확률 없음',rankType:'SKILLED',rankInt:5,tags:[]},
    {number:'1106',title:'문자열 번호',rankType:'SKILLED',rankInt:5,tags:[],solveProbability:0.5},
  ]});
  view=mount();
  const list=await view.findByRole('list');
  assert.deepEqual([...list.querySelectorAll('a')].map(link=>link.getAttribute('href')),['/problems/1101']);
  assert.match(list.textContent,/구현/);assert.doesNotMatch(list.textContent,/7|null/);
});

test('unmounting or switching accounts aborts the previous request and ignores its late answer',async()=>{
  const first=deferred(),second=deferred(),signals=[];
  globalThis.__api=(path,method,body,options)=>{signals.push(options.signal);return signals.length===1?first.promise:second.promise;};
  const view=mount();
  await view.findByRole('status');assert.equal(signals.length,1);
  globalThis.__epoch=1;
  view.rerender(React.createElement(MemoryRouter,null,React.createElement(RecommendedProblems,{dark:false})));
  await view.findByRole('status');
  assert.equal(signals.length,2);assert.equal(signals[0].aborted,true);assert.equal(signals[1].aborted,false);
  first.resolve(payload({items:[{number:9999,title:'이전 계정의 추천',rankType:'SKILLED',rankInt:5,tags:[],solveProbability:0.5}]}));
  second.resolve(payload());
  const list=await view.findByRole('list');
  assert.equal(list.textContent.includes('이전 계정의 추천'),false);
  view.unmount();assert.equal(signals[1].aborted,true);
});

test('the dashboard shows the recommendations after the summary without changing its other cards',async()=>{
  globalThis.__api=async path=>{
    if(path==='/api/me')return {solved_count:3,submit_count:4,solvedProblems:[]};
    if(path===PATH)return payload();
    return [];
  };
  const view=mount(Dashboard);
  const heading=await view.findByRole('heading',{name:/AI 추천 문제/});
  const sections=[...view.container.querySelectorAll('main section, main .db-two')];
  const stats=sections.findIndex(node=>node.classList.contains('db-stats')),recommended=sections.findIndex(node=>node.contains(heading)),groups=sections.findIndex(node=>node.classList.contains('db-two'));
  assert.ok(stats>=0&&recommended>stats&&groups>recommended,'요약 다음, 그룹 카드 앞에 놓입니다.');
  assert.ok(view.getByRole('link',{name:'프로필에서 더 보기'}));
  assert.ok(await view.findByRole('link',{name:/두 수의 합/}));
});
