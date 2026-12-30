/* The app's helper on the TV. An LG app is a page without a web address, so the TV's browser blocks answers from servers
   that do not expect that. This helper makes those requests instead, and serves the trailer page (trailer.js, the same
   one as on Samsung). It runs while the app is open. Old LG TVs run it with Node 8, so it is written for that. */
var https = require('https'), zlib = require('zlib'), urls = require('url');
var ID = 'app.nama30.lg.service', MAX = 8 * 1024 * 1024, TIMEOUT = 20000, HOPS = 5;

function copy(from) { var to = {}; Object.keys(from || {}).forEach(function (k) { to[k] = String(from[k]); }); return to; }
/* q: { url, method, headers, body, strict, bytes, patient }. patient: OpenAI thinks for up to two minutes. strict: a redirect is an error. bytes: the start of a file, as base64. */
function request(q, hops, done) {
  var u = urls.parse(q.url), headers = copy(q.headers), over = false;
  if (u.protocol !== 'https:' || !u.hostname) { done(new Error('Only https')); return; }
  function end(error, answer) { if (over) return; over = true; clearTimeout(timer); done(error, answer); }
  if (!q.bytes) headers['Accept-Encoding'] = 'gzip';
  if (q.body) headers['Content-Length'] = String(Buffer.byteLength(q.body));
  var req = https.request({ hostname: u.hostname, port: u.port, path: u.path, method: q.method, headers: headers }, function (res) {
    var code = res.statusCode, to = res.headers.location;
    if (code >= 300 && code < 400 && to) {
      res.resume(); req.abort();
      if (q.strict || hops >= HOPS) { end(new Error('Redirect refused')); return; }
      var next = { url: urls.resolve(q.url, to), method: q.method, headers: q.headers, body: q.body, bytes: q.bytes, patient: q.patient };
      if (code === 303 || (code < 303 && q.method === 'POST')) { next.method = 'GET'; next.body = ''; }
      if (urls.parse(next.url).host !== u.host) { // account details stay with the server they were meant for
        next.headers = {}; Object.keys(q.headers || {}).forEach(function (k) { if (/^(range|user-agent)$/i.test(k)) next.headers[k] = q.headers[k]; });
      }
      over = true; clearTimeout(timer); request(next, hops + 1, done); return;
    }
    var answer = { status: code, headers: {} };
    Object.keys(res.headers).forEach(function (k) { if (!/^(content-encoding|content-length|transfer-encoding|set-cookie)$/.test(k)) answer.headers[k] = String(res.headers[k]); });
    if (q.bytes && code !== 206) { req.abort(); answer.body = ''; end(null, answer); return; } // the whole film would follow
    var parts = [], size = 0, from = res.headers['content-encoding'] === 'gzip' ? res.pipe(zlib.createGunzip()) : res;
    from.on('data', function (d) { size += d.length; if (size > MAX) { req.abort(); end(new Error('Answer too large')); } else parts.push(d); });
    from.on('end', function () { answer.body = Buffer.concat(parts).toString(q.bytes ? 'base64' : 'utf8'); end(null, answer); });
    from.on('error', end); res.on('error', end); res.on('aborted', function () { end(new Error('Connection lost')); });
  });
  var timer = setTimeout(function () { req.abort(); end(new Error('Timeout')); }, q.patient ? 125000 : TIMEOUT);
  req.on('error', end);
  if (q.body) req.write(q.body);
  req.end();
}
module.exports = { request: request };

var Service = null;
try { Service = require('webos-service'); } catch (e) {} // only on a TV
if (Service) {
  var service = new Service(ID), users = 0, alive = null, leaving = null;
  service.register('fetch', function (m) {
    var p = m.payload || {}, method = String(p.method || 'GET').toUpperCase();
    if (['GET', 'POST', 'HEAD'].indexOf(method) < 0) { m.respond({ returnValue: false, errorText: 'Method not allowed' }); return; }
    request({ url: String(p.url || ''), method: method, headers: p.headers, body: p.body ? String(p.body) : '', strict: !!p.strict, bytes: !!p.bytes, patient: !!p.patient }, 0, function (error, answer) {
      if (error) m.respond({ returnValue: false, errorText: String(error.message || error) });
      else { answer.returnValue = true; m.respond(answer); }
    });
  });
  // The app stays subscribed to this while it is open. LG stops a helper that has nothing to do.
  service.register('stay', function (m) {
    users++; clearTimeout(leaving);
    if (!alive) service.activityManager.create('open', function (a) { alive = a; });
    try { require('./trailer.js'); } catch (e) {}
    m.respond({ returnValue: true, subscribed: true });
  }, function () {
    if (--users > 0) return;
    leaving = setTimeout(function () { process.exit(0); }, 5000);
  });
}
