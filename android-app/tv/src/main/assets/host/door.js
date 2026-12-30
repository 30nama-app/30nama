/* A phone as keyboard and remote, and the sync, on Android TV. This runs the Samsung helper's own code (tizen-app/service/phone.js, which the
   build puts into window.__phoneHelper) inside the page, with stand-ins for the few parts of Node it needs. Door.kt has the socket on the
   home network, and only passes on what arrives there. Loaded right after before.js. */
(function () {
  var host = window.NamaHost, post = window.__nama.post, on = window.__nama.on, key = window.__nama.key, fetched = window.fetch, server = null, helper;
  function nothing() {}

  /* ---------- the parts of Node ---------- */
  function text(v) { return { length: v.length, text: v, toString: function () { return v; } }; }
  var Bytes = {
    concat: function (parts) { return text(parts.map(function (p) { return p.text; }).join('')); },
    from: function (v, kind) { return text(kind === 'latin1' ? decodeURIComponent(escape(v)) : v); }
  };
  var parts = {
    http: { createServer: function (serve) {
      var s = { on: function (name, fn) { s[name] = fn; }, close: function () { if (server === s) { server = null; post('door', { close: true }); } },
        listen: function (port, all, ready) { server = s; s.ready = ready; s.serve = serve; post('door', { port: port }); } };
      return s;
    } },
    os: { networkInterfaces: function () { return JSON.parse(host.addresses(key)); } },
    url: { parse: function (u, query) { var x = new URL(u, 'http://tv'), q = {}; if (query) x.searchParams.forEach(function (v, k) { q[k] = v; }); return { pathname: x.pathname, query: q }; } },
    crypto: {
      createHmac: function (kind, k) { var all = ''; var h = { update: function (v) { all += v; return h; }, digest: function () { return host.mac(key, String(k), all); } }; return h; },
      timingSafeEqual: function (a, b) { var i, d = a.length ^ b.length; for (i = 0; i < a.text.length; i++) d |= a.text.charCodeAt(i) ^ b.text.charCodeAt(i); return !d; }
    }
  };
  // One request, from the network or from the page itself. `answer(status, headers, body)` is called once.
  function run(serve, method, url, body, answer, extra) {
    var got = {}, left = {}, code = 200, head = {};
    var req = { method: method, url: url, on: function (name, fn) { got[name] = fn; }, destroy: function () { if (!res.finished) { res.finished = true; answer(413, {}, ''); } } };
    var res = { finished: false, on: function (name, fn) { left[name] = fn; }, writeHead: function (c, h) { code = c; head = h || {}; }, end: function (v) { if (res.finished) return; res.finished = true; answer(code, head, v || ''); } };
    serve(req, res, extra || {});
    if (got.data && body) got.data(text(body)); if (got.end && !res.finished) got.end();
    return function () { if (!res.finished) { res.finished = true; if (left.close) left.close(); } };
  }
  try { var mod = { exports: {} }; window.__phoneHelper(function (name) { return parts[name]; }, mod, Bytes); helper = mod.exports; } catch (e) {}
  delete window.__phoneHelper; delete window.__nama.key;

  /* ---------- from the home network, through Door.kt ---------- */
  on.door = function (m) {
    if (!server) { if (m.id) post('doorAnswer', { id: m.id, status: 503, headers: {}, body: '' }); return; }
    if (m.open) { server.ready(); return; }
    if (m.failed) { (server.error || nothing)(); return; }
    try { run(server.serve, m.method, m.url, m.body, function (status, headers, body) { post('doorAnswer', { id: m.id, status: status, headers: headers, body: body }); }); }
    catch (e) { post('doorAnswer', { id: m.id, status: 500, headers: {}, body: '' }); }
  };

  /* ---------- from the page: what it asks the helper on a Samsung TV ---------- */
  window.fetch = function (input, init) {
    var url = String(input && input.url || input), o = init || {}, path;
    if (url.indexOf('http://127.0.0.1:8130') !== 0) return fetched(input, init);
    path = url.slice(21);
    if (!helper) return Promise.reject(new TypeError('No helper'));
    if (path === '/ping') return Promise.resolve(new Response('ok ahead')); // Samsung's own way of downloading ahead stays off: N.ahead.can()
    if (!/^\/phone(\/sync)?(\?|$)/.test(path)) return Promise.reject(new TypeError('Not here'));
    return new Promise(function (ok, no) {
      var stop = run(helper, o.method || 'GET', path, o.body, function (status, headers, body) { ok(new Response(body, { status: status, headers: headers })); });
      if (o.signal) o.signal.addEventListener('abort', function () { stop(); var e = new Error('Aborted'); e.name = 'AbortError'; no(e); });
    });
  };
})();
