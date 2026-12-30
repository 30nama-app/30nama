/* Suggestions from OpenAI on the TV: node tests/ai.cjs (needs playwright, like phone.cjs, and the same free ports). OpenAI is played by this test. */
const http = require('http'), fs = require('fs'), path = require('path'), assert = require('assert');
const { chromium } = require('playwright');
const root = path.resolve(__dirname, '../tizen-app'), out = process.env.ARTIFACT_DIR || path.resolve(__dirname, '../test-results');
fs.mkdirSync(out, { recursive: true });

// Both apps ask with the same words.
{
  const swift = fs.readFileSync(path.resolve(__dirname, '../ios-app/Nama/Ask/Ask.swift'), 'utf8'), js = fs.readFileSync(path.join(root, 'js/ai.js'), 'utf8');
  const A = { OWN: eval(js.match(/A\.OWN = ('.*');/)[1]) };
  for (const [name, own] of [['ASK', 'askRules'], ['PICK', 'pickRules'], ['TITLE', 'titleRules'], ['KNOW', 'knowRules']]) {
    const there = swift.match(new RegExp('let ' + own + ' = """\\n([\\s\\S]*?)\\n *"""'))[1].split('\n').map(l => l.trim()).join('\n');
    assert.strictEqual(there, eval(js.match(new RegExp('A\\.' + name + " = (\\[[\\s\\S]*?\\]\\.join\\('\\\\n'\\))"))[1]), own + ' differs from ai.js');
  }
}
require('../tizen-app/service/service.js');
// A raw control character in the phone's page does not survive the browser.
assert.ok(!/[\x00-\x08\x0b\x0c\x0e-\x1f\x80-\x9f]/.test(eval(fs.readFileSync(path.join(root, 'service/phone.js'), 'utf8').split('var PAGE = ')[1].replace(/;\s*$/, ''))));
const NAMES = ['Arrival', 'Interstellar', 'Gravity', 'Solaris', 'Moon', 'Contact', 'Ad Astra', 'Sunshine', 'Stalker', 'Annihilation', 'Dark', 'Severance', 'Coherence'];
const API = `;(function(){var names=${JSON.stringify(NAMES)},posts=names.map(function(n,i){return {id:i+1,title:{english:n,local:n},plot:{english:'The plot of '+n,local:'داستان '+n},info:{year:2010+i},genre:[{name:'Drama',slug:'drama'}],options:{is_series:i>9},score:{imdb:{score:'8.1',votes:90000}},image:{}};});
  window.posts=posts;N.api.init=function(){return Promise.resolve();};N.api.call=function(){return Promise.resolve({success:true,result:{}});};
  N.api.get=function(a,p){if(a==='home_stream')return Promise.resolve({hero_header:{posts:posts.slice(0,3)},suggested:{posts:posts},movies:{posts:posts}});if(a==='search')return Promise.resolve({posts:posts,pages:1});if(a==='user_list'&&p.group==='watchlist')return Promise.resolve({posts:[posts[12]]});if(a==='single')return Promise.resolve(posts[p.post_id-1]);return Promise.resolve({});};})();`;
