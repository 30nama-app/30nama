/* Offline regression test. npm install --no-save playwright, then node tests/tv-ui.cjs.
   Set CHROME_PATH, ARTIFACT_DIR, BASELINE=1, or COMPAT85=1 as needed.
   COMPAT85 discards CSS properties absent from Chromium 85; it is NOT a Tizen emulator. */
const fs = require('fs'), path = require('path'), cp = require('child_process');
const {chromium} = require('playwright');
const root = path.resolve(__dirname, '..');
const out = process.env.ARTIFACT_DIR || path.join(root, 'test-results');
fs.mkdirSync(out, {recursive:true});
const baseline = !!process.env.BASELINE, compat = !!process.env.COMPAT85;
const unsupported = /(^|[;{])\s*(?:inset(?:-(?:inline|block)(?:-(?:start|end))?)?|(?:margin|padding)-(?:inline|block)(?!-))\s*:[^;}]+;?/g;
const results = [], errors=[];
function assert(ok, message, detail) { results.push({pass:!!ok,message,detail}); if (!ok) console.error('FAIL',message,detail || ''); }
function source(file) { return baseline ? cp.execFileSync('git',['show',(process.env.BASELINE_REF || '78f14ebe18fb933591a5f92a59e35c9ba1cd1a98')+':'+file],{cwd:root}).toString() : fs.readFileSync(path.join(root,file),'utf8'); }
const artwork = (poster,i=0) => `<svg xmlns="http://www.w3.org/2000/svg" width="${poster?360:1920}" height="${poster?540:1080}"><defs><linearGradient id="g" x2="1" y2="1"><stop stop-color="${poster?['#81263b','#205566','#4e3c7b','#89612e'][i%4]:'#e8edf1'}"/><stop offset="1" stop-color="${poster?'#101622':'#6689aa'}"/></linearGradient></defs><path fill="url(#g)" d="M0 0h1920v1080H0z"/><path fill="#fff" opacity=".2" d="M0 440L240 100l200 270L800 80l1120 600v400H0z"/><text x="24" y="${poster?450:900}" fill="white" font-family="sans-serif" font-size="${poster?34:80}">${poster?'TV FIXTURE '+(i+1):'OFFLINE LAYOUT TEST'}</text></svg>`;
(async()=>{
 const browser=await chromium.launch({executablePath:process.env.CHROME_PATH || '/Applications/Google Chrome.app/Contents/MacOS/Google Chrome',headless:true,args:['--no-first-run']});
 try {
 for(const lang of process.env.TV_LANG?[process.env.TV_LANG]:['en','fa']) {
 const page=await browser.newPage({viewport:{width:1920,height:1080},deviceScaleFactor:1});
 page.on('pageerror',e=>errors.push(e.message));
 await page.route('**/*',async route=>{
   const u=new URL(route.request().url());
   if(u.pathname.startsWith('/art')) return route.fulfill({contentType:'image/svg+xml',body:artwork(u.pathname.includes('poster'),Number(u.searchParams.get('i')))});
   if(u.hostname!=='tv.test') return route.fulfill({status:404,body:''});
   let rel='tizen-app'+(u.pathname==='/'?'/index.html':u.pathname);
   if(rel.includes('..')) return route.abort();
   if(u.pathname.includes('$WEBAPIS') || u.pathname.endsWith('tmdb-token.js'))return route.fulfill({contentType:'application/javascript',body:''});
   try {
    let body=source(rel);
    if(rel.endsWith('.css') && compat) { for(let i=0;i<4;i++)body=body.replace(unsupported,'$1'); }
    if(rel.endsWith('/api.js')) body+= `\n(function(){
      var titles=['A deliberately long sample movie title','Another sample television series title','An example with a lengthy subtitle'];
      var posts=Array.from({length:35},function(_,i){return {id:i+1,title:{english:titles[i%titles.length]+' — Long title '+(i+1),local:'عنوان فارسی بسیار طولانی برای آزمون '+(i+1)},plot:{english:'Offline fixture for layout and remote control testing.',local:'آزمون چیدمان و کنترل تلویزیون'},info:{year:2022},options:{},image:{poster:{jpg:{medium:'/art/poster?i='+i}},cover:{jpg:'/art/backdrop'}}};});
      window.testPosts=posts;N.api.init=function(){return Promise.resolve();};
      N.api.get=function(action,p){
       if(action==='home_stream')return Promise.resolve({hero_header:{posts:posts.slice(0,3)},suggested:{posts:posts},movies:{posts:posts},new_releases:{posts:posts}});
       if(action==='search'&&p.query==='title 3')return Promise.resolve({posts:p.page===2?posts.slice(9,14):posts.slice(0,9),pages:2});
       if(action==='search')return Promise.resolve({posts:p.query==='none'?[]:posts.slice(0,17)});
       if(action==='archive')return new Promise(function(resolve){setTimeout(function(){resolve({posts:posts.slice((p.page-1)*14,p.page*14),pages:3,total:35});},100);});
       if(action==='user_list' && p.action==='list')return Promise.resolve({posts:posts.slice(0,17),pages:1,total:17});
       if(action==='single')return Promise.resolve(Object.assign({},posts[0],{options:{free_stream:true,is_series:true}}));
       if(action==='stream')return N.api.call(action,p).then(function(j){return j.result;});
       if(action==='menu')return Promise.resolve({categories:[{name:'Movies',slug:'movies'}],genres:[{id:1,name:'Drama',slug:'drama',count:35}]});
       return Promise.resolve({});
      };N.api.call=function(action){return Promise.resolve({success:true,result:action==='stream'?{hls:Array.from({length:10},function(_,i){return {info:{file_id:i+1,season:i<5?1:2,episode:i%5+1},file:{m3u8:'https://offline.invalid/test.m3u8'}};})}:{}});};
     })();`;
    if(/\.(png|woff2)$/.test(rel)) return route.fulfill({contentType:rel.endsWith('.png')?'image/png':'font/woff2',body:fs.readFileSync(path.join(root,rel))});
    return route.fulfill({contentType:rel.endsWith('.css')?'text/css':rel.endsWith('.js')?'application/javascript':'text/html',body});
   } catch(e) {return route.fulfill({status:404,body:''});}
 });
 await page.addInitScript(({lang})=>{localStorage.setItem('n30.guest','true');localStorage.setItem('n30.lang',JSON.stringify(lang));localStorage.setItem('n30.calm','true');localStorage.setItem('n30.openSound','false');localStorage.setItem('n30.taste',JSON.stringify({guest:{marks:{},asked:true}}));},{lang});
 await page.goto('http://tv.test/'); await page.waitForSelector('.home .card'); await page.waitForTimeout(1600);
 const check=async (name,fn)=>{const r=await page.evaluate(fn);assert(r.ok,lang+': '+name,r);};
 await check('unofficial sidebar mark renders with visible dimensions',()=>{const e=document.querySelector('.rail-brand .mark'),r=e.getBoundingClientRect();return {ok:e.tagName.toLowerCase()==='img'&&r.width>0&&r.height>0&&e.naturalWidth>0};});
 await check('Tab is prevented without changing focus or scrolling the TV canvas',()=>{const before=N.nav.cur,e=new KeyboardEvent('keydown',{keyCode:9,bubbles:true,cancelable:true});document.dispatchEvent(e);return {ok:e.defaultPrevented&&N.nav.cur===before&&window.scrollX===0&&window.scrollY===0};});
 await page.screenshot({path:path.join(out,lang+'-home.png')});
 if(!baseline) {
   await page.keyboard.press('ArrowDown');
   for(let i=0;i<38;i++)await page.keyboard.press(lang==='fa'?'ArrowLeft':'ArrowRight');
   await page.waitForTimeout(900);
   await check('home track reveals its last poster inside safe area',()=>{const r=N.nav.cur.getBoundingClientRect();return {ok:N.nav.cur===N.nav.cur.closest('.hrow').querySelectorAll('.card')[N.nav.cur.closest('.hrow').querySelectorAll('.card').length-1]&&r.left>=96&&r.right<=1824,left:r.left,right:r.right};});
   await page.screenshot({path:path.join(out,lang+'-home-browse.png')});
   for(let i=0;i<3;i++)await page.keyboard.press('ArrowDown');
   await check('home guest action remains reachable after the last row',()=>({ok:!!N.nav.cur.closest('.guest-note')&&document.querySelector('.rows').style.transform.indexOf('NaN')<0}));
   await page.keyboard.press('ArrowUp');
   await check('guest action returns to the last content row',()=>({ok:!!N.nav.cur.closest('.hrow')}));
 }

 await page.evaluate(()=>N.go('search',{}, {reset:true})); await page.waitForSelector('.rgrid .card');await page.waitForTimeout(350);
 await page.screenshot({path:path.join(out,lang+'-search.png')});
 await check('grid, captions, keyboard, rail and shading geometry',()=>{
   const rect=s=>{const r=document.querySelector(s).getBoundingClientRect();return {x:r.x,y:r.y,width:r.width,height:r.height,right:r.right,bottom:r.bottom};};
   const grid=rect('.rgrid'),panel=rect('.search .panel'),title=rect('.gt'),card=rect('.rgrid .card'),dim=rect('.stage-dim'),rail=rect('.ri .ico');
   const keys=[...document.querySelectorAll('.kb .grid .key')]; const cols=N.lang==='fa'?8:7;
   const sameRow=keys.slice(0,cols).every(k=>k.offsetTop===keys[0].offsetTop)&&keys[cols].offsetTop>keys[0].offsetTop;
   const separate=N.isRtl()?grid.right<=panel.x-20:grid.x>=panel.right+20;
   return {ok:separate && title.width<=card.width && title.width>0 && dim.width===1920 && dim.height===1080 && sameRow && (N.isRtl()?rail.x>1800:rail.right<120),grid,panel,title,dim,sameRow,rail};
 });
 if(baseline) {await page.close();continue;}
 await check('search renders five columns matching vertical navigation',()=>{const a=[...document.querySelectorAll('.rgrid .gcell')];return {ok:a[4].offsetTop===a[0].offsetTop&&a[5].offsetTop>a[0].offsetTop};});
 // Traverse keyboard edge into results using actual key events.
 await page.evaluate(()=>N.nav.focus(document.querySelector('.kb .grid').children[N.lang==='fa'?7:6],true));
 await page.keyboard.press(lang==='fa'?'ArrowLeft':'ArrowRight');
 await check('keyboard edge enters first result',()=>({ok:N.nav.cur===document.querySelector('.rgrid .card')}));
 await page.keyboard.press('ArrowDown');await page.keyboard.press('ArrowDown');await page.keyboard.press('ArrowDown');await page.waitForTimeout(350);
 await check('last result row is fully visible with caption',()=>{const c=N.nav.cur, r=c.getBoundingClientRect(),t=c._cell.querySelector('.gt').getBoundingClientRect(),v=document.querySelector('.rgrid-viewport').getBoundingClientRect();return {ok:c===document.querySelectorAll('.rgrid .card')[10]&&r.top>=v.top+6&&t.bottom<=v.bottom-6,top:r.top,bottom:t.bottom};});
 await page.screenshot({path:path.join(out,lang+'-search-scrolled.png')});
 await page.keyboard.press(lang==='fa'?'ArrowRight':'ArrowLeft');
 await check('result start edge returns to remembered keyboard key',()=>({ok:N.nav.cur.closest('.kb')!==null}));
 await page.evaluate(()=>N.nav.focus(document.querySelector('.kb .grid').firstChild,true));
 await page.keyboard.press(lang==='fa'?'ArrowRight':'ArrowLeft');
 await check('keyboard start edge opens rail',()=>({ok:N.rail.open&&N.rail.isRail(N.nav.cur)}));
 await page.screenshot({path:path.join(out,lang+'-rail.png')});
 await page.evaluate(()=>document.dispatchEvent(new KeyboardEvent('keydown',{keyCode:10009,bubbles:true})));
 await check('Samsung Back restores content focus',()=>({ok:!N.rail.open&&!!N.nav.cur.closest('.kb')}));
 // Search repaint must preserve live focus.
 await page.evaluate(()=>N.nav.focus(document.querySelector('.rgrid .card')));
 await page.keyboard.type('test');await page.waitForTimeout(850);
 await check('search replacement keeps a live result focused',()=>({ok:document.body.contains(N.nav.cur)&&N.nav.cur.closest('.rgrid')!==null&&document.querySelectorAll('.rgrid .card').length===17}));
 await page.evaluate(()=>N.confirm({title:'Test',ok:'OK',onOk:function(){}}));
 await page.keyboard.press('ArrowRight');
 await check('modal traps navigation',()=>({ok:!!N.nav.cur.closest('.modal')}));
 await page.keyboard.press('Escape');
 await check('closing modal is excluded from focus candidates',()=>({ok:!N.nav.candidates().some(e=>e.closest('.modal'))}));
 // Recent terms are saved only when the viewer opens a matching title.
 await page.evaluate(()=>N.nav.focus(document.querySelector('.rgrid .card'),true));
 await page.keyboard.press('Enter');await page.waitForSelector('.d-btns .btn');
 await page.keyboard.press('Escape');await page.waitForSelector('.rgrid .card');await page.evaluate(()=>document.querySelector('.kb .fn').children[2].click());await page.waitForSelector('.recent-search',{timeout:5000});await page.waitForTimeout(300);
 await check('recent search is persisted and reachable',()=>({ok:N.store.get('recentSearches',[]).includes('test')&&document.querySelector('.recent-search').offsetWidth>0}));
 await page.evaluate(()=>N.nav.focus(document.querySelector('.recent-search'),true));await page.keyboard.press('Enter');
 await check('recent searches use a scoped remote menu',()=>({ok:!!N.nav.cur.closest('.recent-menu')&&N.nav.scopes.length===1}));
 await page.keyboard.press('Enter');await page.waitForTimeout(800);
 await check('recent search restores results without typing',()=>({ok:!document.querySelector('.recent-menu')&&document.querySelector('.qt').textContent==='test'&&document.querySelectorAll('.rgrid .card').length===17}));
 // "title 3" is in the names of 3 and 30 to 35, which 30nama's own first page of results mostly leaves out; page 2 has 10 to 14.
 await page.evaluate(()=>N.go('search',{},{reset:true}));await page.waitForSelector('.rgrid .card');await page.waitForTimeout(500);
 await page.keyboard.type('title 3');await page.waitForTimeout(1100);
 await check('every listed name has its picture among the results',()=>{const ids=[...document.querySelectorAll('.rgrid .card')].map(c=>c._post.id);return {ok:[3,30,31,32,33,34,35].every(i=>ids.includes(i))&&new Set(ids).size===ids.length&&ids[0]>=3&&ids.indexOf(35)<ids.indexOf(1),ids};});
 await page.evaluate(()=>N.nav.focus(document.querySelector('.rgrid .card')));
 for(let i=0;i<5;i++)await page.keyboard.press('ArrowDown');await page.waitForTimeout(500);
 await check('scrolling the results loads the next page once',()=>{const ids=[...document.querySelectorAll('.rgrid .card')].map(c=>c._post.id);return {ok:[10,11,12,13,14].every(i=>ids.includes(i))&&new Set(ids).size===ids.length&&!!N.nav.cur.closest('.rgrid'),ids};});
 // A name from the bundled lists has no picture until 30nama is asked for it.
 await page.evaluate(()=>{const real=N.discover.lookup;N.discover.lookup=c=>c.t==='The Godfather'?Promise.resolve(Object.assign({},testPosts[0],{id:900,title:{english:'The Godfather'}})):Promise.resolve(null);window.realLookup=real;N.go('search',{},{reset:true});});
 await page.waitForSelector('.rgrid .card');await page.waitForTimeout(500);await page.keyboard.type('godfather');await page.waitForTimeout(1300);
 await check('a bundled name gets its picture among the results',()=>{const ids=[...document.querySelectorAll('.rgrid .card')].map(c=>c._post.id);N.discover.lookup=realLookup;return {ok:ids[0]===900&&ids.length===18,ids};});
 await page.evaluate(()=>N.go('archive',{},{reset:true}));await page.waitForSelector('.arch .cats .pill');await page.waitForTimeout(300);
 await check('anime is under Browse, not in the menu',()=>{const p=[...document.querySelector('.arch .cats').children];return {ok:p.some(b=>b.textContent===N.t('anime'))&&!N.rail.items.some(b=>b._key==='anime')&&N.rail.items.some(b=>b._key==='archive'&&b.classList.contains('cur')),pills:p.map(b=>b.textContent)};});
 await page.screenshot({path:path.join(out,lang+'-browse.png')});await page.evaluate(()=>N.rail.enter());await page.waitForTimeout(500);await page.screenshot({path:path.join(out,lang+'-browse-rail.png')});await page.evaluate(()=>N.rail.close(true));
 await page.evaluate(()=>N.go('archive',{slug:'movies',name:'Movies'},{reset:true}));await page.waitForSelector('.ggrid .card');await page.waitForTimeout(350);
 await check('archive uses seven columns',()=>{const a=[...document.querySelectorAll('.ggrid .gcell')];return {ok:a[6].offsetTop===a[0].offsetTop&&a[7].offsetTop>a[0].offsetTop};});
 for(let i=0;i<18;i++)await page.keyboard.press('ArrowDown');await page.waitForTimeout(250);
 for(let i=0;i<8;i++)await page.keyboard.press('ArrowDown');await page.waitForTimeout(300);
 await check('rapid navigation loads every archive page once',()=>({ok:document.querySelectorAll('.ggrid .card').length===35,count:document.querySelectorAll('.ggrid .card').length}));
 await check('focused archive caption remains inside safe area',()=>{const r=N.nav.cur._cell.querySelector('.gt').getBoundingClientRect();return {ok:r.top>=54&&r.bottom<=1026,bottom:r.bottom};});
 await page.screenshot({path:path.join(out,lang+'-archive.png')});
 await page.evaluate(()=>{window.savedId=N.nav.cur._post.id;N.go('settings',{});});await page.waitForSelector('.slist');await page.waitForTimeout(250);await page.keyboard.press('Escape');await page.waitForSelector('.ggrid .card');await page.waitForTimeout(900);
 await check('Back restores deep archive focus and scroll',()=>{const r=N.nav.cur.getBoundingClientRect();return {ok:N.nav.cur._post.id===savedId&&r.top>=54&&r.bottom<1026,id:N.nav.cur._post.id};});
 // Hidden ancestors keep layout size; they must never be navigation candidates.
 await page.evaluate(()=>{const p=document.createElement('div');p.style.visibility='hidden';p.innerHTML='<button class="f" style="width:50px;height:50px">Hidden</button>';document.body.appendChild(p);window.hiddenFixture=p;});
 await check('visibility-hidden ancestors are skipped',()=>({ok:!N.nav.candidates().includes(hiddenFixture.firstChild)}));
 await page.evaluate(()=>N.go('details',{id:1}));await page.waitForSelector('.d-btns .btn');await page.waitForTimeout(300);
 await check('title page keeps Play focused above the episodes row',()=>({ok:!!N.nav.cur.closest('.d-btns')&&!!document.querySelector('.x-eps .ep')}));
 await page.keyboard.press(lang==='fa'?'ArrowLeft':'ArrowRight');await page.keyboard.press('Enter');
 await check('episode action moves to the episodes row',()=>({ok:!!N.nav.cur.closest('.x-eps')&&!N.nav.scopes.length}));
 await page.keyboard.press('ArrowUp');await page.keyboard.press(lang==='fa'?'ArrowLeft':'ArrowRight');await page.keyboard.press('ArrowDown');await page.waitForTimeout(250);
 await check('episodes say how far they were watched, without shouting',()=>{const p=testPosts[0],s=Object.assign({},p,{options:{is_series:true}}),mk=(e,t)=>N.progress.save(p.id,{info:{file_id:'z'+e,season:9,episode:e}},t,1000,s);mk(1,999);mk(2,400);const look=N.progress.look(p.id),t=[1,2,3].map(e=>N.ui.epTile({info:{season:9,episode:e,title:e===1?'Pilot':''}},e-1,{seen:look({info:{season:9,episode:e}})}));N.progress.forget(p.id);N.store.del('eps');N.store.del('history');return {ok:t[0].classList.contains('done')&&!!t[0].querySelector('.chk')&&!t[0].querySelector('.ep-p')&&t[0].querySelector('.et').textContent==='Pilot'&&!t[1].classList.contains('done')&&!!t[1].querySelector('.ep-p')&&!t[2].querySelector('.chk')&&t[2].classList.contains('noname')};});
 await check('season switching focuses a live episode',()=>({ok:!!N.nav.cur.closest('.x-eps')&&document.body.contains(N.nav.cur)&&N.nav.cur._idx===5}));
 await page.screenshot({path:path.join(out,lang+'-episodes.png')});
 await page.keyboard.press('Escape');
 await check('Back returns from the episodes to the buttons',()=>({ok:!N.nav.scopes.length&&!!N.nav.cur.closest('.d-btns')}));
 // Preserve player.js; smoke-test AVPlay control wiring with a mock, not real streaming.
 await page.evaluate(()=>{
  window.avCalls=[];let listener;
  window.webapis={avplay:{open:u=>avCalls.push('open'),setDisplayRect:()=>{},setDisplayMethod:()=>{},setStreamingProperty:()=>{},setListener:l=>{listener=l;},prepareAsync:ok=>ok(),getDuration:()=>120000,getCurrentTime:()=>10000,getState:()=> 'PLAYING',play:()=>avCalls.push('play'),pause:()=>avCalls.push('pause'),stop:()=>avCalls.push('stop'),close:()=>avCalls.push('close'),seekTo:(v,ok)=>{if(ok)ok();},getTotalTrackInfo:()=>[],setSilentSubtitle:()=>{}}};
  N.player.start(testPosts[0],[{info:{file_id:'fixture'},file:{m3u8:'https://offline.invalid/test.m3u8'}}],0);
 });
 await page.waitForFunction(()=>N.player.be&&!N.player.loading);
 await page.keyboard.press('Enter');await page.keyboard.press('Enter');await page.keyboard.press('Escape');await page.keyboard.press('Escape');
 await check('AVPlay start, pause, resume, close and UI restoration',()=>({ok:!N.player.open&&!document.body.classList.contains('playing')&&avCalls.includes('open')&&avCalls.includes('pause')&&avCalls.includes('close')&&document.body.contains(N.nav.cur),calls:avCalls}));
 // Down shows the controls first, then the episodes. The next episode starts when the bar is full, without the browser's help.
 await page.evaluate(()=>{
  window.ends=[];const it=n=>({info:{file_id:'e'+n,season:1,episode:n},options:{end:100},file:{m3u8:'https://offline.invalid/test.m3u8'}});
  Object.defineProperty(HTMLElement.prototype,'onanimationend',{configurable:true,set(){}});
  webapis.avplay.setListener=l=>{window.avl=l;};N.player.start(testPosts[0],[it(1),it(2),it(3)],0);
 });await page.waitForFunction(()=>N.player.be&&!N.player.loading);await page.evaluate(()=>N.player.hideChrome());
 await page.keyboard.press('ArrowDown');
 await check('the first Down shows the controls only',()=>({ok:!document.getElementById('osd').classList.contains('off')&&!document.getElementById('player-eps').classList.contains('open')}));
 await page.keyboard.press('ArrowDown');
 await check('the second Down opens the episodes',()=>({ok:document.getElementById('player-eps').classList.contains('open')}));
 await page.keyboard.press('Escape');await page.keyboard.press('Enter');await page.waitForTimeout(700);
 const icon=()=>page.evaluate(()=>document.getElementById('pglyph').classList.contains('hold')&&N.player.open);const held=await icon();
 await page.keyboard.press('Escape');const gone=!(await icon())&&await page.evaluate(()=>N.player.open&&N.player.paused&&document.getElementById('osd').classList.contains('off'));
 await page.keyboard.press('ArrowDown');const back=await icon();
 assert(held&&gone&&back,lang+': Back hides the pause icon with the controls, and a key brings both back',{held,gone,back});
 await page.keyboard.press('Enter');await page.evaluate(()=>avl.oncurrentplaytime(101000));await page.waitForSelector('#upnext.count');
 await check('Play now is selected as soon as the card appears',()=>({ok:document.getElementById('un-play').classList.contains('focus')&&!N.player.paused}));
 await page.keyboard.press('ArrowDown');
 const shown=await page.evaluate(()=>document.getElementById('upnext').classList.contains('show'));assert(shown,lang+': the next episode card stays after a key');
 await page.waitForFunction(()=>N.player.index===1&&N.player.be&&!N.player.loading,null,{timeout:14000}).catch(()=>{});
 await check('the next episode starts by itself',()=>({ok:N.player.index===1&&N.player.open,index:N.player.index}));
 await page.evaluate(()=>{N.player.openMenu();const b=document.querySelector('.pmt.act-end').previousSibling;N.nav.focus(b);b.onclick();});await page.waitForTimeout(100);
 await check('the menu goes back to the previous episode',()=>({ok:N.player.index===0&&N.player.open&&!N.player.menuOpen,index:N.player.index}));
 // 30nama gives no times for this episode: they come from outside, and the one with two parts gives its longest.
 const outside=await page.evaluate(async()=>{const real=window.fetch,asked=[];window.fetch=u=>{asked.push(String(u));return /introdb\.app/.test(u)?Promise.reject(new Error('refused')):Promise.resolve({ok:true,json:()=>({intro:[{start_ms:null,end_ms:14000},{start_ms:37000,end_ms:68000}],credits:[{start_ms:1241500,end_ms:null}]})});};
  const x=await N.discover.skips({id:'skip1',options:{is_series:true},score:{imdb:{link:'https://www.imdb.com/title/tt0386676/'}}},{info:{season:3,episode:5}},1);window.fetch=real;return {x,asked};});
 assert(outside.x&&outside.x.intro.join()==='37,68'&&outside.x.credits.at===1241.5&&outside.asked.some(u=>/theintrodb.*tt0386676&season=3&episode=5$/.test(u)),lang+': the intro of an episode is found outside 30nama',outside);
 // OK presses what is on screen: Skip intro, then Play now. After Down it pauses, and while paused it plays on.
 await page.evaluate(()=>{window.seeks=[];webapis.avplay.seekTo=(v,ok)=>{seeks.push(v);if(ok)ok();};const it=n=>({info:{file_id:'s'+n,season:1,episode:n},options:{intro_start:5,intro_end:40,end:100},file:{m3u8:'https://offline.invalid/test.m3u8'}});N.player.start(testPosts[0],[it(1),it(2),it(3)],0);});
 await page.waitForFunction(()=>N.player.be&&!N.player.loading);await page.evaluate(()=>{N.player.hideChrome();avl.oncurrentplaytime(10000);});await page.waitForSelector('#skip-btn.show.focus');
 await page.keyboard.press('ArrowDown');await page.keyboard.press('Enter');const paused=await page.evaluate(()=>N.player.paused);await page.keyboard.press('Enter');
 const plays=await page.evaluate(()=>!N.player.paused&&!seeks.length);await page.keyboard.press('Enter');
 const skipped=await page.evaluate(()=>({seeks,paused:N.player.paused}));assert(paused&&plays&&skipped.seeks.join()==='40000'&&!skipped.paused,lang+': OK skips the intro, and pauses after Down',{paused,plays,skipped});
 await page.evaluate(()=>avl.oncurrentplaytime(101000));await page.waitForSelector('#upnext.show');await page.keyboard.press('Enter');await page.waitForTimeout(100);
 await check('OK plays the next episode',()=>({ok:N.player.index===1&&N.player.open,index:N.player.index}));
 // A ceremony opens on its first category; choosing another one shows who was honored.
 await page.evaluate(()=>{N.player.close();const all=N.catalogue.awards;window.realGet=N.api.get;N.api.get=(x,p)=>{if(x!=='search')return realGet(x,p);const out=[];all.forEach((a,i)=>a.items.forEach((t,j)=>{if(t[0]===p.query)out.push(Object.assign({},testPosts[0],{id:'a'+i+'-'+j,title:{english:t[0]},info:{year:t[1]},score:{imdb:{score:8,votes:9000,link:'https://imdb.com/title/'+t[2]}},options:{is_series:a.kind==='series'}}));}));return Promise.resolve({posts:out.slice(0,3)});};N.go('award',{id:'oscar-picture'},{reset:true});});
 await page.waitForFunction(()=>document.querySelectorAll('.ggrid .card:not(.skel)').length>=14);
 const oscars=await page.evaluate(()=>{const p=[...document.querySelectorAll('.picks .pill')],r={cur:p.findIndex(x=>x.classList.contains('cur')),n:p.length,notes:document.querySelectorAll('.gn').length};N.nav.focus(p[5]);return r;});
 await page.keyboard.press('Enter');await page.waitForFunction(()=>document.querySelectorAll('.gn').length>=7);
 const actress=await page.evaluate(()=>{N.api.get=realGet;return document.querySelector('.gn').textContent;});
 assert(oscars.cur===0&&oscars.n===11&&!oscars.notes&&/^.+ · \d{4}/.test(actress),lang+': an award ceremony shows its categories and who was honored',{oscars,actress});
 // 30nama fails on names with an apostrophe: they are asked for by a part of the name, and one that still fails does not stop the list.
 const past=await page.evaluate(async()=>{const real=N.api.get,all=N.catalogue.awards;all.push({id:'made-up',kind:'movie',sub:1,page:'',items:Array.from({length:14},(x,i)=>['Winner number '+i,1990-i,'',1990-i,1])});
  N.api.get=(x,p)=>x!=='search'?real(x,p):p.query==='Winner number 10'?Promise.reject(new Error('5xx')):Promise.resolve({posts:/11|winner/.test(p.query)?[]:[Object.assign({},testPosts[0],{id:p.query,title:{english:p.query},info:{},score:{},options:{is_series:false}})]});
  try{const first=await N.discover.awardPage({id:'made-up'},'winners',2),wait=first.posts.filter(p=>p.coming).length;await Promise.all(first.posts.map(p=>p.coming().catch(()=>0)));const r=await N.discover.awardPage({id:'made-up'},'winners',2);return{wait,left:r.posts.filter(p=>p.coming).length,absent:r.posts.filter(p=>p.absent).map(p=>p.title.english).join(),q:["The King's Speech",'Schindler\u2019s List','Dune'].map(N.api.searchable)};}finally{N.api.get=real;all.pop();}});
 assert(past.wait===7&&past.left===1&&past.absent==='Winner number 11 1979'&&past.q.join('|')==='s Speech|Schindler|Dune',lang+': award winners show at once, also past a title 30nama fails on',past);
 // A direct file goes through the helper, waits for more when the link is too slow, and is opened directly when that fails.
 await page.evaluate(()=>{
  N.player.close();window.opened=[];window.state='';const av=webapis.avplay;av.getVersion=()=>'1';av.open=u=>opened.push(u);av.play=()=>{state='play';};av.pause=()=>{state='pause';};
  av.getTotalTrackInfo=()=>[{index:1,type:'AUDIO',extra_info:'{}'}];av.getCurrentStreamInfo=()=>[];window.tizen=window.tizen||{};tizen.application=tizen.application||{};
  window.near={id:'a',src:'http://127.0.0.1:8130/ahead/a/film.mkv',size:12e8,pos:0,ahead:0,cap:2e8};N.ahead.warm=()=>Promise.resolve(true);
  N.ahead.open=()=>Promise.resolve(Object.assign({},near));N.ahead.stat=()=>Promise.resolve(near);N.ahead.close=()=>{};
  N.player.start(testPosts[0],[{info:{},file:{m3u8:[{label:'1080p',direct:true,h:1080,p:{h:1080},'default':'https://offline.invalid/film.1080p.mkv'}]}}],0);
 });await page.waitForFunction(()=>opened.length===1&&!N.player.loading);
 const clock=await page.evaluate(()=>{const real=Date.now;Date.now=()=>real()+9000;avl.onbufferingstart();avl.onbufferingcomplete();const r={state};Date.now=real;return r;});
 await page.waitForTimeout(2100);Object.assign(clock,await page.evaluate(()=>{const e=document.getElementById('player-spin'),b=e.getBoundingClientRect();return {spin:!e.classList.contains('hidden'),corner:b.width<50&&b.left>1800&&b.top>980,box:b.toJSON()};}));
 await page.screenshot({path:path.join(out,lang+'-player-loading.png')});
 assert(clock.state==='pause'&&clock.spin&&clock.corner,lang+': a slow link waits for more of the file',clock);
 await page.evaluate(()=>{near.ahead=19e7;});await page.waitForFunction(()=>state==='play',null,{timeout:4000}).catch(()=>{});
 await check('playback goes on once enough is ready, and the bar shows it',()=>({ok:state==='play'&&document.getElementById('player-spin').classList.contains('hidden')&&N.player.be.buffered()>18,buffered:N.player.be.buffered()}));
 const moving=await page.evaluate(async()=>{avl.oncurrentplaytime(20000);await new Promise(r=>setTimeout(r,300));avl.onbufferingstart();let seen=false;for(let i=1;i<14;i++){avl.oncurrentplaytime(20000+i*200);await new Promise(r=>setTimeout(r,200));seen=seen||!document.getElementById('player-spin').classList.contains('hidden');}return {seen,state};});
 assert(!moving.seen&&moving.state==='play',lang+': no loading icon while the picture moves',moving);
 await page.evaluate(()=>{N.player.menuTab='quality';N.player.openMenu();});await check('the quality menu says how much is ready',()=>({ok:document.querySelector('.pm-h').textContent.includes('181 MB'),text:document.querySelector('.pm-h').textContent}));await page.evaluate(()=>N.player.closeMenu());
 await page.evaluate(()=>{avl.oncurrentplaytime(30000);avl.onerror('fixture');});await page.waitForFunction(()=>opened.length===2&&!N.player.loading);
 await check('a failing helper leaves the player with the file itself',()=>({ok:opened[0]===near.src&&opened[1]==='https://offline.invalid/film.1080p.mkv'&&N.player.be.time()===30,opened}));
 await page.evaluate(()=>{N.player.close();delete webapis.avplay.getVersion;webapis.avplay.getTotalTrackInfo=()=>[];});
 // Explicit web engine and AVPlay-to-web fallback share one control surface.
 await page.evaluate(()=>{
  const v=document.getElementById('video');v.play=()=>Promise.resolve();v.pause=()=>{};v.load=()=>{};
  class FakeHls {static isSupported(){return true;} on(k,fn){if(k==='parsed')this.done=fn;} loadSource(){} attachMedia(){this.done();} destroy(){}}
  FakeHls.Events={ERROR:'error',MANIFEST_PARSED:'parsed'};window.Hls=FakeHls;
  N.store.set('playerEngine','web');N.player.start(testPosts[0],[{info:{file_id:'fixture'},file:{m3u8:'https://offline.invalid/test.m3u8'}}],0);
 });await page.waitForFunction(()=>N.player.be&&!N.player.loading);
 await check('web player preference selects hls.js',()=>({ok:N.player.be.name==='video'&&!N.player.loading&&N.player.mode()==='web'}));
 await page.evaluate(()=>{N.player.close();N.store.set('playerEngine','auto');webapis.avplay.prepareAsync=(ok,fail)=>fail('fixture native failure');N.player.start(testPosts[0],[{info:{file_id:'fixture'},file:{m3u8:'https://offline.invalid/test.m3u8'}}],0);});await page.waitForFunction(()=>N.player.be&&!N.player.loading);
 await check('Auto falls back from AVPlay to hls.js',()=>({ok:N.player.open&&N.player.be.name==='video'&&!N.player.loading&&N.player.mode()==='auto'}));
 await page.evaluate(()=>{N.player.close();N.store.del('playerEngine');});
 // Exercise the library controls merged from upstream using only mocked account APIs.
 await page.evaluate(()=>{N.isLoggedIn=function(){return true;};N.lib.clear();N.go('details',{id:1},{reset:true});});
 await page.waitForSelector('.lib-watchlist');await page.waitForTimeout(350);
 await page.evaluate(()=>N.nav.focus(document.querySelector('.lib-watchlist')));await page.waitForTimeout(250);
 await check('library action labels stay centered in English and Persian',()=>{const e=document.querySelector('.lib-watchlist'),b=e.getBoundingClientRect(),l=document.querySelector('.lib-watchlist .io-label').getBoundingClientRect();return {ok:Math.abs((b.left+b.width/2)-(l.left+l.width/2))<2&&getComputedStyle(e).width==='72px'&&l.width>0,button:b.toJSON(),label:l.toJSON()};});
 await page.keyboard.press('Enter');await page.waitForTimeout(100);
 await check('library action toggles through the existing API and keeps focus',()=>({ok:N.lib.has('watchlist',1)&&N.nav.cur.classList.contains('lib-watchlist')&&N.nav.cur.classList.contains('on')&&!N.nav.cur.classList.contains('busy')}));
 // A title that was started can be taken out of Continue watching on its own page, as if it was never played.
 await check('a title that was not started has no remove button',()=>({ok:!document.querySelector('.btn.rm')}));
 await page.evaluate(()=>{N.progress.save(1,{info:{file_id:3,season:1,episode:3}},600,3000,testPosts[0]);N.go('details',{id:1},{reset:true});});
 await page.waitForSelector('.btn.rm');await page.waitForTimeout(500);await page.evaluate(()=>N.nav.focus(document.querySelector('.btn.rm')));await page.waitForTimeout(300);
 await check('a started title resumes, and its remove button and label fit the screen',()=>{const l=document.querySelector('.btn.rm .io-label').getBoundingClientRect(),b=document.querySelector('.btn.rm').getBoundingClientRect();return {ok:/3/.test(document.querySelector('.d-btns .primary').textContent)&&l.left>=0&&l.right<=1920&&b.left>=60&&b.right<=1860&&document.querySelector('.x-eps .ep-p')!==null,l:l.toJSON(),b:b.toJSON(),t:document.querySelector('.d-btns .primary').textContent};});
 await page.screenshot({path:path.join(out,lang+'-remove.png')});
 await page.keyboard.press('Enter');await page.waitForSelector('.modal.show');await page.waitForTimeout(250);await page.screenshot({path:path.join(out,lang+'-remove-ask.png')});
 await page.keyboard.press('Enter');await page.waitForFunction(()=>!document.querySelector('.btn.rm'));await page.waitForTimeout(200);
 await check('removed: Play from the start, nothing in History, focus on Play',()=>{const p=document.querySelector('.d-btns .primary');return {ok:!/3/.test(p.textContent)&&N.nav.cur===p&&!N.progress.get(1)&&N.progress.history(1).total===0&&!document.querySelector('.x-eps .ep-p'),t:p.textContent,h:N.progress.history(1).total};});
 await page.evaluate(()=>N.go('mylist',{}, {reset:true}));await page.waitForSelector('.ggrid .card');await page.waitForTimeout(350);
 await page.keyboard.press('ArrowDown');
 await check('My List retains seven-column navigation after the merge',()=>{const a=[...document.querySelectorAll('.ggrid .card')];return {ok:a.length===17&&N.nav.cur===a[7]&&a[6]._cell.offsetTop===a[0]._cell.offsetTop&&a[7]._cell.offsetTop>a[0]._cell.offsetTop,count:a.length,index:a.indexOf(N.nav.cur)};});
 await page.evaluate(()=>{N.progress.save(1,{info:{file_id:'history'}},30,120,testPosts[0]);N.nav.focus(document.querySelector('.sorts [class*=pill]:last-child'),true);});
 await page.evaluate(()=>Array.from(document.querySelectorAll('.sorts .pill')).find(e=>e._k==='history').click());await page.waitForTimeout(300);
 await check('history tab displays locally recorded titles',()=>({ok:document.querySelectorAll('.ggrid .card').length===1&&document.querySelector('.ggrid .card')._post.id===1}));
 // 30nama's resume list may come after Home is drawn: a title that only it lists must still appear.
 await page.evaluate(()=>{
  const p=testPosts,cached=N.api.cached,fresh=N.api.fresh;window.undo=()=>{N.api.cached=cached;N.api.fresh=fresh;['wpLocal','wpServer','wpPosts'].forEach(k=>N.store.del(k));};
  N.wp.keep({post_id:21,file_id:'a',time:300,duration:1000},{},p[20]);
  N.api.fresh=(a,...x)=>a==='continue_watching'?false:fresh(a,...x);
  N.api.cached=(a,...x)=>a==='continue_watching'?new Promise(ok=>setTimeout(()=>ok({posts:[Object.assign({},p[29],{continue_watching:{file_id:'b',time:500,duration:1000}})]}),1500)):cached(a,...x);
  N.go('home',{},{reset:true});
 });
 await page.waitForSelector('.home .hrow .card');
 const resume=()=>page.evaluate(()=>[...document.querySelector('.hrow').querySelectorAll('.card')].map(c=>c._post.id).sort().join());
 const first=await resume();await page.evaluate(()=>N.nav.focus(document.querySelector('.hrow .card'),true));await page.waitForTimeout(1900);
 const later=await resume(),kept=await page.evaluate(()=>N.nav.cur&&N.nav.cur._post&&N.nav.cur._post.id===21&&document.body.contains(N.nav.cur));
 assert(first==='21'&&later==='21,30'&&kept,lang+': a late resume list is added to the row, and the focus stays',{first,later,kept});
 await page.screenshot({path:path.join(out,lang+'-resume.png')});await page.evaluate(()=>undo());
 // Who is watching: six profiles fit, a chosen one has its own empty lists, and nobody loses theirs.
 await page.evaluate(()=>{N.store.set('lists',{});for(let i=0;i<5;i++)N.profiles.save(undefined,'Profile number '+i,N.profiles.freeColor());N.go('profiles',{first:true},{reset:true});});
 await page.waitForSelector('.who-p');await page.waitForTimeout(300);await page.screenshot({path:path.join(out,lang+'-profiles.png')});
 await check('six profiles fit on one row without the menu',()=>{const a=[...document.querySelectorAll('.who-p')],r=a.map(e=>e.getBoundingClientRect());return {ok:a.length===6&&r.every(x=>x.left>=54&&x.right<=1866&&x.top===r[0].top)&&!N.rail.visible()};});
 await page.keyboard.press(lang==='fa'?'ArrowLeft':'ArrowRight');await page.keyboard.press('Enter');await page.waitForSelector('.home .card');
 await check('a chosen profile starts empty and opens Home',()=>({ok:!!N.profiles.id&&!N.lib.has('watchlist',1)&&N.progress.history(1).total===0&&N.taste.rating(1)===0}));
 await page.evaluate(()=>N.go('profile',{id:N.profiles.id}));await page.waitForSelector('.pedit .col');
 await check('the profile editor keeps its two halves apart',()=>{const a=document.querySelector('.pedit .kb').getBoundingClientRect(),b=document.querySelector('.pedit .side').getBoundingClientRect();return {ok:N.isRtl()?b.right<a.left:a.right<b.left};});
 await page.close();
 }
 assert(errors.length===0,'No uncaught browser errors',errors);
 const report={browser:browser.version(),baseline,compatibilitySimulation:compat,viewport:'1920x1080',results};
 fs.writeFileSync(path.join(out,'report.json'),JSON.stringify(report,null,2));
 console.log(JSON.stringify({browser:report.browser,baseline,compat,passed:results.filter(x=>x.pass).length,failed:results.filter(x=>!x.pass).length,errors},null,2));
 if(results.some(x=>!x.pass))process.exitCode=1;
 } finally {await browser.close();}
})().catch(e=>{console.error(e);process.exitCode=1;}).finally(()=>process.exit()); // Playwright sometimes keeps Node open after the browser has closed
