/* Profiles: who is watching. The first profile is the 30nama account itself: its lists and Continue watching live on 30nama and are the same on every
   device, and its keys in localStorage are the ones used before profiles existed. Every other profile is kept on this TV only, under its own keys,
   and never reports to 30nama, because 30nama has one list per account. Settings are shared. */
(function () {
  var OWN = ['taste', 'history', 'prog', 'wpLocal', 'wpServer', 'wpPosts', 'recentSearches', 'lists', 'gone', 'aiPicks', 'aiMine', 'aiChat'];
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
  function book() { var b = books()[uid()] || {}; return { list: b.list || [], main: b.main || {}, last: b.last || '', seen: !!b.seen }; }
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
    if (id === '') b.main = { name: name, color: color };
    else if (has(b, id)) b.list.forEach(function (p) { if (p.id === id) { p.name = name; p.color = color; } });
    else if (b.list.length < P.MAX - 1) b.list.push({ id: Date.now().toString(36), name: name, color: color });
    save(b);
  };
  P.remove = function (id) {
    if (!id) return; var b = book();
    b.list = b.list.filter(function (p) { return p.id !== id; }); if (b.last === id) b.last = ''; save(b);
    if (P.id === id) { P.id = ''; reload(); }
    OWN.forEach(function (k) { del(key(k, id)); });
  };
  // a colour nobody has yet
  P.freeColor = function () { var used = P.all().map(function (p) { return p.color; }); return P.COLORS.filter(function (c) { return used.indexOf(c) < 0; })[0] || P.COLORS[0]; };

  /* ---------- signing in and out ---------- */
  P.leave = function () { P.id = ''; reload(); };
  // runs fn on the account's own data, whoever is watching
  P.main = function (fn) { var was = P.id; P.id = ''; try { fn(); } finally { P.id = was; } };
  // right after signing in the account's number can still be unknown; what was saved then moves along
  P.adopt = function () { var a = books(), id = uid(); if (id !== 'u' && a.u) { if (!a[id]) a[id] = a.u; delete a.u; put('profiles', a); } };
})();
