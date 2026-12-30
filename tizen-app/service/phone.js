/* A phone as the TV's keyboard and remote. The app opens this only after the viewer has asked for it once.
   The phone's side is a second small server on the home network. It answers only under an address with a secret key, which
   the TV shows as a QR code. A phone is told names of titles, their pictures and positions; never the account, a stream link
   or a key, because the home network is not encrypted.

   A key can be pasted on the phone into a field that the TV marks as secret, but never read back. The page locks it before it is
   sent, with a code that is only in the picture the TV shows (the part after #, which browsers never send), and a new one every time
   the app starts. So it cannot be read by somebody who listens to the Wi-Fi, and without that code such a field takes nothing.

   The door, for this page, the iPhone app and anything added later (an AI that writes down speech):
     POST http://TV:8131/KEY
       {"text": "Project Hail Mary", "done": true}     into the field that is open on the TV; done: show the results
       {"do": "play", "id": "123", "s": 1, "e": 4, "t": 1520}   without s, e and t: from where it was left
       {"seal": {"n": NONCE, "c": LOCKED TEXT, "t": CHECK}, "field": "ai", "done": true}     into a secret field (see unseal)
       {"do": "open", "id": "123"}   {"do": "continue"}   {"do": "who", "id": ""}   {"do": "ask", "text": "something calm"}
       {"do": "toggle" | "pause" | "resume" | "next" | "stop" | "skip"}   {"do": "seek", "t": 90}   {"do": "by", "t": -10}   {"do": "sub", "id": "en"}
       {"do": "look", "id": "off" | "size" | "color" | "dim", "v": 1.5}     how subtitles look: seconds later, and what the TV offers for the rest
     200 {"ok": true}          409 {"ok": false}: the app is closed          403 {"ok": false}: a secret field, and it was not locked with this code
     GET http://TV:8131/KEY/state: what the TV shows and plays
     POST http://TV:8131/KEY/sync: what a phone app knows about watched titles; the answer is what the TV knew (see js/sync.js) */
var http = require('http'), os = require('os'), url = require('url'), crypto = require('crypto');
var FIRST = 8131, LAST = 8135, LONG = 20000, CLOSE = 10 * 60000;
var DO = ['play', 'open', 'continue', 'who', 'toggle', 'pause', 'resume', 'next', 'stop', 'skip', 'seek', 'by', 'sub', 'look', 'ask'];
var lan = null, port = 0, key = '', seal = '', lang = 'en', app = '', heard = 0, phoneAt = 0, n = 0, events = [], waiting = [], jobs = {}, SYNC = 4 * 1048576;
var state = { r: 0, field: 'search', label: '', action: '', text: '', max: 60, busy: false };

function address() {
  var nets = os.networkInterfaces(), all = [];
  Object.keys(nets).forEach(function (name) {
    nets[name].forEach(function (a) { if ((a.family === 'IPv4' || a.family === 4) && !a.internal) all.push({ ip: a.address, home: /^(192\.168|10|172\.(1[6-9]|2\d|3[01]))\./.test(a.address) && !/^(p2p|tun|docker|veth)/.test(name) }); });
  });
  all.sort(function (a, b) { return b.home - a.home; });
  return all.length ? all[0].ip : '';
}
function here() { return Date.now() - phoneAt < 6000; }
function listening() { return waiting.length > 0 || Date.now() - heard < 4000; }
function tell(e) { e.n = ++n; events.push(e); events = events.slice(-20); waiting.splice(0).forEach(function (w) { w(); }); }
function forget(job) { events = events.filter(function (e) { return e.sync !== job; }); } // what a phone sent to sync is large
function json(res, code, v) { res.writeHead(code, { 'Content-Type': 'application/json', 'Cache-Control': 'no-store', 'X-Content-Type-Options': 'nosniff' }); res.end(JSON.stringify(v)); }
function read(req, res, max, done) {
  var parts = [], size = 0;
  req.on('data', function (d) { size += d.length; if (size > max) req.destroy(); else parts.push(d); });
  req.on('end', function () {
    var q = null; try { q = JSON.parse(Buffer.concat(parts).toString('utf8')); } catch (e) {}
    if (q && typeof q === 'object') done(q); else json(res, 400, { ok: false });
  });
}

