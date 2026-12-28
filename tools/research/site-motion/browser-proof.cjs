const {chromium}=require('playwright-core'),assert=require('node:assert/strict'),fs=require('node:fs');
const BASE=process.env.ARGENTROOM_SITE_URL||'http://127.0.0.1:18752';
const OUT=process.env.ARGENTROOM_SITE_PROOF_OUT||__dirname;fs.mkdirSync(OUT,{recursive:true});
const p=async()=>{const browser=await chromium.launch({executablePath:process.env.CHROME_BIN||'/usr/bin/chromium',headless:true,args:['--no-sandbox']});
const err=[],logs=[];const note=s=>{logs.push(s);console.log(s)};
async function page(viewport={width:1280,height:820}){
 const context=await browser.newContext({viewport,reducedMotion:'no-preference'});
 const tab=await context.newPage();tab.on('pageerror',e=>err.push(e.message));await tab.goto(BASE+'/index.html',{waitUntil:'domcontentloaded'});
 await tab.waitForFunction(()=>document.querySelector('#treatments').children.length>1);
 return {context,tab};
}
const clickScene=(tab,i)=>tab.locator('.scenes button').nth(i).evaluate(e=>e.click());
const value=tab=>tab.locator('#wipe').inputValue().then(Number);
try{
 let {context,tab}=await page();
 assert.equal(await value(tab),45);await clickScene(tab,2);await tab.waitForTimeout(120);assert.equal(await value(tab),45,'true 420ms delay');
 await tab.waitForTimeout(415);const mid=await value(tab);assert(mid>45&&mid<82,'demo actually moves after delay '+mid);
 await clickScene(tab,0);await clickScene(tab,2);assert.equal(await value(tab),45);await tab.waitForTimeout(1400);assert.equal(await value(tab),45);
 note('real browser: 420ms delay, two scene switches during first second, one demo per page, no stale writes');
 await clickScene(tab,0);await clickScene(tab,2);assert.equal(await tab.locator('#wipe-ui').isVisible(),true);
 await tab.locator('#wipe').focus();await tab.keyboard.press('Home');await tab.keyboard.press('ArrowRight');assert.equal(await value(tab),1);
 await clickScene(tab,1);await clickScene(tab,2);await tab.waitForTimeout(600);assert.equal(await value(tab),1);
 note('real keyboard ownership and scene reentry preserve independently chosen slider value');
 await tab.locator('#enlarge').evaluate(e=>{e.click();e.click();});
 await tab.waitForFunction(()=>document.querySelector('#viewer').open);await tab.keyboard.press('Escape');
 await tab.waitForFunction(()=>!document.querySelector('#viewer').open);
 await tab.waitForTimeout(850);
 assert(await tab.evaluate(()=>document.querySelector('#print-view').parentElement.classList.contains('mount')));
 assert(await tab.evaluate(()=>!document.documentElement.classList.contains('carrying')&&!document.querySelector('#print-view').style.viewTransitionName));
 note('double open then native Escape closes once, restores exact same picture node, no stale transition name');
 const names=await tab.locator('#results>.stock strong').allTextContents();assert(names.length>=2);
 const first=tab.locator('#results>.stock').first();await first.focus();
 await tab.evaluate((name)=>{const q=document.querySelector('#query');q.value=name;q.dispatchEvent(new Event('input',{bubbles:true}));},names[0]);
 assert(await tab.evaluate(()=>document.activeElement===document.querySelector('#results>.stock')));
 await tab.evaluate(()=>{const q=document.querySelector('#query');q.value='';q.dispatchEvent(new Event('input',{bubbles:true}))});
 await tab.locator('#results>.stock').nth(1).evaluate(e=>{e.focus();e.click();});
 await tab.waitForFunction(()=>document.querySelector('#detail').open);
 assert.equal(await tab.locator('#material-name').textContent(),names[1]);
 await tab.keyboard.press('Escape');await tab.waitForFunction(()=>!document.querySelector('#detail').open);await tab.waitForTimeout(800);
 assert(await tab.evaluate(()=>!document.documentElement.classList.contains('carrying')&&!document.querySelector('#box').style.viewTransitionName));
 assert.equal(await tab.evaluate(()=>document.activeElement===document.querySelectorAll('#results>.stock')[1]),true);
 note('actual filtered stock focus/return anchor and modal material identity preserved');
 await tab.locator('#wipe').focus();await tab.keyboard.press('End');const manual=await value(tab);assert.equal(manual,100);
 await tab.locator('#motion').evaluate(e=>e.click());assert.equal(await value(tab),100);assert.equal(await tab.locator('#motion').getAttribute('aria-pressed'),'true');
 await tab.locator('#enlarge').evaluate(e=>e.click());assert(await tab.locator('#viewer').evaluate(e=>e.open));await tab.keyboard.press('Escape');await tab.waitForFunction(()=>!document.querySelector('#viewer').open);
 note('site reduced motion immediately performs modal action and leaves hand-selected comparison unchanged');
 await tab.screenshot({path:OUT+'/desktop-proof.png',fullPage:false});await context.close();

 ({context,tab}=await page({width:390,height:844}));await clickScene(tab,2);await tab.waitForTimeout(560);
 assert((await value(tab))>45);
 await tab.locator('#wipe').focus();await tab.keyboard.press('Home');await tab.keyboard.press('ArrowRight');await tab.keyboard.press('ArrowRight');assert.equal(await value(tab),2);
 await tab.waitForTimeout(1350);assert.equal(await value(tab),2);
 await tab.emulateMedia({reducedMotion:'reduce'});await tab.waitForTimeout(150);assert.equal(await value(tab),2);
 assert.equal(await tab.locator('#motion').getAttribute('aria-pressed'),'true');
 await tab.locator('#print-view').scrollIntoViewIfNeeded();await tab.screenshot({path:OUT+'/mobile-compare-proof.png',fullPage:false});
 note('390×844: keyboard stops active demonstration; system reduce motion does not overwrite edited value');
 await context.close();

 ({context,tab}=await page());await clickScene(tab,2);await tab.waitForTimeout(530);assert((await value(tab))>45);
 await tab.emulateMedia({reducedMotion:'reduce'});await tab.waitForTimeout(120);assert.equal(await value(tab),45);await tab.waitForTimeout(1300);assert.equal(await value(tab),45);
 note('system reduce motion mid-demo settles the original untaken value once and stops RAF');
 await context.close();

 ({context,tab}=await page({width:390,height:844}));await clickScene(tab,2);await tab.waitForTimeout(570);
 await tab.locator('#wipe').evaluate(e=>{e.dispatchEvent(new PointerEvent('pointerdown',{bubbles:true,pointerType:'touch',isPrimary:true}));e.value='67';e.dispatchEvent(new Event('input',{bubbles:true}))});
 await tab.waitForTimeout(1420);assert.equal(await value(tab),67);await clickScene(tab,0);await clickScene(tab,2);assert.equal(await value(tab),67);
 note('touch pointer ownership stops old RAF and preserves actual manual comparison through navigation');
 await context.close();

 ({context,tab}=await page());await tab.locator('#motion').evaluate(e=>e.click());await tab.goto(BASE+'/guide.html',{waitUntil:'domcontentloaded'});
 await tab.waitForFunction(()=>document.querySelector('#input-lake'));
 const play=tab.locator('#input-lake').locator('xpath=../button[1]');assert.equal(await play.isVisible(),false);
 const slider=tab.locator('#input-lake');await slider.focus();await tab.keyboard.press('End');assert.equal(await slider.inputValue(),'100');
 await tab.waitForTimeout(1400);assert.equal(await slider.inputValue(),'100');
 note('guide inherits site motion opt-out and manual scientific control remains functional');
 await context.close();
 assert.deepEqual(err,[]);note('zero uncaught browser script errors');
}finally{await browser.close()}
};p().catch(e=>{console.error(e);process.exitCode=1})
