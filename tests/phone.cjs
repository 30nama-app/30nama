/* A phone as the TV's keyboard and remote: node tests/phone.cjs (needs playwright, like tv-ui.cjs). The real helper runs here, with one browser page as the TV and one as the phone. */
const http = require('http'), fs = require('fs'), path = require('path'), assert = require('assert');
const { chromium } = require('playwright');
require('../tizen-app/service/service.js');
const root = path.resolve(__dirname, '../tizen-app'), out = process.env.ARTIFACT_DIR || path.resolve(__dirname, '../test-results');
fs.mkdirSync(out, { recursive: true });
const API = `;(function(){var posts=Array.from({length:12},function(_,i){return {id:i+1,title:{english:'Title '+(i+1),local:'عنوان '+(i+1)},info:{year:2026},options:{is_series:true},image:{}};});
  window.asked=[];N.api.init=function(){return Promise.resolve();};N.api.call=function(){return Promise.resolve({success:true,result:{}});};
  N.api.get=function(a,p){if(a==='home_stream')return Promise.resolve({hero_header:{posts:posts.slice(0,3)},suggested:{posts:posts},movies:{posts:posts}});
    if(a==='search'){asked.push(p.query);return Promise.resolve({posts:posts,pages:1});}if(a==='single')return Promise.resolve(posts[p.post_id-1]);
    if(a==='stream')return Promise.resolve({hls:[1,2,3].map(function(e){return {info:{season:1,episode:e,file_id:p.post_id*10+e,post_id:p.post_id},options:{token:'SECRET'},file:{m3u8:'https://x.test/SECRET.m3u8',subtitle:{en:'https://x.test/a.vtt'}}};})});
    return Promise.resolve({});};})();`;
// A film that only counts: the player's own checks and pictures are tested in tv-ui.cjs.
const PLAYER = `;(function(){var P=N.player;P.playIndex=function(i,o){var at=Date.now(),t=0,r=P.resume;P.index=i;P.paused=false;P.loading=false;if(r&&r.idx===i)t=r.time;P.resume=null;window.film={id:P.post.id,i:i,t:t};
  P.be={time:function(){return t+(P.paused?0:(Date.now()-at)/1000);},duration:function(){return 3600;},buffered:function(){return 0;},seek:function(x){t=x;at=Date.now();},play:function(){at=Date.now();},pause:function(){t+=(Date.now()-at)/1000;},stop:function(){},audioTracks:function(){return [];}};setTimeout(function(){P.report();},50);};})();`;