/* ---------- what the phone reaches ---------- */
// what the TV shows, with the second the film is at by now
function shown() {
  var out = Object.assign({ open: listening() }, state), p = state.play;
  if (p) {
    out.play = Object.assign({}, p, { t: Math.max(0, Math.min(p.d || 1e9, p.t + (p.still ? 0 : (Date.now() - p.at) / 1000 * (p.x || 1)))) });
    delete out.play.at; delete out.play.x;
  }
  return out;
}
// only what is listed above gets through
function order(q) {
  var o = { do: q.do };
  if (DO.indexOf(q.do) < 0) return null;
  if (q.id !== undefined) { if ((typeof q.id !== 'string' && typeof q.id !== 'number') || !/^[\w-]{0,40}$/.test(q.id)) return null; o.id = String(q.id); }
  if (q.do === 'ask') { if (typeof q.text !== 'string' || !q.text.trim()) return null; o.text = q.text.slice(0, 300); }
  ['s', 'e', 't'].forEach(function (k) { if (typeof q[k] === 'number' && isFinite(q[k])) o[k] = q[k]; else if (k !== 't' && typeof q[k] === 'string') o[k] = q[k].slice(0, 12); });
  if (q.do === 'look') { if (!(typeof q.v === 'number' && isFinite(q.v)) && !/^#[0-9a-f]{6}$/.test(q.v)) return null; o.v = q.v; }
  if ((q.do === 'play' || q.do === 'open') && !o.id || (q.do === 'seek' || q.do === 'by') && o.t === undefined || (q.do === 'who' || q.do === 'sub' || q.do === 'look') && o.id === undefined) return null;
  return o;
}
// The page's side of this is in PAGE. Text: XOR with HMAC(HMAC(code, 'lock'), nonce:0, nonce:1 ...). Check: HMAC(HMAC(code, 'sign'), field:nonce:text).
function mac(k, v) { return crypto.createHmac('sha256', k).update(v).digest('hex'); }
function unseal(q) {
  var x = q.seal || {}, field = String(q.field || ''), out = '', pad = '', i, a, b;
  if (!seal || !/^[0-9a-f]{32}$/.test(x.n) || typeof x.c !== 'string' || !/^([0-9a-f]{2}){0,2400}$/.test(x.c) || !/^[0-9a-f]{64}$/.test(x.t)) return null;
  a = Buffer.from(mac(mac(seal, 'sign'), field + ':' + x.n + ':' + x.c), 'hex'); b = Buffer.from(x.t, 'hex');
  if (!crypto.timingSafeEqual(a, b)) return null;
  for (i = 0; pad.length < x.c.length; i++) pad += mac(mac(seal, 'lock'), x.n + ':' + i);
  for (i = 0; i < x.c.length; i += 2) out += String.fromCharCode(parseInt(x.c.slice(i, i + 2), 16) ^ parseInt(pad.slice(i, i + 2), 16));
  return Buffer.from(out, 'latin1').toString('utf8');
}
function phone(req, res) {
  var path = url.parse(req.url).pathname;
  if (!key || (path !== '/' + key && path !== '/' + key + '/state' && path !== '/' + key + '/sync')) { res.writeHead(404); res.end(); return; }
  if (path === '/' + key + '/sync') {
    if (req.method !== 'POST') { json(res, 400, { ok: false }); return; }
    read(req, res, SYNC, function (q) {
      if (!listening()) { json(res, 409, { ok: false }); return; }
      var id = n + 1, end = function (code, v) { if (!jobs[id]) return; clearTimeout(jobs[id].late); delete jobs[id]; json(res, code, v); };
      jobs[id] = { end: end, late: setTimeout(function () { forget(id); end(504, { ok: false }); }, 12000) };
      tell({ sync: id, q: q });
    });
    return;
  }
  if (path !== '/' + key) {
    var was = here(); phoneAt = Date.now(); if (!was) tell({ here: true });
    json(res, 200, shown());
    return;
  }
  if (req.method === 'POST') {
    read(req, res, 8192, function (q) {
      var secret = !!q.seal || (state.secret && typeof q.text === 'string' && (!q.field || q.field === state.field));
      if (secret) { q.text = state.secret && q.field === state.field ? unseal(q) : null; if (q.text === null) { json(res, 403, { ok: false }); return; } }
      var o = typeof q.do === 'string' ? order(q) : typeof q.text === 'string' ? { text: q.text.slice(0, 600), field: typeof q.field === 'string' ? q.field : '', done: !!q.done } : null;
      if (!o) { json(res, 400, { ok: false }); return; }
      if (!listening()) { json(res, 409, { ok: false }); return; }
      phoneAt = Date.now(); tell(o); json(res, 200, { ok: true });
    });
    return;
  }
  phoneAt = Date.now(); tell({ here: true }); // the code was scanned, maybe by a second phone
  // The page may ask the TV itself, at its own fixed address, to open the app. Pictures come from 30nama over https.
  var tv = app ? 'http://' + address() + ':8001/api/v2/applications/' + app : '';
  res.writeHead(200, {
    'Content-Type': 'text/html; charset=utf-8', 'Cache-Control': 'no-store', 'Referrer-Policy': 'no-referrer', 'X-Content-Type-Options': 'nosniff', 'X-Frame-Options': 'DENY',
    'Content-Security-Policy': "default-src 'none'; style-src 'unsafe-inline'; script-src 'unsafe-inline'; connect-src 'self'" + (tv ? ' ' + tv : '') + "; img-src https: data:; base-uri 'none'; form-action 'none'"
  });
  res.end(PAGE.replace(/__LANG__/g, lang).replace('__DIR__', lang === 'fa' ? 'rtl' : 'ltr').replace('__TV__', tv));
}
function open(done) {
  if (lan) { done(true); return; }
  var at = FIRST;
  (function next() {
    var s = http.createServer(phone);
    s.maxConnections = 24; s.timeout = 30000;
    s.on('error', function () { if (lan === s) lan = null; else if (at < LAST) { at++; next(); } else done(false); });
    s.listen(at, '0.0.0.0', function () { lan = s; port = at; done(true); });
  })();
}
function close() { if (lan) { try { lan.close(); } catch (e) {} lan = null; } key = seal = ''; }
setInterval(function () { if (lan && !waiting.length && Date.now() - heard > CLOSE) close(); }, 30000);

/* ---------- what the app on the TV asks, from this TV only ----------
   POST /phone says what is on the screen, and opens the door. GET /phone?n=LAST waits for the next text or order. */
module.exports = function (req, res, h) {
  function answer(code, v) { if (res.finished) return; h['Content-Type'] = 'application/json'; res.writeHead(code, h); res.end(JSON.stringify(v)); }
  heard = Date.now();
  if (req.method === 'POST' && url.parse(req.url).pathname === '/phone/sync') {
    read(req, res, SYNC, function (q) {
      forget(q.job);
      if (jobs[q.job]) jobs[q.job].end(200, q.result || {});
      answer(200, {});
    });
    return;
  }
  if (req.method === 'POST') {
    read(req, res, 131072, function (q) {
      if (!/^[a-z2-9]{8}$/.test(q.key)) { answer(400, {}); return; }
      key = q.key; seal = /^[a-z2-9]{26}$/.test(q.seal || '') ? q.seal : ''; lang = q.lang === 'fa' ? 'fa' : 'en'; app = /^[\w.]{1,60}$/.test(q.app || '') ? q.app : '';
      state = { r: state.r + 1, field: String(q.field || 'search'), label: String(q.label || ''), action: String(q.action || ''), text: String(q.text || ''), max: Number(q.max) || 60, busy: !!q.busy, who: q.who || null, find: q.find || null, sync: Number(q.sync) || 0, last: q.last || null, play: q.play || null,
        secret: !!q.secret, ai: !!q.ai, code: seal ? mac(seal, 'id').slice(0, 12) : '' };
      open(function (ok) { var ip = address(); answer(ok && ip ? 200 : 503, { address: ip + ':' + port + '/' + key, here: here(), n: n }); });
    });
    return;
  }
  var last = Number(url.parse(req.url, true).query.n) || 0, timer;
  function reply() { clearTimeout(timer); heard = Date.now(); answer(200, { n: n, here: here(), events: events.filter(function (e) { return e.n > last; }) }); }
  if (n > last) { reply(); return; }
  waiting.push(reply);
  timer = setTimeout(function () { waiting = waiting.filter(function (w) { return w !== reply; }); reply(); }, LONG);
  res.on('close', function () { waiting = waiting.filter(function (w) { return w !== reply; }); clearTimeout(timer); });
};
module.exports.close = close;

/* ---------- the phone's page ---------- A template string: no backquotes or dollar signs with a brace in here, and every backslash twice. */
var PAGE = `<!doctype html>
<html lang="__LANG__" dir="__DIR__" data-tv="__TV__">
<head>
<meta charset="utf-8">
<meta name="viewport" content="width=device-width,initial-scale=1,viewport-fit=cover">
<meta name="theme-color" content="#07080b">
<meta name="format-detection" content="telephone=no">
<title>30nama TV</title>
<style>
*{box-sizing:border-box;margin:0;padding:0;-webkit-tap-highlight-color:transparent}
[hidden]{display:none!important}
html{color-scheme:dark;background:#07080b;-webkit-text-size-adjust:100%}
body{min-height:100vh;color:#f4f1ea;font:400 16px/1.5 system-ui,-apple-system,"Segoe UI",Roboto,sans-serif;background:radial-gradient(120% 420px at 50% -10%,rgba(240,69,74,.2),rgba(240,69,74,0) 70%) no-repeat #07080b}
main{max-width:560px;margin:0 auto;padding:calc(20px + env(safe-area-inset-top)) max(20px,env(safe-area-inset-right)) calc(32px + env(safe-area-inset-bottom)) max(20px,env(safe-area-inset-left))}
header{display:flex;align-items:center;justify-content:space-between;min-height:32px}
.brand{font-size:19px;font-weight:800;letter-spacing:-.02em;direction:ltr}
.brand b{color:#f0454a}
.live{display:flex;align-items:center;font-size:14px;color:rgba(244,241,234,.72)}
.live i{width:8px;height:8px;border-radius:50%;background:#8b8f99;margin-inline-end:8px;transition:background .3s}
.on .live i{background:#62d39b;box-shadow:0 0 0 4px rgba(98,211,155,.16)}
.off .live i{background:#ffb454}
button,a{font:inherit;color:inherit;border:0;cursor:pointer;touch-action:manipulation}
button{background:none;user-select:none;-webkit-user-select:none}
button:focus-visible,a:focus-visible,input:focus-visible{outline:3px solid #fff;outline-offset:3px}
h2{margin:28px 0 12px;font-size:15px;font-weight:600;color:rgba(244,241,234,.72)}
.card{margin-top:24px;padding:16px;border-radius:22px;background:#14161d;box-shadow:inset 0 0 0 1px rgba(255,255,255,.05)}
.top{display:flex;align-items:center;width:100%;text-align:start}
.pic{flex:none;width:64px;height:96px;margin-inline-end:16px;border-radius:10px;background:#23262f center/cover no-repeat}
.what{flex:1;min-width:0}
.what b{display:block;font-size:20px;line-height:26px;font-weight:700;letter-spacing:-.01em;overflow:hidden;display:-webkit-box;-webkit-line-clamp:2;-webkit-box-orient:vertical;unicode-bidi:plaintext}
.what span{display:block;margin-top:4px;font-size:15px;line-height:21px;color:rgba(244,241,234,.72);unicode-bidi:plaintext}
.what small{display:block;margin-bottom:3px;font-size:13px;font-weight:600;color:#ff7b7f}
.go{flex:none;width:52px;height:52px;margin-inline-start:12px;border-radius:50%;background:#d9353b;display:flex;align-items:center;justify-content:center}
.bar{direction:ltr;margin-top:14px}
input[type=range]{-webkit-appearance:none;appearance:none;display:block;width:100%;height:36px;background:none;touch-action:none}
input[type=range]::-webkit-slider-runnable-track{height:6px;border-radius:3px;background:linear-gradient(90deg,#f0454a var(--at,0%),rgba(255,255,255,.18) var(--at,0%))}
input[type=range]::-moz-range-track{height:6px;border-radius:3px;background:rgba(255,255,255,.18)}
input[type=range]::-moz-range-progress{height:6px;border-radius:3px;background:#f0454a}
input[type=range]::-webkit-slider-thumb{-webkit-appearance:none;width:22px;height:22px;margin-top:-8px;border-radius:50%;background:#fff;box-shadow:0 2px 8px rgba(0,0,0,.5)}
input[type=range]::-moz-range-thumb{width:22px;height:22px;border:0;border-radius:50%;background:#fff}
.times{display:flex;justify-content:space-between;font-size:13px;font-variant-numeric:tabular-nums;color:rgba(244,241,234,.72)}
.keys{direction:ltr;display:flex;align-items:center;justify-content:center;margin-top:10px}
.keys button{width:64px;height:64px;margin:0 12px;border-radius:50%;background:rgba(255,255,255,.09);display:flex;align-items:center;justify-content:center;transition:transform .14s,background .14s}
.keys button:active{transform:scale(.93);background:rgba(255,255,255,.2)}
.keys #pp{width:80px;height:80px;background:#f4f1ea;color:#0b0c10}
.keys #pp:active{background:#fff}
.wait #pp{opacity:.45}
.more{display:flex;flex-wrap:wrap;margin:14px -4px -4px}
.more button,.chip{min-height:44px;margin:4px;padding:0 16px;border-radius:22px;background:rgba(255,255,255,.09);font-size:15px;font-weight:600}
.more button{flex:1 1 auto}
.more .hot{background:#d9353b;color:#fff}
.subs{display:flex;align-items:center;margin-top:16px;font-size:15px;color:rgba(244,241,234,.72)}
.subs>div{flex:1;display:flex;margin-inline-start:14px;padding:3px;border-radius:14px;background:rgba(255,255,255,.07)}
.subs button{flex:1;min-height:40px;border-radius:11px;font-size:15px;font-weight:600;color:#f4f1ea}
.subs button.sel{background:#f4f1ea;color:#0b0c10}
.subs button.val{flex:1.4;font-variant-numeric:tabular-nums}
.subs>span{min-width:84px}
.fold{display:flex;align-items:center;justify-content:space-between;width:100%;min-height:48px;margin-top:8px;font-size:15px;font-weight:600;color:rgba(244,241,234,.72)}
.fold svg{transition:transform .2s}
.fold[aria-expanded=true] svg{transform:rotate(180deg)}
#looks .subs{margin-top:8px}
#looks .subs button i{display:block;width:22px;height:22px;margin:0 auto;border-radius:50%}
#looks .subs button.dot{background:none}
#looks .subs button.dot.sel i{box-shadow:0 0 0 3px #26272d,0 0 0 5px #f4f1ea}
.people{display:flex;flex-wrap:wrap;margin:0 -6px}
.people button{width:calc(33.33% - 12px);margin:6px;padding:16px 6px 12px;border-radius:18px;background:#14161d;font-weight:600}
.people i{display:flex;align-items:center;justify-content:center;width:56px;height:56px;margin:0 auto 8px;border-radius:50%;font:700 24px/1 system-ui,sans-serif;color:#fff}
.people span{display:block;overflow:hidden;text-overflow:ellipsis;white-space:nowrap}
label{display:block;margin-top:32px;font-size:15px;font-weight:600;color:rgba(244,241,234,.72)}
.field{display:flex;align-items:flex-start;margin-top:4px;border-bottom:2px solid rgba(255,255,255,.14);transition:border-color .2s}
.field:focus-within{border-color:#f0454a}
textarea{flex:1;min-width:0;height:58px;max-height:178px;padding:9px 0 9px;border:0;border-radius:0;outline:0;resize:none;background:none;color:inherit;caret-color:#f0454a;font:700 28px/40px system-ui,-apple-system,"Segoe UI",Roboto,sans-serif;letter-spacing:-.015em;unicode-bidi:plaintext;-webkit-appearance:none}
textarea::placeholder{color:#625c5c;opacity:1}
.mask textarea{-webkit-text-security:disc}
.lock{display:flex;margin-top:14px;font-size:15px;color:rgba(244,241,234,.72)}
.lock svg{flex:none;margin-top:2px;margin-inline-end:10px;color:#62d39b}
.locked .lock svg{color:#ffb454}
.locked .field,.locked #send{display:none}
#ask{margin-top:12px}
#ask span{overflow:hidden;text-overflow:ellipsis;white-space:nowrap;unicode-bidi:plaintext}
#clear{flex:none;width:44px;height:44px;margin-top:7px;margin-inline-end:-10px;display:flex;align-items:center;justify-content:center}
#clear span{width:26px;height:26px;border-radius:50%;background:rgba(255,255,255,.16);display:flex;align-items:center;justify-content:center}
.big{display:flex;align-items:center;justify-content:center;width:100%;min-height:56px;margin-top:20px;padding:8px 18px;border-radius:16px;background:#d9353b;color:#fff;font-size:18px;font-weight:700;text-decoration:none;transition:transform .16s cubic-bezier(.2,.8,.2,1),background .25s,opacity .2s}
.big:active{transform:scale(.975)}
.big:disabled{background:rgba(255,255,255,.1);color:rgba(244,241,234,.55)}
.big.sent{background:#1f7a50}
.big.soft{background:rgba(255,255,255,.1);color:#f4f1ea}
.big svg{flex:none;margin-inline-end:10px}
.grid{display:flex;flex-wrap:wrap;margin:16px -6px 0}
.grid button{width:33.333%;padding:6px;text-align:start}
.grid i{display:block;padding-top:150%;border-radius:12px;background:#1b1e26 center/cover no-repeat;transition:transform .14s}
.grid button:active i{transform:scale(.96)}
.grid b{display:block;margin-top:7px;font-size:14px;line-height:18px;font-weight:600;overflow:hidden;text-overflow:ellipsis;white-space:nowrap;unicode-bidi:plaintext}
.grid span{font-size:13px;color:rgba(244,241,234,.6)}
.grid .why{display:block;line-height:17px;max-height:51px;overflow:hidden;unicode-bidi:plaintext}
.note{display:flex;margin-top:22px;font-size:15px;color:rgba(244,241,234,.72)}
.note svg{flex:none;margin-top:1px;margin-inline-end:10px;color:#f0454a}
.link{display:block;margin-top:26px;padding:12px;text-align:center;font-size:15px;font-weight:600;color:#ff9a9d;text-decoration:none}
#shade{position:fixed;top:0;right:0;bottom:0;left:0;z-index:5;background:rgba(3,4,6,.72);opacity:0;pointer-events:none;transition:opacity .22s}
#sheet{position:fixed;right:0;bottom:0;left:0;z-index:6;max-width:560px;margin:0 auto;padding:22px 20px calc(20px + env(safe-area-inset-bottom));border-radius:26px 26px 0 0;background:#1a1d25;visibility:hidden;transform:translateY(102%);transition:transform .28s cubic-bezier(.2,.8,.2,1),visibility 0s .28s}
.pick #shade{opacity:1;pointer-events:auto}
.pick #sheet{visibility:visible;transform:none;transition:transform .28s cubic-bezier(.2,.8,.2,1)}
#sheet .big+.big{margin-top:10px}
@media (max-height:420px){label{margin-top:18px}}
@media (min-width:480px){.grid button{width:25%}}
@media (prefers-reduced-motion:reduce){*{transition:none!important}}
</style>
</head>
<body>
<main>
<header><div class="brand"><b>30</b>nama</div><div class="live" role="status"><i></i><span id="live"></span></div></header>

<section id="away" hidden><button class="big" id="launch" type="button"></button></section>

<section id="who" hidden><h2 id="who-h"></h2><div class="people" id="people"></div></section>

<section id="now" class="card" hidden>
<div class="top"><div class="pic" id="now-p"></div><div class="what"><small id="now-l"></small><b id="now-t"></b><span id="now-s"></span></div></div>
<div class="bar"><input type="range" id="seek" min="0" max="1000" step="1" value="0"><div class="times"><span id="at"></span><span id="left"></span></div></div>
<div class="keys">
<button id="back" type="button"><svg width="30" height="30" viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="1.8" stroke-linecap="round" stroke-linejoin="round" aria-hidden="true"><path d="M4 12a8 8 0 1 0 2.600-5.900M4 4v4.500h4.500"/><text x="12.200" y="15" text-anchor="middle" font-size="7.500" font-weight="700" stroke="none" fill="currentColor">10</text></svg></button>
<button id="pp" type="button"><svg width="36" height="36" viewBox="0 0 24 24" fill="currentColor" aria-hidden="true"><path id="pp-i" d=""/></svg></button>
<button id="fwd" type="button"><svg width="30" height="30" viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="1.8" stroke-linecap="round" stroke-linejoin="round" aria-hidden="true"><path d="M20 12a8 8 0 1 1-2.600-5.900M20 4v4.500h-4.500"/><text x="11.800" y="15" text-anchor="middle" font-size="7.500" font-weight="700" stroke="none" fill="currentColor">10</text></svg></button>
</div>
<div class="more" id="more"></div>
<div class="subs" id="subs" hidden></div>
<button class="fold" id="fold" type="button" aria-expanded="false" aria-controls="looks" hidden><span id="fold-t"></span><svg width="20" height="20" viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="2" stroke-linecap="round" stroke-linejoin="round" aria-hidden="true"><path d="M6 9l6 6 6-6"/></svg></button>
<div id="looks" hidden></div>
</section>

<section id="last" class="card" hidden><button class="top" id="last-b" type="button"><div class="pic" id="last-p"></div><div class="what"><small id="last-l"></small><b id="last-t"></b><span id="last-s"></span></div><div class="go"><svg width="24" height="24" viewBox="0 0 24 24" fill="currentColor" aria-hidden="true"><path d="M8 5.500v13l10.500-6.500z"/></svg></div></button></section>

<section id="type" hidden>
<label for="t" id="label"></label>
<div class="field">
<textarea id="t" rows="1" dir="auto" enterkeyhint="search" autocomplete="off" autocorrect="off" autocapitalize="off" spellcheck="false"></textarea>
<button id="clear" type="button" hidden><span><svg width="12" height="12" viewBox="0 0 12 12" fill="none" stroke="currentColor" stroke-width="2" stroke-linecap="round" aria-hidden="true"><path d="M2 2l8 8M10 2l-8 8"/></svg></span></button>
</div>
<button id="send" class="big" type="button" disabled><svg id="tick" hidden width="20" height="20" viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="3" stroke-linecap="round" stroke-linejoin="round" aria-hidden="true"><path d="M5 12.500l4.500 4.500L19 7.500"/></svg><span id="act"></span></button>
<button id="ask" class="big soft" type="button" hidden><svg width="20" height="20" viewBox="0 0 24 24" fill="currentColor" aria-hidden="true"><path d="M10 3l1.800 5.200L17 10l-5.200 1.800L10 17l-1.800-5.200L3 10l5.200-1.800zM18 14l.900 2.600 2.600.900-2.600.900L18 21l-.900-2.600-2.600-.900 2.600-.900z"/></svg><span id="ask-t"></span></button>
<p class="lock" id="lock" hidden><svg width="20" height="20" viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="1.8" stroke-linecap="round" stroke-linejoin="round" aria-hidden="true"><rect x="5" y="11" width="14" height="9" rx="2.500"/><path d="M8 11V8a4 4 0 0 1 8 0v3"/></svg><span id="lock-t"></span></p>
<div class="grid" id="list" hidden></div>
</section>
<p class="note" id="note"><svg id="mic" width="22" height="22" viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="1.8" stroke-linecap="round" aria-hidden="true"><rect x="9" y="3.500" width="6" height="11" rx="3"/><path d="M5.500 11.500a6.500 6.500 0 0 0 13 0M12 18v3"/></svg><span id="tip"></span></p>
<a class="link" id="app" hidden></a>
</main>
<div id="shade"></div>
<div id="sheet" role="dialog" aria-modal="true" aria-labelledby="pick-t"><div class="top"><div class="pic" id="pick-p"></div><div class="what"><b id="pick-t"></b><span id="pick-s"></span></div></div><button class="big" id="pick-play" type="button"></button><button class="big soft" id="pick-open" type="button"></button></div>
<script>
(function () {
  var FA = document.documentElement.lang === 'fa', TV = document.documentElement.getAttribute('data-tv');
  var W = FA ? {
    on: 'به تلویزیون وصل است', wait: 'در حال اتصال', lost: 'تلویزیون پاسخ نمی‌دهد', closed: 'برنامه در تلویزیون باز نیست',
    ph: 'بنویسید یا بگویید', clear: 'پاک کردن', sent: 'روی تلویزیون است', tip: 'هر چه بنویسید همان لحظه در تلویزیون دیده می‌شود. برای گفتن، میکروفون صفحه‌کلید گوشی را بزنید.',
    tipLost: 'تلویزیون باید روشن باشد و گوشی و تلویزیون به یک وای‌فای وصل باشند.', find: 'پیدا کردن فیلم یا سریال',
    launch: 'باز کردن 30nama در تلویزیون', opening: 'در حال باز شدن', who: 'چه کسی تماشا می‌کند؟', now: 'در حال پخش', load: 'در حال آماده شدن', paused: 'متوقف شده', cont: 'ادامه تماشا', min: 'دقیقه مانده',
    play: 'پخش در تلویزیون', open: 'نمایش صفحه‌اش در تلویزیون', next: 'قسمت بعد', stop: 'پایان پخش', subs: 'زیرنویس', looks: 'تنظیم زیرنویس', timing: 'زمان', size: 'اندازه', color: 'رنگ', dim: 'روشنایی', sizes: ['کوچک', 'متوسط', 'بزرگ'], sooner: 'زیرنویس زودتر', later: 'زیرنویس دیرتر', reset: 'بازگشت به زمان اصلی', darker: 'تیره‌تر', brighter: 'روشن‌تر', colors: ['سفید', 'زرد', 'فیروزه‌ای', 'سبز'], off: 'خاموش', en: 'انگلیسی', fa: 'فارسی', back: '۱۰ ثانیه عقب', fwd: '۱۰ ثانیه جلو', pp: 'پخش یا توقف', seek: 'جای فیلم', ask: 'پرسیدن از هوش مصنوعی', paste: 'اینجا بچسبانید', key: 'پیش از فرستاده شدن قفل می‌شود و فقط همین تلویزیون آن را باز می‌کند.', scan: 'برای چسباندن کلید، کد روی صفحهٔ تلویزیون را با دوربین همین گوشی اسکن کنید. در تلویزیون، «استفاده از گوشی» را بزنید.', app: 'اتصال به برنامهٔ 30nama در این گوشی'
  } : {
    on: 'Connected to your TV', wait: 'Connecting', lost: 'The TV is not answering', closed: '30nama is not open on the TV',
    ph: 'Type or speak', clear: 'Clear', sent: 'On your TV', tip: 'What you type appears on the TV right away. To speak, tap the microphone on your phone\u2019s keyboard.',
    tipLost: 'The TV must be on, with this phone on the same Wi-Fi.', find: 'Find something to watch',
    launch: 'Open 30nama on the TV', opening: 'Opening', who: 'Who is watching?', now: 'Now playing', load: 'Getting ready', paused: 'Paused', cont: 'Continue watching', min: 'min left',
    play: 'Play on the TV', open: 'Show its page on the TV', next: 'Next episode', stop: 'Stop', subs: 'Subtitles', looks: 'Subtitle options', timing: 'Timing', size: 'Size', color: 'Color', dim: 'Brightness', sizes: ['Small', 'Medium', 'Large'], sooner: 'Subtitles sooner', later: 'Subtitles later', reset: 'Back to the original timing', darker: 'Darker', brighter: 'Brighter', colors: ['White', 'Yellow', 'Cyan', 'Green'], off: 'Off', en: 'English', fa: 'Persian', back: 'Back 10 seconds', fwd: 'Forward 10 seconds', pp: 'Play or pause', seek: 'Position', ask: 'Ask AI', paste: 'Paste it here', key: 'It is locked before it is sent, and only this TV can open it.', scan: 'To paste a key, scan the code on the TV with this phone\u2019s camera. On the TV, choose \u201cUse your phone\u201d.', app: 'Connect the 30nama app on this phone'
  };
  function id(x) { return document.getElementById(x); }
  function text(x, v) { var e = id(x); if (e.textContent !== v) e.textContent = v; }
  function show(x, v) { if (id(x).hidden === !!v) id(x).hidden = !v; }
  function pic(e, u) { var v = /^https:[^"\\\\]+$/.test(u || '') ? 'url("' + u + '")' : ''; if (e._u !== v) { e._u = v; e.style.backgroundImage = v; } }
  function make(tag, cls, v) { var e = document.createElement(tag); if (cls) e.className = cls; if (v !== undefined) e.textContent = v; return e; }
  function buzz() { try { navigator.vibrate(12); } catch (e) {} }
  var t = id('t'), send = id('send'), clear = id('clear'), seek = id('seek'), base = location.pathname, code = (/^#([a-z2-9]{26})$/.exec(location.hash) || [])[1] || '';
  var s = null, typed = 0, seen = -1, timer, sentT, asking = false, sending = false, again = null, fails = 0, mode = '', held = false, seekT = 0, wanted = null, opening = 0, picked = null, drawn = {}, acts = 0;
  t.placeholder = W.ph; clear.setAttribute('aria-label', W.clear); text('who-h', W.who); text('last-l', W.cont); text('pick-play', W.play); text('pick-open', W.open); text('app', W.app);
  [['back', W.back], ['fwd', W.fwd], ['pp', W.pp], ['seek', W.seek]].forEach(function (x) { id(x[0]).setAttribute('aria-label', x[1]); });
  if (/iPhone|iPad|Macintosh|Android/.test(navigator.userAgent) && navigator.maxTouchPoints > 1) { id('app').href = 'nama30://tv?at=' + encodeURIComponent(location.host + base); show('app', true); }

  // Pages on the home network get no encryption from the browser, so SHA-256 is written out here. Strings hold one byte per character.
  var SK = [];
  function primes() { for (var n = 2; SK.length < 64; n++) { for (var d = 2, p = true; d * d <= n; d++) if (n % d === 0) p = false; if (p) SK.push((Math.pow(n, 1 / 3) % 1) * 4294967296 | 0); } }
  function sha(m) {
    var h = [1779033703, -1150833019, 1013904242, -1521486534, 1359893119, -1694144372, 528734635, 1541459225], n = m.length, w = [], i, j, k = '';
    m += '\\x80'; while (m.length % 64 !== 56) m += '\\0';
    m += '\\0\\0\\0\\0' + String.fromCharCode(n >>> 21 & 255, n >>> 13 & 255, n >>> 5 & 255, n << 3 & 255);
    function r(x, b) { return x >>> b | x << 32 - b; }
    for (j = 0; j < m.length; j += 64) {
      var a = h.slice(), t, u;
      for (i = 0; i < 64; i++) {
        w[i] = i < 16 ? m.charCodeAt(j + i * 4) << 24 | m.charCodeAt(j + i * 4 + 1) << 16 | m.charCodeAt(j + i * 4 + 2) << 8 | m.charCodeAt(j + i * 4 + 3)
          : w[i - 16] + (r(w[i - 15], 7) ^ r(w[i - 15], 18) ^ w[i - 15] >>> 3) + w[i - 7] + (r(w[i - 2], 17) ^ r(w[i - 2], 19) ^ w[i - 2] >>> 10) | 0;
        t = a[7] + (r(a[4], 6) ^ r(a[4], 11) ^ r(a[4], 25)) + (a[4] & a[5] ^ ~a[4] & a[6]) + SK[i] + w[i] | 0;
        u = (r(a[0], 2) ^ r(a[0], 13) ^ r(a[0], 22)) + (a[0] & a[1] ^ a[0] & a[2] ^ a[1] & a[2]) | 0;
        a = [t + u | 0, a[0], a[1], a[2], a[3] + t | 0, a[4], a[5], a[6]];
      }
      for (i = 0; i < 8; i++) h[i] = h[i] + a[i] | 0;
    }
    for (i = 0; i < 8; i++) k += String.fromCharCode(h[i] >>> 24, h[i] >>> 16 & 255, h[i] >>> 8 & 255, h[i] & 255);
    return k;
  }
  function hex(s) { for (var i = 0, o = ''; i < s.length; i++) o += (s.charCodeAt(i) + 256).toString(16).slice(1); return o; }
  function mac(k, v) {
    var a = '', b = '', i, c; if (k.length > 64) k = sha(k);
    for (i = 0; i < 64; i++) { c = k.charCodeAt(i) || 0; a += String.fromCharCode(c ^ 54); b += String.fromCharCode(c ^ 92); }
    return hex(sha(b + sha(a + v)));
  }
  primes();
  function lock(v, field) {
    var n = '', c = '', pad = '', i, r = crypto.getRandomValues(new Uint8Array(16)), k = mac(code, 'lock');
    for (i = 0; i < 16; i++) n += (r[i] + 256).toString(16).slice(1);
    v = unescape(encodeURIComponent(v));
    for (i = 0; pad.length < v.length * 2; i++) pad += mac(k, n + ':' + i);
    for (i = 0; i < v.length; i++) c += ((v.charCodeAt(i) ^ parseInt(pad.substr(i * 2, 2), 16)) + 256).toString(16).slice(1);
    return { n: n, c: c, t: mac(mac(code, 'sign'), field + ':' + n + ':' + c) };
  }
  var knows = {};
  function trusted() { if (!s || !code) return false; if (knows.c !== s.code) knows = { c: s.code, ok: mac(code, 'id').slice(0, 12) === s.code }; return knows.ok; }

  function clock(v) { v = Math.max(0, Math.floor(v || 0)); var h = Math.floor(v / 3600), m = Math.floor(v / 60) % 60, x = v % 60; return (h ? h + ':' + (m < 10 ? '0' : '') : '') + m + ':' + (x < 10 ? '0' : '') + x; }
  function size() { t.style.height = '58px'; t.style.height = Math.min(178, Math.max(58, t.scrollHeight)) + 'px'; }
  function put(v) { t.value = v; size(); }
  function changed(name, v) { v = JSON.stringify(v); if (drawn[name] === v) return false; drawn[name] = v; return true; }
  function order(o) {
    buzz(); acts++;
    return fetch(base, { method: 'POST', body: JSON.stringify(o) }).then(function (r) { acts++; fails = 0; if (r.status === 409 && s) s.open = false; setTimeout(ask, 250); setTimeout(ask, 900); }, function () { fails++; paint(); });
  }
  function paint() {
    var m = fails > 1 ? 'lost' : !s ? 'wait' : !s.open ? 'closed' : 'on', on = m === 'on', p = on && s.play, who = on && s.who && s.who.length;
    if (on) opening = 0;
    var search = on && s.field === 'search', busy = Date.now() - opening < 30000;
    show('away', (m === 'lost' || m === 'closed') && TV); text('launch', busy ? W.opening : W.launch); id('launch').disabled = busy;
    show('who', who); show('now', p); show('last', on && !p && !who && s.last && !t.value); show('type', on && !who); show('mic', on);
    if (who) people(); if (p) playing(p); if (on && s.last) { text('last-t', s.last.name); text('last-s', [s.last.sub, s.last.left ? s.last.left + ' ' + W.min : ''].filter(Boolean).join(' \u00b7 ')); pic(id('last-p'), s.last.pic); }
    show('clear', t.value); send.disabled = !on || !t.value.trim(); show('send', on && !(search && (s.busy || t.value.trim() && s.find && s.find.posts.length && !send.classList.contains('sent'))));
    if (s) { text('label', search ? W.find : s.label); if (!send.classList.contains('sent')) text('act', s.action); }
    var secret = on && s.secret, locked = secret && !trusted(); id('type').className = locked ? 'locked mask' : secret ? 'mask' : '';
    show('lock', secret); if (secret) text('lock-t', locked ? W.scan : W.key); t.placeholder = secret ? W.paste : W.ph;
    show('ask', search && s.ai && !s.busy && t.value.trim().length > 5); if (search && s.ai) text('ask-t', W.ask + ': ' + t.value.trim());
    results(on && s.field === 'ask' && s.find ? s.find.posts : search && t.value.trim() && s.find ? s.find.posts : []);
    show('note', !(on && (who || p || s.secret))); text('tip', on || m === 'wait' ? W.tip : W.tipLost);
    if (!on || who) sheet(null);
    if (m === mode) return; mode = m;
    document.body.classList.toggle('on', on); document.body.classList.toggle('off', m === 'lost' || m === 'closed'); text('live', W[m]);
  }
  function people() {
    if (!changed('who', s.who)) return; var box = id('people'); box.textContent = '';
    s.who.forEach(function (w) {
      var b = make('button'), i = make('i', '', (w.name || '?').charAt(0).toUpperCase()); b.type = 'button'; if (/^#[0-9a-f]{6}$/i.test(w.color)) i.style.background = w.color;
      b.appendChild(i); b.appendChild(make('span', '', w.name)); b.onclick = function () { order({ do: 'who', id: w.id }); }; box.appendChild(b);
    });
  }
  function results(list) {
    if (!changed('list', list)) return; var box = id('list'); box.textContent = ''; show('list', list.length);
    list.forEach(function (x) {
      var b = make('button'), i = make('i'); b.type = 'button'; pic(i, x.pic);
      b.appendChild(i); b.appendChild(make('b', '', x.name)); b.appendChild(make('span', x.why ? 'why' : '', x.why || x.year || '\u00a0')); b.onclick = function () { t.blur(); sheet(x); }; box.appendChild(b);
    });
  }
  function sheet(x) {
    if (!x && !picked) return; picked = x; document.body.classList.toggle('pick', !!x); if (!x) return;
    pic(id('pick-p'), x.pic); text('pick-t', x.name); text('pick-s', [x.year, x.why].filter(Boolean).join(' \u00b7 ')); id('pick-play').focus({ preventScroll: true });
  }
  function playing(p) {
    if (wanted && (Math.abs(p.t - wanted.t) < 8 || Date.now() - wanted.at > 5000)) wanted = null;
    var at = held ? Number(seek.value) : wanted ? wanted.t : p.t, max = Math.max(1, Math.floor(p.d || 1));
    pic(id('now-p'), p.pic); text('now-t', p.name); text('now-s', p.sub || ''); text('now-l', p.load ? W.load : p.paused ? W.paused : W.now);
    id('now').classList.toggle('wait', !!p.load); id('pp-i').setAttribute('d', p.paused ? 'M8 5.500v13l10.500-6.500z' : 'M7 5h3.600v14H7zM13.400 5H17v14h-3.600z');
    if (Number(seek.max) !== max) seek.max = max; if (!held) seek.value = at; seek.disabled = !p.d; seek.style.setProperty('--at', Math.min(100, at / max * 100) + '%');
    text('at', clock(at)); text('left', p.d ? '-' + clock(p.d - at) : '');
    looks(p);
    if (!changed('more', [p.skip, p.next, p.subs, p.cc])) return;
    var box = id('more'); box.textContent = '';
    function add(label, o, cls) { var b = make('button', cls, label); b.type = 'button'; b.onclick = function () { order(o); }; box.appendChild(b); }
    if (p.skip) add(p.skip, { do: 'skip' }, 'hot');
    if (p.next) add(W.next, { do: 'next' });
    add(W.stop, { do: 'stop' });
    var subs = id('subs'), some = p.subs && p.subs.length; show('subs', some); subs.textContent = ''; if (!some) return;
    subs.appendChild(make('span', '', W.subs)); box = subs.appendChild(make('div'));
    ['off'].concat(p.subs).forEach(function (l) { add(W[l], { do: 'sub', id: l }, p.cc === l ? 'sel' : ''); });
  }
  // folded away until it is asked for: timing, size, color and brightness of the subtitles on the TV
  var unfolded = false, look = null;
  function looks(p) {
    if (look && (look.at < Date.now() - 4000 || look.film !== p.id)) look = null;
    var v = p.look, some = !!v && !!p.subs && p.subs.length > 0 && p.cc !== 'off', all = {};
    show('fold', some); show('looks', some && unfolded); if (!some) return;
    ['off', 'size', 'color', 'dim'].forEach(function (k) { all[k] = look && look.v[k] !== undefined ? look.v[k] : v[k]; });
    text('fold-t', W.looks); id('fold').setAttribute('aria-expanded', unfolded);
    if (!changed('looks', all)) return; var box = id('looks'); box.textContent = '';
    function set(k, x) { look = { at: Date.now(), film: p.id, v: look ? look.v : {} }; look.v[k] = x; order({ do: 'look', id: k, v: x }); if (s && s.play) looks(s.play); }
    function row(name, list) {
      var r = make('div', 'subs'), g = make('div'); g.dir = 'ltr'; r.appendChild(make('span', '', name)); r.appendChild(g);
      list.forEach(function (x) { var b = make('button', (x.dot ? 'dot ' : '') + (x.cls || (x.sel ? 'sel' : '')), x.dot ? undefined : x.t); b.type = 'button'; if (x.dot) b.appendChild(make('i')).style.background = x.dot; if (x.say) b.setAttribute('aria-label', x.say); if (x.sel !== undefined) b.setAttribute('aria-pressed', x.sel); b.onclick = function () { x.go(); }; g.appendChild(b); });
      box.appendChild(r);
    }
    function near(x) { return Math.round(x * 10) / 10; }
    row(W.timing, [{ t: '−', say: W.sooner, go: function () { set('off', near(all.off - .5)); } }, { t: (all.off > 0 ? '+' : '') + all.off.toFixed(1) + ' s', cls: 'val', say: W.reset, go: function () { set('off', 0); } }, { t: '+', say: W.later, go: function () { set('off', near(all.off + .5)); } }]);
    row(W.size, [38, 46, 54].map(function (x, i) { return { t: W.sizes[i], sel: all.size === x, go: function () { set('size', x); } }; }));
    row(W.color, ['#ffffff', '#ffeb3b', '#4dd0e1', '#81c784'].map(function (x, i) { return { dot: x, say: W.colors[i], sel: all.color === x, go: function () { set('color', x); } }; }));
    row(W.dim, [{ t: '−', say: W.darker, go: function () { set('dim', Math.max(.1, near(all.dim - .1))); } }, { t: Math.round(all.dim * 100) + '%', cls: 'val', say: W.dim, go: function () { set('dim', 1); } }, { t: '+', say: W.brighter, go: function () { set('dim', Math.min(1, near(all.dim + .1))); } }]);
  }
  id('fold').onclick = function () { unfolded = !unfolded; buzz(); if (s && s.play) looks(s.play); };
  seek.addEventListener('input', function () { held = true; if (s && s.play) playing(s.play); });
  seek.addEventListener('change', function () { held = false; wanted = { t: Number(seek.value), at: Date.now() }; order({ do: 'seek', t: wanted.t }); });
  function by(d) { if (!s || !s.play) return; wanted = { t: Math.max(0, Math.min(s.play.d || 1e9, (wanted ? wanted.t : s.play.t) + d)), at: Date.now() }; playing(s.play); buzz(); clearTimeout(seekT); seekT = setTimeout(function () { order({ do: 'seek', t: wanted ? wanted.t : 0 }); }, 350); }
  id('back').onclick = function () { by(-10); }; id('fwd').onclick = function () { by(10); };
  id('pp').onclick = function () { if (!s || !s.play) return; s.play.paused = !s.play.paused; playing(s.play); order({ do: s.play.paused ? 'pause' : 'resume' }); };
  id('last-b').onclick = function () { order({ do: 'continue' }); };
  id('ask').onclick = function () { var v = t.value.trim(); if (!v) return; t.blur(); put(''); order({ do: 'ask', text: v }); };
  id('shade').onclick = function () { sheet(null); };
  id('pick-play').onclick = function () { if (picked) order({ do: 'play', id: picked.id }); sheet(null); window.scrollTo(0, 0); };
  id('pick-open').onclick = function () { if (picked) order({ do: 'open', id: picked.id }); sheet(null); };
  id('launch').onclick = function () { opening = Date.now(); buzz(); paint(); fetch(TV, { method: 'POST', mode: 'no-cors' }).catch(function () {}); setTimeout(paint, 30500); };

  function post(done) {
    if (sending) { again = { done: done || !!(again && again.done) }; return; }
    var v = t.value, o = { text: v, field: s ? s.field : '', done: done }, secret = !!(s && s.secret);
    if (secret) { if (!done || !trusted()) return; o = { seal: lock(v.trim(), s.field), field: s.field, done: true }; } // only when it is complete, and never in the open
    sending = true;
    fetch(base, { method: 'POST', body: JSON.stringify(o) }).then(function (r) {
      sending = false; fails = 0;
      if (r.ok && done) { if (secret && t.value === v) put(''); sent(); }
      if (r.status === 409 && s) s.open = false;
      next(); paint();
    }, function () { sending = false; fails++; next(); paint(); });
    function next() { if (again) { var a = again; again = null; post(a.done); } }
  }
  function sent() {
    clearTimeout(sentT); send.classList.add('sent'); show('tick', true); text('act', W.sent); buzz();
    sentT = setTimeout(unsent, 1800);
  }
  function unsent() { clearTimeout(sentT); send.classList.remove('sent'); show('tick', false); if (s) text('act', s.action); }
  function edited() { typed = Date.now(); unsent(); size(); paint(); clearTimeout(timer); timer = setTimeout(function () { post(false); }, 160); }
  function finish() { if (send.disabled) return; clearTimeout(timer); typed = 0; post(true); t.blur(); }
  t.addEventListener('input', function () { if (/[\\r\\n]/.test(t.value)) t.value = t.value.replace(/[\\r\\n]+/g, ' '); edited(); });
  t.addEventListener('keydown', function (e) { if (e.key === 'Enter' && !e.isComposing) { e.preventDefault(); finish(); } });
  send.addEventListener('click', finish);
  clear.addEventListener('click', function () { t.value = ''; edited(); t.focus(); });
  function ask() {
    if (asking || document.hidden) return; asking = true; var before = acts;
    var stop = window.AbortController ? new AbortController() : null, late = setTimeout(function () { if (stop) stop.abort(); }, 4000);
    fetch(base + '/state', stop ? { signal: stop.signal } : {}).then(function (r) { if (!r.ok) throw new Error('state'); return r.json(); }).then(function (v) {
      if (before !== acts && s) return; // from before the last tap
      var first = !s, moved = s && s.field !== v.field; fails = 0; s = v; t.maxLength = v.max;
      // the TV's text wins when another field was opened, or when it was changed there and nobody is typing here
      if (first || moved || (v.r > seen && !sending && Date.now() - typed > 1500)) { if (v.text !== t.value) put(v.text); }
      seen = v.r; paint();
    }).catch(function () { fails++; paint(); }).then(function () { clearTimeout(late); asking = false; });
  }
  paint(); size(); ask(); setInterval(ask, 1000);
  document.addEventListener('visibilitychange', ask);
})();
</script>
</body>
</html>`;
