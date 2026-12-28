/* The TV helper that downloads ahead: node tests/ahead.cjs. A slow test server stands in for the film's server. */
const http = require('http'), crypto = require('crypto'), assert = require('assert');
require('../tizen-app/service/service.js');
const MB = 1048576, film = crypto.randomBytes(90 * MB), BASE = 'http://127.0.0.1:8130';
const sleep = ms => new Promise(r => setTimeout(r, ms));
let open = 0, most = 0, single = false, refused = 0, drops = 0;
const server = http.createServer((req, res) => {
  if (req.url === '/film.mkv') { res.writeHead(302, { Location: '/real.mkv' }); res.end(); return; }
  if (single && open >= 1) { refused++; res.writeHead(503); res.end(); return; }
  const m = /bytes=(\d+)-(\d+)/.exec(req.headers.range), from = +m[1], to = Math.min(+m[2], film.length - 1);
  open++; most = Math.max(most, open); let at = from, over = false;
  const done = () => { if (!over) { over = true; open--; clearInterval(t); } };
  res.writeHead(206, { 'Content-Range': `bytes ${from}-${to}/${film.length}`, 'Content-Length': to - from + 1 });
  const t = setInterval(() => { // about 25 MB a second for each connection
    if (drops > 0 && at > from) { drops--; done(); req.socket.destroy(); return; }
    const n = Math.min(at + MB / 4, to + 1); res.write(film.subarray(at, n)); at = n; if (at > to) { done(); res.end(); }
  }, 10);
  res.on('close', done);
});
const json = async (path, o) => (await fetch(BASE + path, o)).json();
const start = url => json('/ahead', { method: 'POST', body: JSON.stringify({ url, agent: 'test' }) });
const range = async (id, a, b) => { const r = await fetch(`${BASE}/ahead/${id}/film.mkv`, { headers: { Range: `bytes=${a}-${b}` } }); assert.strictEqual(r.status, 206); return Buffer.from(await r.arrayBuffer()); };
const same = (got, a) => assert.ok(got.equals(film.subarray(a, a + got.length)), 'the bytes are the same as in the film');
(async () => {
  await sleep(100); assert.strictEqual(await (await fetch(BASE + '/ping')).text(), 'ok ahead');
  await new Promise(r => server.listen(0, '127.0.0.1', r)); const url = `http://127.0.0.1:${server.address().port}/film.mkv`;
  let s = await start(url); assert.strictEqual(s.size, film.length);

  // A paused player reads nothing more, yet the download goes on until the limit.
  const reader = http.get(`${BASE}/ahead/${s.id}/film.mkv`, r => r.pause()); reader.on('error', () => {});
  await sleep(400); const early = (await json('/ahead/' + s.id)).ahead; let now; const full = () => now.ahead >= Math.min(now.cap, film.length) - 6 * MB;
  for (let i = 0; i < 50; i++) { await sleep(200); now = await json('/ahead/' + s.id); if (full()) break; }
  assert.ok(now.ahead > early && full(), 'fills up while paused: ' + JSON.stringify(now));
  assert.ok(now.ahead <= now.cap, 'keeps within its limit'); assert.strictEqual(most, 3);
  // A short read of the end does not throw away what is ready.
  same(await range(s.id, film.length - 5000, film.length - 1), film.length - 5000);
  assert.strictEqual((await json('/ahead/' + s.id)).pos, now.pos); reader.destroy(); await sleep(50);

  // A jump, and connections that break on the way.
  s = await start(url); drops = 3; same(await range(s.id, 41 * MB + 123, 66 * MB), 41 * MB + 123); assert.strictEqual(drops, 0);
  // A server that allows one connection only.
  single = true; s = await start(url); same(await range(s.id, 0, 30 * MB), 0); assert.ok(refused > 0);
  await json('/ahead/' + s.id, { method: 'POST' }); assert.strictEqual((await fetch(BASE + '/ahead/' + s.id)).status, 404);
  assert.strictEqual((await fetch(BASE + '/ahead', { method: 'POST', body: '{"url":"file:///etc/hosts"}' })).status, 400);
  console.log('ahead: pass'); process.exit(0);
})().catch(e => { console.error(e); process.exit(1); });
setTimeout(() => { console.error('ahead: too slow'); process.exit(1); }, 60000).unref();
