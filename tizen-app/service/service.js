/* The app's helper on the TV, for this TV only (127.0.0.1). It starts when it is needed and stops by itself.
   1. The trailer page: YouTube refuses to play inside a page without a web address, and a TV app has none.
   2. Downloading ahead: Samsung's player keeps only about 32 MB of a file, a few seconds of a large one. The helper
      keeps some minutes, also while paused, and the player reads from it.
   3. A phone as the keyboard (phone.js): the only part that other devices at home can reach, and only after the viewer opened it. */
var http = require('http'), https = require('https'), url = require('url'), fs = require('fs'), os = require('os');
var PORT = 8130, IDLE = 20 * 60000, last = Date.now(), phone = null;
try { phone = require('./phone.js'); } catch (e) {} // the rest works without it
// The same page as android-app/tv/src/main/assets/host/trailer.html.
var PAGE = [
  '<!doctype html><html><head><meta charset="utf-8"><style>html,body,#p{margin:0;width:100%;height:100%;background:#000;overflow:hidden;border:0}</style></head><body><div id="p"></div><script>',
  '/* Plays the first of the given videos that is a real trailer: YouTube lists some 30-second adverts as "official trailer",',
  '   and some videos are gone or not allowed here. Lengths are read before anything plays. */',
  'var ids = \'__IDS__\'.split(\',\'), n = 0, at = 0, seen = 0, len = [], bad = [], trying = true, p, wait, SHORT = 70, s = document.createElement(\'script\');',
  'function say(t, v) { parent.postMessage({ trailer: t, value: v }, \'*\'); }',
  'function guard() { clearTimeout(wait); wait = setTimeout(function () { if (trying) next(true); }, 7000); }',
  'function start(i) {',
  '  trying = false; clearTimeout(wait); n = i; say(\'start\', i);',
  '  if (i === at) p.playVideo(); else { at = i; p.loadVideoById(ids[i]); }',
  '}',
  'function longest() { var b = -1; ids.forEach(function (x, i) { if (!bad[i] && (b < 0 || (len[i] || 0) > (len[b] || 0))) b = i; }); return b; }',
  'function next(failed) {',
  '  if (failed) bad[n] = true;',
  '  if (seen + 1 < ids.length) { trying = true; n = at = ++seen; guard(); p.cueVideoById(ids[n]); return; }',
  '  var b = longest(); if (b < 0) say(\'error\', 0); else start(b);',
  '}',
  'function measured() {',
  '  var d = p.getVideoData && p.getVideoData();',
  '  if (!trying || d && d.video_id && d.video_id !== ids[n]) return;',
  '  len[n] = p.getDuration() || 0;',
  '  if (!len[n] || len[n] >= SHORT) start(n); else next(false); // 0: the length is not known, so it gets its chance',
  '}',
  's.src = \'https://www.youtube.com/iframe_api\'; s.onerror = function () { say(\'error\', 0); };',
  'window.onYouTubeIframeAPIReady = function () {',
  '  p = new YT.Player(\'p\', { width: \'100%\', height: \'100%\', videoId: ids[0],',
  '    playerVars: { autoplay: 0, controls: 0, rel: 0, playsinline: 1, disablekb: 1, origin: location.origin },',
  '    events: {',
  '      onReady: function () { if (ids.length === 1) start(0); else { guard(); if (p.getDuration()) measured(); } },',
  '      onStateChange: function (e) {',
  '        if (trying) { if (e.data === 5) measured(); return; }',
  '        if (e.data === 0 && p.getDuration() - p.getCurrentTime() > 5) { next(true); return; } // stopped long before its end',
  '        say(\'state\', e.data);',
  '      },',
  '      onError: function () { if (trying || !bad[n]) next(true); }',
  '    } });',
  '};',
  'window.addEventListener(\'message\', function (e) {',
  '  var c = e.data && e.data.cmd; if (!c || !p || !p.playVideo || trying) return;',
  '  if (c === \'play\' || c === \'toggle\' && p.getPlayerState() !== 1) p.playVideo(); else if (c === \'pause\' || c === \'toggle\') p.pauseVideo();',
  '  if (c === \'seek\') p.seekTo(Math.max(0, p.getCurrentTime() + e.data.by), true);',
  '});',
  'document.head.appendChild(s);',
  '</script></body></html>'
].join('\n');

/* ---------- downloading ahead ---------- */
var MB = 1048576, PART = 2 * MB, LINES = 3, TOP = 6, SLEEP = 60000, files = {};
// Counted in minutes of the film, not in megabytes, so an episode takes little data. After a jump only one minute is
// fetched until the viewer has stayed there for a while: looking around in a film must not use up a limited connection.
// The server limits each connection, so a very large film needs more of them: one is added every two seconds while less than a minute is ready.
var FULL = 300, SHORT = 60, SETTLE = 20000;
var agents = { 'http:': new http.Agent({ keepAlive: true, maxSockets: TOP + 2 }), 'https:': new https.Agent({ keepAlive: true, maxSockets: TOP + 2 }) };

