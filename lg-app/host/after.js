/* Runs after the TV app's scripts: LG's pointer remote, keyboard and way of leaving an app. */
(function () {
  var P = N.player, K = N.keys, t = N.t, held = null, skipClick = false, wheeled = 0, shown = 0;
  N.t = function (k) { return k === 'nativePlayer' ? 'LG' : t(k); };

  function press(code) {
    var e = new Event('keydown', { bubbles: true, cancelable: true });
    Object.defineProperty(e, 'keyCode', { value: code }); document.body.dispatchEvent(e);
  }
  function near(el, cls) { while (el && el !== document.body) { if (el.classList && el.classList.contains(cls)) return el; el = el.parentNode; } return null; }

  /* ---------- pointer ----------
     Pointing already moves the selection. The wheel moves it up and down, and holding OK opens the options of a title. */
  document.addEventListener('wheel', function (e) {
    var now = Date.now(); if (P.open && !P.menuOpen || now - wheeled < 180 || !e.deltaY) return;
    wheeled = now; press(e.deltaY > 0 ? K.DOWN : K.UP);
  });
  function letGo() { clearTimeout(held); held = null; }
  document.addEventListener('mousedown', function (e) {
    var el = e.target; skipClick = false; letGo(); if (e.button) return;
    held = setTimeout(function () {
      while (el && !el.onlong) el = el.parentNode; if (!el) return;
      skipClick = true; el.dispatchEvent(new MouseEvent('contextmenu', { bubbles: true, cancelable: true }));
    }, 600);
  });
  document.addEventListener('mouseup', letGo);
  document.addEventListener('click', function (e) {
    if (skipClick) { skipClick = false; e.preventDefault(); e.stopPropagation(); return; }
    if (!P.open) return;
    if (e.target.id === 'un-play') { P.hideUpNext(true); P.playIndex(P.index + 1); return; }
    if (e.target.id === 'un-cred') { P.hideUpNext(false); return; }
    if (e.target.id !== 'skip-btn' && near(e.target, 'f')) return;
    var sheet = P.menuOpen ? N.$('player-menu') : N.$('player-eps').classList.contains('open') ? N.$('player-eps') : null;
    if (sheet) { if (!sheet.contains(e.target)) press(K.BACK); return; } // beside the menu or the episodes: close them
    var bar = N.$('scrub').getBoundingClientRect(), on = !N.$('osd').classList.contains('off'), to = (e.clientX - bar.left) / bar.width;
    if (e.target.id === 'skip-btn' && P.skip && P.be) { P.be.seek(P.skip.to); return; }
    if (on && P.be && P.be.duration() && Math.abs(e.clientY - bar.top) < 40 && to >= 0 && to <= 1) { P.be.seek(to * P.be.duration()); P.showOsd(); return; }
    press(K.ENTER);
  }, true);
  document.addEventListener('mousemove', function (e) {
    if (!P.open || !P.be || P.menuOpen || (!e.movementX && !e.movementY) || Date.now() - shown < 500) return;
    shown = Date.now(); P.showOsd();
  });

  /* ---------- keyboard ----------
     Closing LG's keyboard leaves the text field selected, and the arrows would stay in it. */
  document.addEventListener('keyboardStateChange', function (e) {
    var a = document.activeElement;
    if (!e.detail || e.detail.visibility || !a || a.tagName !== 'INPUT') return;
    if (a.onback) a.onback(); else if (a.onenter) a.onenter(); else a.blur();
  });

  /* ---------- the Home button ---------- */
  document.addEventListener('visibilitychange', function () {
    if (!document.hidden || !P.open || !P.be) return;
    if (!P.loading && !P.paused) P.togglePause();
    P.reportNow();
  });
})();