const files = http.createServer((req, res) => {
  const rel = new URL(req.url, 'http://x').pathname.replace(/^\/$/, '/index.html'), file = path.join(root, rel);
  if (rel.includes('..') || rel.includes('$') || !fs.existsSync(file)) { res.writeHead(rel.endsWith('.js') ? 200 : 404, { 'Content-Type': 'text/javascript' }); res.end(); return; }
  const type = { '.html': 'text/html', '.js': 'text/javascript', '.css': 'text/css', '.png': 'image/png', '.woff2': 'font/woff2' }[path.extname(file)] || 'text/plain';
  let body = fs.readFileSync(file); if (rel === '/js/api.js') body = body + API; if (rel === '/js/player.js') body = body + PLAYER;
  res.writeHead(200, { 'Content-Type': type }); res.end(body);
});
const post = (url, body) => fetch(url, { method: 'POST', body: JSON.stringify(body) });
(async () => {
  await new Promise(r => files.listen(0, '127.0.0.1', r)); const site = `http://127.0.0.1:${files.address().port}/`;
  const browser = await chromium.launch({ executablePath: process.env.CHROME_PATH || '/Applications/Google Chrome.app/Contents/MacOS/Google Chrome', headless: true, args: ['--no-first-run'] });
  try {
    for (const lang of process.env.TV_LANG ? [process.env.TV_LANG] : ['en', 'fa']) {
      const errors = [], tv = await browser.newPage({ viewport: { width: 1920, height: 1080 } }); tv.on('pageerror', e => errors.push('tv ' + e.message));
      await tv.route(u => u.hostname !== '127.0.0.1', r => r.fulfill({ status: 404, body: '' }));
      await tv.addInitScript(l => {
        if (location.protocol === 'about:') return;
        window.tizen = { application: { getAppInfo: () => ({ version: 'test' }), launchAppControl() {} }, ApplicationControl: function () {} };
        for (const [k, v] of Object.entries({ session: { token: 'SECRET', user: { user_id: 1, user_name: 'Me' } }, profiles: { u1: { list: [], seen: true } }, lang: l, calm: true, openSound: false, taste: { guest: { marks: {}, asked: true } } })) if (localStorage.getItem('n30.' + k) === null) localStorage.setItem('n30.' + k, JSON.stringify(v));
      }, lang);
      await tv.goto(site); await tv.waitForSelector('.home .card'); await tv.waitForTimeout(1500); await tv.addStyleTag({ content: '#splash{display:none!important}' });
      const shot = (page, name) => page.screenshot({ path: path.join(out, `${lang}-${name}.png`) });

      // The code is on the TV after choosing the button below the keyboard, and it holds an address of this computer.
      await tv.evaluate(() => N.go('search', {}, { reset: true })); await tv.waitForSelector('.under .phone-key'); await tv.waitForTimeout(500);
      const layout = await tv.evaluate(() => { const r = s => document.querySelector(s).getBoundingClientRect(), k = r('.under .phone-key'), kb = r('.kb'); return { below: k.top >= kb.bottom - 8, inside: k.bottom <= 1044, wide: k.width }; });
      assert.ok(layout.below && layout.inside && layout.wide > 300, 'the button fits below the keyboard: ' + JSON.stringify(layout));
      await tv.evaluate(() => N.nav.focus(document.querySelector('.kb .grid .key:last-child'), true)); await tv.evaluate(() => N.nav.focus(document.querySelector('.qmic'), true)); await tv.keyboard.press(lang === 'fa' ? 'ArrowLeft' : 'ArrowRight');
      assert.ok(await tv.evaluate(() => N.nav.cur.classList.contains('qphone')), 'beside the microphone');
      await tv.evaluate(() => N.nav.focus(document.querySelector('.kb .fn .key'), true)); await tv.keyboard.press('ArrowDown'); assert.ok(await tv.evaluate(() => N.nav.cur.classList.contains('ask-key'))); await tv.keyboard.press('ArrowDown');
      assert.ok(await tv.evaluate(() => N.nav.cur.classList.contains('phone-key')), 'reachable with the remote'); await shot(tv, 'tv-search');
      await tv.keyboard.press('Enter'); await tv.waitForSelector('.phone-m.ready'); await tv.waitForTimeout(400); await shot(tv, 'tv-code');
      const address = await tv.textContent('.phone-m .addr'); assert.match(address, /^\d+\.\d+\.\d+\.\d+:813\d\/[a-z2-9]{8}$/);
      const url = 'http://' + address, base = url.slice(0, -9);

      // Only the secret address answers.
      assert.strictEqual((await fetch(base + '/')).status, 404); assert.strictEqual((await fetch(base + '/ahead')).status, 404);
      assert.strictEqual((await fetch(base + '/wrongkey')).status, 404); assert.strictEqual((await post(base + '/wrongkey', { text: 'x' })).status, 404);
      assert.strictEqual((await post(url, { text: 5 })).status, 400);

      const ph = await browser.newPage({ viewport: { width: 393, height: 760 }, deviceScaleFactor: 2, hasTouch: true, isMobile: true }); ph.on('pageerror', e => errors.push('phone ' + e.message)); ph.on('console', m => { if (m.type() === 'error') errors.push('phone ' + m.text()); });
      await ph.route(u => u.hostname === 'x.test', r => r.fulfill({ status: 200, contentType: 'image/svg+xml', body: '<svg xmlns="http://www.w3.org/2000/svg" width="2" height="3"/>' }));
      await ph.goto(url); await ph.waitForSelector('body.on'); await tv.waitForSelector('.phone-m.ok'); await tv.waitForTimeout(350); await shot(tv, 'tv-connected'); await shot(ph, 'phone-empty');
      await tv.waitForFunction(() => !document.querySelector('.phone-m')); assert.ok(await tv.evaluate(() => N.nav.cur.classList.contains('phone-key') && !N.nav.scopes.length), 'the panel closes by itself');
      assert.ok(await ph.evaluate(() => document.documentElement.scrollWidth <= innerWidth), 'no sideways scrolling');

      // Letters appear on the TV while typing; Enter shows the results and the remote starts at them.
      const text = lang === 'fa' ? 'جدایی نادر از سیمین' : 'project hail';
      await ph.tap('#t'); await ph.keyboard.type(text, { delay: 25 }); await tv.waitForFunction(t => document.querySelector('.qt').textContent === t, text); await shot(ph, 'phone-typing');
      await ph.keyboard.press('Enter'); await ph.waitForSelector('#send.sent'); await shot(ph, 'phone-sent');
      await tv.waitForFunction(() => N.nav.cur && N.nav.cur.closest('.rgrid')); assert.ok((await tv.evaluate(() => asked)).includes(text)); await tv.waitForTimeout(500); await shot(tv, 'tv-results');

      // What the remote changes is seen on the phone.
      await ph.waitForTimeout(1600); await tv.evaluate(() => document.querySelector('.kb .fn').children[2].click()); await ph.waitForFunction(() => document.querySelector('#t').value === '');

      // Any other sender may put in a whole sentence, such as a program that writes down speech. From Home it opens Search.
      await tv.evaluate(() => N.go('home', {}, { reset: true })); await tv.waitForSelector('.home .card'); await tv.waitForTimeout(700);
      assert.deepStrictEqual(await (await post(url, { text: ' Project  Hail Mary. ', done: true })).json(), { ok: true });
      await tv.waitForFunction(() => document.querySelector('.search .qt') && document.querySelector('.search .qt').textContent.trim() === 'Project Hail Mary' && N.nav.cur && N.nav.cur.closest('.rgrid'));
      await tv.keyboard.press('Escape'); await tv.waitForSelector('.home .card'); // Back returns to where the viewer was

      // A profile name.
      await tv.evaluate(() => N.go('profile', {})); await tv.waitForSelector('.pedit .phone-key'); await ph.waitForFunction(l => document.querySelector('#label').textContent === l, await tv.evaluate(() => N.t('profileName')));
      await ph.fill('#t', 'Sara'); await tv.waitForFunction(() => document.querySelector('.pedit .qt').textContent === 'Sara'); await tv.waitForTimeout(300); await shot(tv, 'tv-name');
      await ph.tap('#send'); await tv.waitForFunction(() => N.nav.cur && N.nav.cur.closest('.who-acts'));

      // The free TMDB key can be typed on the phone, but what is in the field is never told to a phone.
      await tv.evaluate(() => N.go('settings', { section: 'tmdb' }, { reset: true })); await tv.waitForSelector('.tk-pad .phone-key'); await ph.waitForFunction(l => document.querySelector('#label').textContent === l, await tv.evaluate(() => N.t('tmdb')));
      assert.ok(await ph.evaluate(() => document.querySelector('#type').className === 'locked mask' && !document.querySelector('#lock').hidden && !document.querySelector('.field').offsetWidth), 'an address that was typed in has no code to lock a key with');
      assert.strictEqual((await post(url, { text: 'abc123', field: 'key', done: true })).status, 403); assert.strictEqual((await post(url, { text: 'abc123' })).status, 403); // pasting with the code: tests/ai.cjs
      await tv.evaluate(() => N.go('settings', { section: 'phone' }, { reset: true })); await tv.waitForSelector('.spane .orow'); await tv.waitForTimeout(400); await shot(tv, 'tv-settings');

      // The menu has the code too, and gives the screen back afterwards.
      await tv.evaluate(() => { N.rail.enter(); N.nav.focus(N.rail.items.filter(b => b._key === 'phone')[0], true); }); await tv.waitForTimeout(400); await shot(tv, 'tv-menu'); await tv.keyboard.press('Enter'); await tv.waitForSelector('.phone-m.ready');
      await tv.keyboard.press('Escape'); assert.ok(await tv.evaluate(() => !N.rail.open && N.nav.cur && !N.rail.isRail(N.nav.cur)), 'back on the screen');

      // Sync: the newest place and marks win on both sides, for the profile the phone names. Nothing of the account is in it.
      const acct = await tv.evaluate(() => { let h = 2166136261; for (const c of N.store.get('phoneKey') + ':' + N.session.user.user_id) h = Math.imul(h ^ (c.charCodeAt(0) & 255), 16777619); return (h >>> 0).toString(16); });
      const hour = 3600e3, card = (id, name) => ({ id, title: { english: name }, options: { is_series: true }, image: { poster: { jpg: { medium: 'https://x.test/' + id + '.jpg' } } } });
      const sync = async q => { const r = await post(url + '/sync', Object.assign({ now: Date.now(), acct, who: { main: true } }, q)); assert.strictEqual(r.status, 200); return r.json(); };
      await tv.evaluate(h => { N.store.set('prog', { 501: { file_id: '5011', season: 1, episode: 1, time: 100, duration: 3000, ts: Date.now() - 5 * h }, 502: { file_id: '5021', season: 1, episode: 2, time: 900, duration: 3000, ts: Date.now() - h } });
        N.store.set('history', { 501: { post: { id: 501, title: { english: 'Old here' }, options: { is_series: true } }, ts: Date.now() - 5 * h }, 502: { post: { id: 502, title: { english: 'New here' }, options: { is_series: true } }, ts: Date.now() - h } }); N.taste.setWatched({ id: 503, title: { english: 'Seen' } }, true); }, hour);
      const place = (e, t, at) => ({ f: '9' + e, s: '1', e: String(e), t, d: 3000, at });
      const answer = await sync({ items: [{ id: '501', p: card('501', 'Old here'), r: place(3, 1234.5, Date.now() - hour) }, { id: '502', p: card('502', 'New here'), r: place(1, 5, Date.now() - 9 * hour) }, { id: '504', p: card('504', 'Phone only'), r: place(2, 60, Date.now() - 2 * hour), m: { r: 1, w: 1, t: Date.now() - 2 * hour } }, { id: '__proto__', p: card('__proto__', 'x'), r: place(1, 9, Date.now()) }], off: { 503: Date.now() + 1000 } });
      assert.deepStrictEqual(answer.items.map(x => x.id).sort(), ['501', '502', '503']); assert.strictEqual(answer.items.find(x => x.id === '502').r.t, 900); assert.ok(!/SECRET|token/.test(JSON.stringify(answer))); assert.strictEqual(answer.mine, true);
      const kept = await tv.evaluate(() => ({ a: N.progress.get('501'), b: N.progress.get('502'), c: N.progress.get('504'), seen: [N.taste.watched(503), N.taste.watched(504)], likes: N.taste.rating(504), cw: N.wp.cw([], []).posts.map(p => String(p.id)), odd: ({}).p }));
      assert.deepStrictEqual([kept.a.time, kept.a.episode, kept.b.time, kept.c.time, kept.seen, kept.likes, kept.odd], [1234, '3', 900, 60, [false, true], 1, undefined]); assert.ok(kept.cw.includes('504') && kept.cw.includes('501'), kept.cw.join());
      assert.strictEqual((await sync({ items: [], gone: { 504: Date.now() } })).items.length, 3); assert.ok(await tv.evaluate(() => !N.progress.get('504') && !N.wp.cw([], []).posts.some(p => String(p.id) === '504')), 'removed on the phone');
      assert.deepStrictEqual(await sync({ acct: 'other' }), { error: 'account' }); assert.deepStrictEqual(await sync({ who: { name: 'Sara' } }), { error: 'profile' });
      const own = await sync({ who: { name: 'Sara', color: '#17a673' }, make: true, items: [{ id: '505', p: card('505', 'Hers'), r: place(1, 77, Date.now()) }] }); assert.ok(!own.mine && !own.items.length);
      assert.ok(await tv.evaluate(() => { const p = N.profiles.all().find(p => p.name === 'Sara'), none = !N.progress.get('505'), was = N.profiles.id; N.profiles.id = p.id; const t = N.progress.get('505'); N.profiles.id = was; N.profiles.remove(p.id); return none && t.time === 77; }), 'a profile keeps its own');
      // Every episode has its own place, and its mark has its own time.
      const then = Date.now() - 3 * hour; await tv.evaluate(b => N.store.set('eps', { 501: { '1x1': [100, 3000, b, 1, b], '1x2': [5, 3000, b, 0, 0] } }), then);
      const epsBack = await sync({ eps: { 501: { '1x1': [50, 3000, then + hour, 0, 0], '1x2': [2, 9, then - hour, 1, then], '1x3': [7, 3000, then, 0, 0], 'x<': [1, 1, then, 1, then] }, __proto__: { '1x1': [1, 1, then, 1, then] } } });
      assert.deepStrictEqual(epsBack.eps['501']['1x1'].slice(0, 2), [100, 3000]); assert.deepStrictEqual(await tv.evaluate(() => { const e = N.store.get('eps')['501']; return [e['1x1'][0], e['1x1'][3], e['1x2'][0], e['1x2'][3], e['1x3'][0], Object.keys(e).length]; }), [50, 1, 5, 1, 7, 3]);
      // Taste taken back on the TV does not return from a phone that still has it, and nobody is asked twice to pick titles.
      const old = Date.now() - 1000, liked = { items: [{ id: '506', p: card('506', 'Liked'), m: { r: 1, w: 0, t: old } }, { id: '507', p: card('507', 'Liked and seen'), m: { r: 1, w: 1, t: old } }], asked: true };
      await sync(liked); assert.deepStrictEqual(await tv.evaluate(() => [N.taste.rating(506), N.taste.rating(507), N.taste.asked()]), [1, 1, true]);
      await tv.evaluate(() => N.taste.reset()); await sync(liked); assert.deepStrictEqual(await tv.evaluate(() => [N.taste.rating(506), N.taste.rating(507), N.taste.watched(507)]), [0, 0, true]);
      // The newest answer wins, each part of a mark on its own: a like here does not undo a watched mark from there, and the other way round.
      const ago = m => Date.now() - m * 60000, mark = (id, m) => ({ items: [{ id, p: card(id, 'Both ' + id), m }] }), say = id => tv.evaluate(id => [N.taste.opinion(id), N.taste.watched(id)], id);
      await tv.evaluate(p => N.taste.judge(p, 'like'), card('520', 'Both 520'));
      await sync(mark('520', { r: 0, f: 1, w: 1, l: 0, t: ago(9), to: ago(10), tw: ago(9), tl: 0 })); assert.deepStrictEqual(await say('520'), ['like', true], 'the TV said like later than the phone said love');
      await sync(mark('520', { r: 0, f: 1, w: 0, l: 0, t: Date.now() + 5, to: Date.now() + 5, tw: 0, tl: 0 })); assert.deepStrictEqual(await say('520'), ['love', true], 'the phone said love later');
      await sync({ items: [], off: { 520: ago(9) + 1000 } }); assert.deepStrictEqual(await say('520'), ['love', false], 'taken back before the love: only the older part goes');
      const back = (await sync({ items: [] })).items.find(x => x.id === '520').m; assert.ok(back.f === 1 && back.to > back.tw && back.tw > 0, JSON.stringify(back));
      await tv.evaluate(() => N.phone.sync()); await ph.waitForTimeout(900); assert.ok((await (await fetch(url + '/state')).json()).sync > Date.now() - 9000, 'the TV can ask too');
      await sync({}); assert.ok(await tv.evaluate(() => document.querySelector('#toast').textContent === N.t('syncDone')));
      // The profiles of both come together: made here or there, renamed, and deleted. What was used after it was deleted stays.
      const people = async (list, gone) => (await sync({ who: null, people: { main: { name: 'Me', color: '#2f7df6', t: 5 }, list, gone: gone || {} } })).people, names = p => p.list.map(x => x.name).sort().join();
      await tv.evaluate(() => { N.profiles.save(undefined, 'Tv only', '#17a673'); N.profiles.save(undefined, 'Both', '#17a673'); });
      let met = await people([{ k: 'aaa', name: 'both', color: '#e5173f', t: Date.now() + 9, last: Date.now() }, { k: 'bbb', name: 'Phone only', color: '#e5173f', t: 5, last: 5 }, { k: '__proto__', name: 'x', t: 1 }, null]);
      assert.strictEqual(names(met), 'Phone only,Tv only,both'); assert.ok(met.list.some(x => x.k === 'aaa' || x.name === 'both')); assert.strictEqual(met.main.name, 'Me');
      await sync({ who: { k: 'bbb', name: 'Phone only' }, items: [{ id: '530', p: card('530', 'Theirs'), r: place(1, 88, Date.now()) }] });
      met = await people([{ k: 'bbb', name: 'Renamed', color: '#e5173f', t: Date.now(), last: Date.now() }]); assert.ok(names(met).includes('Renamed') && !names(met).includes('Phone only'));
      assert.ok((await sync({ who: { k: 'bbb', name: 'Renamed' } })).items.some(x => x.id === '530'), 'renamed: keeps everything');
      met = await people([], { bbb: 1000 }); assert.ok(names(met).includes('Renamed'), 'used after it was deleted: stays');
      met = await people([], { bbb: Date.now() + 2000 }); assert.ok(!names(met).includes('Renamed') && met.gone.bbb); assert.deepStrictEqual(await sync({ make: true, who: { k: 'bbb', name: 'Renamed' } }), { error: 'profile' });
      const tvOnly = met.list.find(x => x.name === 'Tv only').k; met = await tv.evaluate(() => { N.profiles.all().slice(1).forEach(p => N.profiles.remove(p.id)); return N.profiles.wire(); }); assert.ok(met.gone[tvOnly] && !met.list.length);
      met = await people([{ k: tvOnly, name: 'Tv only', color: '#17a673', t: 5, last: 5 }]); assert.strictEqual(names(met), '', 'deleted here: does not come back');
      // the logo syncs, but the rail never starts there
      await tv.evaluate(() => { N.go('home', {}, { reset: true }); }); await tv.waitForFunction(() => N.nav.cur && N.nav.cur.classList.contains('f') && N.nav.cur.offsetWidth); await tv.waitForTimeout(900); await tv.evaluate(() => N.rail.enter()); assert.ok(await tv.evaluate(() => N.nav.cur.classList.contains('ri')));
      for (let i = 0; i < 12; i++) await tv.keyboard.press('ArrowUp'); assert.strictEqual(await tv.evaluate(() => N.nav.cur && N.nav.cur.className + '|' + N.nav.cur._key + '|' + N.rail.open + '|' + N.where() + '|' + N.nav.scopes.length), 'rail-brand focus|undefined|true|home|0'); await tv.keyboard.press('ArrowDown'); assert.ok(await tv.evaluate(() => N.nav.cur === N.rail.items[0])); await tv.evaluate(() => N.rail.close(true));
      await tv.evaluate(() => { N.progress.clear(); N.wp.clear(); N.store.del('gone'); N.store.del('taste'); N.taste.reload(); N.taste.finish([]); });

      // Results have pictures on the phone. A tap plays the title on the TV, and then the phone is the remote.
      const said = () => tv.evaluate(() => window.film), order = o => post(url, o).then(r => r.status);
      await tv.evaluate(() => N.go('home', {}, { reset: true })); await tv.waitForSelector('.home .card'); await tv.waitForTimeout(600);
      await ph.fill('#t', 'title'); await ph.waitForSelector('#list button:nth-child(9)'); await ph.waitForTimeout(500); await shot(ph, 'phone-results');
      await ph.tap('#list button:nth-child(4)'); await ph.waitForSelector('body.pick'); await ph.waitForTimeout(400); await shot(ph, 'phone-pick');
      await ph.tap('#pick-play'); await tv.waitForFunction(() => window.film); assert.deepStrictEqual(await said(), { id: 4, i: 0, t: 0 });
      await ph.waitForSelector('#now:not([hidden])'); await ph.waitForTimeout(1200); await shot(ph, 'phone-remote');
      // The code can be opened over a film, and OK there closes it without pausing.
      await tv.evaluate(() => N.phone.show()); await tv.waitForSelector('.phone-m.ready'); await tv.waitForTimeout(300); await shot(tv, 'tv-film-code'); await tv.keyboard.press('ArrowRight'); await tv.keyboard.press('Enter');
      assert.ok(await tv.evaluate(() => !N.nav.scopes.length && N.player.open && !N.player.paused), 'the film goes on');
      assert.strictEqual(await ph.textContent('#now-t'), await tv.evaluate(() => N.title(N.player.post)));
      await ph.tap('#pp'); await tv.waitForFunction(() => N.player.paused); await ph.tap('#pp'); await tv.waitForFunction(() => !N.player.paused);
      const was = await tv.evaluate(() => N.player.be.time()); await ph.tap('#fwd'); await ph.tap('#fwd'); await tv.waitForFunction(w => N.player.be.time() > w + 17, was);
      await ph.evaluate(() => { const r = document.querySelector('#seek'); r.value = 1500; r.dispatchEvent(new Event('input')); r.dispatchEvent(new Event('change')); }); await tv.waitForFunction(() => Math.abs(N.player.be.time() - 1500) < 5);
      await ph.waitForFunction(() => /^25:0/.test(document.querySelector('#at').textContent));
      await ph.tap('#more button:nth-child(1)'); await tv.waitForFunction(() => N.player.index === 1);
      // How subtitles look is folded away, and changes on the TV at once. What the TV does not offer is ignored.
      assert.ok(await ph.isHidden('#fold')); await ph.tap('#subs button:nth-child(2)'); await tv.waitForFunction(() => N.player.subLang === 'en'); await ph.waitForSelector('#fold:not([hidden])'); assert.ok(await ph.isHidden('#looks')); await ph.tap('#fold'); await ph.waitForSelector('#looks .subs:nth-child(4)');
      const row = (r, b) => ph.tap(`#looks .subs:nth-child(${r}) button:nth-child(${b})`), looks = () => tv.evaluate(() => N.player.subLook());
      await row(1, 3); await row(1, 3); await row(1, 3); await row(2, 3); await row(3, 2); await row(4, 1); await tv.waitForFunction(() => N.player.subLook().dim === 0.9); assert.deepStrictEqual(await looks(), { off: 1.5, size: 54, color: '#ffeb3b', dim: 0.9 });
      assert.deepStrictEqual(await tv.evaluate(() => { const s = document.querySelector('#subtitle').style; return [s.fontSize, s.color]; }), ['54px', 'rgb(230, 212, 53)']); await ph.waitForTimeout(700); await ph.evaluate(() => document.querySelector('#looks').scrollIntoView({ block: 'end' })); await shot(ph, 'phone-subtitles');
      assert.strictEqual(await ph.textContent('#looks .val'), '+1.5 s'); await row(1, 2); await tv.waitForFunction(() => N.player.subLook().off === 0);
      for (const bad of [{ id: 'size', v: 900 }, { id: 'color', v: '#123456' }, { id: 'dim', v: 7 }, { id: 'off', v: 1e9 }, { id: 'token', v: 1 }]) assert.strictEqual(await order(Object.assign({ do: 'look' }, bad)), 200); assert.strictEqual(await order({ do: 'look', id: 'color', v: 'red' }), 400); assert.strictEqual(await order({ do: 'look', id: 'size' }), 400);
      await tv.waitForTimeout(300); assert.deepStrictEqual(await looks(), { off: 0, size: 54, color: '#ffeb3b', dim: 0.9 });
      // Another title is looked up without touching the film.
      await ph.fill('#t', 'another'); await tv.waitForFunction(() => asked.includes('another')); await ph.waitForSelector('#list button:nth-child(9)'); assert.ok(await tv.evaluate(() => N.player.open)); await ph.waitForTimeout(400); await shot(ph, 'phone-busy');
      // The iPhone app hands over a film at its second.
      assert.strictEqual(await order({ do: 'play', id: '7', s: '1', e: '3', t: 754 }), 200); await tv.waitForFunction(() => film.id === 7); assert.deepStrictEqual(await said(), { id: 7, i: 2, t: 754 });
      // Orders outside the list are refused, and nothing about the account or the stream is told.
      for (const bad of [{ do: 'eval' }, { do: 'play' }, { do: 'play', id: '../x' }, { do: 'play', id: { toString: 1 } }, { do: 'seek' }, { do: 'seek', t: 'x' }]) assert.strictEqual(await order(bad), 400, JSON.stringify(bad));
      await ph.waitForTimeout(900); const told = await (await fetch(url + '/state')).text(); assert.ok(!/SECRET|m3u8|token/.test(told), told); assert.ok(JSON.parse(told).play.t >= 754);
      assert.strictEqual(await order({ do: 'stop' }), 200); await tv.waitForFunction(() => !N.player.open); await ph.waitForSelector('#now', { state: 'hidden' });

      // One press goes on with what was watched last: Home opens on it, and PLAY does it from any screen.
      await tv.evaluate(() => { N.api.drop(['continue_watching']); N.go('settings', {}, { reset: true }); }); await tv.waitForTimeout(500); await tv.evaluate(() => { film = null; });
      await tv.evaluate(() => N.nav.onPlay()); await tv.waitForFunction(() => window.film); assert.strictEqual((await said()).id, 7); await tv.evaluate(() => N.player.close());
      await ph.waitForSelector('#last:not([hidden])', { timeout: 9000 }); await ph.fill('#t', ''); await ph.waitForTimeout(900); await shot(ph, 'phone-continue');
      await tv.reload(); await tv.waitForSelector('.home .card'); await tv.waitForTimeout(1500); await tv.addStyleTag({ content: '#splash{display:none!important}' }); await shot(tv, 'tv-home');
      assert.match(await tv.textContent('.bb-eyebrow'), /S1 · E3/); await tv.keyboard.press('Enter'); await tv.waitForFunction(() => window.film); assert.strictEqual((await said()).id, 7); await tv.evaluate(() => N.player.close());
      // Orders work without opening Search first, because this phone was here before.
      await ph.waitForSelector('body.on', { timeout: 9000 }); await tv.evaluate(() => { film = null; }); assert.strictEqual(await order({ do: 'continue' }), 200); await tv.waitForFunction(() => window.film); await tv.evaluate(() => N.player.close());

      // Somebody has to be chosen first: the phone can do that too, and then the order that waited is carried out.
      await tv.evaluate(() => { N.profiles.save('x', 'Sara', '#17a673'); film = null; N.go('profiles', { first: true }, { reset: true }); }); await ph.waitForSelector('#people button:nth-child(2)'); await ph.waitForTimeout(400); await shot(ph, 'phone-who');
      assert.strictEqual(await order({ do: 'play', id: '5' }), 200); await ph.waitForTimeout(600); assert.strictEqual(await said(), null);
      await ph.tap('#people button:nth-child(1)'); await tv.waitForFunction(() => window.film); assert.strictEqual((await said()).id, 5); await tv.evaluate(() => { N.player.close(); N.profiles.all().slice(1).forEach(p => N.profiles.remove(p.id)); });

      // The app is closed, then opened again: the phone finds it as soon as Search is open.
      await tv.goto('about:blank'); await ph.waitForSelector('body.off', { timeout: 9000 }); assert.strictEqual((await post(url, { text: 'x' })).status, 409);
      await tv.goto(site); await tv.waitForSelector('.home .card'); await tv.waitForTimeout(1300); await tv.evaluate(() => N.go('search', {}, { reset: true })); await ph.waitForSelector('body.on', { timeout: 9000 });
      assert.deepStrictEqual(errors.filter(e => !/409/.test(e)), []); await ph.close(); await tv.close();
      console.log('phone ' + lang + ': pass');
    }
  } finally { await Promise.race([browser.close(), new Promise(r => setTimeout(r, 5000))]); } // it sometimes never ends
  process.exit(0);
})().catch(e => { console.error(e); process.exit(1); });
