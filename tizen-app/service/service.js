/* Trailer page. YouTube refuses to play inside a page without a web address, and a TV app has none, so this
   small helper serves one page to this TV only (127.0.0.1). It starts with the first trailer and stops by itself. */
var http = require('http');
var PORT = 8130, IDLE = 20 * 60000, last = Date.now();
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

var server = http.createServer(function (req, res) {
  last = Date.now();
  var id = /^\/t\/([\w-]{11}(?:,[\w-]{11}){0,3})$/.exec(req.url), h = { 'Cache-Control': 'no-store', 'Access-Control-Allow-Origin': '*', 'Referrer-Policy': 'strict-origin-when-cross-origin' };
  if (req.url === '/ping') { h['Content-Type'] = 'text/plain'; res.writeHead(200, h); res.end('ok'); return; }
  if (!id) { res.writeHead(404, h); res.end(); return; }
  h['Content-Type'] = 'text/html; charset=utf-8';
  res.writeHead(200, h); res.end(PAGE.replace('__IDS__', id[1]));
});
server.on('error', function () {}); // already running
server.listen(PORT, '127.0.0.1');
setInterval(function () {
  if (Date.now() - last > IDLE) { try { tizen.application.getCurrentApplication().exit(); } catch (e) { process.exit(0); } }
}, 60000);
module.exports.onStart = function () {};
module.exports.onRequest = function () {};
module.exports.onExit = function () { try { server.close(); } catch (e) {} };