const LOOKUP = `;(function(){N.discover.lookup=function(it){return new Promise(function(r){setTimeout(function(){r(posts.filter(function(p){return p.title.english===it.t;})[0]||null);},20+it.t.length*3);});};})();`;
const files = http.createServer((req, res) => {
  const rel = new URL(req.url, 'http://x').pathname.replace(/^\/$/, '/index.html'), file = path.join(root, rel);
  if (rel.includes('..') || rel.includes('$') || !fs.existsSync(file)) { res.writeHead(rel.endsWith('.js') ? 200 : 404, { 'Content-Type': 'text/javascript' }); res.end(); return; }
  const type = { '.html': 'text/html', '.js': 'text/javascript', '.css': 'text/css', '.png': 'image/png', '.woff2': 'font/woff2' }[path.extname(file)] || 'text/plain';
  let body = fs.readFileSync(file); if (rel === '/js/api.js') body = body + API; if (rel === '/js/discover.js') body = body + LOOKUP;
  res.writeHead(200, { 'Content-Type': type }); res.end(body);
});
const KEY = 'sk-proj-' + 'Test_key-0123456789'.repeat(6), post = (url, body) => fetch(url, { method: 'POST', body: JSON.stringify(body) });
const titles = (list, why) => list.map((t, i) => ({ title: t, year: 2010 + Math.max(0, NAMES.indexOf(t)), series: NAMES.indexOf(t) > 9, reason: why + ' ' + (i + 1) }));
(async () => {
  await new Promise(r => files.listen(0, '127.0.0.1', r)); const site = `http://127.0.0.1:${files.address().port}/`;
  const browser = await chromium.launch({ executablePath: process.env.CHROME_PATH || '/Applications/Google Chrome.app/Contents/MacOS/Google Chrome', headless: true, args: ['--no-first-run'] });
  try {
    for (const lang of process.env.TV_LANG ? [process.env.TV_LANG] : ['en', 'fa']) {
      const errors = [], sent = [], wire = [], tv = await browser.newPage({ viewport: { width: 1920, height: 1080 } }); tv.on('pageerror', e => errors.push('tv ' + e.message));
      tv.setDefaultTimeout(8000); let answer = null, code = 200, wait = 0;
      await tv.route(u => u.hostname !== '127.0.0.1', async r => {
        const q = r.request(), cors = { 'Access-Control-Allow-Origin': '*', 'Access-Control-Allow-Headers': 'authorization,content-type' };
        if (new URL(q.url()).hostname !== 'api.openai.com') return r.fulfill({ status: 404, body: '' });
        if (q.method() === 'OPTIONS') return r.fulfill({ status: 200, headers: cors });
        if (q.headers().authorization !== 'Bearer ' + KEY) return r.fulfill({ status: 401, headers: cors, json: { error: { message: 'Incorrect key: sk-wrong' } } });
        if (q.url().endsWith('/models')) return r.fulfill({ status: 200, headers: cors, json: { data: [] } });
        sent.push(q.postDataJSON()); if (wait) await new Promise(x => setTimeout(x, wait));
        return r.fulfill({ status: code, headers: cors, json: code === 200 ? { output: [{ type: 'reasoning' }, { content: [{ type: 'output_text', text: JSON.stringify(answer) }] }] } : { error: { code: 'insufficient_quota', message: 'x' } } });
      });
      await tv.addInitScript(l => {
        if (location.protocol === 'about:') return;
        window.tizen = { application: { getAppInfo: () => ({ version: 'test' }), launchAppControl() {} }, ApplicationControl: function () {} };
        for (const [k, v] of Object.entries({ session: { token: 'SECRET', user: { user_id: 1, user_name: 'Me' } }, profiles: { u1: { list: [], seen: true } }, lang: l, calm: true, openSound: false, taste: { u1: { marks: {}, hide: {}, off: {}, asked: true } } })) if (localStorage.getItem('n30.' + k) === null) localStorage.setItem('n30.' + k, JSON.stringify(v));
      }, lang);
      await tv.goto(site); await tv.waitForSelector('.home .card'); await tv.waitForTimeout(1200); await tv.addStyleTag({ content: '#splash{display:none!important}' });
      const shot = (page, name) => page.screenshot({ path: path.join(out, `${lang}-${name}.png`) }), T = (k, v) => tv.evaluate(([k, v]) => N.t(k).replace('%', v || '%'), [k, v]), home = async () => { await tv.evaluate(() => N.go('home', {}, { reset: true })); await tv.waitForSelector('.home .card'); await tv.waitForTimeout(500); };

      // Without a key Home has no such row, and Ask leads to the place where one is added.
      assert.ok(!await tv.$('.ai-card')); await tv.evaluate(() => N.go('ask', {})); await tv.waitForSelector('.ask .btn'); await tv.waitForTimeout(300); await tv.keyboard.press('Enter'); await tv.waitForSelector('.spane .orow'); await tv.waitForTimeout(300); await shot(tv, 'ai-settings-empty');
      assert.ok(await tv.evaluate(() => { const r = [...document.querySelectorAll('.srow')].pop().getBoundingClientRect(), p = document.querySelector('.spane').getBoundingClientRect(); return r.bottom <= 1050 && p.bottom <= 1060; }), 'the settings fit on the screen');

      // The key is pasted on a phone that scanned the code. On its way it cannot be read, and nobody can put one in without the code.
      await tv.evaluate(() => N.phone.show()); await tv.waitForSelector('.phone-m.ready'); const url = 'http://' + await tv.textContent('.phone-m .addr'), seal = await tv.evaluate(async () => { const f = window.fetch; let c = ''; window.fetch = (u, o) => { try { c = JSON.parse(o.body).seal || c; } catch (e) {} return f(u, o); }; N.phone.sync(); await new Promise(r => setTimeout(r, 1200)); window.fetch = f; return c; }); assert.match(seal, /^[a-z2-9]{26}$/);
      const ph = await browser.newPage({ viewport: { width: 393, height: 760 }, deviceScaleFactor: 2, hasTouch: true, isMobile: true }); ph.setDefaultTimeout(8000); ph.on('pageerror', e => errors.push('phone ' + e.message)); ph.on('request', r => wire.push(r.url() + ' ' + (r.postData() || '')));
      await ph.goto(url + '#' + seal); await ph.waitForSelector('body.on'); await ph.waitForSelector('#type.mask:not(.locked)'); await tv.waitForFunction(() => !document.querySelector('.phone-m'));
      const state = async () => (await fetch(url + '/state')).text();
      assert.strictEqual((await post(url, { text: KEY, field: 'ai', done: true })).status, 403); assert.strictEqual((await post(url, { seal: { n: '0'.repeat(32), c: 'aa', t: '0'.repeat(64) }, field: 'ai', done: true })).status, 403); assert.ok(!await tv.evaluate(() => N.ai.ready()));
      await ph.fill('#t', 'sk-' + 'wrong'.repeat(8)); await ph.tap('#send'); await tv.waitForSelector('.orow .v.bad'); assert.strictEqual(await tv.textContent('.orow .v.bad'), await T('ai_badKey'));
      await ph.fill('#t', ' ' + KEY + ' '); await ph.waitForTimeout(300); await shot(ph, 'ai-phone-key'); await ph.tap('#send'); await tv.waitForFunction(() => N.ai.ready()); await tv.waitForSelector('.orow .v.ok'); await ph.waitForFunction(() => !document.querySelector('#t').value); await tv.waitForTimeout(400); await shot(tv, 'ai-settings');
      const locked = wire.find(w => /"seal"/.test(w)); assert.ok(locked && !wire.some(w => w.includes('sk-') || w.includes(seal)), 'only locked text went over the Wi-Fi'); assert.ok(!(await state()).includes('sk-') && !(await state()).includes(seal));
      assert.ok(!(await tv.evaluate(() => document.body.innerHTML)).includes('sk-proj'), 'never shown'); assert.strictEqual(await tv.evaluate(() => N.store.get('aiKey')), KEY);

      // Home: with nothing to go by it says so. Then the picks come right after Continue watching, with a reason, and only when asked for.
      await home(); assert.strictEqual(await tv.textContent('.hrow .hrow-h'), await tv.evaluate(() => document.querySelector('.ai-card').closest('.hrow').querySelector('.hrow-h').textContent)); await tv.keyboard.press('ArrowDown'); await tv.waitForTimeout(400); await shot(tv, 'ai-home-first');
      await tv.keyboard.press('Enter'); await tv.waitForFunction(t => document.querySelector('#toast').textContent === t, await T('ai_noTaste')); assert.strictEqual(sent.length, 0);
      assert.deepStrictEqual(await tv.evaluate(() => N.discover.saved().map(p => N.title(p))), ['Coherence'], 'saved on the site; alone it is not a taste');
      await tv.evaluate(() => { N.taste.rate(posts[0], 1); N.taste.setWatched(posts[1], true); N.taste.rate(posts[2], -1); N.taste.hideGenre('horror', 'Horror', true); N.taste.noteList(posts[3], 'watchlist', true); });
      answer = { about: 'You like quiet science fiction with a big idea.', titles: titles(['Interstellar', 'Moon', 'Gravity', 'Contact', 'Nowhere Film', 'Coherence', 'Moon', 'Stalker', 'Dark', 'Severance', 'Annihilation', 'Sunshine'], 'As calm as Arrival, reason') }; wait = 900;
      await tv.keyboard.press('Enter'); await tv.waitForSelector('.ai-card.busy'); await tv.waitForTimeout(400); await shot(tv, 'ai-home-busy'); await tv.keyboard.press('Enter'); await tv.waitForFunction(() => N.ai.picks()); await tv.waitForTimeout(500);
      const picked = () => tv.evaluate(() => [...document.querySelector('.ai-card').closest('.hrow').querySelectorAll('.card')].slice(1).map(c => N.title(c._post)));
      assert.deepStrictEqual(await picked(), ['Moon', 'Contact', 'Stalker', 'Dark', 'Severance', 'Annihilation', 'Sunshine'], 'without the watched, the rated and what 30nama does not have'); assert.strictEqual(sent.length, 1, 'a second press asks nothing');
      assert.deepStrictEqual(await tv.evaluate(() => [N.title(N.nav.cur._post), document.querySelector('.bb-plot').textContent]), ['Moon', 'As calm as Arrival, reason 2']); await shot(tv, 'ai-home');
      const said = sent[0].input[0].content; assert.deepStrictEqual(said.split('\n'), ['Liked: Arrival (2010)', 'Not interested in: Gravity (2012)', 'Watched to the end: Interstellar (2011)', 'On their watchlist, not seen yet: Solaris (2013); Coherence (2022, series)', 'Genres they do not want: Horror']);
      assert.ok(!sent[0].store && sent[0].text.format.strict && sent[0].instructions.includes(lang === 'fa' ? 'in Persian' : 'in English') && !/%LANG%|SECRET|"Me"/.test(JSON.stringify(sent[0])));
      await tv.keyboard.press(lang === 'fa' ? 'ArrowRight' : 'ArrowLeft'); await tv.waitForTimeout(300); assert.ok(await tv.evaluate(() => N.nav.cur.classList.contains('ai-card') && N.nav.cur.getBoundingClientRect().left >= 90 && N.nav.cur.getBoundingClientRect().right <= 1830)); await shot(tv, 'ai-home-button');
      await home(); assert.strictEqual(sent.length, 1, 'never by itself'); answer.titles = titles(['Ad Astra', 'Contact', 'Sunshine', 'Dark'], 'New'); await tv.keyboard.press('ArrowDown'); await tv.keyboard.press(lang === 'fa' ? 'ArrowRight' : 'ArrowLeft'); await tv.keyboard.press('Enter');
      await tv.waitForFunction(() => /^Ad Astra/.test(N.title(document.querySelector('.ai-card').nextSibling._post))); assert.match(sent[1].input[0].content, /Suggested before, do not repeat: Moon \(2014\); Contact/);
      code = 429; await tv.evaluate(() => N.ai.refresh().catch(e => { window.why = N.ai.say(e); })); assert.strictEqual(await tv.evaluate(() => why), await T('ai_noCredit')); assert.strictEqual((await picked())[0], 'Ad Astra', 'the old list stays'); code = 200;

      // A question in plain words, from the phone and on the TV.
      answer = { want: 'new', titles: titles(['Interstellar', 'Moon', 'Gravity', 'Contact', 'Stalker', 'Solaris'], 'Slow and quiet, set far from home, reason') }; await tv.evaluate(() => N.go('search', {}, { reset: true })); await tv.waitForSelector('.ask-key'); await tv.waitForTimeout(500); await shot(tv, 'ai-search');
      assert.ok(await tv.evaluate(() => { const r = s => document.querySelector(s).getBoundingClientRect(); return r('.under .phone-key').bottom <= r('.kb-hint').top && r('.kb-hint').bottom <= 1062; }), 'the buttons fit below the keyboard');
      await ph.waitForFunction(() => document.querySelector('#type').className === ''); await ph.fill('#t', 'something calm in space'); await ph.waitForSelector('#ask:not([hidden])'); await tv.waitForSelector('.sug-ask'); await tv.waitForTimeout(500); await shot(ph, 'ai-phone-search'); await shot(tv, 'ai-search-line');
      await ph.tap('#ask'); await tv.waitForSelector('.ask .askst'); await tv.waitForTimeout(350); await shot(tv, 'ai-ask-busy'); await tv.waitForFunction(() => N.ai.chat && !N.ai.chat.state); await tv.waitForTimeout(400); await shot(tv, 'ai-ask');
      const found = () => tv.evaluate(() => [...document.querySelectorAll('.ask .card')].map(c => N.title(c._post))); assert.deepStrictEqual(await found(), ['Moon', 'Contact', 'Stalker', 'Solaris']); assert.ok(await tv.evaluate(() => N.title(N.nav.cur._post) === 'Moon'));
      await ph.waitForSelector('#list button:nth-child(4)'); assert.match(await ph.textContent('#list .why'), /reason 2/); await shot(ph, 'ai-phone-ask'); assert.match(sent[3].input[0].content, /Not interested in: Gravity/); assert.strictEqual(sent[3].input[1].content, 'something calm in space');
      // One particular title may be a hidden one; the others stay out. The talk before is known.
      answer = { want: 'one', titles: titles(['Gravity', 'Interstellar', 'Sunshine'], 'It is this one') }; await ph.fill('#t', 'the one with Sandra Bullock'); await ph.tap('#send'); await tv.waitForFunction(() => N.ai.chat.q.startsWith('the one') && !N.ai.chat.state); assert.deepStrictEqual(await found(), ['Gravity', 'Interstellar', 'Sunshine']); assert.strictEqual(sent[4].input.length, 4);
      answer = { want: 'seen', titles: titles(['Gravity', 'Interstellar'], 'Seen') }; await tv.evaluate(() => N.ai.ask('something to watch again')); await tv.waitForFunction(() => N.ai.chat.q.startsWith('something') && !N.ai.chat.state); assert.deepStrictEqual(await found(), ['Interstellar']);
      await tv.waitForTimeout(300); await tv.keyboard.press('Enter'); await tv.waitForSelector('.det'); await tv.waitForTimeout(600); await tv.keyboard.press('Escape'); await tv.waitForSelector('.ask .card'); assert.deepStrictEqual(await found(), ['Interstellar'], 'Back returns to the answer');
      await tv.evaluate(() => { N.store.set('aiTaste', false); N.ai.forget(); }); await tv.waitForTimeout(400); await shot(tv, 'ai-ask-empty'); await tv.evaluate(() => N.ai.ask('anything')); await tv.waitForFunction(() => N.ai.chat && !N.ai.chat.state); assert.strictEqual(sent[sent.length - 1].input.length, 1, 'no taste when it is off');
      await tv.evaluate(() => N.ai.refresh().catch(e => { window.why = N.ai.say(e); })); assert.strictEqual(await tv.evaluate(() => why), await T('ai_tasteOff')); await tv.evaluate(() => N.store.set('aiTaste', true));

      // The newest list is the one on both the TV and the iPhone. The key is never part of it.
      const acct = await tv.evaluate(() => { let h = 2166136261; for (const c of N.store.get('phoneKey') + ':' + N.session.user.user_id) h = Math.imul(h ^ (c.charCodeAt(0) & 255), 16777619); return (h >>> 0).toString(16); });
      const sync = async q => (await post(url + '/sync', Object.assign({ now: Date.now(), acct, who: { main: true }, items: [] }, q))).json(), item = n => ({ p: { id: String(NAMES.indexOf(n) + 1), title: { english: n }, options: {}, image: {} }, w: 'From the phone' });
      const got = await sync({ ai: { t: Date.now() - 9e6, about: 'old', items: [item('Dark')], past: [] } }); assert.strictEqual(got.ai.items[0].p.title.english, 'Ad Astra'); assert.ok(!JSON.stringify(got).includes('sk-')); await home(); assert.strictEqual((await picked())[0], 'Ad Astra');
      await sync({ ai: { t: Date.now(), about: 'new', items: [item('Stalker'), item('Gravity'), item('Moon'), { p: { id: '__proto__' } }, null], past: ['Stalker (2018)'] } }); await tv.waitForTimeout(300); await home(); assert.deepStrictEqual(await picked(), ['Stalker', 'Moon']);
      // Hidden titles go both ways and stay apart from a dislike.
      const film = n => ({ p: item(n).p, t: Date.now() }), hid = () => tv.evaluate(() => [N.taste.titleHidden(9), N.taste.titleHidden(10), N.taste.opinion(9)]);
      await tv.evaluate(() => N.taste.hideTitle(posts[9], true)); const back = await sync({ titles: [{ p: { id: '9', title: { english: 'Ninth' }, options: {}, image: {} }, t: Date.now() }, null, { p: { id: '__proto__' }, t: 5 }] });
      assert.deepStrictEqual(back.titles.map(x => x.p.id), ['10']); assert.deepStrictEqual(await hid(), [true, true, '']); assert.ok(/Not interested in: .*Ninth/.test(await tv.evaluate(() => N.ai.person())));
      await sync({ off: { 't:9': Date.now() + 5, 't:10': Date.now() + 5 } }); assert.deepStrictEqual(await hid(), [false, false, '']);
      // One button for dislike, like and love: the current answer is in red, and pressing it again takes it back.
      await tv.evaluate(() => N.go('details', { id: 10 })); await tv.waitForSelector('.btn.rate'); assert.strictEqual(await tv.evaluate(() => document.querySelectorAll('.lib-favorite,.rate-up,.rate-down').length), 0);
      const rate = async key => { await tv.evaluate(() => N.nav.focus(document.querySelector('.btn.rate'), true)); await tv.keyboard.press('Enter'); await tv.waitForSelector('.modal.rate.show'); await tv.waitForTimeout(350); if (key) { await tv.keyboard.press(key); await tv.waitForTimeout(150); } };
      const now = () => tv.evaluate(() => [N.taste.opinion(10), document.querySelector('.btn.rate .io-label').textContent, document.querySelector('.btn.rate .ico use').getAttribute('href') || '', document.querySelector('.btn.rate').classList.contains('on')]);
      const [toLove, toNope] = lang === 'fa' ? ['ArrowLeft', 'ArrowRight'] : ['ArrowRight', 'ArrowLeft'];
      await rate(toLove); await shot(tv, 'rate'); assert.strictEqual(await tv.evaluate(() => document.querySelectorAll('.modal .rt').length), 3); await tv.keyboard.press('Enter'); await tv.waitForTimeout(400); assert.deepStrictEqual(await now(), ['love', await T('love'), '#i-heart', true]); await shot(tv, 'rate-done');
      await rate(); assert.ok(await tv.evaluate(() => N.nav.cur.classList.contains('on'))); await shot(tv, 'rate-again'); await tv.keyboard.press('Enter'); await tv.waitForTimeout(400); assert.deepStrictEqual(await now(), ['', await T('rate'), '#i-up', false]);
      await rate(toNope); await tv.keyboard.press('Enter'); await tv.waitForTimeout(400); assert.deepStrictEqual(await now(), ['nope', await T('nope'), '#i-down', true]);
      const lists = await tv.evaluate(async () => { await N.taste.judge(posts[6], 'like'); await N.taste.judge(posts[5], 'love'); await N.taste.judge(posts[4], 'love'); await new Promise(r => setTimeout(r, 5)); N.taste.rate(posts[5], 1); N.taste.setWatched(posts[1], true); await N.taste.judge(posts[1], 'nope'); return N.ai.person().split('\n').slice(0, 4); });
      assert.deepStrictEqual(lists, ['Loved: Contact (2015); Moon (2014)', 'Liked: Ad Astra (2016); Arrival (2010)', 'Watched and disliked: Interstellar (2011)', 'Not interested in: Annihilation (2019); Gravity (2012)'], 'loved, liked and disliked apart; liked and a favorite is loved');
      await tv.evaluate(() => [1, 4, 5, 6, 9].forEach(i => N.taste.judge(posts[i], ''))); await home();
      assert.deepStrictEqual(await tv.evaluate(() => { N.taste.noteList(posts[12], 'watchlist', true); N.taste.noteList(posts[12], 'watchlist', false); return N.discover.saved().length; }), 0, 'taken off the watchlist');
      // "Will I like it?": asked once, kept for this profile, and never mixed up with what the choices alone say.
      await tv.evaluate(() => { N.taste.rate(posts[0], 1); N.ai.setWords('  No horror,\n please '); }); const asked = sent.length;
      answer = { sure: true, score: 8, why: 'You liked Arrival, and this has the same quiet wonder. Its pace may feel slow on a tired evening.', feel: 'Still and a little lonely, then warm.', story: 'It is about what a person owes to the people who made them, and to themselves.', world: 'A near future in plain white rooms, with a soft piano.', suits: 'From about twelve, on a calm evening, alone or with one other person.' };
      await tv.evaluate(() => N.go('details', { id: 5 })); await tv.waitForSelector('.btn.ai-will'); await tv.waitForTimeout(500); assert.strictEqual(sent.length, asked, 'never by itself'); await tv.evaluate(() => N.nav.focus(document.querySelector('.ai-will'), true)); await tv.waitForTimeout(300); await shot(tv, 'ai-title-button');
      wait = 500; await tv.keyboard.press('Enter'); await tv.waitForSelector('.d-ai.busy'); await tv.keyboard.press('Enter'); await tv.waitForSelector('.rv-sheet.show'); wait = 0; await tv.waitForTimeout(500); await shot(tv, 'ai-title-sheet');
      assert.strictEqual(sent.length, asked + 1); const v = sent[asked]; assert.strictEqual(v.model, 'gpt-6-luna'); assert.ok(!v.tools && !v.store && /Arrival/.test(v.input[0].content) && /In their own words: No horror, please$/.test(v.input[0].content) && /^The title:\nMoon \(2014\)\nKind: film\nGenres: Drama[^]*Plot: The plot of Moon$/.test(v.input[1].content), JSON.stringify(v.input));
      await tv.keyboard.press('Escape'); await tv.waitForTimeout(500); assert.ok(await tv.evaluate(() => document.querySelector('.d-ai').offsetHeight > 0 && document.querySelector('.d-ai b').textContent.includes('8/10') && document.querySelector('.d-btns').getBoundingClientRect().bottom < 1000)); await shot(tv, 'ai-title');
      await tv.keyboard.press('Enter'); await tv.waitForSelector('.rv-sheet.show'); assert.strictEqual(sent.length, asked + 1, 'kept'); await tv.keyboard.press('Escape');
      await tv.evaluate(() => { posts[7].info.year = new Date().getFullYear(); return N.ai.judge(posts[7]).then(() => { posts[7].info.year = 2017; }); }); assert.strictEqual(sent[asked + 1].tools[0].type, 'web_search', 'a new title may be looked up');
      answer = { headline: 'Quiet science fiction with a big heart', summary: 'You look for calm films that take one large idea seriously. Arrival and Moon show it best: few people, much silence, and a question that stays.', likes: ['Lonely settings, like Moon', 'Ideas before action, like Arrival', 'Endings that leave something open'], avoids: ['Loud rescue stories'], surprise: 'Almost all of your favourites have a very small cast.' };
      await tv.evaluate(() => N.go('ai', {}, { reset: true })); await tv.waitForSelector('.ai-know'); await tv.waitForTimeout(400); await tv.evaluate(() => N.ai.learn()); await tv.waitForTimeout(400); await shot(tv, 'ai-knows');
      const k = sent[asked + 2]; assert.strictEqual(k.model, 'gpt-6-luna'); assert.ok(/Arrival/.test(k.input[0].content) && !/horror, please/.test(JSON.stringify(k)), 'only from the choices');
      await tv.keyboard.press('ArrowDown'); await tv.waitForTimeout(400); await ph.waitForFunction(l => document.querySelector('#t').placeholder === l || document.body.textContent.includes(l), await T('aiWords')); await ph.fill('#t', 'No horror. Light on weekends.'); await ph.waitForTimeout(300); await shot(tv, 'ai-words'); await ph.tap('#send'); await tv.waitForFunction(() => N.ai.words() === 'No horror. Light on weekends.');
      await tv.keyboard.press('ArrowDown'); await tv.waitForTimeout(400); await shot(tv, 'ai-picks'); await tv.evaluate(() => N.rail.enter()); await tv.waitForTimeout(400); await shot(tv, 'ai-rail'); assert.ok(await tv.evaluate(() => [...document.querySelectorAll('.ri')].pop().getBoundingClientRect().bottom <= 1060)); await tv.evaluate(() => N.rail.close(true));
      // On both devices the newest of each; another profile has its own.
      await tv.waitForTimeout(1200); const mine = await sync({ me: { w: { s: 'From the phone', t: Date.now() + 3000 }, k: { t: 5, sum: 'old' }, v: { 3: { t: Date.now(), s: 99, feel: 'Tense', story: 'S', src: ['javascript:1', 'https://a.example/x'] }, 4: { t: Date.now(), s: 3 }, constructor: { t: 9, feel: 'x' } } } });
      assert.ok(mine.me.v[5].s === 8 && mine.me.k.head && mine.me.w.s.startsWith('No horror')); assert.deepStrictEqual(await tv.evaluate(() => [N.ai.words(), N.ai.about().head, N.ai.said(3).s, N.ai.said(3).src, N.ai.said(4)]), ['From the phone', 'Quiet science fiction with a big heart', 10, ['https://a.example/x'], null]);
      assert.deepStrictEqual(await tv.evaluate(() => { const was = N.profiles.id; N.profiles.id = 'x1'; const r = [N.ai.words(), N.ai.about(), N.ai.said(5)]; N.profiles.id = was; return r; }), ['', null, null]);
      await tv.evaluate(() => { N.ai.chat = null; }); assert.ok(await tv.evaluate(() => N.ai.last().items.length > 0), 'the last question is still there after a restart');
      assert.deepStrictEqual(await tv.evaluate(() => { const u = N.session.user, id = u.user_id, was = N.profiles.id; u.user_id = 2; const other = N.ai.last(); u.user_id = id; N.profiles.id = 'x1'; const r = [other, N.ai.last()]; N.profiles.id = was; return r.concat(N.ai.last().items.length > 0); }), [null, null, true], 'a question stays with its account and profile'); await tv.evaluate(() => N.taste.judge(posts[0], '')); await home();
      // Recent searches, the last question and "Use my taste" too. Each search counts by itself, and one that was cleared stays away.
      await tv.evaluate(() => { N.store.set('recentSearches', ['old one']); N.store.del('searchLog'); N.recent.add('Dark'); N.recent.add('arrival'); });
      const T0 = Date.now(), all = await sync({ find: { on: [{ q: 'Arrival', t: T0 - 9e6 }, { q: 'Moon', t: T0 - 5e6 }, { q: '__proto__', t: T0 }], off: { dark: T0 + 2000, 'old one': T0 - 9e6 } }, me: { o: { v: false, t: T0 + 2000 }, c: { t: T0 + 2000, q: 'from the phone', talk: [{ q: 'from the phone', a: ['Moon'] }], items: [item('Moon'), { p: { id: '__proto__' } }] } } });
      assert.deepStrictEqual(all.find.on.map(x => x.q).sort(), ['Dark', 'arrival', 'old one']); assert.ok(all.me.c.q && all.me.c.items[0].p.id && all.me.v[5], 'what the TV had goes to the phone'); assert.ok(!JSON.stringify(all).includes('sk-'), 'never the key');
      assert.deepStrictEqual(await tv.evaluate(() => [N.recent.list(), N.ai.taste(), N.ai.last().q, N.ai.last().items.length, N.ai.last().talk.length]), [['arrival', 'Moon'], false, 'from the phone', 1, 1]);
      assert.deepStrictEqual(await tv.evaluate(() => { const was = N.profiles.id; N.profiles.id = 'x1'; const r = [N.recent.list(), N.ai.taste(), N.ai.last()]; N.profiles.id = was; return r; }), [[], true, null], 'only this profile');
      await tv.waitForTimeout(3200); await tv.evaluate(() => { N.ai.setTaste(true); N.ai.forget(); N.recent.clear(); }); const none = await sync({}); assert.ok(none.me.o.v === true && none.me.c.q === '' && !none.me.c.items.length && !none.find.on.length && none.find.off.moon, 'closed and cleared goes too'); assert.strictEqual(await tv.evaluate(() => N.ai.last()), null);
      // Without the key the last list stays, without its button.
      assert.match(await tv.evaluate(() => { const c = { file_id: '9', time: 900, duration: 6000 }; N.wp.cw([posts[7]], [{ continue_watching: c }]); const t = N.ai.person(); N.wp.cw([], []); return t; }), /^Watching now or watched in part: .*Sunshine \(2017\)/m, 'started on another device');
      assert.deepStrictEqual(await tv.evaluate(() => [N.title({ title: { english: 'Ocean&#039;s &quot;8&quot;' } }), JSON.parse(N.api.plain('{"a":"Tom &amp; Jerry&#8217;s","u":"https://x/?a=1&amp;b=2"}'))]), ['Ocean\'s "8"', { a: 'Tom & Jerry\u2019s', u: 'https://x/?a=1&amp;b=2' }]);
      await tv.evaluate(() => N.ai.remove()); await tv.waitForTimeout(200); assert.ok(await tv.evaluate(() => !document.querySelector('.ai-card') && document.querySelector('.hrow .card')._post.title.english === 'Stalker' && !localStorage.getItem('n30.aiKey')));
      assert.deepStrictEqual(errors, []); await ph.close(); await tv.close(); console.log('ai ' + lang + ': pass');
    }
  } finally { await Promise.race([browser.close(), new Promise(r => setTimeout(r, 5000))]); }
  process.exit(0);
})().catch(e => { console.error(e); process.exit(1); });
