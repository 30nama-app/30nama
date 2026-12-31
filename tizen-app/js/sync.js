/* The same history on this TV and on a phone. The phone app sends what it knows about the profile in use there; this answers with what
   the TV knew, and both keep the newest of each: where a title was left, its marks, hidden genres, and what was taken back.
   First the phone sends only its profiles, {now, acct, people} (profiles.js, P.wire); the answer has those of the TV after both were put together.
   Then follows one call for each profile, whoever is watching here or there.
   Asked for by the phone app through service/phone.js. Names, pictures, positions and marks only: never the account, a key or a stream link.
     asked:  {now, acct, who: {main, k, name, color}, make, tap, items: [{id, p, r: {f, s, e, t, d, at}, m: {r, w, f, l, t, to, tw, tl}}], gone: {id: at}, hide: {slug: {n, t}}, titles: [{p, t}], off: {id: at}, asked, ai}
     hide are genres and titles are hidden titles; off has when a mark was taken back, or with g: or t: before it a hidden genre or title
     ai is the list of picks from OpenAI, {t, about, items: [{p, w}], past: [name]}. The key is never part of this.
     me is what else AI has for this profile (ai.js, A.mine): {w: {s, t}: the viewer's own words, k: what their choices say, v: {id: what was said about a title},
        o: {v, t}: "Use my taste", c: {t, q, talk, items}: the last question and its answer; an empty q means that it was closed}
     eps is every episode's own place, {title id: {'2x5': [time, duration, when, watched, when that was decided]}} (progress.js)
     find is what was searched for: {on: [{q, t}], off: {name: t}}; off are the ones that were cleared
     answer: the same without who, or {error: 'account' | 'profile'} */
