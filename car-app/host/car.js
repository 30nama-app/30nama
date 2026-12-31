/* The TV app under a finger, for a car's browser. Runs after all scripts of the TV app.
   A tap focuses and presses, a swipe becomes presses of the arrow keys, and a finger that stays is a long OK.
   Nothing here talks to a server. */
(function () {
  var K = N.keys, P = N.player, $ = N.$, el = N.el, video = $('video');

  /* ---------- the app ---------- */
  N.confirmExit = function () {}; // a website cannot close itself
  N.trailer.find = function () { return Promise.resolve([]); }; // the trailer page needs the helper on a TV
  // A browser plays streams, not the MKV files. A file is used only for a title without a stream.
  var files = P.directOrder;
  P.directOrder = function (m) { return P.hasHls({ file: { m3u8: m } }) ? [] : files(m); };
  P.showSkip = function (label) { var b = $('skip-btn'); if (b._l !== label) { b._l = label; b.textContent = label; } b.classList.add('show'); };
  var WORDS = {
    en: { cwHold: 'Touch and hold to remove', hideHold: 'Touch and hold to rate', readMore: 'Tap to read', kbHint: 'Swipe up to see more', scrollHint: 'Swipe to read on' },
    fa: { cwHold: 'برای حذف، انگشتتان را نگه دارید', hideHold: 'برای نظر دادن، انگشتتان را نگه دارید', readMore: 'برای خواندن بزنید', kbHint: 'برای دیدن بیشتر، بالا بکشید', scrollHint: 'برای ادامه بکشید' }
  };
  var words = N.t;
  N.t = function (k) { var w = (WORDS[N.lang] || WORDS.en)[k]; return w !== undefined ? w : String(words(k)).replace(/this TV/g, 'this browser').replace(/این تلویزیون/g, 'این مرورگر'); };
  N.catalogue.services = []; // JustWatch answers only its own website and apps, so there are no lists by streaming service
  // the browser is asked to keep the login when it needs room
  try { navigator.storage.persist().catch(function () {}); } catch (e) {}
  // A server that is not on the site's list (build.sh) is refused by the browser. When that hits a film, say so.
  var told = false;
  document.addEventListener('securitypolicyviolation', function (e) {
    if (told || !P.open || !/^(connect|media)-src/.test(e.effectiveDirective || '') || !/m3u8|\.ts\b|\.mp4/.test(e.blockedURI || '')) return;
    told = true; N.toast(N.lang === 'fa' ? 'سرور فیلم‌های 30nama عوض شده است. این سایت باید به‌روز شود.' : '30nama moved its films to another server. This site needs an update.', 9000);
  });

  /* ---------- keys, as the TV remote sends them ---------- */
  function press(code) {
    var e = new KeyboardEvent('keydown', { bubbles: true, cancelable: true });
    Object.defineProperty(e, 'keyCode', { get: function () { return code; } });
    document.dispatchEvent(e);
  }
  var edge = N.nav.onEdge;
  function step(code) { N.nav.onEdge = null; try { press(code); } finally { N.nav.onEdge = edge; } } // a swipe never opens the menu at the side

  /* ---------- fingers ---------- */
  var down = null, swallow = false, touchAt = 0, coast = null;
  function scale() { return document.documentElement.getBoundingClientRect().width / 1920 || 1; }
  function up(t, test) { while (t && t !== document && t !== document.body) { if (test(t)) return t; t = t.parentNode; } return null; }
  function item(t) { return up(t, function (x) { return x.classList && x.classList.contains('f') && !x.disabled; }); }
  function inside(t, id) { return !!up(t, function (x) { return x.id === id; }); }
  function sheet() { return P.menuOpen || $('player-eps').classList.contains('open'); }

  // where a swipe starts: the item under the finger, and in a row the first one in view, so that the row moves with the finger
  function begin(sideways) {
    var s = scale(), t = null;
    [0, 40, -40].some(function (d) { return (t = item(document.elementFromPoint(down.x + d * s, down.y)) || item(document.elementFromPoint(down.x, down.y + d * s))); });
    if (!t) return;
    var row = t.parentNode;
    if (sideways && row && row._total) {
      var rtl = N.isRtl(), left = document.documentElement.getBoundingClientRect().left, best = null, at = 0;
      Array.prototype.forEach.call(row.children, function (c) {
        if (!c.classList.contains('f')) return;
        var r = c.getBoundingClientRect(), x = rtl ? left + 1920 * s - r.right : r.left - left;
        if (x >= 150 * s && (!best || x < at)) { best = c; at = x; }
      });
      if (best) t = best;
    }
    if (t !== N.nav.cur) N.nav.focus(t, true);
  }
  function scrubTo(x) {
    var r = $('scrub').getBoundingClientRect(), d = P.be ? P.be.duration() : 0; if (!d) return;
    down.to = Math.max(0, Math.min(1, (x - r.left) / r.width)) * (d - 2);
    clearTimeout(P.seekTimer); P.seekAcc = down.to - P.be.time(); $('scrub').classList.add('seeking'); P.showOsd(); P.tick();
  }

  document.addEventListener('pointerdown', function (e) {
    clearInterval(coast); touchAt = e.pointerType === 'mouse' ? 0 : Date.now(); swallow = false;
    if (!e.isPrimary || (e.pointerType === 'mouse' && e.button)) { if (down) clearTimeout(down.hold); down = null; return; }
    down = { x: e.clientX, y: e.clientY, ax: e.clientX, ay: e.clientY, t: Date.now(), trail: [] };
    if (P.open && !sheet() && !$('osd').classList.contains('off') && P.be && !P.loading && inside(e.target, 'scrub')) { down.scrub = true; swallow = true; scrubTo(e.clientX); return; }
    var t = item(e.target);
    if (t && t.onlong && !P.open) down.hold = setTimeout(function () {
      if (!down || down.dir) return; swallow = true; down = null; N.nav.focus(t, true); t.onlong();
    }, 550);
  }, true);

  document.addEventListener('pointermove', function (e) {
    if (!down || !e.isPrimary) return;
    if (down.scrub) { scrubTo(e.clientX); return; }
    var s = scale(), dx = e.clientX - down.x, dy = e.clientY - down.y;
    if (!down.dir) {
      if (Math.max(Math.abs(dx), Math.abs(dy)) < 24 * s) return;
      clearTimeout(down.hold); swallow = true;
      down.dir = Math.abs(dx) > Math.abs(dy) ? 'x' : 'y'; down.ax = e.clientX; down.ay = e.clientY;
      down.dead = (P.open && !sheet()) || N.nav.locked || (down.dir === 'x' && !!up(e.target, function (x) { return x.classList && (x.classList.contains('orow') || x.classList.contains('sync')); }));
      if (!down.dead) begin(down.dir === 'x');
    }
    if (down.dead) return;
    down.trail.push([Date.now(), down.dir === 'x' ? e.clientX : e.clientY]); if (down.trail.length > 5) down.trail.shift();
    var size = (down.dir === 'x' ? 200 : 230) * s, far = down.dir === 'x' ? e.clientX - down.ax : e.clientY - down.ay;
    // the first press comes early, so that the picture answers at once
    while (Math.abs(far) >= size * (down.steps ? 1 : 0.35)) {
      var sign = far < 0 ? -1 : 1, part = sign * size * (down.steps ? 1 : 0.35);
      down.code = down.dir === 'x' ? (sign < 0 ? K.RIGHT : K.LEFT) : (sign < 0 ? K.DOWN : K.UP); down.steps = (down.steps || 0) + 1;
      step(down.code); far -= part; if (down.dir === 'x') down.ax += part; else down.ay += part;
    }
  }, true);

  function lift(e) {
    if (!down || (e.isPrimary === false)) return;
    var d = down; down = null; clearTimeout(d.hold);
    if (d.scrub) {
      P.seekAcc = 0; P.seekN = 0; $('scrub').classList.remove('seeking');
      if (P.open && P.be && d.to !== undefined && e.type === 'pointerup') P.be.seek(d.to);
      return;
    }
    // a fast swipe goes on for a few items
    if (e.type !== 'pointerup' || d.dead || !d.code || d.trail.length < 2) return;
    var a = d.trail[0], b = d.trail[d.trail.length - 1], v = Math.abs(b[1] - a[1]) / Math.max(1, b[0] - a[0]) / scale(), n = Date.now() - b[0] > 60 ? 0 : Math.min(d.dir === 'x' ? 6 : 3, Math.round((v - 0.8) * 2));
    if (n > 0) coast = setInterval(function () { if (n-- <= 0) { clearInterval(coast); return; } step(d.code); }, 90);
  }
  document.addEventListener('pointerup', lift, true); document.addEventListener('pointercancel', lift, true);

  // After a tap browsers also send the events of a mouse: the TV app must not take those for a real one.
  function ghost() { return Date.now() - touchAt < 1500; }
  document.addEventListener('mousemove', function (e) { if (down || ghost()) e.stopImmediatePropagation(); }, true);
  window.addEventListener('mousemove', function (e) { if (down || ghost()) e.stopImmediatePropagation(); }, true);
  window.addEventListener('contextmenu', function (e) { if (ghost()) { e.preventDefault(); e.stopImmediatePropagation(); } }, true);
  document.addEventListener('dragstart', function (e) { e.preventDefault(); });

  document.addEventListener('click', function (e) {
    var t = e.target, stop = function () { e.stopPropagation(); e.preventDefault(); };
    if (swallow) { swallow = false; stop(); return; }
    if (inside(t, 'car-back') || inside(t, 'car-bar')) return;
    if (N.nav.locked) { stop(); return; }
    if (P.open) {
      if (inside(t, 'skip-btn') && P.skip) { stop(); P.be.seek(P.skip.to); P.hideSkip(); if (P.paused) P.togglePause(); return; }
      if (inside(t, 'un-play') && P.items[P.index + 1]) { stop(); P.hideUpNext(true); P.playIndex(P.index + 1); return; }
      if (inside(t, 'un-cred')) { stop(); P.hideUpNext(); return; }
      if (P.menuOpen && !inside(t, 'player-menu')) { stop(); P.closeMenu(); return; }
      if (!P.menuOpen && sheet() && !inside(t, 'player-eps')) { stop(); P.closeEps(); return; }
      if (!sheet()) { stop(); if ($('osd').classList.contains('off')) P.showOsd(); else if (!P.paused) hideOsd(); return; }
    }
    var f = item(t); if (!f) return;
    if (f !== N.nav.cur) N.nav.focus(f, true);
    // a choice with "‹ ›" goes back on its left side and on on its right side
    var v = f.onnav && (f.classList.contains('orow') || f.classList.contains('sync')) && f.querySelector('.v');
    if (v) {
      var r = v.getBoundingClientRect(), s = scale(), mid = (r.left + r.right) / 2, half = Math.max(r.width / 2, 110 * s) + 30 * s;
      if (Math.abs(e.clientX - mid) <= half) { stop(); f.onnav(e.clientX < mid ? 'left' : 'right'); }
    }
  }, true);

  /* ---------- buttons ---------- */
  var back = el('button', 'hide'); back.id = 'car-back'; back.appendChild(N.ui.icon('back')); back.setAttribute('aria-label', 'Back');
  back.onclick = function () { press(K.BACK); }; document.body.appendChild(back);

  function hideOsd() { clearTimeout(P.osdTimer); $('osd').classList.add('off'); $('player').classList.remove('osd-on'); $('scrub').classList.remove('act'); }
  var bar = el('div'); bar.id = 'car-bar'; $('player').appendChild(bar);
  function button(cls, name, face, fn) { var b = el('button', cls); b.appendChild(typeof face === 'string' ? document.createTextNode(face) : face); b.setAttribute('aria-label', name); b.onclick = function () { fn(); }; bar.appendChild(b); return b; }
  var icon = N.ui.icon('pause');
  button('play', 'Play or pause', icon, function () { P.togglePause(); });
  button('less', 'Back 10 seconds', '\u221210', function () { P.seekBy(-1); });
  button('more', 'Forward 10 seconds', '+10', function () { P.seekBy(1); });
  button('top shut', 'Close', N.ui.icon('x'), function () { P.close(); });
  button('top menu', 'Quality, sound and subtitles', N.ui.icon('settings'), function () { if (P.be && !P.loading) P.openMenu(); });
  var eps = button('top eps', 'Episodes', N.ui.icon('list'), function () { P.openEps(); });
  var full = button('top full', 'Full screen', N.ui.icon('full'), function () {
    try { if (document.fullscreenElement) document.exitFullscreen(); else document.documentElement.requestFullscreen().catch(function () {}); } catch (e) {}
  });
  if (!document.fullscreenEnabled) full.classList.add('none');

  // The car stops the picture by itself, for example when it starts to drive. The buttons then have to show it.
  video.addEventListener('pause', function () { if (P.open && P.be && !P.loading && !P.paused && !video.ended && !video.seeking) { P.paused = true; P.showOsd(); } });
  video.addEventListener('playing', function () { if (P.open && P.be && P.paused) { P.paused = false; P.showOsd(); } });

  setInterval(function () {
    var at = N.where(), extra = N.nav.scopes.length;
    back.classList.toggle('hide', P.open || !at || (!extra && (at === 'home' || at === 'login')) || !!document.querySelector('.modal'));
    document.documentElement.classList.toggle('car-play', P.open); // black around the picture too
    if (!P.open) return;
    var face = P.paused ? 'play' : 'pause'; if (icon._f !== face) { icon._f = face; N.ui.setIcon(icon, face); }
    eps.classList.toggle('none', P.items.length < 2);
  }, 250);
  // typing may make the browser scroll to a field that is outside the picture
  window.addEventListener('scroll', function () { window.scrollTo(0, 0); });
})();
