/* Runs before the TV app's own scripts and stands in for the Samsung parts it expects: the video player, the app
   controls and direct access to other servers. The other end is MainActivity.kt. */
(function () {
  var boot = window.__boot, host = window.NamaHost, on = {};
  delete window.__boot;
  function post(type, data) { var m = data || {}; m.type = type; host.post(boot.key, JSON.stringify(m)); }
  window.__nama = function (type, data) { if (on[type]) on[type](data || {}); };
  window.__nama.on = on; window.__nama.post = post; window.__nama.key = boot.key; // door.js needs it, and the end of door.js takes it away

  /* ---------- requests to other servers ----------
     The app does the request and says when the answer starts; its content is then read from /net/<id>. */
  var own = window.fetch.bind(window), waiting = {}, nextId = 1;
  function aborted() { var e = new Error('Aborted'); e.name = 'AbortError'; return e; }
  function answer(m) {
    function read(kind) { return function () { return own('/net/' + m.id).then(function (r) { if (!r.ok) throw new TypeError('Connection lost'); return r[kind](); }); }; }
    return {
      status: m.status, ok: m.status >= 200 && m.status < 300, url: m.url,
      headers: { get: function (n) { var v = m.headers[String(n).toLowerCase()]; return v === undefined ? null : v; } },
      text: read('text'), json: read('json'), arrayBuffer: read('arrayBuffer'), blob: read('blob'),
      body: { cancel: function () { post('cancel', { id: m.id }); return Promise.resolve(); } }
    };
  }
  window.fetch = function (input, init) {
    var url = new URL(String(input && input.url || input), location.href), o = init || {};
    if (url.origin === location.origin) return own(input, init);
    if (url.href === 'https://trailer.appassets.androidplatform.net/ping') return Promise.resolve({ ok: true, status: 200 });
    return new Promise(function (ok, no) {
      var id = String(nextId++), signal = o.signal;
      if (signal && signal.aborted) { no(aborted()); return; }
      waiting[id] = { ok: ok, no: no };
      if (signal) signal.addEventListener('abort', function () { delete waiting[id]; post('cancel', { id: id }); no(aborted()); });
      post('fetch', { id: id, url: url.href, method: o.method || 'GET', headers: o.headers || {}, body: o.body === undefined ? null : String(o.body), strict: o.redirect === 'error' });
    });
  };
  on.answer = function (m) {
    var w = waiting[m.id]; delete waiting[m.id];
    if (!w) { if (!m.error) post('cancel', { id: m.id }); return; }
    if (m.error) w.no(new TypeError(m.error)); else w.ok(answer(m));
  };

  /* ---------- remote and keyboard ---------- */
  on.key = function (m) {
    var e = new Event(m.up ? 'keyup' : 'keydown', { bubbles: true, cancelable: true });
    [['keyCode', m.code], ['which', m.code], ['repeat', !!m.repeat], ['key', m.key || '']].forEach(function (p) { Object.defineProperty(e, p[0], { value: p[1] }); });
    (document.body || document).dispatchEvent(e);
  };
  // The app shows its own text field, because the on-screen keyboard cannot be relied on for a hidden one.
  var focus = HTMLInputElement.prototype.focus, field = null;
  HTMLInputElement.prototype.focus = function () { focus.call(this); field = this; post('type', { value: this.value }); };
  on.typed = function (m) {
    var a = field; if (!a || !document.contains(a)) return;
    if (a.value !== m.value) { a.value = m.value; a.dispatchEvent(new Event('input', { bubbles: true })); }
    if (!m.end) return;
    field = null;
    if (m.end === 'cancel' && a.onback) a.onback(); else if (a.onenter) a.onenter();
    if (document.activeElement === a) a.blur();
  };

  /* ---------- app controls ---------- */
  window.tizen = {
    application: {
      getCurrentApplication: function () { return { exit: function () { post('exit'); } }; },
      getAppInfo: function () { return { version: boot.version }; },
      launchAppControl: function () {}
    },
    ApplicationControl: function () {},
    tvinputdevice: { registerKey: function () {} }
  };

  /* ---------- video ----------
     The page keeps its Samsung code; ExoPlayer and VLC do the work under the page. */
  var st = { id: 0, tracks: [] }, listener = {}, count = 0;
  function mine(m) { return m.id === st.id; }
  function nothing() {}
  window.webapis = { avplay: {
    open: function (url) {
      var P = N.player, be = P.be, start = Number(P.loadStart) || 0;
      clearTimeout(P.loadT); // both players have their own time limit, and the second one needs its turn
      st = { id: ++count, start: start > 5 ? start : 0, first: start > 5, dur: 0, buf: 0, tracks: [], audio: '', wait: false };
      be.duration = function () { return st.dur; };
      be.buffered = function () { return st.buf; };
      be.audioTracks = function () { return st.tracks.map(function (t) { return { id: t.id, label: t.name, sel: t.id === st.audio }; }); };
      var level = P.streamLevel(url); // the version of a stream that Settings asks for
      post('open', { id: st.id, url: url, ceiling: level ? level.bandwidth : 0, height: level ? level.height : 0, free: !level, start: st.start, hls: !/\.(mkv|mp4|m4v)([?#]|$)/i.test(url), mode: P.mode() });
    },
    setDisplayRect: nothing, setDisplayMethod: nothing, setStreamingProperty: nothing, setBufferingParam: nothing,
    setListener: function (l) { listener = l; },
    prepareAsync: function (ok, no) { st.ok = ok; st.no = no; post('prepare', { id: st.id }); },
    getCurrentStreamInfo: function () { return []; },
    // What neither player can decode has already been ruled out.
    getTotalTrackInfo: function () { return [{ index: 0, type: 'AUDIO', extra_info: '{}' }]; },
    getDuration: function () { return st.dur * 1000; },
    play: function () { post('play'); },
    pause: function () { post('pause'); },
    seekTo: function (ms) {
      var first = st.first; st.first = false;
      if (first && Math.abs(ms / 1000 - st.start) < 2) return; // it was opened there
      post('seek', { to: ms / 1000 });
    },
    setSelectTrack: function (type, id) { if (type === 'AUDIO') { st.audio = id; post('audio', { track: String(id) }); } },
    setSpeed: function (x) { post('speed', { value: x }); },
    stop: function () { post('stop'); },
    close: nothing
  } };
  function take(m) { if (m.tracks) { st.tracks = m.tracks; st.audio = m.audio; } if (m.duration) st.dur = m.duration; }
  on.ready = function (m) { if (!mine(m)) return; take(m); st.ready = true; st.ok(); };
  on.tracks = function (m) { if (mine(m)) take(m); };
  on.time = function (m) {
    if (!mine(m) || !st.ready) return;
    take(m); st.buf = m.buffered; listener.oncurrentplaytime(m.time * 1000);
    if (m.wait !== st.wait) { st.wait = m.wait; if (m.wait) listener.onbufferingstart(); else listener.onbufferingcomplete(); }
  };
  on.ended = function (m) { if (mine(m)) listener.onstreamcompleted(); };
  on.failed = function (m) { if (!mine(m)) return; if (st.ready) listener.onerror(m.reason); else st.no(m.reason); };
  on.switching = function (m) { if (!mine(m)) return; N.toast(N.t('switchingPlayer'), 4000); if (st.ready) { st.wait = true; listener.onbufferingstart(); } };
  // a call for the speakers from another app, or leaving the app
  on.hold = function (m) { var P = N.player; if (P && P.open && P.be && !P.loading && P.paused !== m.pause) P.togglePause(); };
  on.background = function () { on.hold({ pause: true }); if (window.N && N.player && N.player.open) N.player.reportNow(); };
})();
