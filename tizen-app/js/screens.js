/* Screens: login(QR), home, details, person, search, archive, settings. Each returns {destroy, back?, focusState?}. */
(function () {
  var S = N.screens = {};
  var el = N.el, ui = N.ui;

  function extractPosts(r) {
    if (!r) return [];
    var a = r.posts || r.items || r.list || (r instanceof Array ? r : []);
    return a.map(function (x) { return x && x.post ? x.post : x; }).filter(function (x) { return x && x.id; });
  }
  // the raw entries behind extractPosts(r), index for index
  function cwItems(r) {
    if (!r) return [];
    var a = r.posts || r.items || r.list || (r instanceof Array ? r : []);
    return a.filter(function (x) { var p = x && x.post ? x.post : x; return p && p.id; });
  }
  // the position of a Continue watching entry in words: "S1 · E4 · 25 min left"
  function cwNorm(x0) {
    var c = x0.continue_watching || x0, t = Number(c.time || c.position || 0), d = Number(c.duration || 0);
    var season = c.season || (c.info && c.info.season), ep = c.episode || (c.info && c.info.episode), parts = [];
    if (season && ep) parts.push('S' + season + ' · E' + N.ui.epLabel(ep));
    var sub = parts.join(''), left = d && t ? Math.max(1, Math.round((d - t) / 60)) : 0;
    if (left) parts.push(left + ' ' + N.t('minLeft'));
    return { prog: d ? Math.min(1, t / d) : 0, label: parts.join(' · '), sub: sub, left: left };
  }
  // what was watched last and is not finished: {id, name, sub, left, pic}, or null
  N.last = function () {
    if (!N.isLoggedIn()) return Promise.resolve(null);
    var own = !N.profiles.id; // 30nama's list belongs to the account's own profile
    return (own ? N.api.cached('continue_watching', {}, N.api.P.cw).catch(function () { return null; }) : Promise.resolve([])).then(function (r) {
      var m = N.wp.cw(r ? extractPosts(r) : null, cwItems(r)), at = -1;
      m.posts.forEach(function (p, i) { if (at < 0 && !N.taste.watched(p.id)) at = i; });
      if (at < 0) return null;
      var p = m.posts[at], n = cwNorm(m.raw[at] || p);
      return { id: String(p.id), name: N.title(p), sub: n.sub, left: n.left, pic: N.img(p) };
    });
  };
  function userObj(r) { return (r && r.user_session) ? r : (r && r.user && r.user.user_session ? r.user : null); }
  function errorView(root, e, retry) {
    root.innerHTML = '';
    var w = el('div', 'center-msg'); w.appendChild(ui.icon('warn'));
    try { console.warn('screen error', e && e.message); } catch (x) {}
    w.appendChild(el('div', 'm', N.t('error') + '. ' + N.t('tryAgain')));
    var b = ui.btn(N.t('retry'), retry, 'primary'); w.appendChild(b); root.appendChild(w); N.nav.focus(b, true);
  }
  // focus-driven image windowing: runs fn(arg) at once, or once when key-repeat settles (call .off() on destroy)
  function deferWin(fn) {
    var pend = false, last;
    function settle() { if (pend) { pend = false; fn(last); } }
    N.nav.onSettle(settle);
    return { run: function (a) { last = a; pend = false; fn(a); /* immediate: deferring left posters empty while scrolling */ }, off: function () { N.nav.offSettle(settle); } };
  }
  function instant(root, fn) { root.classList.add('noanim'); fn(); void root.offsetWidth; root.classList.remove('noanim'); }
  function skeletonHome(root) {
    var w = el('div', 'skel-wrap'), b = el('div', 'sk-bb');
    [[600, 64, 0], [420, 28, 20], [760, 28, 20], [760, 28, 12]].forEach(function (s) { var x = el('div', 'bar'); x.style.width = s[0] + 'px'; x.style.height = s[1] + 'px'; x.style.marginTop = s[2] + 'px'; b.appendChild(x); });
    w.appendChild(b);
    var r = el('div', 'sk-rows'); r.style.top = '640px';
    for (var i = 0; i < 7; i++) r.appendChild(ui.skelCard());
    w.appendChild(r); root.appendChild(w); return w;
  }
  function other(p) { var t = p.title || {}, o = N.lang === 'fa' ? t.english : t.local; return o && o !== N.title(p) ? o : ''; }

  /* ================= QR login ================= */
  S.login = function (root) {
    var dead = false, pollT = null, startT = 0, code = null, generation = 0, polling = false;
    root.classList.add('login');
    N.stage.dim(0.55);
    var col = el('div', 'col'); root.appendChild(col);
    col.appendChild(el('div', 'eyebrow', N.t('signIn')));
    col.appendChild(el('div', 'h-xl', N.t('scanTitle')));
    var steps = el('div', 'steps');
    ['step1', 'step2', 'step3'].forEach(function (k, i) { var s = el('div', 'step'); s.appendChild(el('b', '', String(i + 1))); s.appendChild(el('span', '', N.t(k))); steps.appendChild(s); });
    col.appendChild(steps);
    var alt = el('div', 'alt'), codeEl = el('span', 'code', '');
    (function () { var parts = N.t('orVisit').split('30nama.com/auth'); alt.appendChild(document.createTextNode(parts[0])); alt.appendChild(el('span', 'latin', '30nama.com/auth')); alt.appendChild(document.createTextNode(parts[1] || '')); })();
    alt.appendChild(codeEl); col.appendChild(alt);
    var acts = el('div', 'acts'), guestB = ui.btn(N.t('guest'), function () { cleanup(); N.go('home', {}, { reset: true }); }, 'primary');
    var newB = ui.btn(N.t('refresh'), function () { cleanup(); dead = false; begin(); }, '');
    acts.appendChild(guestB); acts.appendChild(newB); col.appendChild(acts);
    var tile = el('div', 'qr-tile'), qrBox = el('div', 'qr'), okBox = el('div', 'ok'), exp = el('div', 'exp', N.t('expired'));
    okBox.appendChild(ui.icon('check')); tile.appendChild(qrBox); tile.appendChild(exp); tile.appendChild(okBox); root.appendChild(tile);
    var status = el('div', 'qr-status'); status.appendChild(el('i')); var stTxt = el('span', '', N.t('waiting')); status.appendChild(stTxt); root.appendChild(status);
    N.nav.focus(guestB, true);

    // backdrop: first hero cover (guest payload)
    N.getHome().then(function (h) {
      if (dead) return;
      var ps = (h.hero_header && h.hero_header.posts) || [], p = null;
      for (var i = 0; i < ps.length; i++) if (ui.coverUrl(ps[i])) { p = ps[i]; break; }
      if (p) N.stage.show(p, { immediate: true, done: function () { N.splashReady(); } }); else N.splashReady();
    }).catch(function () { N.splashReady(); });

    function cleanup() { dead = true; generation++; clearInterval(pollT); }
    function begin() {
      var my = ++generation; polling = false; exp.textContent = N.t('expired');
      tile.classList.remove('dim', 'done'); qrBox.innerHTML = ''; codeEl.textContent = ''; status.style.visibility = 'visible';
      N.api.get('qrlogin_code').then(function (r) {
        if (dead || my !== generation) return;
        if (!r || !r.code) throw new Error('Missing sign-in code');
        code = r.code; var link = N.config.qrBase + encodeURIComponent(code);
        if (r.url && /^https:\/\/30nama\.com\/auth(?:[/?#]|$)/i.test(r.url)) link = r.url;
        var qr = qrcode(0, 'M'); qr.addData(link); qr.make();
        qrBox.innerHTML = qr.createSvgTag({ cellSize: 6, margin: 0, scalable: true });
        codeEl.textContent = code;
        startT = Date.now(); clearInterval(pollT);
        pollT = setInterval(function () {
          if (dead) return;
          if (Date.now() - startT > N.config.qrTimeoutMs) { // expired
            clearInterval(pollT); tile.classList.add('dim'); status.style.visibility = 'hidden'; N.nav.focus(newB, true); return;
          }
          if (polling) return; polling = true;
          N.api.call('qrlogin_login', { auth_code: code }).then(function (j) {
            if (my === generation) polling = false;
            if (dead || my !== generation || !j || !j.success) return; // CODE_NOT_USED -> keep polling
            var u = userObj(j.result);
            var token = u ? u.user_session : (j.result && (j.result.token || j.result.user_session));
            if (!token) return;
            cleanup();
            N.setSession(u || { user_session: token });
            // qrlogin_login returns only {token}; fetch the profile with it
            N.api.call('user', {}).then(function (uj) {
              var rr = uj && uj.success && uj.result;
              var full = rr && (rr.user_session ? rr : (rr.user || rr));
              if (full) { if (!full.user_session) full.user_session = token; N.setSession(full); }
            }).catch(function () {}).then(function () {
              tile.classList.add('done'); status.style.visibility = 'hidden'; N.dropHome();
              if (!N.isLoggedIn()) return;
              N.toast(N.t('welcome') + ' ' + ((N.session.user && N.session.user.user_name) || ''));
              N.rail.build(); setTimeout(function () { N.go('profiles', { first: true }, { reset: true }); }, 400);
            });
          }).catch(function () { if (my === generation) polling = false; });
        }, N.config.qrPollMs);
      }).catch(function (e) {
        if (dead || my !== generation) return; tile.classList.add('dim'); exp.textContent = N.api.accessBlocked ? N.t('apiBlocked') : N.t('error'); status.style.visibility = 'hidden'; N.nav.focus(newB, true);
      });
    }
    begin();
    return { destroy: cleanup };
  };

  /* ================= Home ================= */
  S.home = function (root, params, restore) {
    var dead = false, st = { mode: 'hero', row: 0 };
    var heroes = [], defs = [], rowEls = [], tracks = [], cards = [], mem = [], tops = [], cwIds = {}, rowObjs = [], shownHero = null;
    var bb, bbE, dotsEl, playBtn, detBtn, heroUi, rowsEl, noteBtn = null, noteEl = null;
    var touched = 0, builtT = Date.now(); // until a key is pressed, Home stays on what was being watched
    var curPost = null, curEb = '', curImm = false, shownKey = '', fT = null, bbT = null, flip = false, lastAct = Date.now(), advT = null, askT = null, rowsTy = null, heroIdx = 0, heroNav = 0, heroT = null, chPrev = null, chNext = null;
    root.classList.add('home');
    var sk = skeletonHome(root);
    function act() { lastAct = Date.now(); touched = 1; }
    document.addEventListener('keydown', act);

    function load() {
      // continue-watching never holds Home back for long: cached (45 s) it is instant, otherwise it gets 350 ms and then slides in as a row
      var own = N.isLoggedIn() && !N.profiles.id; // 30nama's list belongs to the account's own profile
      var cwAll = own ? N.api.cached('continue_watching', {}, N.api.P.cw).catch(function () { return null; }) : Promise.resolve(null), cw = cwAll;
      if (own && !N.api.fresh('continue_watching', {}, N.api.P.cw)) cw = Promise.race([cwAll, new Promise(function (r) { setTimeout(r, 350); })]); // timeout -> undefined
      if (N.tmdb.enabled()) { root.classList.add('tm'); N.tmdb.startHome(); }
      Promise.all([N.getHome(), cw]).then(function (res) {
        if (dead) return;
        // fold in our own newer progress (the backend sometimes drops reports)
        var m = N.isLoggedIn() ? N.wp.cw(res[1] || !own ? extractPosts(res[1]) : null, cwItems(res[1])) : { posts: [], raw: [] };
        build(res[0], m.posts, m.raw);
        if (res[1] === undefined) cwAll.then(function (r) { if (!dead && r) lateCw(r); });
      }).catch(function (e) { if (dead) return; N.splashReady(); errorView(root, e, function () { root.innerHTML = ''; sk = skeletonHome(root); load(); }); });
    }

    function cwDef(ps, raw) {
      return { key: 'cw', title: N.t('continueWatching'), kind: 'land', posts: ps, raw: (raw && (raw.posts || raw.items || raw.list || (raw instanceof Array ? raw : []))) || [] };
    }
    // continue-watching answered after Home was drawn: slide the row in at the top (insertRowAt keeps the current view stable),
    // or replace the row that was made from this TV's own records meanwhile
    function lateCw(raw) {
      var m = N.wp.cw(extractPosts(raw), cwItems(raw)), ps = m.posts, ri = -1;
      defs.forEach(function (d, i) { if (d.key === 'cw') ri = i; });
      if (!ps.length && ri < 0) return;
      cwIds = {}; ps.forEach(function (p) { cwIds[p.id] = true; });
      if (ri < 0) insertRowAt(makeRow(cwDef(ps, m.raw)), 0);
      else if (!ps.length) dropRow(ri, cards[ri].indexOf(N.nav.cur) >= 0);
      else swapRow(ri, makeRow(cwDef(ps, m.raw)));
      refreshHeroes();
      if (heroes[heroIdx]) playBtn.lastChild.textContent = cwIds[heroes[heroIdx].id] ? N.t('resume') : N.t('play');
    }

    /* ---- the row from OpenAI (ai.js): right after Continue watching, and chosen again only when somebody presses for it ---- */
    function aiDef() {
      var x = N.ai.picks(), can = N.ai.ready(); if (!x && !can) return null;
      var ps = x ? x.items.map(function (i) { return Object.assign({}, i.p, { _why: i.w }); }) : [];
      if (can) ps.unshift({ id: 'ai-refresh', _ai: x ? 'aiRefresh' : 'aiGet', _about: x ? x.about : '' }); // the button is the first card
      return { key: 'ai', title: N.t('aiRow'), kind: 'poster', posts: ps, t: x ? x.t : 0 };
    }
    // pictures for the button: the later picks, which are not on the screen next to it, or titles this viewer watched
    function aiFaces(p) {
      var x = p._ai === 'aiRefresh' && N.ai.picks(), list = x ? x.items.map(function (i) { return i.p; }).reverse() : N.taste.again().concat(heroes, slides());
      return list.filter(function (y, i) { return N.img(y) && list.indexOf(y) === i; });
    }
    function aiCard(p) {
      var c = el('div', 'card f k-p ai-card'), b = el('div', 'ai-b'); c._post = p;
      // three titles it goes by or picked last, fanned out like tickets
      var art = el('div', 'ai-art'); aiFaces(p).slice(0, 3).forEach(function (x) { var im = el('img'); im.alt = ''; im.decoding = 'async'; im.onload = function () { im.classList.add('in'); }; im.onerror = function () { im.style.display = 'none'; }; im.src = N.img(x); art.appendChild(im); });
      c.appendChild(art);
      b.appendChild(ui.icon(p._ai === 'aiGet' ? 'spark' : 'refresh')); b.appendChild(el('i', 'ai-spin')); c._t = el('span', '', ''); b.appendChild(c._t); c.appendChild(b);
      c.onclick = function () {
        if (N.ai.busy) return;
        N.ai.refresh().then(function () { if (N.where() !== 'home' && !N.player.open) N.toast(N.t('aiReady'), 4000); }, function (e) { if (e.kind !== 'gone' && !N.player.open) N.toast(N.ai.say(e), 6000); });
      };
      paintAi(c); return c;
    }
    function paintAi(c) { c.classList.toggle('busy', !!N.ai.busy); c._t.textContent = N.t(N.ai.busy ? 'aiThinking' : c._post._ai); if (curPost === c._post) apply(false); }
    function firstOf(r) { return r.cs.length > 1 && r.cs[0]._post._ai ? 1 : 0; } // the first title, with the button one step before it
    function xAt(ri, i) { var cs = cards[ri]; return cs[i === 1 && cs[0]._post._ai ? 0 : i]._x; }
    function syncAi() {
      if (dead || !rowsEl) return; var ri = -1, d = aiDef(); defs.forEach(function (x, i) { if (x.key === 'ai') ri = i; });
      if (ri < 0) { if (d) insertRowAt(makeRow(d), defs[0] && defs[0].key === 'cw' ? 1 : 0); return; }
      if (!d) { dropRow(ri, cards[ri].indexOf(N.nav.cur) >= 0); return; }
      if (defs[ri].t !== d.t || defs[ri].posts.length !== d.posts.length) {
        var waited = cards[ri][0]._post._ai && N.nav.cur === cards[ri][0]; swapRow(ri, makeRow(d));
        if (waited && cards[ri][1]) N.nav.focus(cards[ri][1], true);
      } else if (cards[ri][0]._post._ai) paintAi(cards[ri][0]);
    }

    var builtAt = N.discover.slot();
    // carousel: what you were watching, then your picks, top IMDb, a streaming service and an award winner, then this week's popular titles; 30nama's own picks fill in until those are ready
    var featured = [];
    function slides() {
      var out = [], ids = {}, cw = null;
      var cwRaws = {};
      defs.forEach(function (d) { if (d.key === 'cw') { cw = d.posts.filter(function (p) { return !N.taste.watched(p.id); })[0]; d.posts.forEach(function (p, i) { cwRaws[p.id] = d.raw[i] || p; }); } });
      function add(p) { if (p && !ids[p.id]) { ids[p.id] = 1; out.push(p); } }
      if (cw) { var n = cwNorm(cwRaws[cw.id] || {}); add(Object.assign({}, cw, { _cw: 1, _eb: N.t('continueWatching') + (n.label ? ' · ' + n.label : '') })); }
      N.discover.heroes().forEach(add);
      featured.forEach(function (p) { if (out.length < 5) add(p); });
      return out;
    }
    function drawDots() { dotsEl.innerHTML = ''; heroes.forEach(function () { dotsEl.appendChild(el('i')); }); }
    function refreshHeroes() {
      var list = slides(), cur = heroes[heroIdx], at = -1;
      function sig(l) { return l.map(function (p) { return p.id + (p._eb || ''); }).join(); }
      if (!list.length || sig(list) === sig(heroes)) return;
      list.forEach(function (p, i) { if (cur && p.id === cur.id) at = i; });
      if (list[0]._cw && !touched && st.mode === 'hero') at = 0; // it arrived after Home was drawn: one press goes on with it
      heroes = list; drawDots(); setHero(at < 0 ? 0 : at, false);
    }
    // rows that finish loading while Home is open slide into their place; the current view stays where it is
    function syncRows() {
      if (dead) return;
      var before = [];
      N.discover.rows().forEach(function (d) {
        before.push(d.key);
        if (defs.some(function (x) { return x.key === d.key; })) return;
        var at = 0; defs.forEach(function (x, i) { if (x.key === 'cw' || x.key === 'ai' || x.key.indexOf('tm_') === 0 || before.indexOf(x.key) >= 0) at = i + 1; });
        insertRowAt(makeRow(d), at);
      });
      refreshHeroes();
    }
    function build(h, cwPosts, cwRaw) {
      root.removeChild(sk); N.taste.importFinished(); ui.seen = N.taste.watchedMap();
      featured = ((h.hero_header && h.hero_header.posts) || []).filter(function (p) { return !N.taste.hidden(p); }).slice(0, 8);
      cwPosts.forEach(function (p) { cwIds[p.id] = true; });
      if (cwPosts.length) defs.push(cwDef(cwPosts, cwRaw));
      var ai = aiDef(); if (ai) defs.push(ai); N.ai.on(syncAi);
      heroes = slides();
      N.discover.on(syncRows); N.discover.start(h);
      N.discover.rows().forEach(function (d) { defs.push(d); });
      root.appendChild(ui.clock());
      // billboard
      bb = el('div', 'bb'); bbE = {};
      ['eb:bb-eyebrow', 'title:bb-title', 'sub:bb-sub', 'meta:bb-i', 'plot:bb-plot'].forEach(function (s) {
        var p = s.split(':'), e = el('div', 'bb-i ' + p[1]); bbE[p[0]] = e; bb.appendChild(e);
      });
      bbE.meta.className = 'bb-i';
      root.appendChild(bb);
      // hero buttons + dots
      heroUi = el('div', 'hero-ui');
      playBtn = ui.btn(N.t('play'), function () { goDetails(heroes[heroIdx], true); }, 'primary', 'play');
      detBtn = ui.btn(N.t('details'), function () { goDetails(heroes[heroIdx], false); }, '', 'info');
      var br = el('div', 'br'); br.appendChild(playBtn); br.appendChild(detBtn); heroUi.appendChild(br);
      dotsEl = el('div', 'dots'); drawDots(); heroUi.appendChild(dotsEl);
      root.appendChild(heroUi);
      if (heroes.length > 1) {
        chPrev = el('button', 'chev prev f'); chNext = el('button', 'chev next f');
        chPrev.onclick = function () { heroStep(-1); }; chNext.onclick = function () { heroStep(1); };
        chPrev.onfocus2 = chNext.onfocus2 = function () { if (st.mode !== 'hero') exitBrowse(); heroNav = lastAct = Date.now(); };
        root.appendChild(chPrev); root.appendChild(chNext);
      }
      playBtn.onfocus2 = detBtn.onfocus2 = function () { if (st.mode !== 'hero') exitBrowse(); else { curPost = heroes[heroIdx]; } };
      // rows
      rowsEl = el('div', 'rows'); root.appendChild(rowsEl);
      defs.splice(0).forEach(function (d) { var r = makeRow(d); pushRow(r); }); // pushRow re-adds each def, index-aligned with the rows
      if (!N.isLoggedIn()) {
        noteEl = el('div', 'guest-note'); noteEl.appendChild(el('div', 'gn-t', N.t('loginRequired')));
        noteBtn = ui.btn(N.t('signIn'), function () { N.go('login', {}, { reset: true }); }, '');
        noteBtn.onfocus2 = function () { if (st.mode !== 'browse') { st.mode = 'browse'; root.classList.add('browse'); } setRow(defs.length); curPost = null; };
        noteEl.appendChild(noteBtn); rowsEl.appendChild(noteEl);
      }
      recalcTops();
      root.onnav = onnav;
      N.nav.onSettle(follow); N.nav.onSettle(winSettle);
      // initial state
      var start = 0, rrow = restore ? restore.row : -1;
      if (restore && restore.key) { rrow = -1; defs.forEach(function (d, i) { if (d.key === restore.key) rrow = i; }); if (rrow < 0) rrow = Math.min(restore.row || 0, cards.length - 1); }
      var brc = restore && restore.mode === 'browse' && cards[rrow], br = brc && brc[Math.min(restore.idx, brc.length - 1)];
      if (restore && typeof restore.hero === 'number' && heroes[restore.hero]) start = restore.hero;
      instant(root, function () { setRowsRest(); });
      if (heroes.length) setHero(start, true, !!br);
      else if (!br) N.splashReady();
      if (br) instant(root, function () { N.nav.focus(br, true); });
      else if (heroes.length) N.nav.focus(playBtn, true);
      else if (cards[0]) N.nav.focus(cards[0][0], true);
      advT = setInterval(autoAdvance, 1000);
      tmSetup();
      // asked once, when Home opens for the first time
      if (!N.taste.asked()) askT = setTimeout(function () { if (!dead && st.mode === 'hero' && !rail_open() && !N.player.open && !document.querySelector('.modal')) N.go('taste', {}); }, 2500);
    }

    // one row = {d, row, tr, cs, ws}; d.posts are cards in order. Closures resolve the row index lazily (rows can be inserted above).
    function addCard(r, p, i) {
      var d = r.d, c = p._ai ? aiCard(p) : ui.card(p, d.kind, { rank: i + 1 });
      if (d.key !== 'cw' && !p._ai) c.onlong = function () { ui.rateMenu(p, function () { N.rerender(); }); };
      if (d.kind === 'land') {
        var n = cwNorm(d.raw[i] || p), lb = n.label || N.title(p);
        c._mq = ui.mq(lb, 'lbl'); c.appendChild(c._mq);
        if (n.prog > 0) { var pb = el('div', 'prog'), pi = el('i'); pi.style.transform = 'scaleX(' + n.prog.toFixed(3) + ')'; pb.appendChild(pi); c.appendChild(pb); }
      }
      c.onfocus2 = function () { onCardFocus(defs.indexOf(d), r.cs.indexOf(c)); }; // cards can be removed: the index is looked up
      if (!p._ai) c.onclick = function () { goDetails(p, false); };
      if (d.key === 'cw') c.onlong = function () { askDismiss(r, c); };
      r.tr.appendChild(c); r.cs.push(c); r.ws.push(d.kind === 'land' ? 400 : d.kind === 'top' ? (i + 1 >= 10 ? 420 : 300) : 200);
      if (i < 10) ui.load(c);
    }
    /* ---- Continue Watching: long OK on a card offers Delete ---- */
    function askDismiss(r, c) {
      if (c._dismissing) return;
      N.confirm({ title: N.t('cwRemoveTitle'), body: N.title(c._post) + ' · ' + N.t('cwRemoveBody'), ok: N.t('remove'), danger: true, focusOk: true, onOk: function () {
        c._dismissing = true; c.classList.add('pending');
        N.wp.dismiss(c._post.id).then(function () {
          if (dead) return; dropCard(r, c); N.toast(N.t('cwRemoved'));
        }, function () {
          c._dismissing = false; c.classList.remove('pending');
          if (!dead) N.toast(N.t('cwRemoveFailed'));
        });
      } });
    }
    function dropCard(r, c) {
      var ri = rowObjs.indexOf(r), i = r.cs.indexOf(c), had = N.nav.cur === c;
      if (ri < 0 || i < 0) return;
      r.tr.removeChild(c); r.cs.splice(i, 1); r.ws.splice(i, 1); r.d.posts.splice(i, 1); r.d.raw.splice(i, 1);
      delete cwIds[c._post.id];
      if (heroes[heroIdx]) playBtn.lastChild.textContent = cwIds[heroes[heroIdx].id] ? N.t('resume') : N.t('play');
      refreshHeroes();
      if (!r.cs.length) { dropRow(ri, had); return; }
      ui.layoutTrack(r.tr, r.cs, r.ws); rowWin[ri] = undefined;
      if (mem[ri] > i || mem[ri] >= r.cs.length) mem[ri]--;
      if (had) { N.nav.focus(r.cs[Math.min(i, r.cs.length - 1)], true); return; }
      var ix = r.cs.indexOf(N.nav.cur);
      if (ix >= 0) ui.slideTo(r.tr, r.cs[ix]._x); else ui.slideTo(r.tr, r.cs[mem[ri] || 0]._x);
      windowRow(ri, mem[ri] || 0);
    }
    function dropRow(ri, had) {
      var curD = !had && st.mode === 'browse' && defs[st.row] ? defs[st.row] : null;
      rowsEl.removeChild(rowEls[ri]);
      [defs, rowEls, tracks, cards, mem, rowObjs, rowWin].forEach(function (a) { a.splice(ri, 1); });
      recalcTops();
      if (had) {
        var k = cards[ri] ? ri : ri - 1;
        if (cards[k]) N.nav.focus(cards[k][Math.min(mem[k] || 0, cards[k].length - 1)], true);
        else if (heroes.length) { exitBrowse(); N.nav.focus(playBtn, true); }
        else N.nav.clear();
        return;
      }
      instant(root, function () {
        if (curD) { st.row = -1; rowsTy = null; setRow(defs.indexOf(curD)); } else if (st.mode === 'hero') setRowsRest();
      });
    }
    function makeRow(d) {
      var row = el('div', 'hrow'), hd = el('div', 'hrow-h', d.title), tr = el('div', 'track'), r = { d: d, row: row, tr: tr, cs: [], ws: [] };
      if (d.posts.length > 1 || !d.posts[0]._ai) hd.appendChild(el('small', '', N.t(d.key === 'cw' ? 'cwHold' : 'hideHold')));
      row.appendChild(hd); row.appendChild(tr);
      d.posts.forEach(function (p, i) { addCard(r, p, i); });
      ui.layoutTrack(tr, r.cs, r.ws);
      return r;
    }
    function pushRow(r) { defs.push(r.d); rowEls.push(r.row); tracks.push(r.tr); cards.push(r.cs); mem.push(firstOf(r)); rowsEl.appendChild(r.row); rowObjs.push(r); }
    function recalcTops() { tops.length = 0; for (var k = 0; k < rowEls.length; k++) tops.push(rowEls[k].offsetTop); if (noteEl) tops.push(noteEl.offsetTop); }
    // insert a TMDB row at index `at`, keeping the current view stable
    function insertRowAt(r, at) {
      var curD = st.mode === 'browse' && defs[st.row] ? defs[st.row] : null;
      defs.splice(at, 0, r.d); rowEls.splice(at, 0, r.row); tracks.splice(at, 0, r.tr); cards.splice(at, 0, r.cs); mem.splice(at, 0, firstOf(r)); rowObjs.splice(at, 0, r); rowWin.splice(at, 0, undefined);
      rowsEl.insertBefore(r.row, rowEls[at + 1] || noteEl || null);
      recalcTops();
      instant(root, function () {
        if (curD) { st.row = -1; rowsTy = null; setRow(defs.indexOf(curD)); } else if (st.mode === 'hero') setRowsRest();
      });
      for (var k = 0; k < r.cs.length && k < 10; k++) ui.load(r.cs[k]);
    }
    // new cards for a row that is already there; the title in focus keeps the focus
    function swapRow(ri, r) {
      var was = cards[ri], had = was.indexOf(N.nav.cur) >= 0, keep = was[mem[ri] || 0], at = 0;
      r.cs.forEach(function (c, i) { if (keep && c._post.id === keep._post.id) at = i; });
      r.row.className = rowEls[ri].className; rowsEl.replaceChild(r.row, rowEls[ri]);
      defs[ri] = r.d; rowEls[ri] = r.row; tracks[ri] = r.tr; cards[ri] = r.cs; rowObjs[ri] = r; mem[ri] = at; rowWin[ri] = undefined;
      recalcTops();
      instant(root, function () { ui.slideTo(r.tr, xAt(ri, at)); if (had) N.nav.focus(r.cs[at], true); });
      windowRow(ri, at);
    }
    var tmRows = {}, tmFeeds = [];
    function tmSetup() {
      if (!N.tmdb.enabled()) return;
      var TD = [['trend', 'trendingWeek', 5], ['fresh', 'newSeries', 5], ['pop', 'popularMovies', 5]];
      TD.forEach(function (x) {
        var f = N.tmdb.feed(x[0]); tmFeeds.push(f);
        function cb() {
          if (dead) return;
          var items = f.items.slice().sort(function (a, b) { return a.i - b.i; }), r = tmRows[x[0]];
          if (!r) {
            if (items.length < x[2]) return;
            var d = { key: 'tm_' + x[0], title: N.t(x[1]), kind: 'poster', posts: items.map(function (it) { return it.post; }).filter(function (p) { return !N.taste.hidden(p); }) };
            if (!d.posts.length) return;
            r = tmRows[x[0]] = makeRow(d); r.n = items.length;
            // keep trend < fresh < pop order
            var order = { tm_trend: 0, tm_fresh: 1, tm_pop: 2 };
            var at = 0; while (at < defs.length && (defs[at].key === 'cw' || defs[at].key === 'ai' || (order[defs[at].key] !== undefined && order[defs[at].key] < order[d.key]))) at++;
            insertRowAt(r, at);
          } else {
            var seen = {}; r.d.posts.forEach(function (p) { seen[p.id] = 1; });
            items.forEach(function (it) { if (!seen[it.post.id] && !N.taste.hidden(it.post)) { seen[it.post.id] = 1; r.d.posts.push(it.post); addCard(r, it.post, r.d.posts.length - 1); } });
            ui.layoutTrack(r.tr, r.cs, r.ws);
          }
          if (f.done) f.unsubscribe(cb);
        }
        f.subscribe(cb);
      });
    }

    function goDetails(p, play) { if (p) N.go('details', { id: p.id, autoplay: play ? 1 : 0 }); }

    /* ---- billboard + stage follow ---- */
    function eyebrowFor(p, key, rank) {
      if (key === 'hero' && p._cw) return p._eb;
      if (key === 'hero') return p._eb ? p._eb + ' · ' + ui.typeLabel(p, true) : (p._hero ? N.t('trendingNow') : N.t('featured')) + ' · ' + ui.typeLabel(p, true);
      if (key === 'top_10') return N.t('top10') + ' · #' + rank;
      if (key === 'cw') return N.t('continueWatching');
      if (key === 'ai') return N.t('aiRow') + (p._ai ? '' : ' · ' + ui.typeLabel(p, true));
      return ui.typeLabel(p, true);
    }
    function fill(p, eb) {
      bbE.plot.classList.toggle('why', !!(p._why || p._ai));
      if (p._ai) { // the button
        bbE.eb.textContent = eb; bbE.title.classList.remove('has-logo'); bbE.title.textContent = N.t(N.ai.busy ? 'aiThinking' : p._ai); bbE.sub.style.display = 'none'; bbE.meta.innerHTML = '';
        bbE.plot.textContent = N.ai.busy ? N.t('aiWait') : p._about || N.t('aiAbout'); shownHero = null; return;
      }
      bbE.eb.textContent = eb; bbE.title.textContent = N.title(p);
      var o = other(p); bbE.sub.textContent = o; bbE.sub.style.display = o ? '' : 'none';
      bbE.meta.innerHTML = ''; bbE.meta.appendChild(ui.meta(p)); bbE.plot.textContent = p._why || N.plot(p);
      bbE.title.classList.remove('has-logo'); shownHero = p;
      if (p._logo) {
        var im = el('img', 'logo'); im.alt = ''; im.decoding = 'async'; bbE.title.appendChild(im); bbE.title.classList.add('has-logo');
        im.onload = function () { ui.mark(p._logo); im.classList.add('in'); };
        im.onerror = function () { if (im.parentNode) im.parentNode.removeChild(im); bbE.title.classList.remove('has-logo'); };
        if (ui.cached(p._logo)) im.classList.add('in'); // seen before: no fade
        im.src = p._logo;
      }
    }
    function swapBB(p, eb, first) {
      clearTimeout(bbT);
      if (first || document.body.classList.contains('calm')) { fill(p, eb); bb.classList.remove('out'); return; }
      bb.classList.add('out');
      bbT = setTimeout(function () {
        if (dead) return; fill(p, eb); bb.classList.remove('out', 'in-a', 'in-b'); bb.classList.add(flip ? 'in-a' : 'in-b'); flip = !flip;
      }, 120);
    }
    function follow() { clearTimeout(fT); if (dead || !curPost) return; if (N.nav.isFast()) return; fT = setTimeout(function () { apply(false); }, 60); }
    function apply(first) {
      if (dead || !curPost) return;
      var key = curPost.id + '|' + curEb + (curPost._ai ? '|' + !!N.ai.busy : '');
      if (key !== shownKey) { var f = !shownKey; shownKey = key; swapBB(curPost, curEb, f); }
      if (curPost._ai) { var face = aiFaces(curPost).filter(N.cover)[0]; if (face) N.stage.show(face, {}); return; }
      N.stage.show(curPost, (curImm || first) ? { immediate: true, done: first ? function () { N.splashReady(); } : null } : {});
      curImm = false; N.prefetch.focus(curPost);
    }

    /* ---- hero mode ---- */
    function setHero(i, first, uiOnly) {
      heroIdx = i; var p = heroes[i]; if (!p) return;
      var kids = dotsEl.children; for (var k = 0; k < kids.length; k++) kids[k].classList.toggle('on', k === i);
      playBtn.lastChild.textContent = cwIds[p.id] ? N.t('resume') : N.t('play');
      if (uiOnly || st.mode !== 'hero') return;
      curPost = p; curEb = eyebrowFor(p, 'hero'); curImm = true; clearTimeout(fT); apply(!!first);
    }
    // manual slide change: dots/buttons update at once, billboard + backdrop settle after a short debounce
    function heroStep(d) {
      if (heroes.length < 2) return;
      var i = (heroIdx + d + heroes.length) % heroes.length;
      heroNav = lastAct = Date.now();
      heroIdx = i; var p = heroes[i];
      var kids = dotsEl.children; for (var k = 0; k < kids.length; k++) kids[k].classList.toggle('on', k === i);
      playBtn.lastChild.textContent = cwIds[p.id] ? N.t('resume') : N.t('play');
      curPost = p; curEb = eyebrowFor(p, 'hero'); curImm = true; clearTimeout(fT); clearTimeout(heroT);
      heroT = setTimeout(function () { if (!dead && st.mode === 'hero') apply(false); }, 200);
    }
    function autoAdvance() {
      if (dead || st.mode !== 'hero' || heroes.length < 2 || document.body.classList.contains('calm') || N.player.open || N.nav.cur === chPrev || N.nav.cur === chNext || rail_open() || document.querySelector('.modal')) return;
      if (!touched && heroes[heroIdx]._cw && Date.now() - builtT < 90000) return;
      if (Date.now() - lastAct < 9000 || Date.now() - heroNav < 12000) return;
      if (N.discover.slot() !== builtAt) { N.rerender(); return; } // the next two hours: new titles
      lastAct = Date.now(); setHero((heroIdx + 1) % heroes.length, false);
    }
    function rail_open() { return N.rail.open; }
    function setRowsRest() {
      rowsTy = 860 - (tops[0] || 0); rowsEl.style.transform = 'translateY(' + rowsTy + 'px)';
      for (var k = 0; k < rowEls.length; k++) { rowEls[k].classList.remove('past'); rowEls[k].classList.remove('cur'); }
      st.row = 0;
    }
    function exitBrowse() {
      st.mode = 'hero'; root.classList.remove('browse'); setRowsRest();
      var p = heroes[heroIdx]; curPost = p; curEb = eyebrowFor(p, 'hero'); curImm = true; lastAct = Date.now();
      clearTimeout(fT); apply(false);
    }

    /* ---- browse mode ---- */
    // rowWin[k]: the window last applied to row k ('from:to', or 'u' = unloaded), so an unchanged row costs nothing
    var rowWin = [], winPend = false;
    function windowRow(k, center) {
      var cs = cards[k]; if (!cs) return;
      var from = Math.max(0, center - 2), to = Math.min(cs.length - 1, center + 9), key = from + ':' + to + ':' + cs.length;
      if (rowWin[k] === key) return;
      rowWin[k] = key;
      for (var i = from; i <= to; i++) ui.load(cs[i]);
    }
    function windowRows(ri) {
      for (var k = 0; k < cards.length; k++) {
        var d = Math.abs(k - ri);
        if (d <= 2) windowRow(k, mem[k] || 0);
        else if (d > 4 && rowWin[k] !== 'u') { rowWin[k] = 'u'; for (var i = 0; i < cards[k].length; i++) ui.unload(cards[k][i]); }
      }
    }
    // image windowing waits for key-repeat to end (decoding while scrolling fast costs frames)
    function win(ri, i) {
      winPend = false; windowRows(ri); windowRow(ri, i);
    }
    function winSettle() {
      if (dead || !winPend || st.mode !== 'browse') return;
      var cur = N.nav.cur, ri = st.row, ix = cards[ri] ? cards[ri].indexOf(cur) : -1;
      win(ri, ix >= 0 ? ix : (mem[ri] || 0));
    }
    function setRow(ri) {
      var ty = 640 - (tops[ri] || 0); // ri === rowEls.length is the guest sign-in note: no row to mark current
      if (rowsTy !== ty) { rowsTy = ty; rowsEl.style.transform = 'translateY(' + ty + 'px)'; }
      if (st.row !== ri || !rowEls[ri] || !rowEls[ri].classList.contains('cur')) {
        for (var k = 0; k < rowEls.length; k++) { rowEls[k].classList.toggle('past', k < ri); rowEls[k].classList.toggle('cur', k === ri); }
        st.row = ri; win(ri, mem[ri] || 0);
      }
    }
    function onCardFocus(ri, i) {
      if (st.mode !== 'browse') { st.mode = 'browse'; root.classList.add('browse'); }
      mem[ri] = i; setRow(ri); ui.slideTo(tracks[ri], xAt(ri, i));
      windowRow(ri, i);
      var p = cards[ri][i]._post; curPost = p; curEb = eyebrowFor(p, defs[ri].key, i + 1);
      follow();
    }
    function onnav(dir, cur) {
      var s = (dir === 'left' || dir === 'right') ? ui.step(dir) : 0;
      if (cur === playBtn || cur === detBtn) {
        if (dir === 'down') { if (cards.length) return cards[0][mem[0] || 0]; return true; }
        if (dir === 'up') return chPrev || true;
        if (cur === playBtn) { if (s > 0) return detBtn; N.rail.enter(); return true; }
        if (s < 0) return playBtn; return true;
      }
      if (cur === chPrev || cur === chNext) {
        if (dir === 'down') return playBtn;
        if (dir === 'up') return true;
        if (cur === chPrev) { if (s > 0) return chNext; N.rail.enter(); return true; }
        if (s < 0) return chPrev; return true;
      }
      if (cur === noteBtn) {
        if (dir === 'up') return cards[cards.length - 1][mem[cards.length - 1] || 0];
        if (s < 0) { N.rail.enter(); } return true;
      }
      var ri = -1, i = -1;
      for (var r = 0; r < cards.length && ri < 0; r++) { var ix = cards[r].indexOf(cur); if (ix >= 0) { ri = r; i = ix; } }
      if (ri < 0) return false;
      if (s) {
        var ni = i + s;
        if (ni < 0) { N.rail.enter(); return true; }
        if (ni >= cards[ri].length) return true;
        return cards[ri][ni];
      }
      if (dir === 'down') {
        if (ri + 1 < cards.length) return cards[ri + 1][Math.min(mem[ri + 1] || 0, cards[ri + 1].length - 1)];
        return noteBtn || true;
      }
      if (dir === 'up') {
        if (ri === 0) return heroes.length ? playBtn : true;
        return cards[ri - 1][Math.min(mem[ri - 1] || 0, cards[ri - 1].length - 1)];
      }
      return true;
    }

    load();
    return {
      destroy: function () {
        dead = true; clearTimeout(askT); N.discover.off(syncRows); N.ai.off(syncAi); clearTimeout(fT); clearTimeout(bbT); clearTimeout(heroT); clearInterval(advT); document.removeEventListener('keydown', act);
        N.nav.offSettle(follow); N.nav.offSettle(winSettle); N.stage.cancel();
        var c = root.querySelector('.clock'); if (c) clearInterval(c._t);
      },
      focusState: function () {
        if (st.mode === 'browse' && N.nav.cur) { for (var r = 0; r < cards.length; r++) { var ix = cards[r].indexOf(N.nav.cur); if (ix >= 0) return { mode: 'browse', row: r, key: defs[r].key, idx: ix, hero: heroIdx }; } }
        return { mode: 'hero', hero: heroIdx };
      }
    };
  };

  /* ================= Details ================= */
  S.details = function (root, params, restore) {
    var dead = false, lastFocus = null, swT = null, curS = null;
    root.classList.add('det');
    N.stage.details(true); N.stage.dim(0);
    var sk = el('div', 'skel-wrap'), skb = el('div', 'sk-bb'); skb.style.top = '240px';
    [[640, 64, 0], [420, 28, 20], [760, 28, 20]].forEach(function (s) { var x = el('div', 'bar'); x.style.width = s[0] + 'px'; x.style.height = s[1] + 'px'; x.style.marginTop = s[2] + 'px'; skb.appendChild(x); });
    sk.appendChild(skb); root.appendChild(sk);

    function load() {
      var wantStream = N.isLoggedIn(), early = null;
      // signed in: stream + downloads only need the post id, so they start together with `single` instead of after it (guests need options.free_* first)
      function streamFor() { return N.api.cached('stream', { post_id: params.id, free_stream: wantStream ? 0 : 1 }, N.api.P.stream).then(function (v) { return v ? JSON.parse(JSON.stringify(v)) : v; }, function () { return null; }); } // clone: direct.attach/synth edit the items
      if (wantStream) {
        N.lib.ready();
        early = [streamFor(), N.direct.fetch({ id: params.id }, true, true)];
      }
      N.api.single(params.id).then(function (post0) {
        if (dead) return;
        var post = Object.assign({}, post0);
        N.stage.show(post, { immediate: true });
        var free = post.options && post.options.free_stream;
        var sp = early ? early[0] : free ? streamFor() : Promise.resolve(null);
        var dp = early ? early[1] : N.direct.fetch(post, wantStream, true);
        return sp.then(function (st) {
          if (dead) return;
          var isS = !!(post.options && post.options.is_series), items0 = st && st.hls instanceof Array ? st.hls : [];
          if (!(wantStream || (post.options && post.options.free_download))) return render(post, st, null);
          // Wait for entitled file qualities before choosing Play, even when HLS is already available.
          var lateP = dp.then(function (ents) {
            if (dead) return null;
            if (items0.length && ents.length) N.direct.attach(items0, ents, isS);
            if (!items0.some(N.player.playable) && ents.length) items0 = N.direct.synth(ents, isS);
            return items0;
          }, function () { return items0; });
          return render(post, st, lateP);
        });
      }).catch(function (e) { if (!dead) errorView(root, e, function () { root.innerHTML = ''; root.appendChild(sk); load(); }); });
    }
    // lateP: promise of the items once the download links are in (the stream gave nothing playable); the Play button waits meanwhile
    function render(post, st, lateP) {
      root.removeChild(sk);
      var items = lateP ? [] : (st && st.hls ? st.hls.slice() : []), waiting = !!lateP, autoPending = false;
      items.sort(ui.epCmp);
      // newest of our own last report and the server's continue_watching (the backend sometimes drops reports)
      var srvCw = st && !N.profiles.id && st.continue_watching && st.continue_watching.file_id ? st.continue_watching : null;
      var cw = N.isLoggedIn() ? N.wp.pick(post.id, srvCw) : srvCw, resume = null;
      if (!waiting && cw && !items.some(function (it) { return it.info && String(it.info.file_id) === String(cw.file_id); })) cw = srvCw;
      var po = post.options || {}, isSeries = !!po.is_series;
      var tmOn = N.tmdb.enabled(), dpage = el('div', 'd-page'), col = el('div', 'det-col');
      if (tmOn) root.classList.add('tm');
      var eb = el('div', 'd-eyebrow d-fade', ui.typeLabel(post, true));
      if (po.persian_subtitle) eb.appendChild(el('em', '', N.t('persianSub')));
      col.appendChild(eb);
      var titleEl = el('div', 'd-title', N.title(post)); col.appendChild(titleEl);
      if (tmOn) { titleEl.textContent = ''; titleEl.appendChild(el('span', 'tt', N.title(post))); }
      var o = other(post); if (o) col.appendChild(el('div', 'd-alt', o));
      var tagEl = null; if (tmOn) { tagEl = el('div', 'd-tag'); tagEl.dir = 'auto'; col.appendChild(tagEl); }
      var meta = ui.meta(post); meta.classList.add('d-meta'); col.appendChild(meta);
      var plot = el('div', 'd-plot d-fade', N.plot(post)); col.appendChild(plot);
      // "Will I like it?" (ai.js): the answer in short, under the plot. The whole of it opens with its button.
      var vd = el('div', 'd-ai d-fade'), vdS = el('b', 'tab'), vdT = el('span', 't'); vd.appendChild(el('i', 'ai-spin')); vd.appendChild(vdS); vd.appendChild(vdT); vd.hidden = true; col.appendChild(vd);
      var btns = el('div', 'd-btns d-fade'); col.appendChild(btns);
      var castEl = null;
      if (post.cast && post.cast.length) { castEl = el('div', 'd-cast d-fade', N.t('cast') + ': ' + post.cast.slice(0, 6).map(function (x) { return x.name; }).join(', ')); col.appendChild(castEl); }
      dpage.appendChild(col); root.appendChild(dpage);

      var startIdx = 0;
      // backend continue_watching vs the local record: whichever is further into the title wins
      function pickStart(at) { resume = N.progress.pick(post.id, cw, items, post, at); startIdx = resume ? resume.idx : 0; }
      pickStart();
      function play(i, withResume, url) {
        lastFocus = N.nav.cur; fromEps = !!(lastFocus && lastFocus._xRow === 'eps');
        N.player.start(post, items, i, withResume ? resume : null, url);
      }
      function playLabel() {
        var info0 = items[startIdx] && items[startIdx].info || {};
        return resume ? N.t(resume.time > 0 || !isSeries ? 'resume' : 'play') + (isSeries ? ' \u2066S' + (info0.season || 1) + ' · E' + ui.epLabel(info0.episode, startIdx + 1) + '\u2069' : '') : N.t('play');
      }
      var playB = ui.btn(waiting ? N.t('loading') : items.length ? playLabel() : N.t('play'), function () {
        if (waiting) { autoPending = true; return; }
        if (items.length) play(startIdx, true); else N.toast(N.isLoggedIn() ? N.t('noStream') : N.t('playLogin'), 3500);
      }, 'primary' + (waiting ? ' wait' : ''), 'play');
      btns.appendChild(playB);
      var epB = null;
      if (N.isLoggedIn()) {
        var lb = ui.btn('', function () {
          if (lb._busy) return;
          lb._busy = true;
          // optimistic: the button and toast change at once; a failed request flips them back
          N.lib.toggle('watchlist', post.id, post, function (added) {
            paintList(); N.taste.noteList(post, 'watchlist', added); N.toast(N.t(added ? 'addedWatch' : 'removedWatch'));
          }).catch(function () {
            paintList(); N.toast(N.t('listFailed'));
          }).then(function () { lb._busy = false; });
        }, 'io lib-watchlist', 'bookmark');
        lb.appendChild(el('span', 'io-label', N.t('watchlist')));
        function paintList() { lb.classList.toggle('on', N.lib.has('watchlist', post.id)); }
        lb.onfocus2 = function () { heroFocus(); };
        btns.appendChild(lb); N.lib.ready().then(function () { if (!dead) { paintList(); rateB._paint(); } });
      }

      // taste: one button for what you think of it, and one for watched. Kept on this TV, so they work for guests too.
      var tasteBtns = [];
      function tasteBtn(icon, cls, label, on, fn) {
        var b = ui.btn('', function () { fn(); tasteBtns.forEach(function (x) { x._paint(); }); }, 'io ' + cls, icon), lb = el('span', 'io-label', label()); b.appendChild(lb);
        b._paint = function () { b.classList.toggle('on', on()); lb.textContent = label(); }; b._paint();
        b.onfocus2 = function () { heroFocus(); }; tasteBtns.push(b); btns.appendChild(b); return b;
      }
      var rateB = tasteBtn('up', 'rate', function () { var o = N.taste.opinion(post.id), w = N.taste.hidden(post); return o ? N.t(o) : w ? (w === 'title' ? N.t('hidTitle') : N.t('hidGenre').replace('%', w)) : N.t('rate'); },
        function () { return !!N.taste.opinion(post.id); }, function () { ui.rateMenu(post, function () { rateB._paint(); }); });
      var paintRate = rateB._paint;
      rateB._paint = function () {
        var o = N.taste.opinion(post.id), pic = ui.OPINIONS.filter(function (x) { return x[0] === o; })[0]; paintRate();
        rateB.replaceChild(ui.icon(pic ? pic[1] : 'up'), rateB.querySelector('.ico'));
      };
      rateB._paint();
      tasteBtn('eye', 'mark-seen', function () { return N.t(N.taste.watched(post.id) ? 'watched' : 'markWatched'); }, function () { return N.taste.watched(post.id); }, function () {
        var w = !N.taste.watched(post.id); N.taste.setWatched(post, w); N.toast(N.t(w ? 'watchedT' : 'unwatchedT'));
        if (w && N.isLoggedIn() && cw) N.wp.dismiss(post.id).then(removed, function () {}); // a watched title leaves Continue watching
      });

      // "Will I like it?": asked once and kept; the button then opens the answer
      var aiB = null;
      function paintAi() {
        if (dead) return; var v = N.ai.said(post.id), busy = N.ai.thinking('v' + post.id);
        if (!aiB && (v || N.ai.ready())) {
          aiB = ui.btn('', function () {
            if (N.ai.thinking('v' + post.id)) return;
            if (N.ai.said(post.id)) openVerdict(); else askAi();
          }, 'io ai-will', 'spark');
          aiB.appendChild(el('span', 'io-label', N.t('aiWill'))); aiB.onfocus2 = function () { heroFocus(); }; btns.insertBefore(aiB, rateB);
        }
        if (aiB) { aiB.classList.toggle('on', !!v); aiB.classList.toggle('busy', busy); aiB.lastChild.textContent = N.t(busy ? 'aiReading' : v ? 'aiFull' : 'aiWill'); }
        vd.hidden = !v && !busy; vd.classList.toggle('busy', busy); plot.classList.toggle('less', !vd.hidden);
        vdS.textContent = !busy && v && v.s ? '⁦' + v.s + '/10⁩' : ''; vdS.className = 'tab' + (v ? ' s' + tone(v.s) : ''); vdS.style.display = vdS.textContent ? '' : 'none';
        vdT.textContent = busy ? N.t('aiReading') : v ? v.why || v.feel : '';
        if (xEl) { xTop(); xKeep(); }
      }
      function tone(n) { return n >= 7 ? 'hi' : n >= 4 ? 'mid' : 'lo'; }
      function askAi() {
        N.ai.judge(post).then(function () {
          if (dead) return; // the whole answer opens by itself for somebody who waited for it
          if (!N.player.open && N.nav.cur === aiB && !N.nav.scopes.length && !N.rail.open) openVerdict();
        }, function (e) { if (!dead && e.kind !== 'gone' && !N.player.open) N.toast(N.ai.say(e), 5000); });
      }
      function openVerdict() {
        var v = N.ai.said(post.id); if (!v) return; var t = el('div', 'ai-say');
        function part(k, x) { if (!x) return; if (k) t.appendChild(el('div', 'h', N.t(k))); var e = el('div', 'p', x); e.dir = 'auto'; t.appendChild(e); }
        part(v.s ? 'aiWhy' : '', v.s ? v.why : N.t(N.ai.taste() ? 'aiNoScore' : 'aiNoScoreOff')); part('aiFeel', v.feel); part('aiStory', v.story); part('aiWorld', v.world); part('aiSuits', v.suits);
        if (!v.sure) part('', N.t('aiUnsure'));
        if (v.src.length) part('', N.t('aiLooked') + ' ⁦' + v.src.map(function (u) { return u.split('/')[2].replace(/^www\./, ''); }).filter(function (h, i, l) { return l.indexOf(h) === i; }).join(', ') + '⁩');
        openSheet({ a: N.title(post), r: v.s ? '⁦' + v.s + '/10⁩' : '', cls: 's' + tone(v.s), d: N.t('aiName'), node: t, more: N.ai.ready() ? [N.t('aiAgain'), askAi] : null });
      }
      N.ai.on(paintAi); current.aiOff = function () { N.ai.off(paintAi); };

      // out of Continue watching, only while the title is in it
      var rmB = null;
      function inCw() { var r = resume || cw || N.progress.get(post.id); return !!r && (!!resume || !N.progress.finished(r, post)); }
      function paintRm() {
        if (!inCw()) { if (rmB) { if (N.nav.cur === rmB) N.nav.focus(playB, true); btns.removeChild(rmB); rmB = null; } return; }
        if (rmB) return;
        rmB = ui.btn('', function () {
          var b = rmB; if (b._busy) return;
          N.confirm({ title: N.t('cwRemoveTitle'), body: N.t('cwRemoveBody'), ok: N.t('remove'), danger: true, focusOk: true, onOk: function () {
            b._busy = true; b.classList.add('busy');
            N.wp.dismiss(post.id).then(function () { N.toast(N.t('cwRemoved')); removed(); }, function () { b._busy = false; b.classList.remove('busy'); N.toast(N.t('cwRemoveFailed')); });
          } });
        }, 'io rm', 'x');
        rmB.appendChild(el('span', 'io-label', N.t('cwRemove'))); rmB.onfocus2 = function () { heroFocus(); }; btns.appendChild(rmB);
      }
      // the page as for a title that was never played
      function removed() {
        cw = null; if (dead || N.player.open) return;
        pickStart(); if (!waiting) playB.lastChild.textContent = items.length ? playLabel() : N.t('play');
        paintRm(); if (epRow) atEpisode(startIdx);
      }
      paintRm();

      // trailer: appears once an official one is found
      N.trailer.find(post).then(function (v) {
        if (dead || !v.length) return;
        var tb = ui.btn(N.t('trailer'), function () { N.trailer.play(v); }, '', 'film'); tb.onfocus2 = function () { heroFocus(); };
        btns.insertBefore(tb, (qualB || epB || playB).nextSibling);
      });

      // quality: what this movie, or the episode Play would start, is available in. Play itself takes the one from Settings.
      var qualB = null;
      function buildQual() {
        if (qualB || !items.some(N.player.playable)) return;
        qualB = ui.btn(N.t('quality'), function () {
          var i = startIdx, item = items[i], info = (item && item.info) || {};
          if (qualB._busy) return; qualB._busy = true; qualB.classList.add('busy');
          N.player.choices(item).then(function (list) {
            qualB._busy = false; qualB.classList.remove('busy');
            if (dead || N.player.open || N.nav.cur !== qualB) return;
            if (!list.length) { N.toast(N.t('noStream'), 3500); return; }
            N.choose({
              title: N.t('quality') + (isSeries ? ' · ⁨S' + (info.season || 1) + '·E' + ui.epLabel(info.episode, i + 1) + '⁩' : ''), body: N.t('qualityHint'), cls: 'long',
              items: list.map(function (x, k) { return [(k ? '' : N.t('maxQ') + ' · ') + x.label, function () { play(i, true, x.url); }]; })
            });
          });
        }, '', 'hd');
        qualB.onfocus2 = function () { heroFocus(); };
        btns.insertBefore(qualB, (epB || playB).nextSibling);
      }

      /* episodes: the first row under the buttons, one season at a time; tabs switch the season */
      var epRow = null, tabs = null, tmeta = null, seasons = [], map = {}, epMem = {}, fromEps = false;
      // built once items exist (at once, or after the downloads arrive)
      function buildEps() {
        if (epB || !isSeries || !items.length) return;
        epB = ui.btn(N.t('episodes'), function () { openEps(); }, '', 'list'); epB.onfocus2 = heroFocus; btns.insertBefore(epB, playB.nextSibling);
        items.forEach(function (it, i) { var s = (it.info && it.info.season) || 1; if (!map[s]) { map[s] = []; seasons.push(s); } map[s].push(i); });
        var many = seasons.length > 1;
        epRow = xRowAdd('eps', many ? '' : N.t('episodes'), many ? 360 : 330); epRow.el.classList.add('x-eps');
        tmeta = el('div', 'tabs-meta tab'); epRow.el.appendChild(tmeta);
        if (many) {
          epRow.el.classList.add('many'); tabs = el('div', 'tabs'); epRow.el.appendChild(tabs);
          seasons.forEach(function (s, si) {
            var t = ui.pill(N.t('season') + ' ' + s, function () { flush(); N.nav.focus(xCur(epRow), true); }, false); t._s = s;
            t.onfocus2 = function () { xShow(epRow); showSeason(s); };
            t.onnav = function (dir) {
              if (dir === 'down') { flush(); return xCur(epRow); }
              if (dir === 'up') return playB;
              var d = ui.step(dir), n = tabs.children[si + d]; if (!n && d < 0) N.rail.enter(); return n || true;
            };
            tabs.appendChild(t);
          });
          ui.tabStrip(tabs, 1000);
        }
        atEpisode(startIdx);
      }
      function buildSeason(s) {
        var r = epRow, look = N.progress.look(post.id), tiles = [], at = Math.max(0, map[s].indexOf(epMem[s]));
        r.tr.innerHTML = ''; r.cs = []; r.ws = [];
        map[s].forEach(function (idx, i) {
          var it = items[idx];
          var t = ui.epTile(it, idx, { seen: known(look, idx) });
          if (resume && idx === startIdx) { t.classList.add('now'); t.appendChild(el('div', 'np', N.t(resume.time > 0 ? 'goesOnHere' : 'nextHere'))); }
          t.onlong = function () { ui.epMenu(post, it, idx, function () { if (dead) return; pickStart(); playB.lastChild.textContent = playLabel(); paintRm(); look = N.progress.look(post.id); ui.epSeen(t, known(look, idx)); count(); }); };
          t.onclick = function () { play(idx, true); };
          xPut(r, t, 360, function () { epMem[s] = idx; ui.epNear(tiles, i); });
          t._idx = idx; tiles.push(t);
        });
        ui.layoutTrack(r.tr, r.cs, r.ws);
        r.mem = tiles._at = at; ui.epPics(post, s, tiles);
        // start at the remembered episode (no animation, nothing carried over from another season)
        r.tr.style.transition = 'none'; r.tr._s = null; r.tr.style.transform = ''; ui.slideTo(r.tr, tiles[at]._x); void r.tr.offsetWidth; r.tr.style.transition = '';
        function count() {
          tmeta.textContent = ui.epCount(map[s].map(function (i) { return items[i]; }), look);
          if (seasons.length > 1) { // and the whole series
            var n = items.filter(function (it) { var x = look(it); return x && x.done; }).length;
            if (n) tmeta.textContent += '  ·  ' + N.t('ofSeries').replace('%', '\u2066' + n + ' / ' + items.length + '\u2069');
          }
        }
        count();
      }
      // 30nama may know a place in an episode that was never opened on this TV
      function known(look, idx) { return look(items[idx]) || (resume && resume.idx === idx && resume.duration > 0 ? { time: resume.time, duration: resume.duration, done: false } : null); }
      function showSeason(s, now) {
        if (s === curS) return; curS = s;
        if (tabs) for (var q = 0; q < tabs.children.length; q++) if (tabs.children[q].classList.toggle('cur', tabs.children[q]._s === s)) tabs.reveal(tabs.children[q], now);
        clearTimeout(swT); swT = null;
        if (now) { buildSeason(s); epRow.el.classList.remove('sw'); return; }
        epRow.el.classList.add('sw'); swT = setTimeout(flush, 160);
      }
      function flush() { if (swT) { clearTimeout(swT); swT = null; buildSeason(curS); epRow.el.classList.remove('sw'); } }
      function curTab() { for (var q = 0; q < tabs.children.length; q++) if (tabs.children[q]._s === curS) return tabs.children[q]; return tabs.children[0]; }
      // shows the season of episode index idx with that episode first in line
      function atEpisode(idx) {
        if (!items[idx]) idx = 0;
        var s0 = (items[idx].info && items[idx].info.season) || 1;
        epMem[s0] = idx; curS = null; showSeason(s0, true);
      }
      function openEps() { flush(); var t = xCur(epRow); if (t) N.nav.focus(t, true); }
      btns.onnav = function (dir, cur) {
        if (dir === 'down') { if (epRow) flush(); return xFirst() || true; }
        if (dir === 'up') return true;
        return false;
      };
      function heroFocus() { setX(false); }
      playB.onfocus2 = heroFocus;
      current.back = function () {
        if (rvOpen) { closeReview(); return true; }
        if (xOn) { N.nav.focus(playB, true); heroFocus(); return true; }
        return false;
      };
      current.closeRv = function () { if (rvOpen) { N.nav.popScope(); rvOpen = null; } };

      /* ---------- rows under the buttons: episodes, similar titles, and cast, crew and reviews when TMDB is connected ---------- */
      var XORDER = ['eps', 'sim', 'cast', 'crew', 'rev'], xEl = null, xRows = [], xOn = false, rvOpen = null;
      function setX(on) {
        if (on === xOn) return; xOn = on; root.classList.toggle('xs', on); N.stage.dim(on ? 0.55 : 0);
        if (!on) { dpage._ty = 0; dpage.style.transform = ''; for (var k = 0; k < xRows.length; k++) { xRows[k].el.classList.remove('cur'); if (xRows[k] === epRow) continue; xRows[k].tr.style.transition = 'none'; xRows[k].tr._s = null; ui.slideTo(xRows[k].tr, 0); xRows[k].mem = 0; void xRows[k].tr.offsetWidth; xRows[k].tr.style.transition = ''; } }
      }
      function xCur(r) { return r.cs[Math.min(r.mem, r.cs.length - 1)]; }
      // the next row that has something to focus, from row `i` on
      function xRow(i, d) { while (xRows[i] && !xRows[i].cs.length) i += d; return xRows[i]; }
      function xFirst() { var r = xRow(0, 1); return r ? xCur(r) : null; }
      function fmtDate(iso) {
        try { var d = new Date(iso + 'T12:00:00'); return d.toLocaleDateString(N.lang === 'fa' ? 'fa-IR' : 'en-US', { month: 'short', day: 'numeric' }); } catch (e) { return iso; }
      }
      function statusText(s) {
        if (N.lang !== 'fa') return s;
        var m = { 'Returning Series': 'در حال پخش', 'Ended': 'پایان‌یافته', 'Canceled': 'لغو شده', 'In Production': 'در حال تولید', 'Planned': 'برنامه‌ریزی‌شده', 'Pilot': 'پایلوت' };
        return m[s] || s;
      }
      // rows arrive in any order; each goes to its place, and the row in use stays where it is on screen
      function xRowAdd(key, title, height) {
        var row = el('div', 'hrow'), hd = el('div', 'hrow-h', title), tr = el('div', 'track'), r = { key: key, el: row, tr: tr, cs: [], ws: [], mem: 0 }, at = 0;
        row.style.height = height + 'px'; row.appendChild(hd); row.appendChild(tr);
        if (!xEl) { xEl = el('div', 'd-x'); xEl.appendChild(el('div', 'd-x-bg')); xEl.onnav = xNav; dpage.appendChild(xEl); }
        xTop();
        while (xRows[at] && XORDER.indexOf(xRows[at].key) < XORDER.indexOf(key)) at++;
        xEl.insertBefore(row, xRows[at] ? xRows[at].el : null); xRows.splice(at, 0, r);
        xKeep(); return r;
      }
      function xTop() { xEl.style.top = Math.max(872, Math.min(960, col.offsetTop + col.offsetHeight + 24)) + 'px'; } // clear of a long title
      function xKeep() { if (xOn) xRows.forEach(function (r) { if (r.el.classList.contains('cur')) { dpage.style.transition = 'none'; ui.vscroll(dpage, r.el, 250); void dpage.offsetWidth; dpage.style.transition = ''; } }); }
      function xDrop(r) { var i = xRows.indexOf(r); if (i >= 0) xRows.splice(i, 1); if (r.el.parentNode) r.el.parentNode.removeChild(r.el); xKeep(); }
      function xShow(r) { setX(true); ui.vscroll(dpage, r.el, 250); for (var k = 0; k < xRows.length; k++) xRows[k].el.classList.toggle('cur', xRows[k] === r); }
      function xPut(r, c, w, on) {
        var i = r.cs.length;
        c._xRow = r.key; c._xIndex = i;
        c.onfocus2 = function () { r.mem = i; ui.slideTo(r.tr, c._x); xShow(r); if (on) on(); };
        r.tr.appendChild(c); r.cs.push(c); r.ws.push(w);
      }
      function xCard(r, c, w) { xPut(r, c, w); ui.layoutTrack(r.tr, r.cs, r.ws); }
      // coming back from another title: the card that was opened, once its row is there
      function xRestore() {
        if (!restore || !restore.row || N.nav.cur !== playB) return;
        var r = xRows.filter(function (x) { return x.key === restore.row; })[0], c = r && r.cs[restore.idx];
        if (c) { restore = null; N.nav.focus(c, true); }
      }
      current.focusState = function () {
        var c = N.nav.cur;
        return c && c._xRow && c._xRow !== 'eps' ? { row: c._xRow, idx: c._xIndex } : {};
      };
      // more like this: online suggestions for this title that 30nama has, the ones closest to your taste first
      var simDone = false;
      function buildSimilar() {
        simDone = true;
        var r = xRowAdd('sim', N.t('moreLikeThis'), 396), w = el('div', 'x-wait skel-wrap'), i;
        for (i = 0; i < 8; i++) w.appendChild(ui.skelCard('p')); r.el.appendChild(w);
        N.discover.similar(post).catch(function () { return []; }).then(function (ps) {
          if (dead) return;
          r.el.removeChild(w); if (ps.length < 3) { xDrop(r); return; }
          ps.forEach(function (p) {
            var c = ui.card(p, 'poster'); c.onclick = function () { N.go('details', { id: p.id }); };
            xCard(r, c, 200); ui.load(c);
          });
          xRestore();
        });
      }
      function initials(n) { var p = String(n || '').split(/\s+/); return ((p[0] || '').charAt(0) + (p.length > 1 ? p[p.length - 1].charAt(0) : '')).toUpperCase(); }
      function faceCard(p, role) {
        var c = el('div', 'card f k-face'), ph = el('div', 'fph');
        ph.appendChild(el('span', '', initials(p.n)));
        if (p.p) { var im = el('img', 'im'), fu = N.tmdb.img(p.p, 'w185'); im.alt = ''; im.decoding = 'async'; im.onload = function () { ui.mark(fu); im.classList.add('in'); }; if (ui.cached(fu)) im.classList.add('in'); im.src = fu; ph.appendChild(im); }
        c._mq = [ui.mq(p.n, 'fnm'), ui.mq(role || '', 'frl')];
        c.appendChild(ph); c.appendChild(c._mq[0]); c.appendChild(c._mq[1]);
        if (p.id) c.onclick = function () { N.nav.focus(c, true); N.go('person', { pid: p.id, name: p.n, dept: p.d || '' }); };
        return c;
      }
      function revCard(rv) {
        var c = el('div', 'card f k-rev'), h = el('div', 'rvh');
        c._mq = ui.mq(rv.a || '-', 'rva'); h.appendChild(c._mq);
        if (rv.r) h.appendChild(el('span', 'rvr tab', '★ ' + rv.r));
        c.appendChild(h); c.appendChild(el('div', 'rvt', rv.t.replace(/\s+/g, ' ')));
        c.onclick = function () { openReview(rv); };
        return c;
      }
      function openReview(rv) { var t = el('div', '', rv.t); t.dir = 'auto'; openSheet({ a: rv.a, r: rv.r ? '★ ' + rv.r : '', d: rv.d, node: t }); }
      // {a: title, r: mark, cls, d: at the end, node, more: [label, fn]}
      function openSheet(rv) {
        if (rvOpen) return;
        var m = el('div', 'rv-sheet'), box = el('div', 'rv-box'), hd = el('div', 'rv-h'), bodyW = el('div', 'rv-body'), txt = el('div', 'rv-text'), off = 0, mb = null;
        txt.appendChild(rv.node);
        hd.appendChild(el('span', 'rva', rv.a || '-')); if (rv.r) hd.appendChild(el('span', 'rvr tab ' + (rv.cls || ''), rv.r)); if (rv.d) hd.appendChild(el('span', 'rvd tab', rv.d));
        bodyW.appendChild(txt); box.appendChild(hd); box.appendChild(bodyW);
        var cb = ui.btn(N.t('close'), function () { closeReview(); }, 'primary');
        if (rv.more) mb = ui.btn(rv.more[0], function () { closeReview(); rv.more[1](); }, '');
        cb.onnav = function (dir, cur) {
          if (dir === 'up' || dir === 'down') {
            var mx = Math.max(0, txt.offsetHeight - bodyW.offsetHeight); off = Math.max(0, Math.min(mx, off + (dir === 'down' ? 200 : -200)));
            txt.style.transform = 'translateY(' + (-off) + 'px)'; return true;
          }
          return mb ? (ui.step(dir) > 0 ? mb : cb) : true;
        };
        var ft = el('div', 'rv-f'); ft.appendChild(cb); if (mb) { mb.onnav = cb.onnav; ft.appendChild(mb); } ft.appendChild(el('span', 'rv-hint', N.t('scrollHint'))); box.appendChild(ft);
        m.appendChild(box); root.appendChild(m); rvOpen = { el: m, prev: N.nav.cur };
        N.nav.pushScope(m); void m.offsetWidth; m.classList.add('show'); N.nav.focus(cb, true);
      }
      function closeReview() {
        if (!rvOpen) return; var o = rvOpen; rvOpen = null; N.nav.popScope(); o.el.classList.remove('show');
        setTimeout(function () { if (o.el.parentNode) o.el.parentNode.removeChild(o.el); }, 260);
        if (o.prev && o.prev.offsetWidth > 0) N.nav.focus(o.prev, true);
      }
      function xNav(dir, cur) {
        var ri = -1, i = -1, k;
        for (k = 0; k < xRows.length && ri < 0; k++) { var ix = xRows[k].cs.indexOf(cur); if (ix >= 0) { ri = k; i = ix; } }
        if (ri < 0) return false;
        var s2 = (dir === 'left' || dir === 'right') ? ui.step(dir) : 0;
        if (s2) { var ni = i + s2; if (ni < 0) { N.rail.enter(); return true; } return xRows[ri].cs[ni] || true; }
        if (dir === 'down') { var nr = xRow(ri + 1, 1); return nr ? xCur(nr) : true; }
        if (dir === 'up') { if (xRows[ri] === epRow && tabs) return curTab(); var pr = xRow(ri - 1, -1); return pr ? xCur(pr) : playB; }
        return true;
      }
      function paintTmdb(d) {
        if (tagEl && d.tagline) { tagEl.textContent = d.tagline; tagEl.classList.add('in'); }
        if (d.logo) {
          var li = el('img', 'logo'), lu = N.tmdb.img(d.logo, 'w500'); li.alt = ''; li.decoding = 'async';
          li.onload = function () { if (dead) return; ui.mark(lu); titleEl.appendChild(li); void li.offsetWidth; li.classList.add('in'); titleEl.classList.add('has-logo'); };
          li.src = lu;
        }
        if (d.votes >= 5 && d.rating) {
          var sg = meta.querySelector('.scores');
          if (!sg) { sg = el('span', 'scores'); if (meta.firstChild) meta.insertBefore(el('i', 'dot-s'), meta.firstChild); meta.insertBefore(sg, meta.firstChild); }
          sg.appendChild(el('span', 'tmdb tab fadein', 'TMDB ' + d.rating.toFixed(1)));
        }
        if (d.next && isSeries) {
          eb.appendChild(el('span', 'd-next fadein', (d.next.e === 1 ? N.t('newSeason') + (d.next.s > 1 ? ' ' + d.next.s : '') : N.t('nextEp') + ' · ⁦S' + d.next.s + 'E' + d.next.e + '⁩') + ' · ' + fmtDate(d.next.d)));
        }
        var bits = [];
        if (isSeries && d.status) bits.push(statusText(d.status));
        if (!(post.info && post.info.time && post.info.time.default) && d.runtime) bits.push(ui.duration(d.runtime));
        if (d.nets.length) bits.push(d.nets.join(', '));
        if (bits.length && d.cast.length) {
          if (!castEl) { castEl = el('div', 'd-cast d-fade'); col.appendChild(castEl); }
          castEl.textContent = bits.join(' · '); castEl.classList.add('fadein');
        }
        if (d.bd) {
          var tb = N.tmdb.img(d.bd, 'w1280'), cv = ui.coverUrl(post);
          if (!cv) { post._bd = tb; N.stage.show(post, { immediate: true }); }
          else {
            var ci = new Image();
            ci.onload = function () { if (dead) return; if (ci.naturalWidth && ci.naturalWidth < 1280) { post._bd = tb; post._bdPref = true; N.stage.show(post, { immediate: true }); } };
            ci.src = cv;
          }
        }
        if (d.cast.length) { var rc2 = xRowAdd('cast', N.t('cast'), 364); d.cast.forEach(function (p) { xCard(rc2, faceCard(p, p.c), 180); }); }
        if (d.crew.length) { var rr = xRowAdd('crew', N.t('crew'), 364); d.crew.forEach(function (p) { xCard(rr, faceCard(p, N.t(p.j)), 180); }); }
        if (d.reviews.length) { var rv = xRowAdd('rev', N.t('reviews'), 388); d.reviews.forEach(function (x) { xCard(rv, revCard(x), 520); }); }
        xRestore();
      }
      buildEps(); buildQual(); paintAi();
      if (!params.autoplay) buildSimilar(); // else once the player is closed
      if (tmOn) N.tmdb.details(post).then(function (d) { if (!dead && d) paintTmdb(d); }).catch(function () {});
      current.onPlayerClosed = function () {
        var last = N.player.last;
        if (last && String(last.post_id) === String(post.id)) cw = { file_id: last.file_id, time: last.time, duration: last.duration, at: last.at };
        // the local record was updated while playing (also for episodes the backend can't track)
        if (N.player.post && String(N.player.post.id) === String(post.id)) { pickStart(); playB.lastChild.textContent = playLabel(); paintRm(); }
        if (!simDone) buildSimilar();
        if (epRow) { atEpisode(N.player.index); if (fromEps) { fromEps = false; openEps(); return; } } // on the episode just played (or the one autoplay moved to)
        var t = lastFocus && document.body.contains(lastFocus) && lastFocus.offsetWidth > 0 ? lastFocus : playB; N.nav.focus(t, true);
      };
      N.nav.focus(playB, true);
      current.go = function () { playB.click(); }; // the PLAY key
      function autoplay() {
        if (params.at) { pickStart(params.at); params.at = null; } // from a phone: this episode, at this second
        if (items.length) play(startIdx, true); else { N.toast(N.isLoggedIn() ? N.t('noStream') : N.t('playLogin'), 3500); if (!simDone) buildSimilar(); }
      }
      if (params.autoplay) {
        params.autoplay = 0; // params is the history entry: returning here with Back must not start playback again
        if (waiting) autoPending = true; else autoplay();
      }
      if (lateP) lateP.then(function (its) {
        if (dead) return;
        waiting = false; playB.classList.remove('wait');
        if (its && its.length) { items = its.slice(); items.sort(ui.epCmp); pickStart(); buildEps(); buildQual(); }
        playB.lastChild.textContent = items.length ? playLabel() : N.t('play'); paintRm();
        if (autoPending) { autoPending = false; autoplay(); }
      });
    }
    var current = { play: function () { if (current.go) current.go(); }, destroy: function () { dead = true; N.trailer.close(); clearTimeout(swT); if (current.closeRv) current.closeRv(); if (current.aiOff) current.aiOff(); } };
    load();
    return current;
  };

  /* ================= Person ================= */
  S.person = function (root, params, restore) {
    var dead = false, cells = [], box = el('div', 'arch person-arch'), hero = el('div', 'person-hero'), eyebrow = el('div', 'person-eyebrow'), name = el('div', 'person-name', params.name || ''), meta = el('div', 'person-meta tab'), bioB = el('div', 'person-bio f'), photo = el('div', 'person-photo'), filmography = el('div', 'person-fh', N.t('filmography')), grid = el('div', 'ggrid');
    root.classList.add('archive', 'person');
    N.stage.dim(0.72);
    bioB._mq = ui.mq('', 'mqv'); bioB.appendChild(bioB._mq); bioB.classList.add('empty');
    hero.appendChild(eyebrow); hero.appendChild(name); hero.appendChild(meta); hero.appendChild(bioB);
    box.appendChild(hero); box.appendChild(photo); box.appendChild(filmography);
    box.appendChild(grid);
    root.appendChild(box);
    box.reveal = function (e) {
      var c = e._cell || e, row = Math.floor((c._personIdx || 0) / 7);
      if (!row) { box._ty = 0; box.style.transform = ''; box.classList.remove('scrolled'); return; }
      ui.vscroll(box, c, 150); box.classList.add('scrolled');
    };
    for (var s = 0; s < 14; s++) { var sk = el('div', 'gcell'); sk.appendChild(ui.skelCard('grid')); grid.appendChild(sk); }
    function dateText(iso) {
      if (!iso) return '';
      try { return new Date(iso + 'T12:00:00').toLocaleDateString(N.lang === 'fa' ? 'fa-IR' : 'en-US', { year: 'numeric', month: 'short', day: 'numeric' }); } catch (e) { return iso; }
    }
    function bioText(t) {
      t = String(t || '').replace(/\s+/g, ' ').replace(/^\s+|\s+$/g, '');
      if (t.length <= 620) return t;
      var at = t.lastIndexOf('. ', 620); return t.slice(0, at > 380 ? at + 1 : 620) + '…';
    }
    function focusCell(i) {
      var c = cells[i]; if (c) N.nav.focus(c.card, true);
    }
    function show(p) {
      grid.innerHTML = '';
      var fallback = el('span', '', String(p.name || '?').charAt(0).toUpperCase());
      photo.innerHTML = ''; photo.appendChild(fallback);
      if (p.photo) { var im = el('img', 'im'); im.alt = ''; im.decoding = 'async'; im.onload = function () { im.classList.add('in'); }; im.src = N.tmdb.img(p.photo, 'w342'); photo.appendChild(im); }
      var metaBits = [];
      if (p.born) metaBits.push(N.t('born') + ' ' + dateText(p.born));
      if (p.died) metaBits.push(N.t('died') + ' ' + dateText(p.died));
      if (p.place) metaBits.push(p.place);
      metaBits.push(p.items.length + ' ' + N.t('titles'));
      eyebrow.textContent = p.dept ? N.t(p.dept) : '';
      name.textContent = p.name || params.name || '';
      meta.textContent = metaBits.join(' · ');
      var bt = bioText(p.bio);
      ui.mqText(bioB._mq, bt); bioB.classList.toggle('empty', !bt);
      bioB.onnav = function (dir) { if (dir === 'down') return cells[0] ? cells[0].card : true; if (dir === 'left' || dir === 'right') { N.rail.enter(); return true; } return true; };
      p.items.forEach(function (it, i) {
        var pseudo = { id: 'tm' + it.kind + it.id, title: { english: it.title }, image: { poster: { jpg: { medium: N.tmdb.img(it.pst, 'w342') } } } };
        var cell = ui.cell(pseudo), c = cell.card;
        cell.classList.add('pend'); c._tmItem = it; cell._personIdx = i;
        function activate() {
          if (!c._done) { c._want = true; return; }
          if (c._post30) N.go('details', { id: c._post30.id }); else N.toast(N.t('notOnSite'));
        }
        c.onclick = activate;
        c.onnav = function (dir) {
          return ui.gridNav(cells.map(function (x) { return x.card; }), i, 7, dir, function (edge) {
            if (edge === 'up') return !bioB.classList.contains('empty') ? bioB : true;
            if ((edge === 'left' || edge === 'right') && ui.step(edge) < 0) N.rail.enter();
            return true;
          });
        };
        c.onfocus2 = function () {
          box.reveal(c);
          var row = Math.floor(i / 7);
          for (var q = Math.max(0, (row - 1) * 7); q < Math.min(cells.length, (row + 3) * 7); q++) ui.load(cells[q].card);
        };
        cells.push(cell); grid.appendChild(cell); ui.load(c);
        c._resolve = N.tmdb.resolve(it, function () { return !dead; }).then(function (post) {
          if (dead) return;
          c._done = true; c._post30 = post; cell.classList.remove('pend'); cell.classList.toggle('na', !post);
          if (c._want) activate();
        });
      });
      if (p.bd) N.stage.show({ id: p.id, _bd: N.tmdb.img(p.bd, 'w1280'), _bdPref: true }, { immediate: true });
      focusCell((restore && restore.idx) || 0);
    }
    if (!N.tmdb.enabled() || !params.pid) errorView(root, new Error('tmdb unavailable'), function () { N.go('details', {}, { replace: true }); });
    else N.tmdb.person(params.pid, params.dept).then(function (p) { if (!dead) show(p); }).catch(function (e) {
      if (!dead) errorView(root, e, function () { N.go('person', params, { replace: true }); });
    });
    return {
      destroy: function () { dead = true; },
      focusState: function () { for (var i = 0; i < cells.length; i++) if (cells[i].card === N.nav.cur) return { idx: i }; return { idx: 0 }; }
    };
  };

  /* ================= Search ================= */
  var KB = {
    en: { cols: 7, keys: 'abcdefghijklmnopqrstuvwxyz0123456789'.split('') },
    fa: { cols: 8, keys: 'ابپتثجچحخدذرزژسشصضطظعغفقکگلمنوهی۰۱۲۳۴۵۶۷۸۹'.split('') }
  };
  // "Pride & Prejudice" and "pride and prejudice" become the same text; so do Arabic and Persian letters
  function nameKey(t) {
    t = String(t || '').toLowerCase(); if (t.normalize) t = t.normalize('NFD');
    return t.replace(/[\u0300-\u036f\u064b-\u065f'’`]/g, '').replace(/&/g, ' and ').replace(/[يى]/g, 'ی').replace(/ك/g, 'ک')
      .replace(/[۰-۹]/g, function (d) { return String(d.charCodeAt(0) - 1776); }).replace(/[^0-9a-z\u0620-\u06ff]+/g, ' ').trim();
  }
  // where the typed letters are in a name: 0 the whole name, 1 its start, 2 the start of a word, 3 inside a word, 4 several words in any order; -1 nowhere
  function nameRank(k, q) {
    var i = k.indexOf(q), ws;
    if (i === 0) return k === q ? 0 : 1;
    if (i > 0) { while (i > 0) { if (k.charAt(i - 1) === ' ') return 2; i = k.indexOf(q, i + 1); } return 3; }
    ws = q.split(' ');
    if (ws.length > 1 && ws.every(function (w) { return (' ' + k).indexOf(' ' + w) >= 0; })) return 4;
    return q.length > 3 && k.replace(/ /g, '').indexOf(q.replace(/ /g, '')) >= 0 ? 4 : -1; // "spiderman"
  }
  S.search = function (root, params, restore) {
    var dead = false, seq = 0, timer = null, q = (restore && restore.q) || '', kbLang = (restore && restore.kbLang) || (N.lang === 'fa' ? 'fa' : 'en'), swT = null, shown = null;
    root.classList.add('search');
    N.stage.dim(0.72);
    var panel = el('div', 'panel'); root.appendChild(panel);
    var field = el('div', 'qfield'), qt = el('span', 'qt'), ph = el('span', 'ph-t', N.t('searchPh')), caret = el('i', 'caret');
    field.appendChild(qt); field.appendChild(ph); field.appendChild(caret); panel.appendChild(field);
    var mic = key(ui.icon('mic'), 'qmic', function () { hid.value = q; N.nav.focus(hid); }), micBelow = null;
    panel.appendChild(mic);
    var phoneT = N.phone.button('qmic qphone'); if (phoneT) { panel.appendChild(phoneT); panel.classList.add('with-phone'); } // the code at once, beside the microphone
    var kb = el('div', 'kb ' + kbLang), grid = el('div', 'grid'), fn = el('div', 'fn');
    kb.appendChild(grid); kb.appendChild(fn); panel.appendChild(kb);
    panel.appendChild(el('div', 'kb-hint', N.t('kbHint')));
    var recent = key(N.t('recentSearch'), 'recent-search', openRecent);
    var under = el('div', 'under'), phoneB = N.phone.button(), askB = key(ui.icon('spark'), 'recent-search ask-key', function () { N.go('ask', {}); }); askB.appendChild(el('span', '', N.t('aiAsk')));
    under.appendChild(recent); if (N.config.without.indexOf('ai') < 0) under.appendChild(askB); if (phoneB) under.appendChild(phoneB); panel.appendChild(under);
    recent.style.display = recents().length ? '' : 'none';
    var sug = el('div', 'sug'), sugW = el('div', 'sug-w'), sugs = [], pool = null, inPool = {}, picking = null, listed = [], ranks = {}, hint = panel.querySelector('.kb-hint');
    sug.appendChild(sugW); panel.appendChild(sug);
    sugW.reveal = function (e) {
      sugW.style.transform = 'translateY(' + -Math.max(0, Math.min(e.offsetTop - 104, sugW.offsetHeight - sug.clientHeight)) + 'px)';
    };
    var hid = el('input'); hid.type = 'text'; hid.setAttribute('autocomplete', 'off'); hid.style.cssText = 'position:absolute;left:-2000px;top:0;width:10px;height:10px';
    root.appendChild(hid);

    var res = el('div', 'results'), rh = el('div', 'rh'), rw = el('div', 'rgrid-w'), rg = el('div', 'rgrid');
    var viewport = el('div', 'rgrid-viewport'), resultCards = [], keyboardMem = null;
    var RESULT_COLS = 5; // Must match .rgrid width / (.rgrid .gcell width + margin) in app.css.
    rw.appendChild(rg); viewport.appendChild(rw); res.appendChild(rh); res.appendChild(viewport); root.appendChild(res);
    rw.reveal = function (e) { ui.vscroll(rw, e._cell || e, 20); };

    function key(label, cls, fn2) {
      var k = el('button', 'key f fl' + (cls ? ' ' + cls : ''));
      if (typeof label === 'string') k.textContent = label; else k.appendChild(label);
      k.onclick = fn2; return k;
    }
    function layout() {
      grid.innerHTML = ''; fn.innerHTML = ''; kb.className = 'kb ' + kbLang;
      var L = KB[kbLang]; grid.style.width = (L.cols * 76) + 'px'; under.style.width = (L.cols * 76 - 8) + 'px'; grid.dir = kbLang === 'fa' ? 'rtl' : 'ltr';
      L.keys.forEach(function (c) { grid.appendChild(key(c, '', function () { type(c); })); });
      Array.prototype.forEach.call(grid.children, function (k, i) {
        k.onnav = function (dir) {
          // Keyboard order follows its own language, independently of the UI language.
          var mapped = dir;
          if ((kbLang === 'fa') !== N.isRtl() && (dir === 'left' || dir === 'right')) mapped = dir === 'left' ? 'right' : 'left';
          if (dir === 'up' && i < L.cols) { micBelow = k; return mic; }
          if (dir === 'down' && Math.floor(i / L.cols) === Math.floor((L.keys.length - 1) / L.cols)) return fn.firstChild;
          return ui.gridNav(Array.prototype.slice.call(grid.children), i, L.cols, mapped, function () { return panelEdge(dir, k); });
        };
      });
      var sp = key(N.t('space'), 'sp', function () { type(' '); });
      fn.appendChild(sp);
      fn.appendChild(key('⌫', '', function () { q = q.slice(0, -1); changed(); }));
      fn.appendChild(key(N.t('clearK'), '', function () { q = ''; changed(); }));
      var lk = key(kbLang === 'en' ? 'فا' : 'EN', '', function () { kbLang = kbLang === 'en' ? 'fa' : 'en'; layout(); N.nav.focus(fn.children[3], true); });
      fn.appendChild(lk);
      Array.prototype.forEach.call(fn.children, function (k, i) {
        k.onnav = function (dir) {
          if (dir === 'up') return grid.children[Math.max(0, L.keys.length - L.cols + i)];
          if (dir === 'down') return sugs[0] || (!q && (recents().length ? recent : askB)) || true;
          return fn.children[i + (dir === 'right' ? 1 : -1)] || panelEdge(dir, k);
        };
      });
      fn.style.width = (L.cols * 76) + 'px';
    }
    function panelEdge(dir, cur) {
      if (dir === 'left' || dir === 'right') {
        if (ui.step(dir) > 0) { keyboardMem = cur; return resultCards[0] || true; }
        N.rail.enter();
      }
      return true;
    }
    mic.onnav = function (dir) {
      if (dir === 'up') return true;
      if (dir === 'down') {
        if (micBelow && grid.contains(micBelow)) return micBelow;
        // Top-row key nearest the mic, which sits at the inline end of the panel.
        return grid.children[(kbLang === 'fa') !== N.isRtl() ? 0 : KB[kbLang].cols - 1];
      }
      if (phoneT && ui.step(dir) > 0) return phoneT;
      return panelEdge(dir, mic);
    };
    if (phoneT) phoneT.onnav = function (dir) { return dir === 'down' ? mic.onnav(dir) : (dir === 'left' || dir === 'right') && ui.step(dir) < 0 ? mic : panelEdge(dir, phoneT); };
    panel.onnav = function (dir, cur) {
      if (dir === 'down') return true;
      return panelEdge(dir, cur);
    };
    function recents() { return N.recent.list().slice(0, 8); }
    function remember(name) {
      var value = (name || q).trim(); if (value) N.recent.add(value);
    }
    var recentMenu = null;
    function closeRecent() {
      if (!recentMenu) return; N.nav.popScope(); root.removeChild(recentMenu); recentMenu = null; N.nav.focus(recent, true);
    }
    function openRecent() {
      if (recentMenu) return;
      var m = recentMenu = el('div', 'recent-menu'), title = el('div', 'recent-title', N.t('recentSearch'));
      m.appendChild(title);
      recents().forEach(function (value) {
        var b = key(value, 'recent-choice', function () { closeRecent(); q = value; changed(); clearTimeout(timer); run(); N.nav.focus(grid.firstChild, true); });
        m.appendChild(b);
      });
      m.appendChild(key(N.t('clearK'), 'recent-choice', function () { N.recent.clear(); closeRecent(); recent.style.display = 'none'; N.nav.focus(fn.firstChild, true); }));
      root.appendChild(m); N.nav.pushScope(m); N.nav.focus(m.querySelector('.f'), true);
    }
    recent.onnav = function (dir) { if (dir === 'up') return fn.firstChild; if (dir === 'down') return askB; return panelEdge(dir, recent); };
    askB.onnav = function (dir) { if (dir === 'up') return recents().length ? recent : fn.firstChild; if (dir === 'down') return phoneB || true; return panelEdge(dir, askB); };
    if (phoneB) phoneB.onnav = function (dir) { if (dir === 'up') return askB; if (dir === 'down') return true; return panelEdge(dir, phoneB); };
    /* Names under the keyboard: every known title with the typed letters anywhere in its name. Choosing one opens it. */
    function addName(p, c) {
      var t = c ? { english: c.t } : p.title || {}, id = c ? c.i : 'p' + p.id;
      if (inPool[id]) return; inPool[id] = 1;
      var im = p && p.score && p.score.imdb, y = parseInt(c ? c.y : p.info && p.info.year, 10) || 0;
      var names = [N.lang === 'fa' ? t.local : t.english, N.lang === 'fa' ? t.english : t.local].filter(function (x) { return x && typeof x === 'string'; }).map(function (x) {
        return x.replace(new RegExp('\\s*[(\\[]?\\b' + y + '[)\\]]?\\s*$'), '') || x; // the year is shown beside the name
      });
      pool.push({ p: p, c: c, names: names, keys: names.map(nameKey), y: y, w: c ? 4 : Math.log(1 + (Number(im && im.votes) || 0)) / Math.LN10 });
    }
    function addNames(ps) { if (pool) (ps || []).forEach(function (p) { if (p && p.id && p.title) addName(p); }); }
    function fillPool() {
      if (pool) return; pool = [];
      addNames(restore && restore.posts); addNames(shown && shown.posts); addNames(N.discover.posts());
      N.discover.films().forEach(function (c) { addName(null, c); });
      N.getHome().then(function (h) {
        if (dead) return;
        Object.keys(h || {}).forEach(function (k) { var v = h[k]; addNames(v && (v.posts || v) instanceof Array ? v.posts || v : []); });
        paintNames();
      }).catch(function () {});
    }
    function mark(name) {
      var s = el('span', 'sug-n'), raw = q.trim().toLowerCase(), low = name.toLowerCase(), i = low.length === name.length ? low.indexOf(raw) : -1;
      s.dir = 'auto';
      if (i < 0 || !raw) { s.textContent = name; return s; }
      s.appendChild(document.createTextNode(name.slice(0, i))); s.appendChild(el('b', '', name.slice(i, i + raw.length))); s.appendChild(document.createTextNode(name.slice(i + raw.length)));
      return s;
    }
    function paintNames() {
      var want = nameKey(q), hits = [], seen = {}, had = sugs.indexOf(N.nav.cur), old = had >= 0 ? sugs[had]._name : '';
      ranks = {};
      if (want) {
        fillPool();
        pool.forEach(function (x) {
          for (var i = 0; i < x.keys.length; i++) {
            var r = x.keys[i] ? nameRank(x.keys[i], want) : -1;
            if (r >= 0) { hits.push({ x: x, r: r, name: x.names[i], key: x.keys[i] }); return; }
          }
        });
        hits.sort(function (a, b) { return a.r - b.r || b.x.w - a.x.w; });
        hits.forEach(function (h) { if (h.x.p) ranks[h.x.p.id] = h.r; });
        // the same film from the bundled list is left out when 30nama's own entry is there
        hits.forEach(function (h) { if (h.x.p) seen[h.key + h.x.y] = 1; });
        hits = hits.filter(function (h) {
          if (h.x.p) return true;
          for (var d = -1; d <= 1; d++) if (seen[h.key + (h.x.y + d)]) return false;
          return (seen[h.key + h.x.y] = true);
        }).slice(0, 12);
      }
      listed = hits;
      // more than a name: what fits is found by asking. Below the names while it may still be one of them.
      var words = q.trim().split(/\s+/).length;
      if (N.ai.ready() && (words > 2 || (!hits.length && q.trim().length > 3))) hits = words > 2 && !(hits[0] && hits[0].r < 2) ? [{ ask: q.trim() }].concat(hits) : hits.concat({ ask: q.trim() });
      sugW.innerHTML = ''; sugs = hits.map(function (h) {
        var b = el('button', 'key sug-i f fl'); b._name = h.name || '';
        if (h.ask) { b.classList.add('sug-ask'); b.appendChild(ui.icon('spark')); b.appendChild(el('span', 'sug-n', N.t('aiAskFor').replace('%', h.ask))); b.onclick = function () { remember(); N.ai.ask(h.ask); N.go('ask', {}); }; }
        else {
        b.appendChild(mark(h.name)); if (h.x.y) b.appendChild(el('span', 'sug-y tab', String(h.x.y)));
        b.onclick = function () { pick(h, b); };
        }
        b.onnav = function (dir) {
          var i = sugs.indexOf(b);
          if (dir === 'up') return i ? sugs[i - 1] : fn.firstChild;
          if (dir === 'down') return sugs[i + 1] || true;
          return panelEdge(dir, b);
        };
        sugW.appendChild(b); return b;
      });
      sugW.style.transform = '';
      recent.style.display = recents().length ? '' : 'none'; under.style.display = hint.style.display = q ? 'none' : '';
      if (had >= 0) N.nav.focus(sugs.filter(function (b) { return b._name === old; })[0] || sugs[Math.min(had, sugs.length - 1)] || fn.firstChild);
    }
    function pick(h, b) {
      remember(h.name);
      if (h.x.p) { N.go('details', { id: h.x.p.id }); return; }
      if (picking) return; picking = h; b.classList.add('busy');
      function typed() { q = h.name; changed(); clearTimeout(timer); run(); N.nav.focus(grid.firstChild, true); } // not found under this exact name: search for it
      N.discover.lookup(h.x.c).then(function (p) {
        if (dead || picking !== h) return; picking = null;
        if (p) N.go('details', { id: p.id }); else typed();
      }, function () { if (!dead && picking === h) { picking = null; typed(); } });
    }
    function type(c) { if (q.length < 60) { q += c; changed(); } }
    var toResults = false; // from the phone: the results are wanted, so the remote starts there
    function changed() {
      seq++; toResults = false; picking = null; clearTimeout(swT); rg.classList.remove('sw');
      qt.textContent = q; ph.style.display = q ? 'none' : '';
      paintNames();
      clearTimeout(timer); timer = setTimeout(run, 400);
    }
    hid.oninput = function () { q = hid.value; changed(); };
    hid.onenter = function () { hid.blur(); N.nav.focus(mic, true); clearTimeout(timer); run(); };
    // physical keyboard (desktop testing / USB keyboards)
    function onKeyDown(e) {
      if (document.activeElement === hid || e.ctrlKey || e.altKey || e.metaKey || !e.key || e.key.length !== 1) return;
      if (N.player.open || N.rail.open || recentMenu || document.querySelector('.modal')) return;
      type(e.key.toLowerCase());
    }
    document.addEventListener('keydown', onKeyDown);
    var sWin = deferWin(function (i) {
      var lo = Math.max(0, i - 4), hi = Math.min(rg.children.length, i + 12);
      for (var k = lo; k < hi; k++) { var cc = rg.children[k].card; if (cc) ui.load(cc); }
    });

    function addResult(p, i) {
      var cell = ui.cell(p); if (i < 12) { cell.classList.add('fadein'); cell.style.animationDelay = (i * 15) + 'ms'; }
      cell.card.onclick = function () { remember(); N.go('details', { id: p.id }); };
      resultCards.push(cell.card);
      cell.card.onnav = function (dir) {
        return ui.gridNav(resultCards, i, RESULT_COLS, dir, function (edge) {
          if (edge === 'left' || edge === 'right') {
            if (ui.step(edge) < 0) return keyboardMem && root.contains(keyboardMem) ? keyboardMem : grid.firstChild;
          }
          return true;
        });
      };
      cell.card.onfocus2 = function () {
        N.prefetch.focus(p); sWin.run(i);
        if (i >= resultCards.length - 2 * RESULT_COLS) more();
      };
      rg.appendChild(cell);
    }
    // the next page of results, asked for shortly before the last rows are reached
    function more() {
      var s = shown; if (!s || !s.q || s.busy || s.page >= s.pages) return; s.busy = true;
      N.api.cached('search', { query: s.q, streamonly: 0, page: s.page + 1 }, N.api.P.search).then(function (r) {
        s.busy = false; if (dead || shown !== s) return;
        s.page++; var have = {}; s.posts.forEach(function (p) { have[p.id] = 1; });
        var fresh = ((r && r.posts) || []).filter(function (p) { return !have[p.id]; });
        fresh.forEach(function (p) { s.posts.push(p); addResult(p, resultCards.length); });
        addNames(fresh);
        var at = resultCards.indexOf(N.nav.cur); if (at >= 0) sWin.run(at);
        if (at >= resultCards.length - 2 * RESULT_COLS) more();
      }).catch(function () { s.busy = false; });
    }
    // "posts" with "extra" put in by how well the name fits, each title once
    function placed(posts, extra) {
      var out = posts.slice(), have = {}, rank = function (p) { return ranks[p.id] === undefined ? 9 : ranks[p.id]; };
      out.forEach(function (p) { have[p.id] = 1; });
      extra.forEach(function (p) {
        if (!p || have[p.id]) return; have[p.id] = 1;
        var i = 0; while (i < out.length && rank(out[i]) <= rank(p)) i++;
        out.splice(i, 0, p);
      });
      return out;
    }
    function results(posts, term, page, pages) { show(posts, N.t('topResults'), ''); shown.q = term; shown.page = page; shown.pages = pages; }
    function show(posts, header, msg, focusIdx) {
      shown = { posts: posts, header: header, msg: msg, q: '', page: 1, pages: 1 };
      clearTimeout(swT); rg.classList.add('sw');
      swT = setTimeout(function () {
        if (dead) return;
        var restoreIndex = focusIdx >= 0 ? focusIdx : resultCards.indexOf(N.nav.cur);
        rg.innerHTML = ''; resultCards = []; rh.textContent = header;
        if (msg) { var m = el('div', 'nores', msg); m.style.flexBasis = '100%'; m.style.position = 'relative'; m.style.top = '0'; m.style.marginBottom = '24px'; rg.appendChild(m); }
        shown.posts.forEach(addResult);
        for (var k = 0; k < rg.children.length && k < 12; k++) if (rg.children[k].card) ui.load(rg.children[k].card);
        rw.style.transition = 'none'; rw._ty = null; rw.style.transform = ''; void rw.offsetWidth; rw.style.transition = '';
        rg.classList.remove('sw');
        if (toResults && shown.q && !N.nav.scopes.length && !N.rail.open) { toResults = false; N.nav.focus(resultCards[0]); return; }
        if (restoreIndex >= 0) instant(root, function () { N.nav.focus(resultCards[Math.min(restoreIndex, resultCards.length - 1)] || grid.firstChild); });
      }, 120);
    }
    function popular(msg, generation) {
      var my = generation === undefined ? seq : generation;
      N.getHome().then(function (h) { if (dead || my !== seq) return; var ps = (h.suggested && h.suggested.posts) || (h.movies && h.movies.posts) || []; show(ps.filter(function (p) { return !N.taste.hidden(p); }).slice(0, 15), N.t('popularNow'), msg); }).catch(function () {});
    }
    function run() {
      var qq = q.trim(); var my = ++seq;
      if (!qq) { popular('', my); return; }
      N.api.cached('search', { query: qq, streamonly: 0, page: 1 }, N.api.P.search).then(function (r) {
        if (dead || my !== seq) return;
        var posts = r.posts || [], pages = Number(r.pages) || 1;
        addNames(posts); paintNames();
        // a name listed under the keyboard has its picture here too, also when 30nama has it on a later page
        posts = placed(posts, listed.map(function (h) { return h.x.p; }));
        if (posts.length) results(posts, qq, 1, pages); else popular(N.t('nothingFor') + ' “' + qq + '”', my);
        // names from the bundled lists have no picture yet: ask 30nama for the best few
        var ask = listed.filter(function (h) { return !h.x.p && h.r < 3; }).slice(0, 6);
        if (ask.length) Promise.all(ask.map(function (h) { return N.discover.lookup(h.x.c).catch(function () { return null; }); })).then(function (found) {
          found = found.filter(Boolean); if (dead || my !== seq || !found.length) return;
          addNames(found); paintNames();
          var s = shown && shown.q === qq ? shown : null, all = placed(s ? s.posts : [], found);
          if (s && all.length === s.posts.length) return;
          if (!s || resultCards.indexOf(N.nav.cur) < 0) { results(all, qq, s ? s.page : 1, s ? s.pages : pages); return; }
          // the viewer is among the pictures: nothing there may move, so the new ones go last
          all.filter(function (p) { return s.posts.indexOf(p) < 0; }).forEach(function (p) { s.posts.push(p); addResult(p, resultCards.length); });
        });
      }).catch(function (e) { if (!dead && my === seq) popular(N.t('error') + '. ' + N.t('tryAgain'), my); });
    }
    var phoneOff = N.phone.field({
      id: 'search', label: N.t('phoneSearch'), action: N.t('phoneShow'), max: 60,
      get: function () { return q; },
      set: function (v) { if (recentMenu) closeRecent(); q = v.slice(0, 60); changed(); },
      done: function () { clearTimeout(timer); toResults = true; run(); },
      list: function () { return { q: q, posts: q && shown && shown.q ? shown.posts : [] }; }
    });
    layout();
    qt.textContent = q; ph.style.display = q ? 'none' : '';
    if (restore && restore.posts) { show(restore.posts, restore.header, restore.msg, restore.idx); shown.q = restore.rq || ''; shown.page = restore.page || 1; shown.pages = restore.pages || 1; }
    else popular('');
    if (q) paintNames();
    N.nav.focus(restore && restore.name && sugs.filter(function (b) { return b._name === restore.name; })[0] || grid.firstChild);
    return {
      back: function () { if (recentMenu) { closeRecent(); return true; } return false; },
      destroy: function () { phoneOff(); if (recentMenu) closeRecent(); dead = true; clearTimeout(timer); clearTimeout(swT); sWin.off(); document.removeEventListener('keydown', onKeyDown); },
      focusState: function () {
        return {
          q: q, kbLang: kbLang,
          posts: shown && shown.posts, header: shown && shown.header, msg: shown && shown.msg, rq: shown && shown.q, page: shown && shown.page, pages: shown && shown.pages,
          idx: resultCards.indexOf(N.nav.cur), name: sugs.indexOf(N.nav.cur) >= 0 ? N.nav.cur._name : ''
        };
      }
    };
  };

  /* ================= Archive ================= */
  S.archive = function (root, params, restore) {
    if (params && params.slug) return archiveList(root, params, restore);
    var dead = false, tWin = null;
    root.classList.add('archive'); N.stage.dim(0.72);
    var box = el('div', 'arch'); root.appendChild(box);
    box.reveal = function (e) { var ty = ui.vscroll(box, e, 260); box.classList.toggle('scrolled', ty < 0); };
    var sk = el('div', 'msg', N.t('loading')); sk.style.cssText = 'position:absolute;top:300px;left:184px'; root.appendChild(sk);
    function show(m) {
      if (dead) return; root.removeChild(sk);
      box.appendChild(el('div', 'ah head', N.t('browse')));
      var cats = el('div', 'cats'); box.appendChild(cats);
      var kinds = (m.categories || []).slice(); if (!kinds.some(function (c) { return c.slug === 'anime'; })) kinds.push({ slug: 'anime', name: N.t('anime') }); // not in the side menu
      kinds.forEach(function (c) { cats.appendChild(ui.pill(c.name, function () { N.go('archive', { slug: c.slug, name: c.name }); }, false)); });
      [['streamingServices', N.catalogue.services], ['studios', N.catalogue.studios]].forEach(function (x) {
        if (!x[1].length) return; // the car site has no list of services
        box.appendChild(el('div', 'sec-h', N.t(x[0])));
        var g = el('div', 'cats more'); box.appendChild(g);
        x[1].forEach(function (s) { g.appendChild(ui.pill(N.discover.shelfName(s.id), function () { N.go('shelf', { id: s.id }); }, false)); });
      });
      [['awards', N.discover.ceremonies().map(function (c) { return [c.name, { id: c.awards[0].id }]; })], ['awardYears', N.discover.awardYears().map(function (y) { return [String(y), { year: y }]; })]].forEach(function (x) {
        box.appendChild(el('div', 'sec-h', N.t(x[0])));
        var g = el('div', 'cats more'); box.appendChild(g);
        x[1].forEach(function (s) { g.appendChild(ui.pill(s[0], function () { N.go('award', s[1]); }, false)); });
      });
      box.appendChild(el('div', 'sec-h', N.t('genres')));
      var tiles = el('div', 'tiles'); box.appendChild(tiles);
      var all = [];
      tWin = deferWin(function (i) { for (var k = Math.max(0, i - 4); k < Math.min(all.length, i + 12); k++) ui.load(all[k]); });
      (m.genres || []).forEach(function (g, i) {
        var im = g.image || {}, u = (im.webp && (im.webp.full || im.webp.thumb)) || (im.jpg && (im.jpg.full || im.jpg.thumb)) || '';
        var c = ui.card({ id: g.id, title: { english: g.name } }, 'tile', { image: u, name: g.name, count: g.count });
        c.onclick = function () { N.go('archive', { slug: g.slug, name: g.name }); };
        if (N.taste.genreHidden(g.slug)) { c.classList.add('hid'); var hn = el('div', 'hid-n'); hn.appendChild(ui.icon('hide')); hn.appendChild(el('span', '', N.t('hidShort'))); c.appendChild(hn); }
        c.onfocus2 = function () { tWin.run(i); };
        tiles.appendChild(c); all.push(c); if (i < 8) ui.load(c);
      });
      var back = restore && box.querySelectorAll('.pill,.card')[restore.at];
      if (back) instant(root, function () { N.nav.focus(back); }); else N.nav.focus(cats.firstChild, true);
    }
    N.api.cached('menu', {}, N.api.P.menu).then(show).catch(function (e) { if (!dead) errorView(root, e, function () { N.go('archive', {}, { replace: true }); }); });
    return {
      destroy: function () { dead = true; if (tWin) tWin.off(); },
      focusState: function () { return { at: [].indexOf.call(box.querySelectorAll('.pill,.card'), N.nav.cur) }; }
    };
  };

  var SORTS = [['date', 'newest'], ['favorite', 'popular'], ['update', 'updated']];
  function AND() { return N.lang === 'fa' ? '، ' : ', '; }
  function pagedGrid(root, o, restore) {
    var dead = false, page = 1, pages = 1, loading = false, total = 0, goal = 0, cells = [], skels = [], tab = (restore && restore.tab) || o.tabs[0][0], pick = (restore && restore.pick) || o.pick, picks = null, notes = {}, wantIdx = restore && restore.idx || 0, restoring = !!(restore && restore.idx > 0), gen = 0, COLS = 7;
    root.classList.add('archive', 'gridpage'); N.stage.dim(0.72);
    var box = el('div', 'arch'); root.appendChild(box);
    var head = el('div', 'head ah'); head.textContent = o.title(); var cnt = el('small', 'tab', ''); head.appendChild(cnt); box.appendChild(head);
    var sorts = el('div', 'sorts head'); box.appendChild(sorts);
    var grid = el('div', 'ggrid'); box.appendChild(grid);
    if (o.picks) {
      picks = el('div', 'cats picks head'); box.insertBefore(picks, sorts);
      o.picks.forEach(function (x) { var p = ui.pill(x[1], function () { if (pick === x[0]) return; pick = x[0]; if (one()) tab = o.tabs[0][0]; paint(); reset(); }, pick === x[0]); p._k = x[0]; picks.appendChild(p); });
      grid.style.top = (picks.offsetTop + picks.offsetHeight + 24) + 'px';
    }
    box.reveal = function (e) { var ty = ui.vscroll(box, e._cell || e, 260); box.classList.toggle('scrolled', ty < 0); };
    o.tabs.forEach(function (s) {
      var p = ui.pill(N.t(s[1]), function () { if (tab === s[0]) return; tab = s[0]; paint(); reset(); }, tab === s[0]); p._k = s[0]; sorts.appendChild(p);
      p.onnav = function (dir) { if (dir === 'down') return picks ? cur(picks, pick) : cells[0] ? cells[0].card : true; if (dir === 'up') return true; return false; };
    });
    if (o.extra) { var xp = ui.pill(o.extra[0], o.extra[1], false); xp.onnav = sorts.firstChild.onnav; sorts.appendChild(xp); }
    var gWin = deferWin(function (row) { for (var k = Math.max(0, (row - 1) * COLS); k < Math.min(cells.length, (row + 3) * COLS); k++) ui.load(cells[k].card); });
    function cur(row, k) { for (var i = 0; i < row.children.length; i++) if (row.children[i]._k === k) return row.children[i]; return row.firstChild; }
    function one() { return o.one && o.one(pick); } // this pick has only the first tab
    function paint() {
      for (var i = 0; i < sorts.children.length; i++) { sorts.children[i].classList.toggle('cur', sorts.children[i]._k === tab); sorts.children[i].style.display = i && one() ? 'none' : ''; }
      for (i = 0; picks && i < picks.children.length; i++) picks.children[i].classList.toggle('cur', picks.children[i]._k === pick);
    }
    function addSkels(n) { for (var i = 0; i < n; i++) { var c = el('div', 'gcell'); c.appendChild(ui.skelCard('grid')); skels.push(c); grid.appendChild(c); } }
    function clearSkels() { skels.forEach(function (s) { if (s.parentNode) s.parentNode.removeChild(s); }); skels = []; }
    function reset() {
      gen++; loading = false; page = 1; pages = 1; cells = []; notes = {}; grid.innerHTML = ''; skels = []; box.style.transition = 'none'; box._ty = null; box.style.transform = ''; void box.offsetWidth; box.style.transition = ''; box.classList.remove('scrolled');
      wantIdx = 0; restoring = false; goal = 0; load();
    }
    function make(p, idx, note) {
      var cell = ui.cell(p, { own: o.own }), c = cell.card;
      if (note) { notes[p.id] = el('div', 'gn', note); cell.classList.add('noted'); cell.appendChild(notes[p.id]); }
      c.onclick = function () {
        if (p.absent) N.toast(N.t('absentT').replace('%', N.title(p)));
        else if (p.coming) { p.open = true; N.toast(N.t('loading')); settle(p, idx); } // opens as soon as 30nama has answered
        else N.go('details', { id: p.id });
      };
      c.onnav = function (dir) {
        return ui.gridNav(cells.map(function (it) { return it.card; }), idx, COLS, dir, function (edge) {
          if (edge === 'up') return picks ? cur(picks, pick) : sorts.firstChild;
          if ((edge === 'left' || edge === 'right') && ui.step(edge) < 0) N.rail.enter();
          return true;
        });
      };
      c.onfocus2 = function () {
        if (!p.absent && !p.coming) N.prefetch.focus(p);
        var row = Math.floor(idx / COLS), rows = Math.ceil(cells.length / COLS);
        gWin.run(row);
        if (row >= rows - 2 && page < pages && !loading) { page++; load(); }
      };
      return cell;
    }
    // A listed title shows at once by its known name and poster; 30nama's own takes its place when it is found.
    function settle(p, idx) {
      if (p.busy) return; p.busy = true;
      var my = gen, old = cells[idx].card;
      p.coming().then(function (q) {
        if (dead || my !== gen) return;
        var on = N.nav.cur === old, open = p.open && on;
        if (open && !q.absent) { N.go('details', { id: q.id }); return; }
        function swap() {
          if (dead || my !== gen) return;
          var was = notes[p.id], cell = make(q, idx, was && was.textContent); delete notes[p.id];
          var here = N.nav.cur === old;
          grid.replaceChild(cell, cells[idx]); cells[idx] = cell;
          if (old._on) ui.load(cell.card);
          if (here) instant(root, function () { N.nav.focus(cell.card, true); });
        }
        var src = old._on && !q.absent && ui.posterUrl(q); if (!src) { swap(); return; }
        var im = new Image(); im.onload = im.onerror = swap; im.src = src; // the poster first, so that the cards do not blink
      }, function (e) { p.busy = false; if (!dead && my === gen && p.open) { p.open = false; N.toast(N.t('tryAgain')); } });
    }
    function load() {
      if (loading) return; loading = true; if (o.fill && goal <= cells.length) goal = cells.length + o.fill;
      var my = gen; if (!(o.hot && o.hot(tab, page))) addSkels(cells.length ? 7 : 14); // cached pages draw without a skeleton flash
      o.fetch(tab, page, pick).then(function (r) {
        if (dead || my !== gen) return;
        loading = false; clearSkels();
        var first = cells.length === 0;
        total = r.total === undefined ? total : r.total; pages = r.pages || 1; cnt.textContent = total ? Number(total).toLocaleString('en-US') + ' ' + N.t('results') : '';
        (r.posts || []).forEach(function (p) {
          if (!o.own && N.taste.titleHidden(p.id)) return;
          var note = r.notes && r.notes[p.id], had = notes[p.id];
          if (had) { if (note) had.textContent += AND() + note.join(AND()); return; } // the same title again, for somebody else
          var idx = cells.length, cell = make(p, idx, note && note.join(AND()));
          cells.push(cell); grid.appendChild(cell);
          if (p.coming) settle(p, idx);
        });
        if (first && !cells.length && o.empty && page >= pages) {
          var empty = el('div', 'list-empty'); empty.appendChild(el('div', 'm', N.t(o.empty[tab])));
          if (!o.noHint && tab !== 'history' && tab !== 'watched') empty.appendChild(el('div', 'hint', N.t('emptyHint'))); grid.appendChild(empty);
        }
        for (var k = 0; k < Math.min(cells.length, 3 * COLS); k++) ui.load(cells[k].card);
        if (first && !restoring) N.nav.focus(cells[0] ? cells[0].card : sorts.firstChild, true);
        if (restoring) {
          if (wantIdx < cells.length) { restoring = false; instant(root, function () { N.nav.focus(cells[wantIdx].card); }); }
          else if (page < pages) { page++; load(); } else { restoring = false; N.nav.focus(cells[0] ? cells[0].card : sorts.firstChild, true); }
        }
        if (!loading && cells.length < goal && page < pages) { page++; load(); } // a list that comes in small parts
      }).catch(function (e) { if (!dead && my === gen) { loading = false; clearSkels(); if (cells.length) page--; else errorView(root, e, function () { o.retry(); }); } }); // the same part is asked again on moving on
    }
    paint(); load();
    return {
      destroy: function () { dead = true; gWin.off(); },
      focusState: function () { for (var i = 0; i < cells.length; i++) if (cells[i].card === N.nav.cur) return { idx: i, tab: tab, pick: pick }; return { tab: tab, pick: pick }; }
    };
  }
  function archiveList(root, params, restore) {
    function arch(sort, page) { return { slugs: params.slug, streamonly: 1, page: page, orderby: sort, order: 'desc' }; }
    return pagedGrid(root, {
      title: function () { return (params.name || params.slug) + (N.taste.genreHidden(params.slug) ? ' · ' + N.t('hidShort') : ''); },
      tabs: SORTS,
      fetch: function (sort, page) { return N.api.cached('archive', arch(sort, page), N.api.P.list); },
      hot: function (sort, page) { return N.api.fresh('archive', arch(sort, page), N.api.P.list); },
      retry: function () { N.go('archive', params, { replace: true }); }
    }, restore && { idx: restore.idx, tab: restore.sort });
  }

  // one streaming service or studio
  S.shelf = function (root, params, restore) {
    return pagedGrid(root, {
      title: function () { return N.discover.shelfName(params.id); },
      tabs: N.discover.isStudio(params.id) ? [['movie', 'movies']] : [['series', 'series'], ['movie', 'movies']],
      fetch: function (k, page) { return N.discover.shelf(params.id, k, page); },
      hot: function (k, page) { return N.discover.shelfHot(params.id, k, page); }, fill: 28,
      empty: { movie: 'nothingFound', series: 'nothingFound' }, noHint: true, retry: function () { N.go('shelf', params, { replace: true }); }
    }, restore);
  };

  // one award, or one year across all awards
  S.award = function (root, params, restore) {
    var a = params.id && N.discover.award(params.id), both = !a || N.discover.hasNominees(a), c = a && N.discover.ceremony(a);
    return pagedGrid(root, {
      title: function () { return a ? N.discover.awardName(c) : N.t('nomineesOf').replace('%', params.year); },
      tabs: both ? (a ? [['winners', 'winners'], ['nominees', 'nominees']] : [['nominees', 'nominees'], ['winners', 'winners']]) : [['winners', 'winners']],
      picks: a && N.catalogue.awards.filter(function (x) { return x['in'] === c.id; }).map(function (x) { return [x.id, N.discover.category(x)]; }), pick: params.id, fill: 21,
      one: function (id) { return !!a && !N.discover.hasNominees(N.discover.award(id)); },
      fetch: function (k, page, id) { return N.discover.awardPage(a ? { id: id } : params, k, page); }, hot: function () { return true; },
      empty: { winners: 'nothingFound', nominees: 'nothingFound' }, noHint: true, retry: function () { N.go('award', params, { replace: true }); }
    }, restore);
  };

  S.mylist = function (root, params, restore) {
    if (!N.isLoggedIn()) {
      root.classList.add('archive'); N.stage.dim(0.72);
      var m = el('div', 'center-msg'), text = el('div', 'm', N.t('listLogin'));
      var signIn = ui.btn(N.t('signIn'), function () { N.go('login', {}, { reset: true }); }, 'primary');
      m.appendChild(text); m.appendChild(signIn); root.appendChild(m); N.nav.focus(signIn, true);
      return {};
    }
    return pagedGrid(root, {
      title: function () { return N.t('mylist'); }, own: true,
      tabs: [['watchlist', 'watchlist'], ['favorite', 'favorites'], ['watched', 'watchAgain'], ['history', 'history']],
      empty: { watchlist: 'emptyWatch', favorite: 'emptyFav', watched: 'emptyWatched', history: 'emptyHistory' },
      fetch: function (group, page) {
        if (group === 'watched') { var ps = N.taste.again(); return Promise.resolve({ posts: ps.slice((page - 1) * 21, page * 21), total: ps.length, pages: Math.max(1, Math.ceil(ps.length / 21)) }); }
        return group === 'history' ? Promise.resolve(N.progress.history(page)) : N.lib.list(group, page);
      },
      hot: function (group, page) { return group === 'history' || group === 'watched' || !!N.profiles.id || N.api.fresh('user_list', N.lib.listParams(group, page), N.api.P.list); },
      retry: function () { N.go('mylist', {}, { replace: true }); },
    }, restore);
  };

  /* ================= Profiles: who is watching? ================= */
  // params.first: the app just opened or somebody just signed in, so there is no page to go back to
  S.profiles = function (root, params, restore) {
    var P = N.profiles, manage = !!(restore && restore.manage);
    root.classList.add('who'); N.stage.dim(0.86); N.splashReady();
    var title = el('div', 'h-xl', ''), row = el('div', 'who-row'), note = el('div', 'who-note', N.t('profilesNote')); root.appendChild(title); root.appendChild(row);
    var man = ui.btn('', function () { manage = !manage; draw(); N.nav.focus(manage ? row.firstChild : man, true); }, ''); root.appendChild(man); root.appendChild(note);
    function pick(id) { P.use(id); N.rail.build(); N.go('home', {}, { reset: true }); }
    function edit(id) { N.go('profile', { id: id }); }
    function tile(face, name, fn, id) {
      var b = el('button', 'who-p f'); b.appendChild(face); b.appendChild(el('div', 'nm', name)); b.onclick = fn; b._id = id; row.appendChild(b); return b;
    }
    function draw() {
      var all = P.all(); row.innerHTML = '';
      title.textContent = N.t(manage ? 'editProfiles' : 'who'); man.lastChild.textContent = N.t(manage ? 'tasteDone' : 'editProfiles');
      all.forEach(function (p) {
        var a = ui.avatar(p), b; if (manage) a.classList.add('ed');
        b = tile(a, p.name, function () { if (manage) edit(p.id); else pick(p.id); }, p.id); b.onlong = function () { edit(p.id); };
      });
      if (all.length < P.MAX) { var plus = el('div', 'av plus'); plus.appendChild(ui.icon('plus')); tile(plus, N.t('addProfile'), function () { N.go('profile', {}); }, null); }
    }
    draw();
    var want = restore ? restore.id : P.id, at = row.firstChild;
    if (want === null) at = row.children[P.all().length - 1]; // back from making a profile: the new one
    else Array.prototype.forEach.call(row.children, function (b) { if (b._id === want) at = b; });
    N.nav.focus(at, true);
    N.getHome().catch(function () {}); // ready by the time somebody is chosen
    return {
      back: function () {
        if (manage) { manage = false; draw(); N.nav.focus(row.firstChild, true); return true; }
        if (params.first) { N.confirmExit(); return true; }
        return false;
      },
      focusState: function () { return { manage: manage, id: N.nav.cur ? N.nav.cur._id : '' }; }
    };
  };
  // params.id: the profile to change ('' is the account's own); without it a new one is made
  S.profile = function (root, params) {
    var P = N.profiles, isNew = params.id === undefined, p = (!isNew && P.find(params.id)) || { name: '', color: P.freeColor() };
    var name = p.name, color = p.color, lang = N.lang === 'fa' ? 'fa' : 'en';
    root.classList.add('pedit'); N.stage.dim(0.86);
    var panel = el('div', 'panel'), field = el('div', 'qfield'), qt = el('span', 'qt'), ph = el('span', 'ph-t', N.t('profileName')); panel.appendChild(field);
    field.appendChild(qt); field.appendChild(ph); field.appendChild(el('i', 'caret'));
    var kb = el('div', 'kb'), grid = el('div', 'grid'), fn = el('div', 'fn'); kb.appendChild(grid); kb.appendChild(fn); panel.appendChild(kb); root.appendChild(panel);
    var hid = el('input'); hid.type = 'text'; hid.setAttribute('autocomplete', 'off'); hid.style.cssText = 'position:absolute;left:-2000px;top:0;width:10px;height:10px'; root.appendChild(hid);
    var side = el('div', 'side'), face = el('div', 'face'), cols = el('div', 'cols'), acts = el('div', 'who-acts');
    side.appendChild(el('div', 'h-xl', N.t(isNew ? 'newProfile' : 'editProfile'))); side.appendChild(face); side.appendChild(cols); side.appendChild(acts);
    side.appendChild(el('div', 'who-note', N.t(params.id === '' ? 'mainNote' : 'extraNote'))); root.appendChild(side);
    function paint() {
      qt.textContent = name; ph.style.display = name ? 'none' : ''; face.innerHTML = ''; face.appendChild(ui.avatar({ name: name.trim(), color: color }));
      Array.prototype.forEach.call(cols.children, function (c) { c.classList.toggle('cur', c._c === color); });
    }
    function edit(v) { name = Array.from(v.replace(/^\s+/, '')).slice(0, 20).join(''); paint(); }
    function key(label, cls, f) { var k = el('button', 'key f fl' + (cls ? ' ' + cls : '')); if (typeof label === 'string') k.textContent = label; else k.appendChild(label); k.onclick = f; return k; }
    function layout() {
      grid.innerHTML = ''; fn.innerHTML = ''; kb.className = 'kb ' + lang;
      var L = KB[lang]; grid.style.width = fn.style.width = (L.cols * 76) + 'px'; if (phoneB) phoneB.style.width = (L.cols * 76 - 8) + 'px'; grid.dir = lang === 'fa' ? 'rtl' : 'ltr';
      L.keys.forEach(function (c) { grid.appendChild(key(c, '', function () { edit(name + (!name || / $/.test(name) ? c.toUpperCase() : c)); })); });
      fn.appendChild(key(N.t('space'), 'sp', function () { edit(name + ' '); }));
      fn.appendChild(key('⌫', '', function () { edit(Array.from(name).slice(0, -1).join('')); }));
      fn.appendChild(key(ui.icon('kbd'), '', function () { hid.value = name; N.nav.focus(hid); }));
      fn.appendChild(key(lang === 'en' ? 'فا' : 'EN', '', function () { lang = lang === 'en' ? 'fa' : 'en'; layout(); N.nav.focus(fn.lastChild, true); }));
    }
    hid.oninput = function () { edit(hid.value); };
    hid.onenter = function () { hid.blur(); N.nav.focus(saveB, true); };
    hid.onback = function () { hid.blur(); N.nav.focus(grid.firstChild, true); return true; };
    P.COLORS.forEach(function (c) { var b = el('button', 'col f'); b._c = c; b.style.background = c; b.onclick = function () { color = c; paint(); }; cols.appendChild(b); });
    var saveB = ui.btn(N.t('save'), function () {
      var n = name.trim(); if (!n) { N.toast(N.t('needName')); return; }
      P.save(params.id, n, color); N.rail.build(); N.onBack();
    }, 'primary'); acts.appendChild(saveB);
    if (params.id) acts.appendChild(ui.btn(N.t('delProfile'), function () {
      N.confirm({ title: N.t('delProfileT').replace('%', function () { return p.name; }), body: N.t('delProfileB'), ok: N.t('delProfile'), danger: true, onOk: function () { P.remove(params.id); N.rail.build(); N.onBack(); } });
    }, 'danger'));
    var phoneB = N.phone.button('alone'); if (phoneB) panel.appendChild(phoneB);
    var phoneOff = N.phone.field({ id: 'name', label: N.t('profileName'), action: N.t('phoneDone'), max: 20, get: function () { return name; }, set: edit, done: function () { N.nav.focus(saveB, true); } });
    layout(); paint(); N.nav.focus(isNew ? grid.firstChild : saveB, true);
    return { destroy: phoneOff, back: function () { return !!(N.nav.cur && N.nav.cur.onback && N.nav.cur.onback()); } };
  };

  /* ================= Taste picker: choose at least three titles ================= */
  S.taste = function (root) {
    var dead = false, picked = [], cells = [], COLS = 7;
    root.classList.add('archive', 'gridpage', 'taste'); N.stage.dim(0.78);
    var box = el('div', 'arch'); root.appendChild(box);
    var head = el('div', 'head ah', N.t('tasteTitle')), cnt = el('small', 'tab', '0/3'); head.appendChild(cnt); box.appendChild(head);
    box.appendChild(el('div', 'head tb', N.t('tasteBody')));
    var acts = el('div', 'sorts head'); box.appendChild(acts);
    N.taste.finish([]); // shown once: leaving with Back also counts as an answer
    function leave(ps) { N.taste.finish(ps); N.onBack(); }
    var doneB = ui.pill(N.t('tasteDone'), function () { if (picked.length >= 3) leave(picked); }, false), skipB = ui.pill(N.t('tasteSkip'), function () { leave([]); }, false);
    acts.appendChild(doneB); acts.appendChild(skipB);
    [doneB, skipB].forEach(function (b) { b.onnav = function (dir) { if (dir === 'down') return cells[0] ? cells[0].card : true; return dir === 'up'; }; });
    var grid = el('div', 'ggrid'); box.appendChild(grid);
    box.reveal = function (e) { var ty = ui.vscroll(box, e._cell || e, 300); box.classList.toggle('scrolled', ty < 0); };
    function paint() { cnt.textContent = picked.length < 3 ? picked.length + '/3' : String(picked.length); doneB.style.opacity = picked.length < 3 ? 0.45 : 1; doneB.classList.toggle('cur', picked.length >= 3); }
    function addCells(ps) {
      ps.forEach(function (p) {
        if (cells.some(function (c) { return c._id === p.id; })) return;
        var cell = ui.cell(p), idx = cells.length, c = cell.card, tick = el('div', 'pk'); cell._id = p.id;
        tick.appendChild(ui.icon('check')); c.appendChild(tick); c.appendChild(el('div', 'sp'));
        c.onclick = function () {
          var at = -1; picked.forEach(function (x, i) { if (x.id === p.id) at = i; });
          if (at >= 0) picked.splice(at, 1); else picked.push(p);
          c.classList.toggle('picked', at < 0); paint();
        };
        c.onnav = function (dir) {
          return ui.gridNav(cells.map(function (it) { return it.card; }), idx, COLS, dir, function (edge) {
            if (edge === 'up') return picked.length >= 3 ? doneB : skipB; // Done is one press up once three are chosen
            return true;
          });
        };
        cells.push(cell); grid.appendChild(cell); ui.load(c);
      });
    }
    // a mix of kinds, so the answer says something about each of them
    var lists = [], qs = [[{ type: 'movie', score: 7.5 }, 21], [{ type: 'series', score: 7.5 }, 21], [{ type: 'anime', score: 8 }, 7]], failed = null;
    paint(); N.nav.focus(skipB, true);
    for (var s = 0; s < 14; s++) { var sc = el('div', 'gcell'), sk = ui.skelCard('grid'); sk.classList.add('ld'); sk.appendChild(el('div', 'sp')); sc.appendChild(sk); grid.appendChild(sc); }
    qs.reduce(function (pr, q) {
      return pr.then(function () { return dead ? null : N.discover.query(q[0], 1).then(function (ps) { lists.push(ps.filter(function (p) { return !N.taste.hidden(p); }).slice(0, q[1])); }, function (e) { failed = e; }); });
    }, Promise.resolve()).then(function () {
      if (dead) return; var mix = []; grid.innerHTML = '';
      for (var i = 0; i < 21; i++) lists.forEach(function (l) { if (l[i]) mix.push(l[i]); });
      if (!mix.length) { errorView(root, failed || new Error('empty'), function () { N.go('taste', {}, { replace: true }); }); return; }
      addCells(mix); if (N.nav.cur === skipB) N.nav.focus(cells[0].card, true);
    });
    return { destroy: function () { dead = true; } };
  };

  /* ================= Ask: titles from a description, with the viewer's own OpenAI key (ai.js) ================= */
  S.ask = function (root, params, restore) {
    var dead = false, q = '', cards = [], ws = [], drawn = null, cur = null, t = null, moved = false;
    root.classList.add('ask'); N.stage.dim(0);
    if (!N.ai.ready()) {
      var w = el('div', 'center-msg'), go = ui.btn(N.t('aiAdd'), function () { N.go('ai', { section: 'ai' }, { replace: true }); }, 'primary');
      w.appendChild(ui.icon('spark')); w.appendChild(el('div', 'm', N.t('aiNeedKey'))); w.appendChild(go); root.appendChild(w); N.nav.focus(go, true); return {};
    }
    var bar = el('button', 'askbar f fl'), bt = el('span', 'at'); bar.appendChild(ui.icon('spark')); bar.appendChild(bt); bar.appendChild(ui.icon('mic'));
    var top = el('div', 'asktop'), phoneB = N.phone.button('qphone'), fresh = ui.btn(N.t('aiNew'), function () { N.ai.forget(); N.nav.focus(bar); }, ''); top.appendChild(bar); if (phoneB) top.appendChild(phoneB); top.appendChild(fresh); root.appendChild(top);
    var hid = el('input'); hid.type = 'text'; hid.setAttribute('autocomplete', 'off'); hid.style.cssText = 'position:absolute;left:-2000px;top:0;width:10px;height:10px'; root.appendChild(hid);
    var intro = el('div', 'askintro'); intro.appendChild(el('div', 'h-xl', N.t('aiTitle'))); intro.appendChild(el('div', 'msg', N.t('aiEg')));
    var egs = N.t('aiExamples').split('|').map(function (x) { var b = ui.pill(x, function () { send(x); }, false); intro.appendChild(b); return b; }); root.appendChild(intro);
    var bb = el('div', 'bb'), title = el('div', 'bb-title'), meta = el('div', ''), why = el('div', 'bb-plot why'); [title, meta, why].forEach(function (e) { bb.appendChild(e); }); root.appendChild(bb);
    var row = el('div', 'hrow cur askrow'), hd = el('div', 'hrow-h'), track = el('div', 'track'), st = el('div', 'askst'); st.appendChild(el('i', 'ai-spin')); var stT = el('span', '', ''); st.appendChild(stT);
    row.appendChild(hd); row.appendChild(track); root.appendChild(row); root.appendChild(st);
    function chat() { return N.ai.last(); }
    function paintBar() { bt.textContent = q || N.t(chat() ? 'aiMore' : 'aiPh'); bar.classList.toggle('typed', !!q); }
    function send(x) { q = ''; hid.value = ''; N.ai.ask(x); }
    bar.onclick = function () { hid.value = q; N.nav.focus(hid); };
    hid.oninput = function () { q = hid.value.slice(0, 300); paintBar(); };
    hid.onenter = function () { hid.blur(); N.nav.focus(bar, true); if (q.trim()) send(q); };
    hid.onback = function () { hid.blur(); N.nav.focus(bar, true); return true; };
    function show(p) {
      cur = p; clearTimeout(t); t = setTimeout(function () {
        if (dead || cur !== p) return; title.textContent = N.title(p); meta.innerHTML = ''; meta.appendChild(ui.meta(p)); why.textContent = p._why; bb.classList.add('on');
        N.stage.show(p, {}); N.prefetch.focus(p);
      }, 90);
    }
    function add(it) {
      var p = Object.assign({}, it.p, { _why: it.w }), c = ui.card(p, 'poster', {}), i = cards.length;
      c.onclick = function () { N.go('details', { id: p.id }); };
      c.onlong = function () { ui.rateMenu(p, function () { var x = chat(); if (x) x.items = x.items.filter(function (y) { return !N.taste.unwanted(y.p); }); N.rerender(); }); };
      c.onfocus2 = function () { ui.slideTo(track, c._x); show(p); };
      c.onnav = function (dir) {
        if (dir === 'up') return bar; if (dir === 'down') return true;
        var n = i + ui.step(dir); if (n < 0) { N.rail.enter(); return true; } return cards[n] || true;
      };
      track.appendChild(c); cards.push(c); ws.push(200); ui.layoutTrack(track, cards, ws); ui.load(c);
    }
    function paint() {
      if (dead) return; var c = chat();
      if (c !== drawn) { var lost = !N.nav.cur || row.contains(N.nav.cur) || intro.contains(N.nav.cur); drawn = c; moved = false; cards = []; ws = []; track.innerHTML = ''; track._s = null; track.style.transform = ''; cur = null; bb.classList.remove('on'); if (lost && !N.nav.scopes.length && !N.rail.open) N.nav.focus(bar, true); }
      paintBar(); intro.hidden = !!c; intro.style.display = c ? 'none' : ''; fresh.style.display = c ? '' : 'none'; row.style.display = c ? '' : 'none';
      if (!c) { st.style.display = 'none'; return; }
      hd.textContent = c.q; hd.dir = 'auto';
      while (cards.length < c.items.length) add(c.items[cards.length]);
      st.style.display = c.state || c.error ? '' : 'none'; st.classList.toggle('low', cards.length > 0); st.classList.toggle('bad', !!c.error); stT.textContent = c.error || N.t(c.state === 'thinking' ? 'aiThinking' : 'aiLooking');
      if (cards.length && !cur) show(cards[0]._post);
      if (cards.length && !moved && N.nav.cur === bar && document.activeElement !== hid && !N.nav.scopes.length && !N.rail.open) { moved = true; N.nav.focus(cards[Math.min((restore && restore.idx) || 0, cards.length - 1)], true); }
    }
    function side(list, b) { return function (dir) {
      var on = list().filter(function (x) { return x && x.offsetWidth; });
      if (dir === 'down') return chat() ? cards[0] || true : egs[0];
      if (dir === 'up') return true;
      var n = on.indexOf(b) + ui.step(dir); if (n < 0) { N.rail.enter(); return true; } return on[n] || true;
    }; }
    [bar, phoneB, fresh].forEach(function (b) { if (b) b.onnav = side(function () { return [bar, phoneB, fresh]; }, b); });
    egs.forEach(function (b, i) { b.onnav = function (dir) { if (dir === 'up') return i ? egs[i - 1] : bar; if (dir === 'down') return egs[i + 1] || true; if (ui.step(dir) < 0) N.rail.enter(); return true; }; });
    var phoneOff = N.phone.field({ id: 'ask', label: N.t('aiAsk'), action: N.t('aiSend'), max: 300, get: function () { return q; }, set: function (v) { q = v; paintBar(); }, done: function () { send(q); },
      list: function () { var c = chat(); return { q: c ? c.q : '', posts: c ? c.items.map(function (i) { return Object.assign({}, i.p, { _why: i.w }); }) : [] }; } });
    N.nav.focus(bar, true); N.ai.on(paint); paint();
    return {
      destroy: function () { dead = true; clearTimeout(t); N.ai.off(paint); phoneOff(); N.stage.cancel(); },
      focusState: function () { return { idx: Math.max(0, cards.indexOf(N.nav.cur)) }; }
    };
  };

  /* ================= Settings ================= */
  S.settings = function (root, params, restore) {
    return sections(root, params, restore, 'settings', ['account'].concat(N.phone.can() ? ['phone'] : [], ['language', 'playback', 'display', 'taste', 'tmdb', 'about']).filter(function (k) { return N.config.without.indexOf(k) < 0; }));
  };
  /* ================= AI: everything OpenAI does for the profile in use (ai.js) ================= */
  S.ai = function (root, params, restore) { return sections(root, params, restore, 'aiTitleP', ['aiKnows', 'aiWords', 'aiPicks', 'taste', 'ai'], N.ai.ready() || N.ai.about() ? 'aiKnows' : 'ai'); };
  // a list of sections on the left, and the chosen one beside it
  function sections(root, params, restore, title, secs, first) {
    var dead = false, sec = (restore && restore.sec) || (params && params.section) || first || secs[0], swT = null, paneOff = null;
    root.classList.add('set'); N.stage.dim(0.72);
    root.appendChild(el('div', 'h-xl t', N.t(title)));
    var list = el('div', 'slist'), pane = el('div', 'spane'); root.appendChild(list); root.appendChild(pane);
    var rows = {};
    function fmtExpire(v) {
      if (v === undefined || v === null || v === '') return N.t('unknown');
      if (typeof v === 'number' || /^\d{9,13}$/.test(String(v))) { var n = Number(v); if (n < 1e11) n *= 1000; var d = new Date(n); return isNaN(d.getTime()) ? String(v) : d.toISOString().slice(0, 10); }
      return String(v);
    }
    // option row. opts: values [{v,label}], get(), set(v); clamp: arrows stop at the ends instead of wrapping (sliders)
    function opt(label, values, get, set, clamp) {
      var r = el('div', 'orow f fl'), v = el('div', 'v'), val = el('span', ''), hint = el('span', 'hint', '‹ ›');
      r.appendChild(el('span', '', label)); v.appendChild(hint); v.appendChild(val); r.appendChild(v);
      function paintV() { var cur = get(); for (var i = 0; i < values.length; i++) if (values[i].v === cur) { val.textContent = values[i].label; return i; } val.textContent = values[0].label; return 0; }
      function cycle(d, stop) { var i = paintV(), j = stop ? Math.max(0, Math.min(values.length - 1, i + d)) : (i + d + values.length) % values.length; if (j !== i) { set(values[j].v); paintV(); } }
      paintV(); r.onenter = r.onclick = function () { cycle(1); };
      r.onnav = function (dir) { if (dir === 'left' || dir === 'right') { cycle(ui.step(dir), clamp); return true; } return false; };
      return r;
    }
    function info(label, value) { var r = el('div', 'orow nof'); r.appendChild(el('span', '', label)); r.appendChild(el('div', 'v', value)); return r; }
    function action(label, fn, danger) { var r = el('div', 'orow f fl' + (danger ? ' danger' : '')); r.appendChild(el('span', '', label)); r.onclick = r.onenter = fn; return r; }
    var onOff = [{ v: true, label: N.t('on') }, { v: false, label: N.t('off') }];
    // everything hidden, eight at a time; OK shows it again
    function hiddenMenu(from) {
      var all = N.taste.hiddenList(), part = all.slice(from, from + 8);
      var items = part.map(function (x) { var n = x.post ? N.title(x.post) : x.name; return [N.t(x.post ? 'showTitleN' : 'showGenre').replace('%', n), function () {
        if (x.post) N.taste.hideTitle(x.post, false); else N.taste.hideGenre(x.slug, x.name, false);
        N.toast(N.t('shownT').replace('%', n)); N.rerender();
      }]; });
      if (all.length > from + 8) items.push([N.t('loadMore'), function () { setTimeout(function () { hiddenMenu(from + 8); }, 0); }]);
      N.choose({ title: N.t('hiddenThings'), body: N.t(all.length ? 'hiddenBody' : 'hiddenNone'), items: items });
    }
    var builders = {
      phone: function (p) {
        p.appendChild(el('div', 'note', N.t('phoneBody'))); p.appendChild(action(N.t('phoneCode'), N.phone.show));
        p.appendChild(el('div', 'note', N.t('syncBody'))); p.appendChild(action(N.t('syncNow'), N.phone.sync));
      },
      account: function (p) {
        var u = N.session && N.session.user;
        p.appendChild(info(N.t('account'), u ? (u.user_name || u.user_email || 'user') : N.t('guestAcc')));
        if (u) {
          p.appendChild(action(N.t('profile') + ': ' + N.profiles.current().name, function () { N.go('profiles', {}); }));
          p.appendChild(info(N.t('userType'), u.user_type !== undefined ? String(u.user_type) : '-'));
          p.appendChild(info(N.t('expires'), fmtExpire(u.user_expire)));
          p.appendChild(action(N.t('logout'), function () {
            N.confirm({ title: N.t('logoutTitle'), body: N.t('logoutBody'), ok: N.t('logout'), danger: true, onOk: function () { N.logout(); } });
          }, true));
        } else p.appendChild(action(N.t('login'), function () { N.go('login', {}, { reset: true }); }));
      },
      language: function (p) {
        p.appendChild(opt(N.t('language'), [{ v: 'en', label: 'English' }, { v: 'fa', label: 'فارسی' }], function () { return N.lang; }, function (v) {
          N.setLang(v); N.dropHome(); N.rail.build();
          var idx = 0; for (var i = 0; i < pane.children.length; i++) if (pane.children[i] === N.nav.cur) idx = i;
          N.rerender();
        }));
      },
      playback: function (p) {
        p.appendChild(opt(N.t('playerEngine'), N.player.engineOptions(), N.player.mode, function (v) { N.store.set('playerEngine', v); }));
        p.appendChild(opt(N.t('defSubs'), [{ v: 'off', label: N.t('off') }, { v: 'fa', label: N.t('persian') }, { v: 'en', label: N.t('english') }],
          function () { return N.store.get('sub', 'off'); }, function (v) { N.store.set('sub', v); }));
        var sample = el('div', 'subsample', N.t('sample')); sample.style.fontSize = N.store.get('subSize', 46) + 'px'; sample.style.color = N.player.subColor();
        function recolor() { sample.style.color = N.player.subColor(); }
        p.appendChild(opt(N.t('subSize'), N.player.subSizes(),
          function () { return N.store.get('subSize', 46); }, function (v) { N.store.set('subSize', v); sample.style.fontSize = v + 'px'; }));
        p.appendChild(opt(N.t('subColor'), N.player.subColors(),
          function () { return N.store.get('subColor', '#ffffff'); }, function (v) { N.store.set('subColor', v); recolor(); }));
        p.appendChild(opt(N.t('subBright'), N.player.subDims(),
          N.player.subDimGet, function (v) { N.store.set('subDim', v); recolor(); }, true));
        p.appendChild(sample);
        p.appendChild(opt(N.t('qPref'), N.player.startQualities(), N.player.startQuality, function (v) { N.store.set('startQuality', v); }));
        p.appendChild(opt(N.t('autoplay'), onOff, function () { return N.store.get('autoplay', true); }, function (v) { N.store.set('autoplay', v); }));
      },
      display: function (p) {
        p.appendChild(opt(N.t('openSound'), onOff, function () { return N.store.get('openSound', true); }, function (v) { N.store.set('openSound', v); if (v) N.chime.play(); }));
        p.appendChild(opt(N.t('reduce'), onOff.slice().reverse().map(function (x) { return x; }), function () { return N.store.get('calm', false); }, function (v) {
          N.store.set('calm', v); document.body.classList.toggle('calm', v);
        }));
        p.appendChild(opt(N.t('lite'), [{ v: null, label: N.t('auto') }, { v: true, label: N.t('on') }, { v: false, label: N.t('off') }],
          function () { var v = N.store.get('lite', null); return v === true || v === false ? v : null; }, function (v) { ui.setLite(v); }));
      },
      taste: function (p) {
        p.appendChild(info(N.t('tasteLiked'), String(N.taste.count())));
        p.appendChild(action(N.t('tasteChoose'), function () { N.go('taste', {}); }));
        p.appendChild(action(N.t('hiddenThings') + ' (' + N.taste.hiddenList().length + ')', function () { hiddenMenu(0); }));
        p.appendChild(action(N.t('tasteReset'), function () {
          N.confirm({ title: N.t('tasteReset') + '?', body: N.t('tasteResetBody'), ok: N.t('tasteReset'), danger: true, onOk: function () { N.taste.reset(); N.toast(N.t('tasteCleared')); } });
        }, true));
      },
      about: function (p) {
        p.appendChild(info('30nama TV', ''));
        // config.version is the API client version header (must stay 1.0.0); the real app version is in config.xml.
        var appVer; try { appVer = window.tizen && tizen.application.getAppInfo().version; } catch (e) {}
        if (appVer) p.appendChild(info(N.t('version'), appVer));
        p.appendChild(info(N.t('unofficial'), ''));
        p.appendChild(info(N.t('apiHost'), (N.api.host || '').replace(/^https?:\/\//, '').replace(/\/api.*$/, '')));
        p.appendChild(info(N.t('tmdb'), N.tmdb.mock() ? N.t('tmdbMock') : (N.tmdb.token() ? N.t('tmdbOn') : N.t('tmdbOff'))));
        if (N.tmdb.enabled()) p.appendChild(el('div', 'note', N.t('tmdbCredit')));
        p.appendChild(el('div', 'note', N.t('introCredit')));
      },
      aiKnows: knowsPane, aiWords: wordsPane, aiPicks: picksPane, ai: aiPane, tmdb: tmdbPane
    };
    function when(t) { try { return new Date(t).toLocaleDateString(N.lang === 'fa' ? 'fa-IR' : 'en-US', { month: 'long', day: 'numeric' }); } catch (e) { return ''; } }
    // What the choices of this profile say. What the viewer wrote has no part in it.
    function knowsPane(p) {
      var gone = false, b = action('', function () { if (!N.ai.thinking('know')) N.ai.learn().catch(function (e) { if (!gone && e.kind !== 'gone') N.toast(N.ai.say(e), 6000); }); }), box = el('div', 'ai-know');
      p.appendChild(b); p.appendChild(box); b.appendChild(el('div', 'v', ''));
      function paint() {
        var k = N.ai.about(), busy = N.ai.thinking('know'); box.innerHTML = '';
        b.firstChild.textContent = N.t(busy ? 'aiReading' : k ? 'aiKnowNew' : 'aiKnowGet'); b.lastChild.textContent = k && !busy ? when(k.t) : '';
        function line(cls, x) { var e = el('div', cls, x); e.dir = 'auto'; box.appendChild(e); }
        function points(h, l) { if (!l.length) return; line('h', N.t(h)); l.forEach(function (x) { line('li', x); }); }
        if (!k) { line('p', N.t('aiKnowBody')); return; }
        line('head', k.head); line('p', k.sum); points('aiLikes', k.likes); points('aiAvoids', k.avoids); if (k.odd) { line('h', N.t('aiOdd')); line('p', k.odd); }
      }
      // longer than the screen: Down reads on
      var off = 0; b.onnav = function (dir) {
        if (dir !== 'up' && dir !== 'down') return false;
        var mx = Math.max(0, p.offsetHeight - 820); off = Math.max(0, Math.min(mx, off + (dir === 'down' ? 220 : -220))); box.style.transform = 'translateY(' + -off + 'px)'; box.style.transition = 'transform 200ms'; b.style.opacity = off ? 0.25 : 1; return true;
      };
      N.ai.on(paint); paint(); return function () { gone = true; N.ai.off(paint); };
    }
    // The viewer's own words: a hint for the answers, beside what was rated and watched.
    function wordsPane(p) {
      var buf = N.ai.words(), show = el('div', 'ai-words'), hid = el('input'), gone = false; show.dir = 'auto';
      hid.type = 'text'; hid.setAttribute('autocomplete', 'off'); hid.style.cssText = 'position:absolute;left:-2000px;top:0;width:10px;height:10px';
      function paint() { show.textContent = buf || N.t('aiWordsPh'); show.classList.toggle('empty', !buf); if (delB) delB.style.display = N.ai.words() ? '' : 'none'; }
      function set(v) { buf = String(v || '').slice(0, 600); paint(); }
      function save() { N.ai.setWords(buf); buf = N.ai.words(); paint(); N.toast(N.t('aiWordsSaved')); }
      var delB = null; p.appendChild(show); if (N.phone.can()) p.appendChild(action(N.t('aiWordsPhone'), N.phone.show));
      var kbd = action(N.t('aiWordsType'), function () { hid.value = buf; N.nav.focus(hid); }); p.appendChild(kbd);
      delB = action(N.t('aiWordsClear'), function () { set(''); N.nav.focus(kbd, true); N.ai.setWords(''); paint(); }, true); p.appendChild(delB);
      p.appendChild(el('div', 'note', N.t('aiWordsBody'))); p.appendChild(hid);
      hid.oninput = function () { set(hid.value); };
      hid.onenter = function () { hid.blur(); N.nav.focus(kbd, true); save(); };
      hid.onback = function () { hid.blur(); N.nav.focus(kbd, true); if (!gone) set(N.ai.words()); return true; };
      var phoneOff = N.phone.field({ id: 'me', label: N.t('aiWords'), action: N.t('aiWordsSave'), max: 600, get: function () { return buf; }, set: set, done: save });
      // other words may arrive with a sync; what is being written here stays
      var was = buf; function came() { var now = N.ai.words(); if (now !== was) { if (buf === was) buf = now; was = now; } paint(); }
      N.ai.on(came); paint(); return function () { gone = true; N.ai.off(came); phoneOff(); };
    }
    function picksPane(p) {
      p.appendChild(action(N.t('aiAsk'), function () { N.go('ask', {}); }));
      var b = action('', function () { if (!N.ai.busy) N.ai.refresh().catch(function (e) { if (e.kind !== 'gone') N.toast(N.ai.say(e), 6000); }); }), box = el('div', ''); b.appendChild(el('div', 'v', '')); p.appendChild(b); p.appendChild(box);
      function paint() {
        var x = N.ai.picks(), held = box.contains(N.nav.cur); if (held) N.nav.focus(b, true); box.innerHTML = '';
        b.firstChild.textContent = N.t(N.ai.busy ? 'aiThinking' : x ? 'aiRefresh' : 'aiGet'); b.lastChild.textContent = x && !N.ai.busy ? when(x.t) : '';
        box.appendChild(el('div', 'note', x ? x.about : N.t('aiAbout')));
        (x ? x.items.slice(0, 6) : []).forEach(function (i) { var r = action('', function () { N.go('details', { id: i.p.id }); }), t = el('div', 'pk2'); r.className += ' pkr'; t.appendChild(el('b', '', N.title(i.p))); t.appendChild(el('span', '', i.w)); r.replaceChild(t, r.firstChild); box.appendChild(r); });
      }
      N.ai.on(paint); paint(); return function () { N.ai.off(paint); };
    }
    // The OpenAI key: pasted on the phone (it arrives locked), or typed with the TV's own keyboard. It is never shown again.
    function aiPane(p) {
      var buf = '', busy = false, gone = false, has = N.ai.ready(), st = info(N.t('status'), ''), stV = st.lastChild;
      function say(t, cls) { stV.textContent = t; stV.className = 'v' + (cls ? ' ' + cls : ''); }
      say(N.t(has ? 'aiOn' : 'tmdbOff'), has ? 'ok' : ''); p.appendChild(st);
      var hid = el('input'); hid.type = 'password'; hid.setAttribute('autocomplete', 'off'); hid.setAttribute('spellcheck', 'false'); hid.style.cssText = 'position:absolute;left:-2000px;top:0;width:10px;height:10px';
      if (N.phone.can()) p.appendChild(action(N.t(has ? 'aiPhoneNew' : 'aiPhone'), N.phone.show));
      var kbd = action(N.t('aiType'), function () { hid.value = ''; N.nav.focus(hid); }); p.appendChild(kbd);
      if (has) {
        p.appendChild(opt(N.t('aiTaste'), onOff, N.ai.taste, N.ai.setTaste));
        p.appendChild(action(N.t('tmdbRemove'), function () { N.confirm({ title: N.t('aiRemoveTitle'), body: N.t('aiRemoveBody'), ok: N.t('tmdbRemove'), danger: true, onOk: function () { N.ai.remove(); N.toast(N.t('aiRemoved')); N.rerender(); } }); }, true));
      }
      p.appendChild(el('div', 'note', N.t(has ? 'aiSent' : 'aiHelp'))); p.appendChild(hid);
      hid.oninput = function () { buf = clean(hid.value); };
      hid.onenter = function () { hid.blur(); hid.value = ''; N.nav.focus(kbd, true); if (buf) save(); };
      hid.onback = function () { hid.blur(); hid.value = buf = ''; N.nav.focus(kbd, true); return true; };
      function clean(t) { return String(t || '').replace(/\s+/g, '').slice(0, 400); }
      function save() {
        if (busy) return; var k = buf; buf = ''; busy = true; say(N.t('aiChecking'));
        N.ai.save(k).then(function () { N.toast(N.t('aiSaved'), 4000); if (!gone) N.rerender(); }, function (e) { busy = false; if (!gone) say(N.ai.say(e), 'bad'); });
      }
      var phoneOff = N.phone.field({ id: 'ai', label: N.t('aiKey'), action: N.t('aiSave'), max: 400, secret: true, get: function () { return buf; }, set: function (v) { buf = clean(v); }, done: save });
      return function () { gone = true; buf = ''; phoneOff(); };
    }
    // TMDB credential entry. A v3 API Key is 32 hex chars, so a 16-key pad covers it; the long v4 token comes in through the IME or a paste.
    function tmdbPane(p) {
      var HEX = '0123456789abcdef', LEN = 32, buf = '', state = '', busy = false, gone = false;
      var st = info(N.t('status'), ''), stV = st.lastChild; p.appendChild(st);
      var strip = el('div', 'tkey latin'); p.appendChild(strip);
      var body = el('div', 'tk-body'), pad = el('div', 'tk-pad latin'); body.appendChild(pad); p.appendChild(body);
      function key(label, cls, fn) {
        var k = el('button', 'key f fl' + (cls ? ' ' + cls : ''));
        if (typeof label === 'string') k.textContent = label; else k.appendChild(label);
        k.onclick = fn; return k;
      }
      for (var r0 = 0; r0 < 2; r0++) {
        var row = el('div', 'row');
        HEX.slice(r0 * 8, r0 * 8 + 8).split('').forEach(function (c) { row.appendChild(key(c, '', function () { type(c); })); });
        pad.appendChild(row);
      }
      var fnRow = el('div', 'row fn'), kbdK = key(ui.icon('kbd'), 'fnk', openIme);
      kbdK.appendChild(el('span', '', N.t('tmdbKbd')));
      fnRow.appendChild(key('⌫', 'fnk', function () { edit(buf.slice(0, -1)); }));
      fnRow.appendChild(key(N.t('clearK'), 'fnk', function () { edit(''); }));
      fnRow.appendChild(kbdK); pad.appendChild(fnRow);
      var phoneB = N.phone.button('fnk'), phoneRow = el('div', 'row fn'); if (phoneB) { phoneRow.appendChild(phoneB); pad.appendChild(phoneRow); }
      var qr = el('div', 'tk-qr'), tile = el('div', 'tile');
      try { var q = qrcode(0, 'M'); q.addData('https://www.themoviedb.org/settings/api'); q.make(); tile.innerHTML = q.createSvgTag({ cellSize: 4, margin: 0, scalable: true }); } catch (e) {}
      qr.appendChild(tile); qr.appendChild(el('div', 'cap', N.t('tmdbScan'))); body.appendChild(qr);
      var acts = el('div', 'tk-acts'); p.appendChild(acts);
      p.appendChild(el('div', 'note', N.t('tmdbHelp')));
      var hid = el('input'); hid.type = 'text'; hid.setAttribute('autocomplete', 'off'); hid.setAttribute('spellcheck', 'false');
      hid.style.cssText = 'position:absolute;left:-2000px;top:0;width:10px;height:10px'; p.appendChild(hid);

      function clean(t) { return String(t || '').replace(/\s+/g, '').slice(0, 512); }
      function isHex(t) { return /^[0-9a-f]*$/i.test(t); }
      function paintStatus() {
        var tok = N.tmdb.token(), src = N.tmdb.source(), cls = '', txt;
        stV.innerHTML = '';
        if (state === 'checking') txt = N.t('tmdbChecking');
        else if (state === 'bad') { txt = N.t('tmdbBad'); cls = 'bad'; }
        else if (state === 'net') { txt = N.t('tmdbNet'); cls = 'bad'; }
        else if (state === 'empty') txt = N.t('tmdbEmpty');
        else if (src === 'mock') txt = N.t('tmdbMock');
        else if (src === 'bundled') { txt = N.t('tmdbBuiltIn'); cls = 'ok'; }
        else if (tok) { stV.appendChild(el('span', '', N.t('tmdbEnding'))); stV.appendChild(el('span', 'latin tail', tok.slice(-4))); cls = 'ok'; }
        else txt = N.t('tmdbOff');
        if (txt) stV.textContent = txt;
        stV.className = 'v' + (cls ? ' ' + cls : '');
      }
      // empty buffer shows the saved credential, masked except its tail
      function paintStrip() {
        var saved = !buf && N.tmdb.source() === 'stored', s = saved ? N.tmdb.token() : buf, long = s.length > LEN || !isHex(s);
        strip.innerHTML = ''; strip.className = 'tkey latin' + (long ? ' long' : '') + (saved ? ' saved' : '') + (state === 'bad' ? ' bad' : '');
        if (long) {
          var box = el('div', 'tk-long');
          box.appendChild(el('span', 'tx', saved ? '••••••••••…' + s.slice(-6) : s.slice(0, 14) + '…' + s.slice(-8)));
          box.appendChild(el('span', 'n', s.length + ' ' + N.t('tmdbChars')));
          strip.appendChild(box); return;
        }
        for (var g = 0; g < 4; g++) {
          var grp = el('div', 'tk-g');
          for (var i = 0; i < 8; i++) {
            var idx = g * 8 + i, c = s.charAt(idx), cls = 'tk-c';
            if (c) cls += saved && idx < LEN - 4 ? ' dot' : ' on'; else if (idx === s.length && !saved) cls += ' next';
            grp.appendChild(el('span', cls, c ? (saved && idx < LEN - 4 ? '•' : c) : ''));
          }
          strip.appendChild(grp);
        }
      }
      function paintActs() {
        var keep = N.nav.cur && acts.contains(N.nav.cur) ? N.nav.cur.getAttribute('data-a') : null;
        acts.innerHTML = '';
        var bs = [ui.btn(N.t('tmdbConnect'), connect, 'primary', 'check')]; bs[0].setAttribute('data-a', 'connect');
        if (N.tmdb.source() === 'stored') { var rm = ui.btn(N.t('tmdbRemove'), removeKey, 'danger'); rm.setAttribute('data-a', 'remove'); bs.push(rm); }
        if (N.tmdb.enabled()) { var cc = ui.btn(N.t('clearCache'), function () { N.tmdb.clearCache(); N.api.clearCache(); N.toast(N.t('cleared')); }); cc.setAttribute('data-a', 'cache'); bs.push(cc); }
        bs.forEach(function (b) { acts.appendChild(b); });
        if (keep) N.nav.focus(acts.querySelector('[data-a="' + keep + '"]') || bs[0], true);
      }
      function paint() { paintStatus(); paintStrip(); }
      function edit(v) { buf = v; if (state && state !== 'checking') state = ''; paint(); }
      function type(c) {
        var b = (buf.length > LEN || !isHex(buf)) ? '' : buf;
        if (b.length >= LEN) return;
        edit(b + c);
        if (buf.length === LEN) N.nav.focus(acts.firstChild, true);
      }
      function openIme() { hid.value = buf; N.nav.focus(hid); }
      hid.oninput = function () { edit(clean(hid.value)); };
      hid.onenter = function () { hid.blur(); N.nav.focus(kbdK, true); if (buf) connect(); };
      hid.onback = function () { hid.blur(); N.nav.focus(kbdK, true); return true; };
      function connect() {
        if (busy) return;
        var t = clean(buf);
        if (N.tmdb.isKey(t)) t = t.toLowerCase();
        if (!t) { state = 'empty'; paint(); N.nav.focus(pad.querySelector('.key'), true); return; }
        busy = true; state = 'checking'; paint();
        N.tmdb.verify(t).then(function (ok) {
          busy = false; if (gone) return;
          if (!ok) { state = 'bad'; paint(); return; }
          N.tmdb.setToken(t); N.dropHome(); buf = ''; state = ''; paint(); paintActs(); N.toast(N.t('tmdbSaved'));
        }, function () { busy = false; if (gone) return; state = 'net'; paint(); });
      }
      function removeKey() {
        N.confirm({ title: N.t('tmdbRemoveTitle'), body: N.t('tmdbRemoveBody'), ok: N.t('tmdbRemove'), danger: true, onOk: function () {
          N.tmdb.setToken(''); N.dropHome(); buf = ''; state = ''; paint(); paintActs(); N.toast(N.t('tmdbRemoved'));
          if (!gone) N.nav.focus(acts.firstChild, true);
        } });
      }
      // hardware input: remote number keys, USB/desktop keyboards, and paste on desktop
      function onKey(e) {
        if (document.activeElement === hid || e.ctrlKey || e.altKey || e.metaKey || N.player.open || document.querySelector('.modal')) return false;
        if (e.keyCode === N.keys.BACKSPACE && buf) { edit(buf.slice(0, -1)); return true; }
        var c = e.keyCode >= 48 && e.keyCode <= 57 ? String(e.keyCode - 48) : (e.key && e.key.length === 1 ? e.key.toLowerCase() : '');
        if (c && HEX.indexOf(c) >= 0) { type(c); return true; }
        return false;
      }
      function onPaste(e) {
        if (document.activeElement === hid) return;
        var t = clean(e.clipboardData && e.clipboardData.getData('text'));
        if (t) { edit(t); N.nav.focus(acts.firstChild, true); }
      }
      N.nav.pushHandler(onKey); document.addEventListener('paste', onPaste);
      var phoneOff = N.phone.field({ id: 'key', label: N.t('tmdb'), action: N.t('tmdbConnect'), max: 512, secret: true, get: function () { return buf; }, set: function (v) { edit(clean(v)); }, done: connect });
      paint(); paintActs();
      return function () { gone = true; phoneOff(); N.nav.popHandler(onKey); document.removeEventListener('paste', onPaste); };
    }
    function paintPane(s) {
      if (paneOff) { paneOff(); paneOff = null; }
      pane.innerHTML = ''; paneOff = builders[s](pane) || null; pane.classList.remove('sw');
    }
    function showPane(s, now) {
      if (s === sec && pane.firstChild) return; sec = s;
      for (var k in rows) rows[k].classList.toggle('cur', k === s);
      clearTimeout(swT);
      if (now) paintPane(s); else { pane.classList.add('sw'); swT = setTimeout(function () { if (!dead) paintPane(s); }, 120); }
    }
    secs.forEach(function (s) {
      var r = el('button', 'srow f fl' + (s === sec ? ' cur' : ''), N.t(s)); rows[s] = r;
      r.onfocus2 = function () { showPane(s); };
      r.onnav = function (dir) { if (dir === 'right' || dir === 'left') { if (ui.step(dir) > 0) { if (swT) { clearTimeout(swT); swT = null; paintPane(sec); } var f = pane.querySelector('.f'); return f || true; } return false; } return false; };
      list.appendChild(r);
    });
    showPane(sec, true);
    var restoreIdx = restore && restore.idx;
    if (restoreIdx !== undefined && restoreIdx !== null && pane.children[restoreIdx] && pane.children[restoreIdx].classList.contains('f')) N.nav.focus(pane.children[restoreIdx], true);
    else N.nav.focus(rows[sec], true);
    return {
      destroy: function () { dead = true; clearTimeout(swT); if (paneOff) { paneOff(); paneOff = null; } },
      back: function () {
        if (N.nav.cur && N.nav.cur.onback && N.nav.cur.onback()) return true;
        if (N.nav.cur && pane.contains(N.nav.cur)) { N.nav.focus(rows[sec], true); return true; }
        return false;
      },
      focusState: function () {
        var idx = null; if (N.nav.cur && pane.contains(N.nav.cur)) for (var i = 0; i < pane.children.length; i++) if (pane.children[i] === N.nav.cur) idx = i;
        return { sec: sec, idx: idx };
      }
    };
  };
})();
