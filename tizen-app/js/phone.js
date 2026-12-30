/* A phone as the TV's keyboard and remote, next to the ones the TV has. The helper (service/phone.js) serves the phone a page and
   passes on what is typed, spoken or tapped there; the iPhone app uses the same door. Text goes into the field that is open here.
   With no field open, it opens Search. While a film plays, the results are only shown on the phone.
   A screen with a field calls N.phone.field({id, label, action, max, secret, get, set, done, list}) and calls the answer when it is left.
   What is pasted into a secret field arrives locked and goes to the TV only; no phone is told what is in it (service/phone.js). */
(function () {
  var P = N.phone = { here: false }, BASE = 'http://127.0.0.1:8130', K = N.keys;
  var field = null, on = false, run = 0, n = 0, told = '', address = '', stop = null, panel = null, waiting = null, watch = null;
  // Samsung and LG have a helper; on Android TV the app does its work (android-app/tv/src/main/assets/host/door.js)
  P.can = function () { try { return !!(window.tizen && tizen.application && tizen.ApplicationControl); } catch (e) { return false; } };
  // kept, so that a phone that was connected once finds the TV again by itself
  function key() {
    var k = N.store.get('phoneKey', ''), abc = 'abcdefghijkmnpqrstuvwxyz23456789', r;
    if (/^[a-z2-9]{8}$/.test(k)) return k;
    r = new Uint8Array(8); crypto.getRandomValues(r); k = '';
    for (var i = 0; i < 8; i++) k += abc.charAt(r[i] % 32);
    N.store.set('phoneKey', k); return k;
  }
  // Only in the picture the TV shows, and new every time the app starts: a phone locks a key with it.
  var seal = '';
  function lock() { if (seal) return seal; var r = new Uint8Array(26); crypto.getRandomValues(r); for (var i = 0; i < 26; i++) seal += 'abcdefghijkmnpqrstuvwxyz23456789'.charAt(r[i] % 32); return seal; }
  function ask(path, o, ms) {
    var c = window.AbortController ? new AbortController() : null, t; o = o || {}; if (c) o.signal = c.signal;
    if (!o.method) stop = c;
    return new Promise(function (ok, no) {
      t = setTimeout(function () { no(new Error('timeout')); if (c) c.abort(); }, ms);
      fetch(BASE + path, o).then(function (r) { if (!r.ok) throw new Error('helper ' + r.status); return r.json(); }).then(ok, no);
    }).then(function (v) { clearTimeout(t); return v; }, function (e) { clearTimeout(t); throw e; });
  }
  /* ---------- what the phone is told: names, pictures and positions, never the account or a stream link ---------- */
  var last = null, found = { q: '', posts: [] }, base = { t: 0, at: 0 }, wasWho = null;
  function episode(info, fallback) { return info && (info.season || info.episode) ? 'S' + (info.season || 1) + ' \u00b7 E' + N.ui.epLabel(info.episode, fallback) : ''; }
  function brief(p) { return { id: String(p.id), name: N.title(p), year: String((p.info && p.info.year) || ''), pic: N.img(p), why: p._why || '' }; }
  function playing() {
    var G = N.player, be = G.be, item = G.open && G.items[G.index]; if (!item) return null;
    var info = item.info || {}, next = G.items[G.index + 1], name = N.ui.epName(item), still = !be || G.loading || G.paused || !!G.broken, t = 0, d = 0, x = G.speed || 1, ms = Date.now();
    try { if (be && !G.loading) { t = be.time() || 0; d = be.duration() || 0; } else t = G.loadStart || 0; } catch (e) {}
    // the second it is at now is worked out from this one; only a jump is told again
    if (base.id !== G.post.id || base.i !== G.index || base.still !== still || base.x !== x || Math.abs(base.t + (still ? 0 : (ms - base.at) / 1000 * x) - t) > 1.5) base = { id: G.post.id, i: G.index, t: Math.round(t * 10) / 10, at: ms, still: still, x: x };
    var ep = G.items.length > 1 || info.season ? episode(info, G.index + 1) : '';
    return { id: String(G.post.id), name: N.title(G.post), pic: N.img(G.post), sub: G.broken || ep + (ep && name ? ' \u2014 ' + name : ''), bad: G.broken || '', s: String(info.season || ''), e: String(info.episode || ''),
      t: base.t, at: base.at, still: still, x: x, d: Math.round(d), paused: !!G.paused, load: !be || !!G.loading, next: next ? episode(next.info, G.index + 2) || N.t('nextEpisode') : '', subs: G.subs(item), cc: G.subLang || 'off', look: G.subLook(), skip: G.skip ? G.skip.label : '' };
  }
  // the title that "continue" plays: asked for again after each playback, and for another person
  function refresh() {
    var who = N.profiles.id + '|' + N.isLoggedIn(); wasWho = who;
    N.last().then(function (x) { if (wasWho === who) last = x; }, function () {});
  }
  function now() {
    var f = field, busy = !!N.player.open, at = N.where(), who = at === 'profiles' ? N.profiles.all().map(function (p) { return { id: p.id, name: p.name, color: p.color }; }) : null;
    var list = !busy && f && f.list ? f.list() : found, app = '';
    if (booted() && wasWho !== N.profiles.id + '|' + N.isLoggedIn()) refresh();
    try { app = window.webOS || /web0s/i.test(navigator.userAgent) ? '' : tizen.application.getAppInfo().id || ''; } catch (e) {}
    return JSON.stringify({
      lang: N.lang, app: app, busy: busy, sync: want, ai: booted() && N.ai.ready(), secret: !!(f && !busy && f.secret), who: who, play: playing(), last: last,
      field: busy ? 'search' : f ? f.id : 'search', label: f && !busy ? f.label : N.t('phoneSearch'), action: f && !busy ? f.action : N.t('phoneShow'), text: busy ? found.q : f && !f.secret ? f.get() : '', max: f && !busy ? f.max : 60,
      find: { q: list.q, posts: list.posts.slice(0, 18).map(brief) }
    });
  }
  function booted() { return N.rail.visible() || N.where() === 'profiles'; }
  function tell(state) {
    told = state; var q = JSON.parse(state); q.key = key(); q.seal = lock();
    return ask('/phone', { method: 'POST', body: JSON.stringify(q) }, 5000).then(function (r) { address = r.address; seen(r.here); return r; });
  }
  function seen(here) {
    if (P.here === !!here) return; P.here = !!here;
    Array.prototype.forEach.call(document.querySelectorAll('.phone-key'), mark);
  }
  function mark(b) { b.classList.toggle('on', P.here); b._t.textContent = N.t(P.here ? 'phoneOn' : 'phoneKey'); }

  // resolves to true once the helper is listening
  function start() {
    if (on) return Promise.resolve(true);
    if (waiting) return waiting;
    return (waiting = N.ahead.warm().then(function (ok) { if (!ok) throw new Error('no helper'); return tell(now()); }).then(function (r) {
      waiting = null; on = true; n = r.n; N.store.set('phoneUsed', true);
      watch = setInterval(function () { if (later) run_(); share(); }, 400);
      listen(++run, 0); return true;
    }, function () { waiting = null; return false; }));
  }
  function share() { var s = now(); if (s !== told) tell(s).catch(function () { told = ''; }); }
  function end() { on = false; run++; clearInterval(watch); if (stop) stop.abort(); seen(false); }
  function listen(my, fails) {
    if (my !== run) return;
    ask('/phone?n=' + n, null, 26000).then(function (r) {
      if (my !== run) return;
      n = r.n; seen(r.here); var text = null, did = false;
      r.events.forEach(function (e) { if (e.here) connected(); if (e.sync) sync(e); if (e.do) { did = true; try { order(e); } catch (x) {} } if (typeof e.text === 'string') text = { text: e.text, field: e.field, done: e.done || !!(text && text.done && text.text === e.text) }; });
      if (did) share(); // at once: a phone that still hears "playing" after a pause would send the wrong order next
      if (text) { try { got(text); } catch (e) {} }
      listen(my, 0);
    }, function () {
      if (my !== run) return;
      if (fails > 2) { end(); return; } // the helper is gone; opening a field or the panel starts it again
      setTimeout(function () { told = ''; listen(my, fails + 1); }, 800);
    });
  }
  /* ---------- the same history on the phone and here (sync.js) ---------- */
  var want = 0, wantT = null, keyAt = 0;
  document.addEventListener('keydown', function () { keyAt = Date.now(); }, true);
  function sync(e) {
    var r; try { r = N.sync(e.q || {}); } catch (x) { r = { error: 'failed' }; }
    ask('/phone/sync', { method: 'POST', body: JSON.stringify({ job: e.sync, result: r }) }, 8000).catch(function () {});
    if (r.error) return;
    if (r.people) { // only the profiles; what is in them follows
      if (!r.met) return;
      if (!N.rail.open) N.rail.build();
      if (N.where() === 'profiles' && !N.nav.scopes.length && Date.now() - keyAt > 5000) N.rerender();
      return;
    }
    if (wantT || (e.q && e.q.tap)) N.toast(N.t('syncDone'), 3500);
    clearTimeout(wantT); wantT = null;
    // Home shows it at once, unless somebody is choosing something there
    if (r.n && r.mine && N.where() === 'home' && !N.player.open && !N.nav.scopes.length && !N.rail.open && Date.now() - keyAt > 15000) N.rerender();
    if (r.mine) refresh();
  }
  // The TV cannot reach a phone, so it asks through what every open phone app looks at anyway.
  P.sync = function () {
    clearTimeout(wantT); N.toast(N.t('syncWait'), 4000);
    wantT = setTimeout(function () { wantT = null; want = 0; N.toast(N.t('syncNone'), 6000); }, 14000);
    start().then(function () { want = Date.now(); });
  };
  // Something changed here that a phone should have too: an open phone app fetches it, and nobody is told.
  P.nudge = function () { if (on && P.here) want = Date.now(); };
  // One line. Dictation ends a title with a full stop that is not part of it: "Project Hail Mary." but not "E.T."
  function clean(t) { return t.replace(/\s+/g, ' ').replace(/^ /, '').replace(/^([^.]*[^.\s]{3})\.\s*$/, '$1'); }
  function got(m) {
    if (document.hidden) return;
    m.text = clean(m.text);
    if (N.player.open) { find(m.text.trim()); return; }
    closePanel();
    if (m.field && m.field !== (field ? field.id : 'search')) return; // typed for a field that was just left
    if (field) {
      if (m.text !== field.get()) field.set(m.text);
      told = now(); // the phone has it already
      if (m.done && m.text.trim()) field.done();
      return;
    }
    if (!m.text.trim() || !N.rail.visible() || N.nav.scopes.length) return; // not while asking who is watching, or over a question
    if (!pending) N.go('search', {}); // Back returns to where the viewer was
    pending = m;
  }
  var pending = null, findT = null;
  // while a film plays its picture is left alone: the results are for the phone only
  function find(q) {
    if (q === found.q) return; found = { q: q, posts: q ? found.posts : [] }; clearTimeout(findT); if (!q) return;
    findT = setTimeout(function () {
      N.api.cached('search', { query: q, streamonly: 0, page: 1 }, N.api.P.search).then(function (r) { if (found.q === q) found = { q: q, posts: (r && r.posts) || [] }; }, function () {});
    }, 300);
  }
  /* ---------- orders ---------- */
  var later = null; // while somebody has to be chosen first, or the app is still starting
  function run_() { if (Date.now() - later.at > 180000) { later = null; return; } if (N.rail.visible()) { var o = later.o; later = null; order(o); } }
  function order(o) {
    var G = N.player, be = G.be, d;
    if (document.hidden) return;
    if (o.do === 'who') { if (N.where() === 'profiles' && N.profiles.find(o.id)) { N.closeModal(); N.profiles.use(o.id); N.rail.build(); N.go('home', {}, { reset: true }); } return; }
    if (o.do === 'ask' && (G.open || !N.ai.ready())) return;
    if (o.do === 'play' || o.do === 'open' || o.do === 'continue' || o.do === 'ask') {
      if (!N.rail.visible()) { later = { o: o, at: Date.now() }; return; }
      closePanel(); N.closeModal(); N.trailer.close(); found = { q: '', posts: [] };
      if (o.do === 'ask') { N.ai.ask(o.text); N.go('ask', {}, { replace: N.where() === 'ask' }); return; }
      if (o.do === 'continue') { if (G.open) { if (G.paused) G.togglePause(); } else N.playLast(); return; }
      if (G.open) G.close();
      N.go('details', { id: o.id, autoplay: o.do === 'play' ? 1 : 0, at: o.do === 'play' && (o.s !== undefined || o.e !== undefined || o.t !== undefined) ? { s: o.s, e: o.e, t: o.t } : null }, { replace: N.where() === 'details' });
      return;
    }
    if (!G.open) return;
    if (o.do === 'stop') { G.close(); return; }
    if (o.do === 'next') { if (G.index + 1 < G.items.length) G.playIndex(G.index + 1); return; }
    if (!be || G.loading) return;
    if (o.do === 'toggle' || (o.do === 'pause' && !G.paused) || (o.do === 'resume' && G.paused)) G.togglePause();
    else if (o.do === 'seek' || o.do === 'by') { d = be.duration(); be.seek(Math.max(0, Math.min(o.do === 'by' ? be.time() + o.t : o.t, d ? d - 2 : 1e9))); G.showOsd(); }
    else if (o.do === 'skip') { if (G.skip) { be.seek(G.skip.to); G.hideSkip(); } }
    else if (o.do === 'sub' && (o.id === 'off' || G.subs(G.items[G.index]).indexOf(o.id) >= 0)) { N.store.set('sub', o.id); G.setSub(o.id); }
    else if (o.do === 'look') G.setSubLook(o.id, o.v);
  }
  P.closed = function () { found = { q: '', posts: [] }; setTimeout(refresh, 4000); }; // once the last report has arrived
  // a phone that was connected before works from the moment the app opens
  P.wake = function () { if (!on && P.can() && N.store.get('phoneUsed', false)) start(); };
  P.field = function (f) {
    field = f;
    if (pending) { var m = pending; pending = null; setTimeout(function () { if (field === f) got(m); }, 0); }
    P.wake();
    return function () { if (field === f) field = null; };
  };

  // the button beside a keyboard; nothing on TVs without the helper
  P.button = function (cls) {
    if (!P.can()) return null;
    var b = N.el('button', 'key f fl phone-key' + (cls ? ' ' + cls : '')); b.appendChild(N.ui.icon('phone'));
    b._t = N.el('span', '', ''); b.appendChild(b._t); mark(b); b.onclick = show; return b;
  };

  /* ---------- the panel with the code ---------- */
  function closePanel() {
    if (!panel) return; var p = panel; panel = null; clearTimeout(p.t);
    N.nav.popHandler(p.keys); N.nav.popScope(); p.el.classList.remove('show');
    setTimeout(function () { if (p.el.parentNode) p.el.parentNode.removeChild(p.el); }, 260);
    if (p.prev && document.body.contains(p.prev)) N.nav.focus(p.prev, true);
  }
  function connected() {
    if (!panel) { if (field && !N.player.open) N.toast(N.t('phoneOn'), 1800); return; }
    var p = panel; p.el.classList.add('ok'); p.status.textContent = N.t('phoneOn');
    clearTimeout(p.t); p.t = setTimeout(function () { if (panel === p) closePanel(); }, 1100);
  }
  function show() {
    if (panel) return;
    var el = N.el, m = el('div', 'modal phone-m'), box = el('div', 'box'), tile = el('div', 'tile'), side = el('div', 'side'), st = el('div', 'st'), addr = el('div', 'addr latin'), code = el('div', 'code');
    var p = panel = { el: m, prev: N.nav.cur, status: el('span', '', N.t('phoneWait')) };
    tile.appendChild(code); var tick = el('div', 'tick'); tick.appendChild(N.ui.icon('check')); tile.appendChild(tick);
    side.appendChild(el('div', 'mt', N.t('phoneTitle'))); side.appendChild(el('div', 'mb', N.t('phoneBody')));
    side.appendChild(el('div', 'or', N.t('phoneOr'))); side.appendChild(addr);
    st.appendChild(el('i')); st.appendChild(p.status); side.appendChild(st);
    var b = N.ui.btn(N.t('close'), closePanel, ''); side.appendChild(b);
    box.appendChild(tile); box.appendChild(side); m.appendChild(box); document.body.appendChild(m);
    p.keys = function (e) {
      var k = e.keyCode, film = N.player.open; // over a film no key may reach the player, except play and pause
      if (k === K.BACK || k === K.ESC || k === K.BACKSPACE || (film && k === K.ENTER)) { closePanel(); return true; }
      return film && k !== K.PLAYPAUSE && k !== K.PLAY && k !== K.PAUSE;
    };
    N.nav.pushHandler(p.keys); N.nav.pushScope(m); void m.offsetWidth; m.classList.add('show'); N.nav.focus(b, true);
    start().then(function (ok) { return ok ? tell(now()) : Promise.reject(new Error('no helper')); }).then(function () {
      if (panel !== p) return;
      var q = qrcode(0, 'M'); q.addData('http://' + address + '#' + lock()); q.make();
      code.innerHTML = q.createSvgTag({ cellSize: 6, margin: 0, scalable: true }); addr.textContent = address; m.classList.add('ready');
    }).catch(function () { if (panel === p) { m.classList.add('bad'); p.status.textContent = N.t('phoneFail'); } });
  }
  P.show = show;
})();
