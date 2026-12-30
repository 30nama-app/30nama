/* What the TV player does when files fail: node tests/player.cjs. A pretend Samsung player opens only what each case allows. */
const http = require('http'), fs = require('fs'), path = require('path'), assert = require('assert'), { chromium } = require('playwright');
const root = path.resolve(__dirname, '../tizen-app');
const API = `;N.api.init=function(){return Promise.resolve();};N.api.call=function(){return Promise.resolve({success:true,result:{}});};N.api.get=function(){return Promise.resolve({});};`;
const files = http.createServer((req, res) => {
  const rel = new URL(req.url, 'http://x').pathname.replace(/^\/$/, '/index.html'), file = path.join(root, rel);
  if (rel.includes('..') || rel.includes('$') || !fs.existsSync(file)) { res.writeHead(rel.endsWith('.js') ? 200 : 404, { 'Content-Type': 'text/javascript' }); res.end(); return; }
  const type = { '.html': 'text/html', '.js': 'text/javascript', '.css': 'text/css', '.png': 'image/png', '.woff2': 'font/woff2' }[path.extname(file)] || 'text/plain';
  res.writeHead(200, { 'Content-Type': type }); res.end(rel === '/js/api.js' ? fs.readFileSync(file) + API : fs.readFileSync(file));
});
(async () => {
  await new Promise(r => files.listen(0, '127.0.0.1', r));
  const browser = await chromium.launch({ executablePath: process.env.CHROME_PATH || '/Applications/Google Chrome.app/Contents/MacOS/Google Chrome', headless: true, args: ['--no-first-run'] });
  try {
    const errors = [], tv = await browser.newPage({ viewport: { width: 1920, height: 1080 } }); tv.on('pageerror', e => errors.push(e.message)); tv.setDefaultTimeout(8000);
    await tv.route(u => u.hostname !== '127.0.0.1', r => r.fulfill({ status: 404, body: '' }));
    await tv.addInitScript(() => {
      window.tizen = { application: { getAppInfo: () => ({ version: 'test' }), launchAppControl() {} }, ApplicationControl: function () {} };
      for (const [k, v] of Object.entries({ guest: true, lang: 'en', calm: true, openSound: false, taste: { guest: { marks: {}, asked: true } } })) localStorage.setItem('n30.' + k, JSON.stringify(v));
      const noop = () => {}; let url = '', on = {};
      window.log = []; window.rule = { fail: () => '', seek: () => '', length: 9000 };
      window.straight = () => { N.config.useProxy = false; }; window.webapis = { avplay: { open: u => { url = u.split('/').pop(); log.push(url); }, close: noop, stop: noop, pause: noop, play: noop, setDisplayRect: noop, setDisplayMethod: noop, setStreamingProperty: noop, setBufferingParam: noop, setSpeed: noop, setSelectTrack: noop, setListener: l => { on = l; },
        prepareAsync: (ok, no) => setTimeout(() => { const e = rule.fail(url); if (e) no(e); else ok(); }, 20), getTotalTrackInfo: () => [{ index: 1, type: 'AUDIO', extra_info: '{}' }], getCurrentStreamInfo: () => [], getDuration: () => rule.length * 1000, getCurrentTime: () => 0, getState: () => 'PLAYING',
        seekTo: ms => { log.push('seek ' + ms / 1000); const e = rule.seek(url), l = on; if (e) setTimeout(() => l.onerror(e), 20); } } };
    });
    await tv.goto(`http://127.0.0.1:${files.address().port}/`); await tv.waitForFunction(() => window.N && N.player && N.rail && N.rail.visible());
    const play = async (rule, at) => {
      await tv.evaluate(([rule, at]) => {
        N.player.close(); log.length = 0; window.rule = { fail: new Function('u', rule.fail || 'return ""'), seek: new Function('u', rule.seek || 'return ""'), length: rule.length || 9000 };
        const entry = (name, h) => ({ label: h + 'p', default: 'https://files.example/' + name, direct: true, h, a: 'ok', p: { h } });
        N.player.start({ id: 1, title: { english: 'Film' }, options: {}, image: {} }, [{ file: { m3u8: [entry('a2160.mkv', 2160), entry('b1080.mkv', 1080), entry('c720.mkv', 720)] }, info: { file_id: 5 } }], 0, { idx: 0, file_id: 5, time: at });
      }, [rule, at]);
      await tv.waitForFunction(() => !N.player.loading && (N.player.broken || N.player.openedAt)); await tv.waitForTimeout(250);
      return tv.evaluate(() => ({ log: log.slice(), said: document.querySelector('#toast').textContent, broken: N.player.broken }));
    };
    let r = await play({}, 4000); assert.deepStrictEqual([r.log, r.broken], [['a2160.mkv', 'seek 4000'], '']);
    r = await play({ fail: 'return u[0] === "a" ? "PLAYER_ERROR_CONNECTION_FAILED" : ""' }, 4000); assert.deepStrictEqual([r.log, r.broken], [['a2160.mkv', 'b1080.mkv', 'seek 4000'], ''], 'the next best file, from the same second'); assert.match(r.said, /did not open. Playing 1080p/);
    r = await play({ length: 3000 }, 4000); assert.deepStrictEqual([r.log, r.broken], [['a2160.mkv'], ''], 'a place past the end of a shorter version');
    r = await play({ seek: 'return "PLAYER_ERROR_INVALID_OPERATION"' }, 4000); assert.deepStrictEqual([r.log.slice(-1), r.log.filter(x => /seek/.test(x)).length, r.broken], [['a2160.mkv'], 3, ''], 'from the start when no file can jump there'); assert.match(r.said, /from the start/);
    r = await play({ fail: 'return "PLAYER_ERROR_NOT_SUPPORTED_FILE"' }, 4000); assert.deepStrictEqual(r.log, ['a2160.mkv', 'b1080.mkv', 'c720.mkv']); assert.match(r.broken, /This TV cannot play .*NOT_SUPPORTED/);
    // Samsung refuses older formats in 4K mode and calls it a failed connection: the same file plays without that mode, and the quality is not lowered.
    await tv.evaluate(() => { N.ahead.can = () => false; const av = webapis.avplay, open = av.open; av.getVersion = () => '1'; window.k4 = false; av.open = u => { k4 = false; open(u); }; av.setStreamingProperty = n => { if (n === 'SET_MODE_4K') { k4 = true; log.push('4k'); } }; });
    r = await play({ fail: 'return k4 ? "InvalidAccessError: PLAYER_ERROR_CONNECTION_FAILED" : ""' }, 4000); assert.deepStrictEqual([r.log, r.broken], [['a2160.mkv', '4k', 'a2160.mkv', 'seek 4000'], ''], 'the same file once more without 4K mode');
    r = await play({}, 4000); assert.deepStrictEqual(r.log, ['a2160.mkv', '4k', 'seek 4000'], 'other files keep 4K mode');
    r = await play({ fail: 'return u[0] === "a" ? "PLAYER_ERROR_NOT_SUPPORTED_FILE" : ""' }, 4000); assert.deepStrictEqual(r.log, ['a2160.mkv', '4k', 'a2160.mkv', 'b1080.mkv', '4k', 'seek 4000'], 'then the next file, in 4K mode again');
    await tv.evaluate(() => { delete webapis.avplay.getVersion; webapis.avplay.setStreamingProperty = () => {}; });
    // The player blames the connection, but the file can be read: then it is the TV, with what the file holds.
    await tv.evaluate(() => { window.inside = N.direct.inside; N.direct.inside = () => Promise.resolve('XVID, MP3'); });
    r = await play({ fail: 'return "InvalidAccessError: PLAYER_ERROR_CONNECTION_FAILED"' }, 4000); assert.match(r.broken, /This TV cannot play .*\(PLAYER_ERROR_CONNECTION_FAILED\) · XVID, MP3$/);
    await tv.evaluate(() => { N.direct.inside = window.inside; }); await play({ fail: 'return "PLAYER_ERROR_NOT_SUPPORTED_FILE"' }, 4000);
    assert.strictEqual(await tv.evaluate(() => { const c = s => [...s].map(x => x.charCodeAt(0)), name = t => [0x86, 0x80 | t.length, ...c(t)]; return N.direct.formats(new Uint8Array([1, ...name('V_MS/VFW/FOURCC'), 0x63, 0xA2, 0xA8, ...Array(16).fill(0), ...c('XVID'), ...Array(20).fill(0), ...name('A_MPEG/L3')])); }), 'XVID, MP3');
    // What the file holds is read from its own names.
    assert.strictEqual(await tv.evaluate(() => { const name = (t) => [0x86, 0x80 | t.length, ...[...t].map(c => c.charCodeAt(0))]; return N.direct.formats(new Uint8Array([1, ...name('V_MPEGH/ISO/HEVC'), 0x63, 0xA2, 0x90, 1, 2, 0, 0, 0, 0, 0, 0, 0, 0, 0, ...name('A_DTS'), 0x56, 0xAA, ...[...'dvcC'].map(c => c.charCodeAt(0))])); }), 'HEVC 10-bit, DTS, Dolby Vision');
    // OK, or play on the phone, tries everything once more from the same second.
    r = await tv.evaluate(() => { const said = [document.querySelector('#osd-sub').textContent, document.querySelector('#osd').classList.contains('off'), N.player.paused]; log.length = 0; rule.fail = () => ''; N.player.togglePause(); return said; }); assert.match(r[0], /This TV cannot play/); assert.deepStrictEqual(r.slice(1), [false, true]);
    await tv.waitForFunction(() => N.player.openedAt); await tv.waitForTimeout(100); assert.deepStrictEqual(await tv.evaluate(() => [log.slice(), N.player.broken, N.player.paused]), [['a2160.mkv', 'seek 4000'], '', false]);
    // Once the film is going, a break in the network never lowers the quality or starts it over.
    await play({}, 4000); r = await tv.evaluate(() => { log.length = 0; N.player.openedAt -= 60000; N.player.be.time = () => 5200; N.player.onError('PLAYER_ERROR_CONNECTION_FAILED'); return [log.slice(), N.player.broken]; }); assert.deepStrictEqual(r[0], []); assert.match(r[1], /could not be loaded from 30nama/);
    await tv.evaluate(() => N.player.togglePause()); await tv.waitForFunction(() => N.player.openedAt); await tv.waitForTimeout(100); assert.deepStrictEqual(await tv.evaluate(() => log.slice()), ['a2160.mkv', 'seek 5200'], 'on from where it broke off');
    // The starting quality from Settings: what fits it, then lower, and the least above it only at the end. Never a limit for what is chosen by hand.
    const start = v => tv.evaluate(v => N.store.set('startQuality', v), v);
    await tv.evaluate(() => straight()); await start(1080); r = await play({}, 0); assert.deepStrictEqual(r.log, ['b1080.mkv']);
    r = await play({ fail: 'return "PLAYER_ERROR_NOT_SUPPORTED_FILE"' }, 0); assert.deepStrictEqual(r.log, ['b1080.mkv', 'a2160.mkv', 'c720.mkv'], 'another file of at least that quality, then lower'); assert.match(r.broken, /cannot play/);
    await start(480); r = await play({}, 0); assert.deepStrictEqual(r.log, ['c720.mkv'], 'the least above it');
    await tv.evaluate(() => { log.length = 0; N.player.playIndex(0, { url: 'https://files.example/a2160.mkv' }); }); await tv.waitForFunction(() => N.player.openedAt && log.length); assert.deepStrictEqual(await tv.evaluate(() => [log.slice(), N.player.auto]), [['a2160.mkv'], false]);
    // A stream with several versions: pinned to one, or left to the player with Auto.
    const list = '#EXTM3U\n' + [[8e6, 2160], [4e6, 1080], [2e6, 720]].map(x => `#EXT-X-STREAM-INF:BANDWIDTH=${x[0]},RESOLUTION=${x[1] * 16 / 9}x${x[1]}\n${x[1]}.m3u8`).join('\n');
    await tv.route('https://files.example/*.m3u8', r => r.fulfill({ status: 200, headers: { 'access-control-allow-origin': '*' }, body: list }));
    for (const [v, want] of [['max', ['a2160.mkv', 2160, 8e6]], [1080, ['b1080.mkv', 1080, 4e6]], [720, ['s.m3u8', 720, 2e6]], ['auto', ['s.m3u8']]]) {
      await start(v); r = await tv.evaluate(async () => {
        const e = (name, h) => ({ label: h + 'p', default: 'https://files.example/' + name, direct: true, h, a: 'ok', p: { h } }), m = [{ label: 'Auto', default: 'https://files.example/s.m3u8' }, e('a2160.mkv', 2160), e('b1080.mkv', 1080)];
        N.player.close(); log.length = 0; N.player.start({ id: 1, title: { english: 'Film' }, options: {}, image: {} }, [{ file: { m3u8: m }, info: { file_id: 6 } }], 0);
        while (!N.player.openedAt) await new Promise(r => setTimeout(r, 30));
        const l = N.player.streamLevel('https://files.example/s.m3u8'); return log.concat(l ? [l.height, l.bandwidth] : []);
      }); assert.deepStrictEqual(r, want, 'start with ' + v);
    }
    await start('max');
    // Closed during the credits of the last episode: the series is watched. Earlier in it, or in another episode, it is not.
    for (const [index, second, want] of [[1, 850, false], [0, 930, false], [1, 930, true]]) assert.strictEqual(await tv.evaluate(async ([index, second]) => {
      N.player.close(); window.rule.length = 1000; const was = N.isLoggedIn, gone = N.wp.dismiss; let left = 0; N.wp.dismiss = () => { left++; return Promise.resolve(); };
      const ep = n => ({ file: { m3u8: [{ label: '1080p', default: 'https://files.example/e.mkv', direct: true, h: 1080, a: 'ok', p: { h: 1080 } }] }, info: { file_id: 20 + n, season: 1, episode: n + 1 } });
      N.player.start({ id: 7, title: { english: 'Series' }, options: { is_series: true }, image: {} }, [ep(0), ep(1)], index); while (!N.player.openedAt) await new Promise(r => setTimeout(r, 30));
      N.player.be.time = () => second; N.player.reportNow = () => {}; N.isLoggedIn = () => true; N.player.close(); const seen = N.taste.watched(7); N.isLoggedIn = was; N.wp.dismiss = gone; return seen && left === 1;
    }, [index, second]), want, 'episode ' + (index + 1) + ' at ' + second);
    assert.deepStrictEqual(errors, []); console.log('player: pass');
  } finally { await Promise.race([browser.close(), new Promise(r => setTimeout(r, 5000))]); }
  process.exit(0);
})().catch(e => { console.error(e); process.exit(1); });
