// SPDX-License-Identifier: GPL-3.0-or-later
// Extract and execute the actual owned-RAF and shared-element update code.
// This is deterministic scheduling evidence, not a browser/layout result.
const fs=require('node:fs'),assert=require('node:assert/strict');
const js=fs.readFileSync('site/room.js','utf8');
const start=js.indexOf('  const liveTweens = new Set()'),end=js.indexOf('  // Modal focus',start);
assert(start>=0&&end>start);
let time=0,id=0,frames=new Map(),listeners=new Map(),transitions=[],written=[];
global.HTMLInputElement=class{constructor(){this.type='range';this._value=45;}get value(){return this._value}set value(v){written.push([time,v]);this._value=+v;}oninput(){}}
const html={classList:{names:new Set(),add(n){this.names.add(n)},remove(n){this.names.delete(n)}}}
const fakeDoc={addEventListener(t,fn){listeners.set(t,fn)},startViewTransition(update){
 let finish;const op={update,ready:Promise.resolve(),updateCallbackDone:Promise.resolve(),finished:new Promise(r=>finish=r),skipTransition(){finish()}};
 transitions.push(op);return op;
}};
const code=new Function('document','html','clamp','seen','performance','requestAnimationFrame','cancelAnimationFrame',
 'let quiet=false;'+js.slice(start,end)+'\nreturn {demonstrate,stopDemo,carry,stopCarry,takeSlider,liveTweens,demos,setQuiet:()=>{quiet=true;[...demos.keys()].forEach(i=>stopDemo(i,true));[...liveTweens].forEach(s=>s(true));stopCarry(true)}}');
const h=code(fakeDoc,html,(n,a=0,b=1)=>Math.min(b,Math.max(a,n)),()=>true,{now:()=>time},fn=>{frames.set(++id,fn);return id},i=>frames.delete(i));
function tick(t){time=t;const pending=[...frames.values()];frames.clear();pending.forEach(fn=>fn(t))}
(async()=>{
 const a=new HTMLInputElement();h.demonstrate(a,82,1250,420);tick(16);tick(200);tick(419);assert.equal(a.value,45);assert.equal(written.length,0);
 tick(520);assert(a.value>45&&a.value<82);
 h.stopDemo(a,true);assert.equal(a.value,45);h.demonstrate(a,82,1250,420);tick(800);tick(2000);assert.equal(a.value,45);assert.equal(frames.size,0);
 const b=new HTMLInputElement();h.demonstrate(b,82,1250,420);tick(2420);tick(2500);h.takeSlider({target:b});b.value=71;tick(3000);tick(4000);assert.equal(b.value,71);
 const c=new HTMLInputElement();h.takeSlider({target:c});h.demonstrate(c,82,1250,420);assert.equal(frames.size,0);
 const node=()=>({style:{},isConnected:true});let a1=0,b1=0,c1=0;const from=node(),to=node(),other=node();
 h.carry('print',from,to,()=>a1++);h.carry('pack',from,other,()=>b1++);
 await transitions[0].update();await transitions[1].update();assert.equal(a1,0);assert.equal(b1,1);assert.equal(other.style.viewTransitionName,'pack');
 h.carry('print',other,to,()=>c1++);h.setQuiet();await transitions[2].update();
 assert.equal(c1,1);assert(!html.classList.names.has('carrying'));assert.notEqual(to.style.viewTransitionName,'print');
 console.log('Actual extracted source: true delay / rapid scene supersession / one demo / user ownership / stale transition callback / quiet settles one DOM action — all passed');
})().catch(e=>{console.error(e);process.exitCode=1})