(function () {
  /* ---------- recent searches, newest first, each with its own time so that two devices can put theirs together ---------- */
  var KEPT = 20;
  function searches() { // {name in small letters: {q, t}}, and when others were cleared
    var a = N.store.get('recentSearches', []), l = N.store.get('searchLog', null) || {}, on = l.on || {}, out = {};
    (a instanceof Array ? a : []).forEach(function (q, i) { if (typeof q === 'string' && q) out[q.toLowerCase()] = { q: q, t: num(on[q.toLowerCase()]) || KEPT - Math.min(i, KEPT - 1) }; }); // saved by an earlier version: older than any other
    return { on: out, off: l.off || {} };
  }
  function keepSearches(x) {
    var l = { on: {}, off: {} }, a = Object.keys(x.on).map(function (k) { return x.on[k]; }).sort(function (a, b) { return b.t - a.t; }).slice(0, KEPT);
    a.forEach(function (s) { l.on[s.q.toLowerCase()] = s.t; });
    Object.keys(x.off).sort(function (a, b) { return x.off[b] - x.off[a]; }).slice(0, 100).forEach(function (k) { l.off[k] = x.off[k]; });
    N.store.set('recentSearches', a.map(function (s) { return s.q; })); N.store.set('searchLog', l);
  }
  N.recent = {
    list: function () { var x = searches().on; return Object.keys(x).map(function (k) { return x[k]; }).sort(function (a, b) { return b.t - a.t; }).map(function (s) { return s.q; }); },
    add: function (q) { var x = searches(), k = q.toLowerCase(); x.on[k] = { q: q, t: Date.now() }; delete x.off[k]; keepSearches(x); N.phone.nudge(); },
    clear: function () { var x = searches(); Object.keys(x.on).forEach(function (k) { x.off[k] = Date.now(); }); x.on = {}; keepSearches(x); N.phone.nudge(); }
  };
  var MAXITEMS = 900;
  function num(v) { v = Number(v); return isFinite(v) && v > 0 ? v : 0; }
  function str(v, max) { return v === undefined || v === null || typeof v === 'object' ? '' : String(v).slice(0, max || 200); }
  function link(v) { v = str(v, 500); return /^https:\/\/[^\s"'()<>\\]+$/.test(v) ? v : ''; }
  function good(id) { return /^[\w-]{1,40}$/.test(id) && !(id in {}); }
  // Tells apart whose account it is without saying which: the same short number comes out only for the same account behind the same code.
  function acct() {
    var u = N.session && N.session.user, s = N.store.get('phoneKey', '') + ':' + String((N.isLoggedIn() && u && (u.user_id || u.id)) || ''), h = 2166136261;
    for (var i = 0; i < s.length; i++) { h ^= s.charCodeAt(i) & 255; h = Math.imul(h, 16777619); }
    return (h >>> 0).toString(16);
  }
  // enough of a title for its card and its place in the suggestions
  function card(p) {
    if (!p || !p.id) return null;
    var t = p.title || {}, i = p.info || {}, o = p.options || {}, im = p.image || {}, co = im.cover || {}, sc = (p.score || {}).imdb || {};
    return {
      id: str(p.id, 40), title: { english: str(t.english), local: str(t.local) }, info: { year: str(i.year, 20) },
      image: { poster: { jpg: { medium: link(N.img(p)) } }, cover: { jpg: link(co.jpg || co.webp) } },
      options: { is_series: !!o.is_series, title_type: str(o.title_type, 20), free_stream: !!o.free_stream, coming_soon: !!o.coming_soon },
      genre: (p.genre instanceof Array ? p.genre : []).slice(0, 12).map(function (g) { return { name: str(g && g.name, 60), slug: str(g && g.slug, 60) }; }),
      score: { imdb: { score: str(sc.score, 8), votes: num(sc.votes), link: link(sc.link) } }
    };
  }
  function picks() {
    var x = N.ai.stored(); if (!x) return null;
    return { t: num(x.t), about: str(x.about, 300), items: x.items.slice(0, 30).map(function (i) { return { p: card(i.p), w: str(i.w, 240) }; }).filter(function (i) { return i.p; }), past: (x.past || []).slice(0, 80) };
  }
  function mine() {
    var x = N.ai.mine(), v = {}; Object.keys(x.v).sort(function (a, b) { return x.v[b].t - x.v[a].t; }).slice(0, 150).forEach(function (id) { v[id] = x.v[id]; });
    var c = N.ai.kept(); if (c) c = { t: num(c.t), q: str(c.q, 500), talk: c.talk, items: c.items.slice(0, 12).map(function (i) { return { p: card(i.p), w: str(i.w, 240) }; }).filter(function (i) { return i.p; }) };
    return { w: x.w, k: x.k, v: v, o: x.o, c: c };
  }
  function place(id, prog, loc) {
    var a = prog[id], b = loc[id], at = a ? num(a.ts) : 0, bt = b ? num(b.at) : 0, r = bt > at ? b : a;
    return r && num(r.duration) ? { f: str(r.file_id, 60), s: str(r.season, 12), e: str(r.episode, 12), t: num(r.time), d: num(r.duration), at: Math.max(at, bt) } : null;
  }
  function dump() {
    var prog = N.store.get('prog', {}) || {}, loc = N.store.get('wpLocal', {}), hist = N.store.get('history', {}), posts = N.store.get('wpPosts', {}), b = N.taste.book(), all = {}, items = [];
    [prog, loc, b.marks].forEach(function (m) { Object.keys(m).forEach(function (id) { all[id] = 1; }); });
    Object.keys(all).forEach(function (id) {
      var r = place(id, prog, loc), m = b.marks[id], x = { id: id, p: card((hist[id] && hist[id].post) || posts[id] || (m && m.p)) };
      if (!x.p) return;
      if (r) x.r = r;
      if (m) x.m = Object.assign({ r: m.r || 0, w: m.w ? 1 : 0, f: m.f ? 1 : 0, l: m.l ? 1 : 0, t: num(m.t) }, N.taste.times(m));
      if (r || m) items.push(x);
    });
    items.sort(function (x, y) { return Math.max((y.r || {}).at || 0, (y.m || {}).t || 0) - Math.max((x.r || {}).at || 0, (x.m || {}).t || 0); });
    return { now: Date.now(), eps: N.store.get('eps', {}), items: items.slice(0, MAXITEMS), gone: N.store.get('gone', {}), hide: b.hide, titles: Object.keys(b.titles).map(function (id) { return { p: card(b.titles[id].p), t: num(b.titles[id].t) }; }).filter(function (x) { return x.p; }).sort(function (x, y) { return y.t - x.t; }).slice(0, 300), off: b.off, asked: b.asked, ai: picks(), me: mine(), find: (function () { var x = searches(); return { on: Object.keys(x.on).map(function (k) { return x.on[k]; }), off: x.off }; })() };
  }
  // newest first wins; returns how many titles changed here
  function merge(q, shift) {
    var now = Date.now(), prog = N.store.get('prog', {}) || {}, loc = N.store.get('wpLocal', {}), srv = N.store.get('wpServer', {}), hist = N.store.get('history', {}), posts = N.store.get('wpPosts', {}), gone = N.store.get('gone', {}), b = N.taste.book(), n = 0, marks = 0, touched = [];
    var busy = N.player.open && N.player.post ? String(N.player.post.id) : '';
    function when(v) { v = num(v); return v ? Math.min(now, v + shift) : 0; }
    (q.items instanceof Array ? q.items : []).slice(0, MAXITEMS).forEach(function (x) {
      var id = str(x && x.id, 40), p = x && card(x.p), r = x && x.r, m = x && x.m, own, at;
      if (!good(id) || !p || p.id !== id) return;
      if (r && id !== busy && num(r.d) && num(r.t)) {
        own = place(id, prog, loc); at = when(r.at);
        if (at > (own ? own.at : 0) + 1000 && at > num(gone[id])) {
          prog[id] = { file_id: str(r.f, 60), season: str(r.s, 12), episode: str(r.e, 12), time: Math.floor(num(r.t)), duration: Math.floor(num(r.d)), ts: at };
          loc[id] = { file_id: str(r.f, 60), season: str(r.s, 12), episode: str(r.e, 12), time: Math.floor(num(r.t)), duration: Math.floor(num(r.d)), at: at };
          if (!hist[id]) hist[id] = { post: p, ts: at }; else hist[id].ts = Math.max(num(hist[id].ts), at);
          if (!posts[id]) posts[id] = p;
          delete gone[id]; n++;
        }
      }
      if (m && typeof m === 'object') {
        // the newest of each part: the opinion, watched, and the watchlist
        var rate = Number(m.r) > 0 ? 1 : Number(m.r) < 0 ? -1 : 0, theirs = N.taste.times(m), off = num(b.off[id]), mine, x1, took = false;
        own = b.marks[id]; mine = own ? N.taste.times(own) : { to: off, tw: off, tl: off };
        x1 = { p: (own && own.p) || N.taste.slim(p), r: (own && own.r) || 0, f: own && own.f ? 1 : 0, w: own && own.w ? 1 : 0, l: own && own.l ? 1 : 0, to: mine.to, tw: mine.tw, tl: mine.tl };
        if ((at = when(theirs.to)) > mine.to) { x1.r = rate; x1.f = m.f ? 1 : 0; x1.to = at; took = true; }
        if ((at = when(theirs.tw)) > mine.tw) { x1.w = m.w ? 1 : 0; x1.tw = at; took = true; }
        if ((at = when(theirs.tl)) > mine.tl) { x1.l = m.l ? 1 : 0; x1.tl = at; took = true; }
        if (took) {
          touched.push(id);
          x1.t = Math.max(x1.to, x1.tw, x1.tl);
          if ((own ? own.r || 0 : 0) !== x1.r || !(own && own.w) !== !x1.w || !(own && own.f) !== !x1.f || !(own && own.l) !== !x1.l) marks++;
          if (x1.r || x1.f || x1.w || x1.l) { b.marks[id] = x1; delete b.off[id]; } else { delete b.marks[id]; b.off[id] = x1.t; }
        }
      }
    });
    var eps = N.store.get('eps', {}), epsNew = '';
    Object.keys(q.eps || {}).slice(0, 1000).forEach(function (id) {
      var theirs = q.eps[id], new1 = 0; if (!good(id) || !theirs || typeof theirs !== 'object') return;
      Object.keys(theirs).slice(0, 4000).forEach(function (k) {
        var x = theirs[k], own = (eps[id] || {})[k], y = own ? own.slice() : [0, 0, 0, 0, 0], a, w; if (!/^\d{1,5}x[^\s"'<>\\]{1,20}$/.test(k) || !(x instanceof Array)) return;
        a = when(x[2]); w = when(x[4]); // the place and the mark each have their own newest
        if (a > y[2] + 1000) { y[0] = Math.floor(num(x[0])); y[1] = Math.floor(num(x[1])); y[2] = a; }
        if (w > y[4] + 1000) { y[3] = x[3] ? 1 : 0; y[4] = w; }
        if (own && own[2] === y[2] && own[4] === y[4] || !y[2] && !y[4]) return;
        (eps[id] || (eps[id] = {}))[k] = y; new1 = 1;
      });
      if (new1) { epsNew = id; marks++; }
    });
    if (epsNew) N.progress.keepEps(eps, epsNew);
    Object.keys(q.gone || {}).slice(0, 400).forEach(function (id) {
      var at = when(q.gone[id]), own = place(id, prog, loc);
      if (!good(id) || id === busy || at <= num(gone[id]) || (own && own.at >= at)) return;
      gone[id] = at; if (own || srv[id]) n++;
      delete prog[id]; delete loc[id]; delete srv[id]; delete posts[id];
      if (!(b.marks[id] && b.marks[id].w)) delete hist[id]; // as if it was never played
    });
    Object.keys(q.hide || {}).slice(0, 100).forEach(function (slug) {
      var h = q.hide[slug] || {}, at = when(h.t), own = b.hide[slug];
      if (!good(slug) || at <= (own ? num(own.t) : 0) || at <= num(b.off['g:' + slug])) return;
      if (!own) marks++;
      b.hide[slug] = { n: str(h.n, 60), t: at }; delete b.off['g:' + slug];
    });
    (q.titles instanceof Array ? q.titles : []).slice(0, 400).forEach(function (x) {
      var p = x && card(x.p), at = x && when(x.t), own = p && good(p.id) ? b.titles[p.id] : null;
      if (!p || !good(p.id) || !at || at <= (own ? num(own.t) : 0) || at <= num(b.off['t:' + p.id])) return;
      if (!own) marks++;
      b.titles[p.id] = { p: (own && own.p) || N.taste.slim(p), t: at }; delete b.off['t:' + p.id];
    });
    Object.keys(q.off || {}).slice(0, 1200).forEach(function (k) {
      var at = when(q.off[k]), kind = k.slice(0, 2), apart = kind === 'g:' || kind === 't:', id = apart ? k.slice(2) : k, box = kind === 'g:' ? b.hide : kind === 't:' ? b.titles : b.marks;
      if (!good(id) || at <= num(b.off[k])) return;
      if (apart) { if (box[id] && num(box[id].t) >= at) return; }
      else if (box[id]) { // what was said after it was taken back stays
        touched.push(id); var m = box[id], t = N.taste.times(m), x = Object.assign({}, m, t);
        if (t.to <= at) { x.r = x.f = 0; x.to = at; } if (t.tw <= at) { x.w = 0; x.tw = at; } if (t.tl <= at) { x.l = 0; x.tl = at; }
        if (x.r || x.f || x.w || x.l) { if ((m.r || 0) !== x.r || !m.f !== !x.f || !m.w !== !x.w || !m.l !== !x.l) marks++; box[id] = x; return; }
      }
      if (box[id]) marks++;
      delete box[id]; b.off[k] = at;
    });
    var ai = q.ai, was = N.ai.stored(), at = ai && when(ai.t);
    if (at && at > (was ? num(was.t) : 0) + 1000 && ai.items instanceof Array) {
      ai = { t: at, about: str(ai.about, 300), items: ai.items.slice(0, 30).map(function (i) { return { p: i && card(i.p), w: str(i && i.w, 240) }; }).filter(function (i) { return i.p && good(i.p.id); }), past: (ai.past instanceof Array ? ai.past : []).slice(0, 80).map(function (n) { return str(n, 120); }).filter(Boolean) };
      if (ai.items.length) { N.ai.keep(ai); marks++; }
    }
    var me = q.me || {}, own1 = N.ai.mine(), told = 0, t1, x2;
    if (me.w && (t1 = when(me.w.t)) > (own1.w ? num(own1.w.t) : 0) + 1000) { own1.w = { s: str(me.w.s, 600), t: t1 }; told++; }
    if (me.k && (t1 = when(me.k.t)) > (own1.k ? num(own1.k.t) : 0) + 1000 && (x2 = N.ai.portrait(me.k, t1))) { own1.k = x2; told++; }
    Object.keys(me.v || {}).slice(0, 200).forEach(function (id) {
      var x = me.v[id], t = x && when(x.t); if (!good(id) || !(t > (own1.v[id] ? num(own1.v[id].t) : 0) + 1000) || !(x = N.ai.verdict(x, t))) return;
      own1.v[id] = x; told++;
    });
    if (me.o && typeof me.o.v === 'boolean' && (t1 = when(me.o.t)) > (own1.o ? num(own1.o.t) : 0) + 1000) { own1.o = { v: me.o.v, t: t1 }; told++; }
    if (told) { N.ai.keepMine(own1); marks++; }
    var c = me.c, kept = N.ai.kept();
    if (c && (t1 = when(c.t)) > (kept ? num(kept.t) : 0) + 1000) {
      N.ai.keepChat({ t: t1, q: str(c.q, 500), talk: (c.talk instanceof Array ? c.talk : []).slice(-4).map(function (x) { return { q: str(x && x.q, 500), a: (x && x.a instanceof Array ? x.a : []).slice(0, 12).map(function (n) { return str(n, 120); }) }; }),
        items: (c.items instanceof Array ? c.items : []).slice(0, 12).map(function (i) { return { p: i && card(i.p), w: str(i && i.w, 240) }; }).filter(function (i) { return i.p && good(i.p.id); }) }); marks++;
    }
    var fd = q.find || {}, own2 = searches(), found = 0;
    (fd.on instanceof Array ? fd.on : []).slice(0, 50).forEach(function (s) {
      var name = str(s && s.q, 100).trim(), k = name.toLowerCase(), t = s && when(s.t), had = own2.on.hasOwnProperty(k) ? own2.on[k] : null;
      if (!name || !t || t <= num(own2.off[k]) || (had && t <= had.t + 1000)) return;
      own2.on[k] = { q: name, t: t }; delete own2.off[k]; if (!had) found++;
    });
    Object.keys(fd.off || {}).slice(0, 200).forEach(function (k) {
      var t = when(fd.off[k]), had = own2.on.hasOwnProperty(k) ? own2.on[k] : null; if (!t || k.length > 100 || t <= num(own2.off[k]) || (had && had.t >= t)) return;
      if (had) { delete own2.on[k]; found++; } own2.off[k] = t;
    });
    if (fd.on || fd.off) keepSearches(own2);
    if (found) marks++;
    if (q.asked === true) b.asked = true; // titles were picked there, so they are not asked for here again
    function trim(m, max, t) { Object.keys(m).sort(function (x, y) { return t(m[y]) - t(m[x]); }).slice(max).forEach(function (k) { delete m[k]; }); }
    trim(prog, 300, function (x) { return num(x.ts); }); trim(loc, 100, function (x) { return num(x.at); }); trim(hist, 100, function (x) { return num(x.ts); }); trim(gone, 200, num);
    Object.keys(posts).forEach(function (id) { if (!loc[id]) delete posts[id]; });
    N.store.set('prog', prog); N.store.set('wpLocal', loc); N.store.set('wpServer', srv); N.store.set('history', hist); N.store.set('wpPosts', posts); N.store.set('gone', gone);
    N.taste.keep(b); N.lib.follow(b.marks, touched);
    return n + marks;
  }
  N.sync = function (q) {
    var P = N.profiles, who = q.who || {}, was = P.id, id = '', off, out;
    if (q.acct !== acct()) return { error: 'account' };
    off = Date.now() - num(q.now); if (Math.abs(off) < 60000) off = 0; // one of the two clocks may be wrong
    if (q.people) {
      var met = P.meet(q.people, function (v) { v = num(v); return v ? Math.min(Date.now(), v + off) : 0; });
      return { now: Date.now(), met: met, people: P.wire() };
    }
    if (!who.main) {
      var name = str(who.name, 20).trim(), p = P.by(str(who.k, 40), name);
      if (!p && name && q.make && !P.gone(who.k) && P.all().length < P.MAX) { P.save(null, name, P.COLORS.indexOf(who.color) >= 0 ? who.color : P.freeColor()); p = P.by('', name); }
      if (!p) return { error: 'profile' };
      id = p.id;
    }
    if (id !== was) { P.id = id; N.taste.reload(); }
    try { out = dump(); out.n = merge(q, off); }
    finally { if (id !== was) { P.id = was; N.taste.reload(); } }
    out.mine = id === was;
    if (out.n && out.mine) { N.wp.reload(); N.lib.clear(); N.ui.seen = N.taste.watchedMap(); N.api.drop(['continue_watching', 'stream']); N.ai.changed(); }
    return out;
  };
})();