// How much to keep: 40% of what is free, up to 256 MB (Samsung closes apps that take too much). Asked again every second, so it shrinks when the TV needs memory.
function room(kept) {
  var free = 0;
  try { free = Number(/MemAvailable:\s+(\d+)/.exec(fs.readFileSync('/proc/meminfo', 'utf8'))[1]) * 1024; } catch (e) { free = os.freemem(); }
  return Math.max(32, Math.min(256, Math.floor((free + kept) * 0.4 / MB))) * MB;
}
// one piece of the file. done(error, answer) is called once; follows redirects and remembers where they lead
function fetchPart(f, from, to, hops, done) {
  var u = url.parse(f.at), over = false, sub = null, moved = false;
  function end(e, res) { if (over) return; over = true; done(e, res); }
  var req = (u.protocol === 'http:' ? http : https).get({
    hostname: u.hostname, port: u.port, path: u.path, agent: agents[u.protocol],
    headers: { Range: 'bytes=' + from + '-' + to, 'User-Agent': f.agent, Accept: '*/*' }
  }, function (res) {
    var next = res.headers.location;
    if (res.statusCode >= 300 && res.statusCode < 400 && next) {
      moved = true; res.resume(); if (over) return;
      if (hops >= 5) { end(new Error('Too many redirects')); return; }
      f.at = url.resolve(f.at, next); sub = fetchPart(f, from, to, hops + 1, end); return;
    }
    if (over) { req.abort(); return; }
    if (res.statusCode !== 206) { req.abort(); var e = new Error('Refused'); e.code = res.statusCode; end(e); return; }
    end(null, res);
  });
  req.setTimeout(12000, function () { if (!moved) req.abort(); });
  req.on('error', function (e) { if (!moved) end(e); });
  return { abort: function () { over = true; if (sub) sub.abort(); req.abort(); } };
}
function load(f, i) {
  var c = f.parts[i], size = Math.min(PART, f.size - i * PART), over = false;
  if (!c) {
    try { c = f.parts[i] = { buf: Buffer.allocUnsafeSlow(size), got: 0, size: size, stop: null, used: 0 }; } catch (e) { f.cap = Math.max(8 * MB, Math.floor(f.cap / 2)); return; }
  }
  f.busy++; c.used = Date.now();
  function end(e) {
    if (over) return; over = true; f.busy--; c.stop = null;
    if (c.got === c.size) f.fails = 0;
    else if (e !== 'cut') {
      // A server that is busy for a moment (502) only gets the same question again. 503 and the 400s mean too many connections,
      // sometimes only until it has noticed that older ones are closed, so one more is tried again later.
      var code = e && typeof e.code === 'number' ? e.code : 0, refused = code && (code < 500 || code === 503), alone = !f.busy;
      var first = Date.now() >= f.rest; // several connections that break together are one failure
      if (refused) {
        f.lines = Math.max(1, f.busy); if (first) f.pause = Math.min(120000, f.pause * 2);
        f.more = Date.now() + f.pause; if (alone) f.at = f.url; // or the link has run out
      }
      if (first && (alone || !code)) f.fails++;
      if (f.fails > 8) f.bad = true;
      var wait = alone || !code ? Math.min(4000, 250 * (f.fails + 1)) : 300;
      f.rest = Math.max(f.rest, Date.now() + wait); setTimeout(function () { pump(f); }, wait + 5);
    }
    if (e !== 'cut') wake(f);
  }
  var get = fetchPart(f, i * PART + c.got, i * PART + size - 1, 0, function (e, res) {
    if (e) { end(e); return; }
    res.on('data', function (d) {
      if (over) return;
      if (d.length > c.size - c.got) d = d.slice(0, c.size - c.got);
      d.copy(c.buf, c.got); c.got += d.length; f.readers.slice().forEach(function (r) { flow(f, r); });
    });
    res.on('end', function () { end(); }); res.on('aborted', function () { end(new Error('Connection lost')); }); res.on('error', end);
  });
  c.stop = function () { end('cut'); get.abort(); };
}
// how many bytes to have ready after the place the player reads
function limit(f) {
  var most = Math.floor(f.cap * 7 / 8), rate = f.secs ? f.size / f.secs : 0, s = Date.now() - f.jumped < SETTLE ? SHORT : FULL;
  if (!rate) return Math.min(most, 32 * MB); // the length is not known yet
  // the player itself already holds what lies between the picture and that place
  return Math.min(most, Math.max(4 * PART, SHORT * rate, Math.min(s * rate, (f.time + s) * rate - f.pos)));
}
// decide what to keep and what to download next, starting at the place the player reads
function pump(f) {
  if (f.gone || f.bad || Date.now() - f.seen > SLEEP) return;
  var first = Math.floor(f.pos / PART), last = Math.min(f.count - 1, Math.floor((f.pos + limit(f)) / PART)), want = [], i;
  f.readers.forEach(function (r) { if (r !== f.main) want.push(Math.floor(r.at / PART)); });
  // What was downloaded stays until its memory is needed, the longest unused first, so jumping back costs no data.
  var all = Object.keys(f.parts).map(Number), rest = all.filter(function (k) { return (k < first || k > last) && want.indexOf(k) < 0; });
  rest.forEach(function (k) { if (f.parts[k].stop) f.parts[k].stop(); });
  var over = rest.length + last - first + 1 + want.length - Math.floor(f.cap / PART);
  rest.filter(function (k) { return k > 0; }).sort(function (a, b) { return f.parts[a].used - f.parts[b].used; }).slice(0, Math.max(0, over)).forEach(function (k) { delete f.parts[k]; });
  if (Date.now() < f.rest) return;
  if (f.lines < TOP && Date.now() >= f.more && (f.lines < LINES || (f.secs && stat(f).ahead < SHORT * f.size / f.secs))) { f.lines++; f.more = Date.now() + 2000; }
  for (i = first; i <= last; i++) want.push(i);
  for (i = 0; i < want.length && f.busy < f.lines; i++) {
    var c = f.parts[want[i]];
    if (want[i] < f.count && !(c && (c.stop || c.got === c.size))) load(f, want[i]);
  }
}
function wake(f) { f.readers.slice().forEach(function (r) { flow(f, r); }); pump(f); }
function drop(f, r) { var i = f.readers.indexOf(r); if (i >= 0) f.readers.splice(i, 1); r.over = true; if (f.main === r) f.main = null; }
// this read is where the film plays
function lead(f, r) { if (Math.abs(r.at - f.pos) > 2 * PART) { f.jumped = Date.now(); f.pause = 5000; } f.main = r; f.pos = r.at; }
// hand the player what is there. A second, short read (the index at the end of a file) must not move the download place
function flow(f, r) {
  if (f.bad) { drop(f, r); r.res.destroy(); return; }
  while (!r.full && !r.over && r.at < r.end) {
    var i = Math.floor(r.at / PART), c = f.parts[i], n = c ? Math.min(i * PART + c.got, r.end) - r.at : 0;
    if (n <= 0) break;
    n = Math.min(n, 262144);
    r.full = !r.res.write(c.buf.slice(r.at - i * PART, r.at - i * PART + n));
    r.at += n; r.sent += n; f.seen = c.used = Date.now();
    if (f.main !== r && (!f.main || r.sent >= 4 * MB)) lead(f, r);
    if (f.main === r) f.pos = r.at;
  }
  if (!r.over && r.at >= r.end) { drop(f, r); r.res.end(); }
}
function serve(f, req, res) {
  var m = /^bytes=(\d*)-(\d*)$/.exec(req.headers.range || ''), from = 0, to = f.size - 1;
  if (m && m[1]) { from = Number(m[1]); if (m[2]) to = Math.min(to, Number(m[2])); }
  else if (m && m[2]) from = Math.max(0, f.size - Number(m[2]));
  var h = { 'Content-Type': f.type, 'Accept-Ranges': 'bytes', 'Cache-Control': 'no-store', 'Access-Control-Allow-Origin': '*' };
  if (from > to) { h['Content-Range'] = 'bytes */' + f.size; res.writeHead(416, h); res.end(); return; }
  h['Content-Length'] = to - from + 1; if (m) h['Content-Range'] = 'bytes ' + from + '-' + to + '/' + f.size;
  res.writeHead(m ? 206 : 200, h);
  if (req.method === 'HEAD') { res.end(); return; }
  var r = { at: from, end: to + 1, sent: 0, res: res, full: false, over: false };
  f.seen = Date.now(); f.readers.push(r); if (!f.main) lead(f, r);
  res.on('drain', function () { r.full = false; flow(f, r); pump(f); });
  res.on('close', function () { drop(f, r); }); res.on('error', function () { drop(f, r); });
  flow(f, r); pump(f);
}
function empty(f) { Object.keys(f.parts).forEach(function (k) { var c = f.parts[k]; delete f.parts[k]; if (c.stop) c.stop(); }); }
function forget(f) { f.gone = true; delete files[f.id]; f.readers.slice().forEach(function (r) { drop(f, r); r.res.destroy(); }); empty(f); }
function stat(f) {
  var i = Math.floor(f.pos / PART), at = f.pos, c;
  while ((c = f.parts[i]) && c.got) { at = Math.max(at, i * PART + c.got); if (c.got < c.size) break; i++; }
  return { id: f.id, size: f.size, pos: f.pos, ahead: at - f.pos, cap: limit(f), bad: f.bad };
}
function openFile(q, tries, done) {
  Object.keys(files).forEach(function (k) { forget(files[k]); }); // one film at a time, and some servers allow one connection
  var f = { id: '', url: q.url, at: q.url, agent: String(q.agent || 'Mozilla/5.0'), size: 0, count: 0, type: '', parts: {}, readers: [], main: null, pos: 0, busy: 0, lines: LINES, more: Date.now() + 2000, pause: 5000, fails: 0, rest: 0, cap: 0, seen: Date.now(), secs: 0, time: 0, jumped: Date.now(), bad: false, gone: false };
  fetchPart(f, 0, 1, 0, function (e, res) {
    var m = !e && /\/(\d+)$/.exec(res.headers['content-range'] || '');
    if (res) res.resume();
    if (!m || !Number(m[1])) { if (tries > 1) setTimeout(function () { openFile(q, tries - 1, done); }, 500); else done(null); return; }
    f.id = require('crypto').randomBytes(12).toString('hex'); f.size = Number(m[1]); f.count = Math.ceil(f.size / PART); f.cap = room(0);
    f.type = /\.(mp4|m4v)$/i.test(url.parse(f.url).pathname || '') ? 'video/mp4' : 'video/x-matroska';
    files[f.id] = f; pump(f); done(stat(f));
  });
}
// POST /ahead opens a file, GET /ahead/ID?secs=LENGTH&time=NOW says how far it is, POST /ahead/ID closes it, GET /ahead/ID/film.mkv is the file
function ahead(req, res, h) {
  function json(code, v) { h['Content-Type'] = 'application/json'; res.writeHead(code, h); res.end(JSON.stringify(v)); }
  var u = url.parse(req.url, true), m = /^\/ahead(?:\/([0-9a-f]{24})(\/film\.\w+)?)?$/.exec(u.pathname), f = m && m[1] && files[m[1]], body = '';
  if (m && !m[1] && req.method === 'POST') {
    req.on('data', function (d) { body += d; if (body.length > 16384) req.destroy(); });
    req.on('end', function () {
      var q = null; try { q = JSON.parse(body); } catch (e) {}
      if (!q || !/^https?:\/\//i.test(q.url)) { json(400, {}); return; }
      openFile(q, 3, function (s) { json(s ? 200 : 502, s || {}); });
    });
    return;
  }
  if (!f) { json(404, {}); return; }
  if (m[2]) { serve(f, req, res); return; }
  if (req.method === 'POST') { forget(f); json(200, {}); return; }
  f.secs = Number(u.query.secs) || f.secs; f.time = Number(u.query.time) || 0;
  f.seen = Date.now(); f.cap = room(Object.keys(f.parts).length * PART); pump(f); json(200, stat(f));
}
setInterval(function () { // the app was closed or left: give the memory back
  Object.keys(files).forEach(function (k) { var f = files[k], t = Date.now() - f.seen; if (t > 30 * 60000) forget(f); else if (t > SLEEP) empty(f); });
}, 15000);

var server = http.createServer(function (req, res) {
  last = Date.now();
  var id = /^\/t\/([\w-]{11}(?:,[\w-]{11}){0,3})$/.exec(req.url), h = { 'Cache-Control': 'no-store', 'Access-Control-Allow-Origin': '*', 'Referrer-Policy': 'strict-origin-when-cross-origin' };
  if (req.url === '/ping') { h['Content-Type'] = 'text/plain'; res.writeHead(200, h); res.end('ok ahead'); return; }
  if (/^\/ahead/.test(req.url)) { ahead(req, res, h); return; }
  if (phone && /^\/phone(\/sync)?(\?|$)/.test(req.url)) { phone(req, res, h); return; }
  if (!id) { res.writeHead(404, h); res.end(); return; }
  h['Content-Type'] = 'text/html; charset=utf-8';
  res.writeHead(200, h); res.end(PAGE.replace('__IDS__', id[1]));
});
server.on('error', function () {}); // already running
server.timeout = 0; // a paused player reads nothing for minutes
server.listen(PORT, '127.0.0.1');
setInterval(function () {
  if (Date.now() - last > IDLE) { try { tizen.application.getCurrentApplication().exit(); } catch (e) { process.exit(0); } }
}, 60000);
module.exports.onStart = function () {};
module.exports.onRequest = function () {};
module.exports.onExit = function () { try { server.close(); if (phone) phone.close(); } catch (e) {} };
