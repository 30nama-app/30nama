/* Profiles: who is watching. The first profile is the 30nama account itself: its lists and Continue watching live on 30nama and are the same on every
   device, and its keys in localStorage are the ones used before profiles existed. Every other profile is kept here, under its own keys, and never
   reports to 30nama, because 30nama has one list per account. A phone app on the same Wi-Fi has the same profiles after a sync (P.meet, sync.js).
   Settings are shared. */
(function () {
  var OWN = ['taste', 'history', 'prog', 'wpLocal', 'wpServer', 'wpPosts', 'eps', 'recentSearches', 'searchLog', 'lists', 'gone', 'aiPicks', 'aiMine', 'aiChat'];
  var get = N.store.get, del = N.store.del;
  var P = N.profiles = { id: '', MAX: 6, COLORS: ['#e5173f', '#2f7df6', '#17a673', '#f08c1a', '#8b5cf6', '#e0559f', '#0fa3b1', '#6b7785'] };
  function key(k, id) { return id && OWN.indexOf(k) >= 0 ? 'p.' + id + '.' + k : k; }
  function put(k, v) {
    var s = JSON.stringify(v);
    try { localStorage.setItem('n30.' + k, s); }
    catch (e) { // full: lists that can be fetched again make room
      del('ac'); del('disc');
      try { localStorage.setItem('n30.' + k, s); } catch (x) {}
    }
  }
  var set = N.store.set;
  N.store.get = function (k, d) { return get(key(k, P.id), d); };
  N.store.set = function (k, v) { if (OWN.indexOf(k) >= 0) put(key(k, P.id), v); else set(k, v); };
  N.store.del = function (k) { del(key(k, P.id)); };

  /* ---------- the profiles of each account ---------- */
  function uid() { var u = N.session && N.session.user; return 'u' + String((u && (u.user_id || u.id)) || ''); }
  function books() { var a = get('profiles', null); return a && typeof a === 'object' ? a : {}; }
  function book() { var b = books()[uid()] || {}; return { list: b.list || [], main: b.main || {}, last: b.last || '', seen: !!b.seen, gone: b.gone || {} }; }
  function save(b) { var a = books(); a[uid()] = b; put('profiles', a); }
  function has(b, id) { return b.list.some(function (p) { return p.id === id; }); }
  // nothing of the person before may stay in memory
  function reload() { N.lib.clear(); N.wp.reload(); N.taste.reload(); if (N.player) N.player.last = null; }

  P.all = function () {
    var b = book(), u = (N.session && N.session.user) || {};
    return [{ id: '', name: b.main.name || u.user_name || N.t('me'), color: b.main.color || P.COLORS[0] }].concat(b.list);
  };
  P.find = function (id) { return P.all().filter(function (p) { return p.id === (id || ''); })[0]; };
  P.current = function () { return P.find(P.id) || P.all()[0]; };
  // when the app starts: back to the last profile. True when the person should be asked first.
  P.open = function () { var b = book(); P.id = has(b, b.last) ? b.last : ''; reload(); return b.list.length > 0 || !b.seen; };
  P.several = function () { return N.isLoggedIn() && book().list.length > 0; };
  P.use = function (id) { var b = book(); P.id = has(b, id) ? id : ''; b.last = P.id; b.seen = true; save(b); reload(); };
  P.save = function (id, name, color) {
    var b = book();
    if (id === '') b.main = { name: name, color: color, t: Date.now() };
    else if (has(b, id)) b.list.forEach(function (p) { if (p.id === id) { p.name = name; p.color = color; p.t = Date.now(); } });
    else add(b, name, color, Date.now());
    save(b); if (N.phone) N.phone.nudge();
  };
  function add(b, name, color, t, k) {
    if (b.list.length >= P.MAX - 1) return;
    var n = Date.now(), id; do { id = (n++).toString(36); } while (has(b, id));
    b.list.push({ id: id, k: k || id, name: name, color: color, t: t });
  }
  // at: when it was deleted, if that was on a phone
  P.remove = function (id, at) {
    if (!id) return; var b = book();
    b.list.forEach(function (p) { if (p.id === id) b.gone[mark(p)] = at || Date.now(); });
    b.list = b.list.filter(function (p) { return p.id !== id; }); if (b.last === id) b.last = ''; save(b); if (!at && N.phone) N.phone.nudge();
    if (P.id === id) { P.id = ''; reload(); }
    OWN.forEach(function (k) { del(key(k, id)); });
  };
  // a colour nobody has yet
  P.freeColor = function () { var used = P.all().map(function (p) { return p.color; }); return P.COLORS.filter(function (c) { return used.indexOf(c) < 0; })[0] || P.COLORS[0]; };

  /* ---------- the same profiles on a phone ---------- */
  // Each profile has a mark that is the same on every device; the name can change and the id is different on each.
  function mark(p) { return p.k || p.id; }
  function num(v) { v = Number(v); return isFinite(v) && v > 0 ? v : 0; }
  // when something last happened in a profile: what was used after it was deleted elsewhere stays
  function last(p) {
    var t = num(p.t); function see(v) { t = Math.max(t, num(v)); }
    function each(k, f) { var m = get(key(k, p.id), null) || {}; Object.keys(m).forEach(function (id) { f(m[id] || {}); }); }
    each('prog', function (r) { see(r.ts); }); each('wpLocal', function (r) { see(r.at); });
    each('taste', function (b) { ['marks', 'titles', 'hide'].forEach(function (g) { Object.keys(b[g] || {}).forEach(function (id) { see(b[g][id].t); }); }); });
    return t;
  }
  P.by = function (k, name) {
    var l = book().list; name = String(name || '').trim().toLowerCase();
    return (k && l.filter(function (p) { return mark(p) === k; })[0]) || (name && l.filter(function (p) { return p.name.trim().toLowerCase() === name; })[0]) || null;
  };
  P.gone = function (k) { return !!book().gone[k]; };
  // {main: {name, color, t}, list: [{k, name, color, t, last}], gone: {k: t}}
  P.wire = function () {
    var b = book();
    return { main: b.main.name ? { name: b.main.name, color: b.main.color, t: num(b.main.t) } : null, gone: b.gone,
      list: b.list.map(function (p) { return { k: mark(p), name: p.name, color: p.color, t: num(p.t), last: last(p) }; }) };
  };
  // Takes over what is newer on the phone, which does the same with the answer. Returns how many profiles changed here.
  P.meet = function (q, when) {
    var n = 0, b, rest = [], gone = q.gone || {};
    function good(k) { return typeof k === 'string' && /^[\w-]{1,40}$/.test(k) && !(k in {}); }
    function name(x) { return Array.from(typeof x.name === 'string' ? x.name.trim() : '').slice(0, 20).join(''); }
    function color(x) { return P.COLORS.indexOf(x.color) >= 0 ? x.color : P.freeColor(); }
    function take(own, x) {
      var t = when(x.t), nm = name(x); if (!nm || t < num(own.t)) return;
      if (own.name !== nm || own.color !== color(x)) { own.name = nm; own.color = color(x); n++; } own.t = t;
    }
    Object.keys(gone).slice(0, 50).forEach(function (k) {
      var at = when(gone[k]), own = P.by(k), x; if (!good(k) || !at) return;
      if (own) { if (own.id !== P.id && last(own) <= at) { P.remove(own.id, at); n++; } } // somebody who is watching is not thrown out
      else { x = book(); x.gone[k] = Math.max(num(x.gone[k]), at); save(x); }
    });
    b = book();
    if (q.main && (q.main.t || !b.main.name)) { var m = { name: b.main.name, color: b.main.color, t: num(b.main.t) }; take(m, q.main); if (m.name) b.main = m; }
    (q.list instanceof Array ? q.list : []).slice(0, 10).forEach(function (x) {
      if (!x || !good(x.k) || !name(x)) return;
      if (b.gone[x.k]) { if (Math.max(when(x.t), when(x.last)) <= b.gone[x.k]) return; delete b.gone[x.k]; }
      var own = b.list.filter(function (p) { return mark(p) === x.k; })[0];
      if (own) { own._ = 1; take(own, x); } else rest.push(x);
    });
    rest.forEach(function (x) { // made on both before they met: the same name is the same person
      var nm = name(x).toLowerCase(), own = b.list.filter(function (p) { return !p._ && p.name.trim().toLowerCase() === nm; })[0];
      if (own) { own._ = 1; if (x.k < mark(own)) own.k = x.k; take(own, x); }
      else if (b.list.length < P.MAX - 1) { add(b, name(x), color(x), when(x.t), x.k); b.list[b.list.length - 1]._ = 1; n++; }
    });
    b.list.forEach(function (p) { delete p._; });
    Object.keys(b.gone).sort(function (x, y) { return b.gone[y] - b.gone[x]; }).slice(50).forEach(function (k) { delete b.gone[k]; });
    save(b); return n;
  };

  /* ---------- signing in and out ---------- */
  P.leave = function () { P.id = ''; reload(); };
  // runs fn on the account's own data, whoever is watching
  P.main = function (fn) { var was = P.id; P.id = ''; try { fn(); } finally { P.id = was; } };
  // right after signing in the account's number can still be unknown; what was saved then moves along
  P.adopt = function () { var a = books(), id = uid(); if (id !== 'u' && a.u) { if (!a[id]) a[id] = a.u; delete a.u; put('profiles', a); } };
})();
