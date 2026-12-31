/* Taste (likes, dislikes, watched, hidden) and the changing part of Home: carousel, this month / this year, streaming services, studios, awards, themes, picks.
   Same rules as ios-app/Nama/Home/Discover.swift and Taste.swift. Lists are kept in localStorage for the week.
   Genre scoring adapted from 30nama-apps by thesaikodelik (MIT, see js/lib/30nama-apps-LICENSE.txt). */
(function () {
  var DAY = 864e5, MARKMAX = 400;
  function local() { var d = new Date(); return Math.floor((d.getTime() - d.getTimezoneOffset() * 60000) / DAY); }
  function weekNow() { return Math.floor((local() + 3) / 7); } // weeks since 1970, from Monday
  function slot() { var d = new Date(); return Math.floor((d.getTime() - d.getTimezoneOffset() * 60000) / 72e5); } // changes every two hours
  // the same 0..1 value for the same text and period
  function rnd(text, seed) {
    var s = text + ':' + seed, h = 2166136261, i;
    for (i = 0; i < s.length; i++) h = Math.imul(h ^ (s.charCodeAt(i) & 255), 16777619);
    h ^= h >>> 15; h = Math.imul(h, 2246822519); h ^= h >>> 13;
    return (h >>> 0) / 4294967295;
  }
  function log10(x) { return Math.log(x) / Math.LN10; }

  /* ---------- title facts ---------- */
  function opts(p) { return p.options || {}; }
  function kind(p) { return opts(p).title_type === 'anime' ? 'anime' : opts(p).is_series ? 'series' : 'movie'; }
  function slugs(p) { return (p.genre || []).map(function (g) { return g && g.slug; }).filter(Boolean); }
  function imdb(p) { var s = p.score && p.score.imdb; return { s: Number(s && s.score) || 0, v: Number(s && s.votes) || 0 }; }
  function saves(p) { var l = p.list || {}; return (Number(l.watchlist) || 0) + (Number(l.favorite) || 0); }
  function year(p) { return parseInt(p.info && p.info.year, 10) || 0; }
  function weighted(p) { var i = imdb(p); return (i.v * i.s + 3000 * 6.3) / (i.v + 3000); }
  function quality(p) { return weighted(p) + 0.25 * log10(1 + saves(p)); }
  function buzz(p) { return quality(p) + 0.75 * log10(1 + saves(p)); }
  // viewers and critics together: IMDb, Rotten Tomatoes and Metacritic, then how many members saved it
  function acclaim(p) {
    var s = p.score || {}, a = [weighted(p)], r = parseFloat(s.rottentomatoes && s.rottentomatoes.score), m = parseFloat(s.metacritic && s.metacritic.score);
    if (r > 0) a.push(r / 10); if (m > 0) a.push(m / 10);
    return a.reduce(function (x, y) { return x + y; }, 0) / a.length + 0.5 * log10(1 + saves(p));
  }
  function shown(p) { return p && p.id && !opts(p).coming_soon && !!N.ui.posterUrl(p); }
  function cut(t) { return typeof t === 'string' ? t.slice(0, 240) : t; }
  // just what cards, the billboard and the scoring need
  function slim(p) {
    var im = p.image || {}, po = im.poster || {}, co = im.cover || {}, o = opts(p), pl = p.plot, sc = p.score || {}, x = {};
    if (pl && typeof pl === 'object') pl = { english: cut(pl.english), local: cut(pl.local) }; else pl = cut(pl);
    ['imdb', 'rottentomatoes', 'metacritic'].forEach(function (k) { if (sc[k]) x[k] = { score: sc[k].score, votes: sc[k].votes }; });
    return { id: p.id, title: p.title, plot: pl, info: p.info, genre: p.genre, score: x, list: p.list, network: p.network,
      options: { is_series: o.is_series, title_type: o.title_type, coming_soon: o.coming_soon, free_stream: o.free_stream, stream: o.stream },
      image: { poster: { webp: po.webp && { medium: po.webp.medium || po.webp.large }, jpg: po.jpg && !po.webp ? { medium: po.jpg.medium || po.jpg.large } : undefined }, cover: { webp: co.webp, jpg: co.webp ? undefined : co.jpg } } };
  }
  function uniq(ps) { var s = {}; return ps.filter(function (p) { if (!p || s[p.id]) return false; s[p.id] = 1; return true; }); }
  function by(fn) { return function (a, b) { return fn(b) - fn(a); }; }

  /* ---------- taste ---------- */
  var T = N.taste = {};
  function uid() { if (N.profiles.id) return 'p' + N.profiles.id; var u = N.session && N.session.user; return N.isLoggedIn() ? 'u' + String((u && (u.user_id || u.id)) || '') : 'guest'; }
  var allMem = null; // read once; every write goes through putBook
  T.reload = function () { allMem = hid = null; clearTimeout(changeT); if (cache) { cache.heroes = {}; cache.last = []; } if (N.ui) N.ui.seen = null; }; // somebody else is watching
  function allBooks() { return allMem || (allMem = N.store.get('taste', {}) || {}); }
  function book() {
    var all = allBooks(), b = all[uid()] || (N.isLoggedIn() ? all.guest : null) || {}; // titles picked as a guest move along with the first sign-in
    return { marks: Object.assign({}, b.marks), asked: !!b.asked, hide: Object.assign({}, b.hide), titles: Object.assign({}, b.titles), off: Object.assign({}, b.off), imp: !!(all[uid()] && all[uid()].imp) };
  }
  function putBook(b) {
    var all = allBooks(), ks = Object.keys(b.marks);
    if (ks.length > MARKMAX) { ks.sort(function (x, y) { return b.marks[x].t - b.marks[y].t; }); ks.slice(0, ks.length - MARKMAX).forEach(function (k) { delete b.marks[k]; }); }
    ks = Object.keys(b.off); if (ks.length > MARKMAX) { ks.sort(function (x, y) { return b.off[x] - b.off[y]; }); ks.slice(0, ks.length - MARKMAX).forEach(function (k) { delete b.off[k]; }); }
    all[uid()] = b; hid = null; N.store.set('taste', all); changed();
  }
  // A new like, favorite, watched mark or hidden title counts at once: new lists are fetched, and Home's picks are chosen again.
  var changeT = null, quiet = false;
  function changed() {
    if (!quiet && N.phone) N.phone.nudge();
    if (cache) delete cache.heroes.picks;
    clearTimeout(changeT); changeT = setTimeout(function () { if (started) { notify(); D.start(); } }, 1200);
  }
  T.touch = changed; // something else that the suggestions look at
  // When each part of a mark was said: to = the opinion (r and f), tw = watched, tl = on the watchlist. A sync keeps the newest of each part,
  // so a like on the TV does not undo a watched mark from the phone. Marks from before this have only t, which counts for what they do say.
  T.times = function (m) {
    function at(own, said) { return own !== undefined && own !== null ? Number(own) || 0 : said ? Number(m.t) || 0 : 0; }
    return { to: at(m.to, m.r || m.f), tw: at(m.tw, m.w), tl: at(m.tl, m.l) };
  };
  function mark(post, fn) {
    var b = book(), id = String(post.id), old = b.marks[id], off = Number(b.off[id]) || 0, t = old ? T.times(old) : { to: off, tw: off, tl: off }, m = Object.assign({}, old), now = Date.now(); // a copy: the kept book is only replaced
    var r = m.r || 0, f = !!m.f, w = !!m.w, l = !!m.l;
    fn(m); m.p = slim(post); m.t = now;
    m.to = (m.r || 0) !== r || !!m.f !== f ? now : t.to; m.tw = !!m.w !== w ? now : t.tw; m.tl = !!m.l !== l ? now : t.tl;
    if (m.r || m.w || m.f || m.l) { b.marks[id] = m; delete b.off[id]; } else { delete b.marks[id]; b.off[id] = m.t; } // off: when it was taken back, for a phone that still has it
    putBook(b);
  }
  // Hidden titles ({id: {p, t}}) and whole genres. They leave every suggestion. A hidden title is then only found by searching, dimmed; a hidden genre stays in Browse, dimmed.
  // Hiding has nothing to do with the opinion: a title that is only disliked is still shown, but never picked for the viewer.
  var hid = null;
  function hides() {
    if (hid && hid.u === uid()) return hid;
    var b = book(); hid = { u: uid(), ids: b.titles, nope: {}, genres: b.hide, any: Object.keys(b.hide).length > 0 };
    Object.keys(b.marks).forEach(function (k) { if (b.marks[k].r < 0) hid.nope[k] = 1; });
    return hid;
  }
  // '' when shown, else what was hidden: 'title' or the genre's name
  T.hidden = function (p) {
    var h = hides(), g = null; if (!p) return '';
    if (h.ids[p.id]) return 'title';
    if (h.any) (p.genre || []).forEach(function (x) { if (x && !g && h.genres[x.slug]) g = x.name || h.genres[x.slug].n; });
    return g || '';
  };
  T.titleHidden = function (id) { return !!hides().ids[id]; };
  T.unwanted = function (p) { return !!T.hidden(p) || !!hides().nope[p && p.id]; }; // not for a list of picks
  T.hideTitle = function (post, on) { var b = book(), id = String(post.id), t = Date.now(); if (on) { b.titles[id] = { p: slim(post), t: t }; delete b.off['t:' + id]; } else { delete b.titles[id]; b.off['t:' + id] = t; } putBook(b); };
  T.genreHidden = function (slug) { return !!hides().genres[slug]; };
  T.hideGenre = function (slug, name, on) { var b = book(), t = Date.now(); if (on) { b.hide[slug] = { n: name, t: t }; delete b.off['g:' + slug]; } else { delete b.hide[slug]; b.off['g:' + slug] = t; } putBook(b); };
  T.book = book; T.slim = slim; // for sync.js and ai.js
  T.keep = function (b) { quiet = true; try { putBook(b); } finally { quiet = false; } }; // from a phone, so no phone has to fetch it
  T.hiddenList = function () {
    var b = book(), out = Object.keys(b.hide).map(function (k) { return { slug: k, name: b.hide[k].n, t: b.hide[k].t }; });
    Object.keys(b.titles).forEach(function (k) { out.push({ post: b.titles[k].p, t: b.titles[k].t }); });
    return out.sort(function (x, y) { return (x.post ? 1 : 0) - (y.post ? 1 : 0) || y.t - x.t; });
  };
  T.asked = function () { return book().asked; };
  T.rating = function (id) { var m = book().marks[String(id)]; return (m && m.r) || 0; };
  T.watched = function (id) { var m = book().marks[String(id)]; return !!(m && m.w); };
  T.watchedMap = function () { var m = book().marks, o = {}; Object.keys(m).forEach(function (k) { if (m[k].w) o[k] = 1; }); return o; };
  // once: titles finished before the app kept watched marks
  T.importFinished = function () {
    var b = book(), h = N.store.get('history', {}); if (b.imp) return;
    Object.keys(h).forEach(function (id) {
      var x = h[id], r = N.progress.get(id), m = b.marks[id] || { t: x.ts };
      if (m.w || !x.post || !N.progress.finished(r, x.post) || (opts(x.post).is_series && Date.now() - x.ts < 14 * DAY)) return;
      m.w = 1; delete m.tw; if (!m.p) m.p = slim(x.post); b.marks[id] = m;
    });
    b.imp = true; putBook(b);
  };
  // finished or marked as watched: the ones you liked first, then the latest; a rewatch in progress is under Continue watching
  T.again = function () {
    var ms = book().marks, loc = N.store.get('wpLocal', {});
    function liked(m) { var o = T.opinionOf(m); return o === 'love' ? 2 : o === 'like' ? 1 : 0; }
    return Object.keys(ms).filter(function (id) {
      var m = ms[id], l = loc[id]; if (!m.w || m.r < 0 || !m.p) return false;
      return !(l && l.at > m.t && Date.now() - l.at < 14 * DAY && !N.progress.finished(l, m.p));
    }).map(function (id) { return ms[id]; }).sort(function (a, b) { return liked(b) - liked(a) || b.t - a.t; }).map(function (m) { return m.p; });
  };
  T.rate = function (post, r) { mark(post, function (m) { m.r = r; }); };
  // The one opinion about a title: 'nope' (r below 0), 'like' (r above 0), 'love' (f, 30nama's own Favorites) or ''. Both liked and a favorite, from before there was one button, is love.
  T.opinionOf = function (m) { return !m ? '' : m.r < 0 ? 'nope' : m.f ? 'love' : m.r > 0 ? 'like' : ''; };
  T.opinion = function (id) { return T.opinionOf(book().marks[String(id)]) || (!judged[uid() + ':' + id] && N.lib.has('favorite', id) ? 'love' : ''); };
  // Saved here at once; 30nama's Favorites follow. One call there both adds and removes, so they go one after another. Rejects when that list could not be changed.
  var favWork = Promise.resolve(), judged = {}; // judged: answered here since the app opened, which counts before 30nama's list has followed
  T.judge = function (post, o) {
    var u = uid(), was = T.opinion(post.id) === 'love'; judged[u + ':' + post.id] = 1; if (o !== 'love') unlist(post);
    mark(post, function (m) { m.r = o === 'nope' ? -1 : o === 'like' ? 1 : 0; m.f = o === 'love' ? 1 : 0; });
    if (!N.isLoggedIn()) return Promise.resolve();
    var work = favWork.then(function () { return N.lib.fresh(); }).then(function () {
      var love = T.opinionOf(book().marks[String(post.id)]) === 'love';
      if (u === uid() && N.lib.has('favorite', post.id) !== love) return N.lib.toggle('favorite', post.id, post);
    });
    favWork = work.catch(function () {});
    return o === 'love' || was ? work : favWork; // without a love before or after, there was nothing to change there
  };
  function unlist(post, key) { var l = open().lists[key || favKey()]; if (l) l.p = l.p.filter(function (p) { return String(p.id) !== String(post.id); }); }
  T.setWatched = function (post, w) { mark(post, function (m) { m.w = w ? 1 : 0; }); N.ui.seen = T.watchedMap(); };
  T.noteList = function (post, group, on) {
    if (!on) unlist(post, group === 'favorite' ? favKey() : savedKey());
    mark(post, function (m) { m[group === 'favorite' ? 'f' : 'l'] = on ? 1 : 0; });
  };
  T.finish = function (posts) { posts.forEach(function (p) { T.rate(p, 1); }); var b = book(); b.asked = true; putBook(b); };
  T.count = function () { var m = book().marks; return Object.keys(m).filter(function (k) { return m[k].r > 0 || (m[k].f && !(m[k].r < 0)); }).length; };
  T.reset = function () {
    // newer than what a phone has, or the next sync would bring the likes back
    var b = book(); Object.keys(b.marks).forEach(function (k) { var m = b.marks[k]; if (!(m.r > 0 || m.f || m.l)) return; if (m.w || m.r < 0) { var t = T.times(m), now = Date.now(); b.marks[k] = { p: m.p, t: now, w: m.w, r: m.r < 0 ? -1 : 0, to: m.r < 0 ? t.to : now, tw: t.tw, tl: now }; } else { delete b.marks[k]; b.off[k] = Date.now(); } });
    b.asked = true; putBook(b);
  };

  // what has been learned: how much each genre and kind is liked, from -1 to 1
  function profile(favorites) {
    var P = { genres: {}, kinds: {}, seen: {}, anchors: [] }, sig = {}, marks = book().marks, hist = N.store.get('history', {});
    Object.keys(hist).forEach(function (id) {
      var h = hist[id], r = N.progress.get(id), f = r && r.duration ? r.time / r.duration : 0.5, series = opts(h.post).is_series, days = (Date.now() - h.ts) / DAY;
      P.seen[id] = 1;
      sig[id] = { p: h.post, w: f >= 0.6 || (series && f >= 0.3) ? 1.5 : f < 0.1 && days > 14 && !series ? -0.5 : 0.3, t: h.ts };
    });
    ['wpLocal', 'wpServer'].forEach(function (k) { Object.keys(N.store.get(k, {})).forEach(function (id) { P.seen[id] = 1; }); });
    Object.keys(hides().ids).forEach(function (id) { P.seen[id] = 1; }); // hiding says nothing about genres
    (favorites || []).forEach(function (p, i) { P.seen[p.id] = 1; sig[p.id] = { p: p, w: 3, t: Date.now() - (i + 1) * 7 * DAY, liked: true }; });
    Object.keys(marks).forEach(function (id) {
      var m = marks[id], o = T.opinionOf(m), s0 = sig[id];
      if (m.r || m.w || m.f) P.seen[id] = 1;
      sig[id] = { p: m.p, w: o === 'nope' ? -3 : o === 'love' ? 3 : o === 'like' ? 2 : Math.max(s0 ? s0.w : 0, 1), t: m.t, liked: o === 'love' || o === 'like' || (!o && !!s0 && !!s0.liked) };
    });
    var gs = {}, gn = {}, ks = {}, kn = {}, list = Object.keys(sig).map(function (id) { return sig[id]; });
    list.forEach(function (s) {
      // recent opinions count more; old ones fade but never disappear
      var w = s.w / 3 * Math.max(0.35, Math.pow(0.5, Math.max(0, Date.now() - s.t) / DAY / 180)), k = kind(s.p);
      slugs(s.p).forEach(function (g) { gs[g] = (gs[g] || 0) + w; gn[g] = (gn[g] || 0) + 1; });
      ks[k] = (ks[k] || 0) + w; kn[k] = (kn[k] || 0) + 1;
    });
    // dividing by (n + 2) keeps one title from deciding everything
    Object.keys(gs).forEach(function (g) { P.genres[g] = gs[g] / (gn[g] + 2); });
    Object.keys(ks).forEach(function (k) { P.kinds[k] = ks[k] / (kn[k] + 2); });
    P.anchors = list.filter(function (s) { return s.w >= 1.5 && slugs(s.p).length; }).sort(function (a, b) { return b.t - a.t; });
    P.ready = Object.keys(P.genres).some(function (g) { return P.genres[g] > 0; });
    function weight(g) { return g === 'drama' ? 0.6 : 1; } // nearly every title is tagged drama, so it says the least
    P.top = function (n) {
      return Object.keys(P.genres).filter(function (g) { return P.genres[g] > 0 && !T.genreHidden(g); }).sort(function (a, b) { return P.genres[b] * weight(b) - P.genres[a] * weight(a) || (a < b ? 1 : -1); }).slice(0, n);
    };
    P.fit = function (gl) { return gl.length ? gl.reduce(function (s, g) { return s + (P.genres[g] || 0) * weight(g); }, 0) / gl.length : 0; };
    P.score = function (p, w) { return 1.6 * P.fit(slugs(p)) + 0.4 * (P.kinds[kind(p)] || 0) + 0.12 * (quality(p) - 7) + 0.15 * rnd(String(p.id), w); };
    return P;
  }

  /* ---------- lists ---------- */
  var D = N.discover = { slim: slim }, VER = 2, LOOK = 2, THEMES = 6, STUDIOS = 4, PER = 14, KEEP = 40;
  var cache = null, home = {}, running = false, again = false, started = false, fails = 0, noCharts = false, allowed = null, subs = [], saveT = null;
  function month() { var d = new Date(); return d.getFullYear() + '-' + (d.getMonth() + 1); }
  function thisYear() { return new Date().getFullYear(); }
  function season() { return thisYear() - (new Date().getMonth() < 2 ? 1 : 0); } // in January and February "this year" still includes last year's titles
  function open() {
    if (!cache) cache = unpack(N.store.get('disc', null));
    if (!cache || cache.v !== VER || cache.lang !== N.lang) cache = { v: VER, lang: N.lang, week: 0, slot: 0, lists: {}, found: cache && cache.lang === N.lang ? cache.found : {}, heroes: {}, last: [], look: cache && cache.look };
    // titles are looked up in a better way since LOOK was raised: what was not found before is asked for again
    if (cache.look !== LOOK) { Object.keys(cache.found).forEach(function (k) { if (!cache.found[k].p) delete cache.found[k]; }); cache.look = LOOK; }
    if (cache.week !== weekNow()) {
      cache.week = weekNow();
      Object.keys(cache.lists).forEach(function (k) {
        if (k.indexOf('service:') === 0 && Date.now() - cache.lists[k].t < 21 * DAY) return; // stays up until its next list is ready
        if (k.indexOf('month:' + month() + ':') !== 0 && k.indexOf('favorites:') !== 0 && k.indexOf('watchlist:') !== 0) delete cache.lists[k];
      });
      Object.keys(cache.found).forEach(function (k) { var f = cache.found[k]; if (Date.now() - f.t > (f.p ? 60 : 7) * DAY) delete cache.found[k]; });
    }
    return cache;
  }
  // on disk every title is kept once and lists only name it, so longer lists still fit
  function pack() {
    var o = { v: cache.v, look: cache.look, lang: cache.lang, week: cache.week, slot: cache.slot, heroes: cache.heroes, last: cache.last, posts: {}, lists: {}, found: {} };
    function id(p) { if (!o.posts[p.id]) o.posts[p.id] = p; return p.id; }
    Object.keys(cache.lists).forEach(function (k) { o.lists[k] = { t: cache.lists[k].t, p: cache.lists[k].p.map(id) }; });
    Object.keys(cache.found).forEach(function (k) { var f = cache.found[k]; o.found[k] = { t: f.t, p: f.p ? id(f.p) : 0 }; });
    return JSON.stringify(o);
  }
  function unpack(o) {
    if (!o || !o.posts) return o;
    var ps = o.posts; delete o.posts;
    Object.keys(o.lists).forEach(function (k) { o.lists[k].p = o.lists[k].p.map(function (i) { return ps[i]; }).filter(Boolean); });
    Object.keys(o.found).forEach(function (k) { o.found[k].p = ps[o.found[k].p] || 0; });
    return o;
  }
  function flush() {
    saveT = null;
    if (N.nav && N.nav.isFast && N.nav.isFast()) { save(); return; } // not while the user is scrolling
    try { localStorage.setItem('n30.disc', pack()); } catch (e) { cache.found = {}; try { localStorage.setItem('n30.disc', pack()); } catch (x) { N.store.del('disc'); } }
  }
  function save() { if (!saveT) saveT = setTimeout(flush, 4000); }
  function list(key) { var e = open().lists[key]; return e ? e.p : []; }
  function fresh(key, age) { var e = open().lists[key]; return !!e && Date.now() - e.t < age; }
  function notify() { subs.slice().forEach(function (fn) { try { fn(); } catch (e) { try { console.warn('discover', e && e.message); } catch (x) {} } }); }
  D.on = function (fn) { subs.push(fn); };
  D.off = function (fn) { var i = subs.indexOf(fn); if (i >= 0) subs.splice(i, 1); };

  function get(name, params, now) { return N.api.get(name, params, { bg: !now }); }
  function postsOf(r) { return ((r && (r.posts || r.items || r.list)) || []).map(function (x) { return x && x.post ? x.post : x; }).filter(function (x) { return x && x.id; }); }
  function query(q, page, now) {
    var f = { type: [q.type], stream: 'true' };
    if (q.genre && q.genre.length) f.genre = q.genre;
    if (q.lang) f.language = q.lang;
    if (q.channel) f.channel = q.channel;
    if (q.min) f.min_year = String(q.min);
    if (q.max) f.max_year = String(q.max);
    if (q.score) f.imdb_rate = q.score;
    return get('advanced_search', { parameters: JSON.stringify(f), orderby: q.sort || 'favorite', order: 'DESC', page: page }, now).then(function (r) {
      // 30nama ignores a filter it does not know, so check what came back
      return postsOf(r).filter(function (p) {
        var k = opts(p).is_series, g = slugs(p), nets = p.network instanceof Array ? p.network : [];
        return shown(p) && (q.type === 'movie' ? !k : q.type === 'series' ? k : kind(p) === 'anime') &&
          (q.genre || []).every(function (x) { return g.indexOf(x) >= 0; }) &&
          (!q.channel || nets.some(function (n) { return String((n && n.name) || n).toLowerCase().indexOf(q.channel.toLowerCase()) >= 0; }));
      });
    });
  }
  D.query = query;
  function paged(q, page) { return query(q, page).then(function (ps) { return ps.length || page === 1 ? ps : query(q, 1); }); }
  // two pages when one is short, so a list lasts the week
  function twoPages(q, page) { return paged(q, page).then(function (ps) { return ps.length < 8 || ps.length >= 32 ? ps : query(q, page + 1).then(function (more) { return uniq(ps.concat(more)); }, function () { return ps; }); }); }
  function pages(q, from, n, all) {
    all = all || [];
    return n ? query(q, from).then(function (ps) { return pages(q, from + 1, n - 1, all.concat(ps)); }) : Promise.resolve(all);
  }

  function imdbId(p) { var i = p.score && p.score.imdb, m = /tt\d{6,10}/.exec(String((i && i.link) || p.imdb_id || '')); return m ? m[0] : ''; }
  // What to ask 30nama when a title is not among the first results. Its names end with the year ("Frankenstein 2025"), which helps
  // when many share the name. It may also write one differently: "500 Days of Summer", "The Godfather: Part II", "Ford v. Ferrari".
  function otherNames(title, y, many) {
    var parts = title.split(/[():]/).map(function (s) { return s.trim(); }), words = N.tmdb._norm(title).split(' '), out = many && y ? [title + ' ' + y] : [];
    if (parts.length > 1) out = out.concat(parts.filter(function (s) { return s.length > 3; }));
    var long = words.reduce(function (a, b) { return b.length > a.length ? b : a; });
    if (words.length > 1 && long.length > 5) out.push(long);
    // other signs in the name: "WALL·E 2008" for WALL-E has "E 2008" in it, and "Thunderbolts" has no star
    if (words.join(' ') !== title.toLowerCase()) { if (y) out.push(words[words.length - 1] + ' ' + y); if (words.length === 1) out.push(words[0]); }
    return out;
  }
  // one title by name, checked against its IMDb number when both sides have one; matches are remembered for weeks
  function fkey(it) { return it.t + '|' + it.y + '|' + (it.s ? 1 : 0); }
  function find(title, y, series, id, now, again) {
    var key = title + '|' + y + '|' + (series ? 1 : 0), c = open(), f = !again && c.found[key], norm = N.tmdb._norm, strip = N.tmdb._stripYear;
    if (f && (f.p || Date.now() - f.t < 2 * DAY)) return Promise.resolve(f.p || null);
    var names = [title];
    function ask(i) { return get('search', { query: names[i], streamonly: 0, page: 1 }, now).then(function (r) {
      var want = norm(title), best = null, bs = -1;
      postsOf(r).forEach(function (p) {
        if (!!opts(p).is_series !== !!series || !shown(p)) return;
        var pid = id && imdbId(p); if (pid) { if (pid === id) { best = p; bs = 1e6; } return; }
        var py = year(p); if (y && py && Math.abs(py - y) > 1) return;
        var en = (p.title && p.title.english) || '', exact = norm(strip(en)) === want || norm(en) === want, s = exact ? 1 : N.tmdb._sim(strip(en), title);
        if (i ? !exact : s < 0.8) return; // the wider second searches must give the very name
        s = (exact ? 100 : 0) + log10(1 + saves(p));
        if (s > bs) { bs = s; best = p; }
      });
      if (!best && !i) names = names.concat(otherNames(title, y, postsOf(r).length >= 20));
      if (!best && i + 1 < names.length) return ask(i + 1);
      c.found[key] = { t: Date.now(), p: best ? slim(best) : 0 };
      return best;
    }); }
    return ask(0);
  }
  function findAll(items) {
    var out = [];
    return items.reduce(function (pr, it) { return pr.then(function () { return find(it.t, it.y, it.s); }).then(function (p) { if (p) out.push(p); }); }, Promise.resolve()).then(function () { return out; });
  }
  /* ---------- streaming services and studios ---------- */
  // Well-rated titles trending on a service in the US, from JustWatch's public list: { movie: [...], series: [...] }. No account detail is sent.
  // `all`: up to 300 of each kind for the service's own screen, otherwise the first 60 for Home
  var charts = {};
  function chart(s, all) {
    var id = s.id + (all ? ':all' : ''), c = charts[id], from = all ? [0, 100, 200] : [0]; if (c && Date.now() - c.t < DAY / 4) return Promise.resolve(c.v);
    function f(type) { return { packages: [s.pack], objectTypes: [type], imdbScore: { min: 7 } }; }
    function q(k) { return from.map(function (n) { return k + n + ':popularTitles(country:US,filter:$' + k + ',first:' + (all ? 100 : 60) + ',offset:' + n + ',sortBy:TRENDING){edges{node{content(country:US,language:en){title originalReleaseYear externalIds{imdbId} scoring{imdbVotes}}}}}'; }).join(' '); }
    return fetch('https://apis.justwatch.com/graphql', { method: 'POST', headers: { 'Content-Type': 'application/json' },
      body: JSON.stringify({ query: 'query($movie:TitleFilter,$series:TitleFilter){' + q('movie') + ' ' + q('series') + '}', variables: { movie: f('MOVIE'), series: f('SHOW') } }) })
      .then(function (r) { if (!r.ok) throw new Error('charts ' + r.status); return r.json(); }).then(function (j) {
        var v = {}; if (!j || !j.data) throw new Error('charts');
        ['movie', 'series'].forEach(function (k) {
          var seen = {};
          v[k] = from.reduce(function (l, n) { return l.concat((j.data[k + n] && j.data[k + n].edges) || []); }, []).map(function (e) { return e.node.content; })
            .filter(function (x) { return x.title && x.scoring && x.scoring.imdbVotes >= 3000; }) // a high score from a handful of votes says nothing
            .map(function (x) { return { t: x.title, y: x.originalReleaseYear || 0, s: k === 'series', i: (x.externalIds && x.externalIds.imdbId) || '' }; })
            .filter(function (x) { var n = x.i || x.t + x.y; return !seen[n] && (seen[n] = 1); });
        });
        if (!v.movie.length && !v.series.length) throw new Error('charts empty');
        charts[id] = { t: Date.now(), v: v }; return v;
      });
  }
  // A list from outside names hundreds of titles, and searching 30nama finds one title per request. So its most saved well-rated
  // titles are read first, a whole page per request, and only what they lack is searched by name. Kept in memory only.
  var pools = {}, POOL = 12;
  function pool(k) { var id = N.lang + k, o = pools[id]; if (!o || Date.now() - o.t > DAY / 4) o = pools[id] = { t: Date.now(), next: 1, ids: {}, names: {} }; return o; }
  function learn(k) {
    var o = pool(k), norm = N.tmdb._norm;
    return query({ type: k, score: 7 }, o.next++, true).then(function (ps) {
      if (!ps.length) o.next = POOL + 1;
      ps.forEach(function (p) {
        var x = { p: slim(p), i: imdbId(p) }, n = norm(N.tmdb._stripYear((p.title && p.title.english) || ''));
        if (x.i) o.ids[x.i] = x; if (n) (o.names[n] = o.names[n] || []).push(x);
      });
    });
  }
  function pooled(it) {
    var o = pool(it.s ? 'series' : 'movie'); if (it.i && o.ids[it.i]) return o.ids[it.i].p;
    var x = (o.names[N.tmdb._norm(it.t)] || []).filter(function (x) { var y = year(x.p); return !(x.i && it.i) && it.y && y && Math.abs(y - it.y) <= 1; })[0];
    return x ? x.p : null;
  }
  // by the listed name, then by the English name (JustWatch lists some anime under the Japanese one)
  function match(it, now, again) {
    var known = pooled(it); if (known) return Promise.resolve(known);
    return find(it.t, it.y, it.s, it.i, now, again).then(function (p) {
      if (p || !it.i) return p;
      return fetch('https://v3-cinemeta.strem.io/meta/' + (it.s ? 'series' : 'movie') + '/' + it.i + '.json').then(function (r) { return r.ok ? r.json() : null; }).catch(function () { return null; }).then(function (j) {
        var n = j && j.meta && j.meta.name;
        return n && N.tmdb._norm(n) !== N.tmdb._norm(it.t) ? find(n, it.y, it.s, it.i, now, again) : null;
      }).then(function (p) { if (p) open().found[fkey(it)] = { t: Date.now(), p: slim(p) }; return p; }, function (e) { delete open().found[fkey(it)]; throw e; });
    });
  }
  // For Search: every title kept from Home's lists, and the bundled award and studio titles, which 30nama is asked for only when one is chosen.
  var films = null;
  D.posts = function () {
    var c = open(), ps = [];
    Object.keys(c.lists).forEach(function (k) { ps = ps.concat(c.lists[k].p); });
    Object.keys(c.found).forEach(function (k) { if (c.found[k].p) ps.push(c.found[k].p); });
    return ps;
  };
  D.films = function () {
    if (films) return films;
    var seen = {}; films = [];
    function add(x, series) { if (!seen[x[2]]) { seen[x[2]] = 1; films.push({ t: x[0], y: x[1], s: series, i: x[2] }); } }
    N.catalogue.studios.forEach(function (s) { s.items.forEach(function (x) { add(x, false); }); });
    N.catalogue.awards.forEach(function (a) { a.items.forEach(function (x) { add(x, a.kind === 'series'); }); });
    return films;
  };
  D.lookup = function (it) { return match(it, true).then(function (p) { save(); return p; }); };
  function matchSome(items, n) {
    var out = [];
    return items.reduce(function (pr, it) { return pr.then(function () { return out.length < n ? match(it) : null; }).then(function (p) { if (p) out.push(p); }); }, Promise.resolve()).then(function () { return out; });
  }
  function mixed(v) { var out = []; for (var i = 0; i < 16; i++) ['series', 'movie'].forEach(function (k) { if (v[k][i]) out.push(v[k][i]); }); return out; }
  function runService(s) {
    var key = 'service:' + s.id;
    if (noCharts || fails >= 2 || fresh(key, 2 * DAY)) return Promise.resolve();
    // JustWatch being away must not hold up the lists that come from 30nama
    return whenIdle().then(function () { return chart(s); }).then(function (v) { return step(key, 2 * DAY, function () { return matchSome(mixed(v), 26); }); }, function () { noCharts = true; });
  }
  // a few studios a week, each time with the next part of its best films
  function studios() { var l = N.catalogue.studios, out = []; for (var i = 0; i < STUDIOS; i++) out.push(l[(weekNow() * STUDIOS + i) % l.length]); return out; }
  function studioFilms(s) {
    var start = Math.floor(weekNow() * STUDIOS / N.catalogue.studios.length) * 24, o = news().studios[s.id], l = ((o && o.l) || []).slice(0, 12);
    for (var i = 0; i < Math.min(24, s.items.length); i++) l.push(s.items[(start + i) % s.items.length]);
    return matchSome(l.map(film), 34).then(function (ps) { return goodFilms(s, ps); });
  }
  function film(x) { return { t: x[0], y: x[1], s: false, i: x[2] }; }
  function shelf(id) { return N.catalogue.services.concat(N.catalogue.studios).filter(function (s) { return s.id === id; })[0]; }
  D.shelfName = function (id) { var s = shelf(id); return s ? (N.lang === 'fa' ? s.fa : s.en) : ''; };
  D.isStudio = function (id) { return !!(shelf(id) || {}).items; };
  // The next part of a service or studio for its own screen, given as soon as anything is found; the screen asks on until it is full.
  // Parts are kept for a while, so going back to the screen shows the same titles in the same places.
  var shelves = {};
  function shelfList(id, k) {
    var key = N.lang + ':' + id + ':' + k, c = shelves[key];
    if (!c || Date.now() - c.t > DAY / 4) c = shelves[key] = { t: Date.now(), k: k, s: shelf(id), left: null, ids: {}, dry: false, parts: [] };
    return c;
  }
  D.shelfHot = function (id, k, page) { var x = shelfList(id, k).parts[page - 1]; return !!(x && x.done); };
  D.shelf = function (id, k, page) {
    var c = shelfList(id, k), x = c.parts[page - 1];
    if (x) return x.p;
    x = c.parts[page - 1] = {};
    x.p = (c.left ? Promise.resolve() : (c.s.items ? Promise.resolve(films(c.s).map(film)) : chart(c.s, true).then(function (v) { return v[k]; })).then(function (l) { c.left = l; }))
      .then(function () { return nextPart(c, 0); })
      .then(function (ps) { x.done = true; save(); return { posts: ps, pages: c.left.length ? page + 1 : page }; }, function (e) { c.parts.length = page - 1; throw e; });
    return x.p;
  };
  function nextPart(c, turn) {
    var got = [], drop = [];
    function give(it, p) { drop.push(it); if (p && !c.ids[p.id] && (!c.s.items || goodFilms(c.s, [p]).length)) { c.ids[p.id] = 1; got.push(p); } }
    function trim() { c.left = c.left.filter(function (it) { return drop.indexOf(it) < 0; }); return got; }
    c.left.forEach(function (it) {
      if (got.length >= 42) return;
      var f = open().found[fkey(it)], p = (f && f.p) || pooled(it); if (p) give(it, p);
    });
    trim();
    if (got.length || !c.left.length || turn > 3) return Promise.resolve(got);
    if (!c.dry && pool(c.k).next <= POOL) return Promise.all([learn(c.k), learn(c.k)]).then(function () { c.dry = c.left.filter(pooled).length < 3; }, function () { c.dry = true; }).then(function () { return nextPart(c, turn + 1); });
    var failed = null, ok = 0;
    return Promise.all(c.left.slice(0, 6).map(function (it) { return match(it, true).then(function (p) { ok++; give(it, p); }, function (e) { failed = e; }); })).then(function () {
      if (!ok) throw failed;
      trim(); return got.length ? got : nextPart(c, turn + 1);
    });
  }
  function absent(it) {
    return { id: 'none:' + it.t + '|' + it.y, absent: true, title: { english: it.t + (it.y ? ' ' + it.y : '') }, info: { year: it.y || '' }, options: { is_series: !!it.s },
      image: { poster: { jpg: { medium: it.i ? 'https://images.metahub.space/poster/medium/' + it.i + '/img' : '' } } } };
  }
  // A listed title by its known name and poster, until 30nama's own is there. `coming()` gives that one, or an absent title.
  function coming(it) {
    var o = absent(it), work = null; o.id = 'wait:' + it.t + '|' + it.y; o.absent = false;
    o.coming = function () { return work || (work = match(it, true).then(function (p) { save(); return p || absent(it); }, function (e) { work = null; throw e; })); };
    return o;
  }
  // One page of a list whose names are known beforehand: it shows at once, and each title is looked up on 30nama while it is on screen.
  // What was found before is used as it is, and asked for again in the background when that was long ago.
  function resolve(l, page, n) {
    var at = {}, all = [], notes = {};
    // each title once, with who was honoured and when: a series often stands for several people
    l.forEach(function (it) {
      var k = N.tmdb._norm(it.t) + (it.s ? '|s' : '|' + (it.y || it.h)), o = at[k];
      if (!o) { o = at[k] = { it: it, who: [] }; all.push(o); }
      if (it.p) o.who.push(it.p + ' · ' + it.h);
    });
    var ps = all.slice((page - 1) * n, page * n).map(function (o) {
      var it = o.it, f = open().found[fkey(it)], p = (f && f.p) || pooled(it) || (f ? absent(it) : coming(it));
      if (f && Date.now() - f.t > (f.p ? 30 : 2) * DAY) match(it, false, true).then(save, function () {});
      if (o.who.length) notes[p.id] = (notes[p.id] || []).concat(o.who);
      return p;
    });
    return Promise.resolve({ notes: notes, posts: uniq(ps), pages: Math.max(1, Math.ceil(all.length / n)) });
  }

  /* ---------- awards ---------- */
  // an item is [title, year, IMDb number, year honoured, 1 when it won, who was honoured for it]
  // The bundled lists go up to the year below. Later winners and nominees are read from Wikipedia's award tables, one page at a time in the background.
  var KNOWN = 2025, extra = null;
  function mains() { return N.catalogue.awards.filter(function (a) { return !a.sub; }); } // acting, directing and the like are read only when opened
  function news() { return extra || (extra = N.store.get('awardNews', null) || { awards: {}, studios: {} }); }
  function plain(h) { var d = document.createElement('textarea'); d.innerHTML = h.replace(/<sup[\s\S]*?<\/sup>/g, '').replace(/<[^>]+>/g, ''); return d.value.replace(/\s+/g, ' ').trim(); }
  // [title, 0, '', year honoured, won] for every row that names a title; `year` is given for a festival's own page
  // with `who`, the first cell of a row names the person; a second film of the same person shares that cell
  D._rows = function (h, year, who) {
    var out = [];
    (year ? [h] : h.match(/<table[^>]*wikitable[\s\S]*?<\/table>/g) || []).forEach(function (t) {
      var y = year || 0, name = '', span = 0;
      if (who && !/^year/i.test(plain((/<th[\s\S]*?<\/th>/.exec(t) || [''])[0]))) return; // tables of records
      t.split(year ? /<tr|<li/ : /<tr/).slice(1).forEach(function (r) {
        var i = /<i[ >][\s\S]*?<\/i>/.exec(r), before = i ? r.slice(0, i.index) : r, m = year ? null : /\b((?:19|20)\d\d)\b/.exec(plain('<' + before));
        if (m) y = Number(m[1]);
        if (who) {
          var cells = before.split('<td').slice(1); if (i) cells.pop();
          cells = cells.filter(function (c) { return !/^(19|20)\d\d/.test(plain('<td' + c)); });
          if (span > 0) span--; // the name of the row above also counts here
          else if (cells.length) { name = plain('<td' + cells[0]).replace(/[\s‡†*§#^]+$/, ''); span = Number((/^[^>]*rowspan="?(\d+)/.exec(cells[0]) || [0, 1])[1]) - 1; }
        }
        if (!i || !y) return;
        var title = plain(i[0]);
        if (title) out.push([title, 0, '', y, /background(-color)?:\s*#?(FAEB86|B0C4DE|EEDD82)/i.test(before) || i[0].indexOf('<b>') >= 0 || /<b>(?:(?!<\/b>)[\s\S])*$/.test(before) ? 1 : 0].concat(name ? [name] : []));
      });
    });
    return out;
  };
  D._competition = function (h) {
    var best = '', n = 0;
    h.split(/<h[2345](?=[ >])/).slice(1).forEach(function (x) {
      var c = x.split('<i').length; if (/^(main |in |feature film |official )*competition/i.test(plain('<' + x.slice(0, x.indexOf('</h')))) && c > n) { n = c; best = x; }
    });
    return best;
  };
  function wiki(page) {
    return fetch('https://en.wikipedia.org/w/api.php?action=parse&prop=text&redirects=1&format=json&formatversion=2&origin=*&page=' + encodeURIComponent(page)).then(function (r) { if (!r.ok) throw new Error('wiki ' + r.status); return r.json(); })
      .then(function (j) { return (j.parse && j.parse.text) || ''; });
  }
  function readAward(a) {
    var always = !D.hasNominees(a) || a.id === 'cannes', y = new Date().getFullYear();
    return wiki(a.page).then(function (h) {
      if (a.id === 'venice-director') h = h.split('id="Defunct')[0]; // older prizes of the same name
      var l = D._rows(h, 0, a.who).filter(function (x) { return x[3] >= KNOWN; }); if (always) l.forEach(function (x) { x[4] = 1; });
      return a.id !== 'cannes' ? l : wiki(y + ' Cannes Film Festival').then(function (c) { return l.concat(D._rows(D._competition(c), y).map(function (x) { x[4] = 0; return x; })); }, function () { return l; });
    });
  }
  // new films of a studio, by its Wikidata number
  function readStudio(s) {
    var q = 'SELECT ?i ?t (MIN(YEAR(?d)) AS ?y) WHERE{VALUES ?c{' + s.codes.map(function (c) { return 'wd:' + c; }).join(' ') + '} ?f ' + (s.id === 'a24' ? 'wdt:P272|wdt:P750' : 'wdt:P272') + ' ?c; wdt:P345 ?i; wdt:P577 ?d. FILTER(?d>="' + (KNOWN + 1) + '-01-01T00:00:00Z"^^xsd:dateTime && ?d<=NOW()) ?f rdfs:label ?t FILTER(lang(?t)="en")} GROUP BY ?i ?t LIMIT 60';
    return fetch('https://query.wikidata.org/sparql?format=json&query=' + encodeURIComponent(q)).then(function (r) { if (!r.ok) throw new Error('studio ' + r.status); return r.json(); }).then(function (j) {
      var have = {}; s.items.forEach(function (x) { have[x[2]] = 1; });
      return j.results.bindings.filter(function (b) { return !have[b.i.value]; }).map(function (b) { return [b.t.value, Number(b.y.value) || 0, b.i.value]; });
    });
  }
  // at most `n` old pages are read again each time Home loads
  function refreshNews(n) {
    var jobs = [];
    mains().forEach(function (a) { jobs.push(['awards', a, 7 * DAY, readAward]); });
    studios().forEach(function (s) { jobs.push(['studios', s, 14 * DAY, readStudio]); });
    return readNews(jobs, n);
  }
  function readNews(jobs, n) {
    var x = news();
    return jobs.filter(function (j) { var o = x[j[0]][j[1].id]; return !o || Date.now() - o.t > j[2]; }).slice(0, n).reduce(function (pr, j) {
      return pr.then(whenIdle).then(function () { return j[3](j[1]); }).then(function (l) { x[j[0]][j[1].id] = { t: Date.now(), l: l }; merged = {}; N.store.set('awardNews', x); }, function () {});
    }, Promise.resolve());
  }
  var merged = {};
  // bundled entries plus what was read later, newest year first, winners first
  function entries(a) {
    if (merged[a.id]) return merged[a.id];
    var o = news().awards[a.id], out = a.items.slice(), at = {}, norm = N.tmdb._norm;
    if (o && o.l.length) {
      var key = function (x) { return x[3] + norm(x[0]) + norm(x[5] || ''); };
      out.forEach(function (x, i) { if (x[3] >= KNOWN - 1) at[key(x)] = i; });
      o.l.forEach(function (x) {
        var k = key(x), i = at[k];
        if (i === undefined) { at[k] = out.length; out.push([x[0], a.kind === 'movie' ? x[3] : 0, '', x[3], x[4], x[5]]); }
        else if (x[4] && !out[i][4]) { out[i] = out[i].slice(); out[i][4] = 1; }
      });
      out = out.map(function (x, i) { return [x, i]; }).sort(function (p, q) { return q[0][3] - p[0][3] || q[0][4] - p[0][4] || p[1] - q[1]; }).map(function (p) { return p[0]; });
    }
    return (merged[a.id] = out);
  }
  function films(s) { var o = news().studios[s.id]; return ((o && o.l) || []).concat(s.items); }
  // a new film counts once viewers rate it well; the bundled ones already passed
  function goodFilms(s, ps) { var o = news().studios[s.id], bare = {}; ((o && o.l) || []).forEach(function (x) { bare[N.tmdb._norm(x[0])] = 1; }); return ps.filter(function (p) { return !p || !bare[N.tmdb._norm(N.tmdb._stripYear((p.title && p.title.english) || ''))] || imdb(p).s >= 6.8; }); }
  function entry(a) { return function (x) { return { t: x[0], y: x[1], s: a.kind === 'series', i: x[2], h: x[3], w: x[4], p: x[5] }; }; }
  function award(id) { return N.catalogue.awards.filter(function (a) { return a.id === id; })[0]; }
  function won(x) { return x.w; }
  D.awardName = function (a) { return N.lang === 'fa' ? a.fa : a.en; };
  D.award = award;
  D.hasNominees = function (a) { return !a.wins; };
  // a ceremony and its awards, the main one first
  D.ceremony = function (a) { return N.catalogue.ceremonies.filter(function (c) { return c.id === a['in']; })[0]; };
  D.ceremonies = function () { return N.catalogue.ceremonies.map(function (c) { return { name: D.awardName(c), awards: N.catalogue.awards.filter(function (a) { return a['in'] === c.id; }) }; }); };
  D.category = function (a) { return N.lang === 'fa' ? a.catFa : a.cat; };
  D.awardYears = function () {
    var ys = {}; mains().forEach(function (a) { if (D.hasNominees(a)) entries(a).forEach(function (x) { if (!x[4]) ys[x[3]] = (ys[x[3]] || 0) + 1; }); });
    return Object.keys(ys).filter(function (y) { return y >= 1990 && ys[y] >= 8; }).map(Number).sort(function (x, y) { return y - x; });
  };
  // everything nominated in one year, winners first; each title once
  function nominees(year) {
    var at = {}, out = [];
    mains().forEach(function (a) { entries(a).map(entry(a)).forEach(function (x) {
      if (x.h !== year) return;
      var k = N.tmdb._norm(x.t) + (x.s ? '|s' : ''), o = at[k];
      if (o) { o.w = o.w || x.w; o.i = o.i || x.i; o.n++; return; }
      x.n = 1; at[k] = x; out.push(x);
    }); });
    return out.sort(function (x, y) { return (y.w || 0) - (x.w || 0) || y.n - x.n; });
  }
  // one page of an award, or of a year across all awards
  D.awardPage = function (o, tab, page) {
    var a = o.id && award(o.id), l = a ? entries(a).map(entry(a)) : nominees(Number(o.year));
    if (a && page === 1) readNews([['awards', a, 7 * DAY, readAward]], 1); // for the next time it is opened
    return resolve(tab === 'winners' ? l.filter(won) : l, page, 7);
  };
  // another year every day, in an order that visits all of them
  function yearOfDay() { var ys = D.awardYears(), r = Math.floor(local() / ys.length); return ys.sort(function (x, y) { return rnd('y' + x, r) - rnd('y' + y, r); })[local() % ys.length]; }

  // the public weekly TMDB trending list, matched to 30nama titles; no account detail is sent
  function trending() {
    return fetch('https://raw.githubusercontent.com/thesaikodelik/30nama-apps/data/trending.json').then(function (r) { if (!r.ok) throw new Error('trending ' + r.status); return r.json(); }).then(function (j) {
      var ls = (j && j.lists) || {}, items = [];
      Object.keys(ls).forEach(function (k) { items = items.concat(ls[k] || []); });
      return findAll(items.slice(0, 20).map(function (x) { return { t: x.title || x.name || '', y: parseInt(x.release_date || x.first_air_date, 10) || 0, s: x.media_type === 'tv' }; }).filter(function (x) { return x.t; }));
    });
  }
  // the Oscars every week, then one more film award and one series award by turns
  function awards() {
    return [award('oscar-picture')].concat(['movie', 'series'].map(function (k) { var l = mains().filter(function (a) { return a.kind === k && a.id !== 'oscar-picture'; }); return l[weekNow() % l.length]; }));
  }
  function winners(a) {
    var l = entries(a).map(entry(a)).filter(won), n = 24, start = weekNow() * n, items = [];
    for (var i = 0; i < Math.min(n, l.length); i++) items.push(l[(start + i) % l.length]);
    return matchSome(items, n);
  }
  function topRated(k, votes) {
    return twoPages({ type: k, score: 8 }, 1 + weekNow() % 4).then(function (ps) {
      var known = ps.filter(function (p) { return imdb(p).v >= votes; });
      return (known.length >= 6 ? known : ps).sort(by(function (p) { return imdb(p).s; }));
    });
  }
  function themePool() {
    var all = N.catalogue.themes, start = weekNow() * THEMES, out = [];
    for (var i = 0; i < THEMES + 4; i++) out.push(all[(start + i) % all.length]);
    function ok(v, l) { return !v || !l || !l.length || l.indexOf(v) >= 0; }
    return out.filter(function (t) { return !(t.genre || []).some(T.genreHidden); }).filter(function (t) { return !allowed || ((t.genre || []).every(function (g) { return ok(g, allowed.genre); }) && ok(t.lang, allowed.language) && ok(t.channel, allowed.channel)); });
  }
  function goodThemes() { return themePool().filter(function (t) { return list('theme:' + t.id).length >= 6; }); }
  function runTheme(t) {
    var n = 1 + Math.floor(weekNow() * THEMES / N.catalogue.themes.length) % 3; // each return of a theme shows its next page
    if (t.slug) return get('archive', { slugs: t.slug, streamonly: 1, orderby: 'favorite', order: 'desc', page: n }).then(function (r) { return postsOf(r).filter(shown); });
    if (!t.gems) return twoPages(t, n);
    // rated highly by few people: found past the most saved titles
    return pages(t, 4 + n * 3, 3).then(function (ps) { return ps.filter(function (p) { var v = imdb(p).v; return v >= 2000 && v <= 90000; }).sort(by(quality)); });
  }
  function favKey() { return 'favorites:' + uid(); }
  D.favorites = function () { return N.isLoggedIn() ? list(favKey()) : []; };
  // the account's watchlist on 30nama, also what was saved on its site or before this app
  function savedKey() { return 'watchlist:' + uid(); }
  D.saved = function () { return N.isLoggedIn() ? list(savedKey()) : []; };
  function taste() { return profile(D.favorites()); }
  function pickQueries(P) {
    if (!P.ready) return [];
    var ks = ['movie', 'series'], out = []; if ((P.kinds.anime || 0) > 0.15) ks.push('anime');
    P.top(3).forEach(function (g) { ks.forEach(function (k) { out.push({ key: 'pick:' + k + ':' + g, q: { type: k, genre: [g], score: 7 } }); }); });
    return out;
  }
  // the newest title you liked, and one of the seven before it by turns
  function anchors(P) {
    var l = P.anchors.slice(0, 8); if (l.length < 2) return l;
    return [l[0], l[1 + weekNow() % (l.length - 1)]];
  }
  // titles by the same genres, for when JustWatch knows too few
  function sameGenres(post) {
    var all = slugs(post), main = all.filter(function (g) { return g !== 'drama'; }).concat(all.filter(function (g) { return g === 'drama'; }));
    function run(n, have) {
      if (!n) return Promise.resolve(have);
      if (main.length < n || have.length >= 12) return run(n - 1, have);
      return query({ type: kind(post), genre: main.slice(0, n), score: 6.5 }, 1).then(function (ps) { return run(n - 1, uniq(have.concat(ps))); });
    }
    function like(o) {
      var g = slugs(o), shared = g.filter(function (x) { return all.indexOf(x) >= 0; }).length, union = all.length + g.length - shared;
      return 2 * shared / Math.max(1, union) + 0.12 * quality(o) - Math.min(40, Math.abs(year(o) - year(post))) / 100;
    }
    return run(2, []).then(function (ps) { return ps.filter(function (p) { return String(p.id) !== String(post.id); }).sort(by(like)); });
  }

  // What people who watch this title also watch, from JustWatch's public list: [{t, y, s, i}]. Only the title is sent.
  function alike(post) {
    var id = imdbId(post), s = !!opts(post).is_series, name = N.tmdb._stripYear((post.title && post.title.english) || ''), y = year(post), norm = N.tmdb._norm;
    if (!name) return Promise.resolve([]);
    var c = 'objectType content(country:US,language:en){title originalReleaseYear externalIds{imdbId} scoring{imdbVotes}}', more = 'similarTitlesV2(country:US,first:40){edges{node{...x}}}';
    return fetch('https://apis.justwatch.com/graphql', { method: 'POST', headers: { 'Content-Type': 'application/json' }, body: JSON.stringify({ variables: { q: name, t: [s ? 'SHOW' : 'MOVIE'] },
      query: 'query($q:String!,$t:[ObjectType!]){popularTitles(country:US,filter:{searchQuery:$q,objectTypes:$t},first:5){edges{node{...x ...on Movie{' + more + '} ...on Show{' + more + '}}}}} fragment x on MovieOrShow{' + c + '}' }) })
      .then(function (r) { if (!r.ok) throw new Error('similar ' + r.status); return r.json(); }).then(function (j) {
        var ns = ((j.data && j.data.popularTitles && j.data.popularTitles.edges) || []).map(function (e) { return e.node; });
        function tt(n) { return (n.content.externalIds && n.content.externalIds.imdbId) || ''; }
        var me = ns.filter(function (n) { return id && tt(n) === id; })[0] || ns.filter(function (n) { return !(id && tt(n)) && norm(n.content.title) === norm(name) && (!y || Math.abs((n.content.originalReleaseYear || y) - y) < 2); })[0];
        return ((me && me.similarTitlesV2 && me.similarTitlesV2.edges) || []).map(function (e) { return e.node; })
          .filter(function (n) { return n.content.title && n.content.originalReleaseYear <= thisYear() && n.content.scoring && n.content.scoring.imdbVotes >= 3000; })
          .map(function (n) { return { t: n.content.title, y: n.content.originalReleaseYear || 0, s: n.objectType === 'SHOW', i: tt(n) }; });
      });
  }
  function similar(post) {
    return alike(post).catch(function () { return []; }).then(function (l) { return matchSome(l.slice(0, 30), 16); }).then(function (ps) {
      return ps.length >= 10 ? ps : sameGenres(post).then(function (more) { return uniq(ps.concat(more)); });
    }).then(function (ps) { return ps.filter(function (p) { return String(p.id) !== String(post.id); }); });
  }
  // The same for a title's own page: looked up five at a time, and the ones that suit your taste come first.
  var alikes = {};
  D.similar = function (post) {
    var n = 14, m = alikes[post.id];
    if (!m) {
      m = alikes[post.id] = alike(post).catch(function () { return []; }).then(function (l) {
        var at = 0, out = []; l = l.slice(0, 26);
        function next() {
          if (at >= l.length || out.filter(Boolean).length >= n + 4) return Promise.resolve();
          var i = at++; return whenIdle().then(function () { return match(l[i], true); }).then(function (p) { out[i] = p; }, function () {}).then(next);
        }
        return Promise.all([next(), next(), next(), next(), next()]).then(function () { return out.filter(Boolean); });
      }).then(function (ps) {
        return ps.length >= 6 ? ps : sameGenres(post).then(function (more) { return uniq(ps.concat(more)); }, function () { return ps; });
      });
      m.then(function (ps) { if (ps.length) save(); else delete alikes[post.id]; }, function () { delete alikes[post.id]; });
    }
    return m.then(function (ps) {
      var P = taste();
      return uniq(ps).filter(function (p) { return shown(p) && String(p.id) !== String(post.id) && !T.unwanted(p) && !T.watched(p.id); })
        .map(function (p, i) { return { p: p, s: P.fit(slugs(p)) + 0.1 * (quality(p) - 7) - 0.06 * i }; }).sort(function (a, b) { return b.s - a.s; }).slice(0, n).map(function (x) { return x.p; });
    });
  };
  // Episode pictures and names of one season from Cinemeta, by the IMDb number: {episode: {s, n}}. `count` is how many episodes 30nama lists.
  var epMem = {};
  D.episodes = function (post, season, count) {
    var id = post.id;
    if (!epMem[id]) {
      epMem[id] = N.trailer.imdb(post, 'series').then(function (tt) { if (!tt) throw new Error('no number'); return fetch('https://v3-cinemeta.strem.io/meta/series/' + tt + '.json'); }).then(function (r) { if (!r.ok) throw new Error('episodes ' + r.status); return r.json(); }).then(function (j) {
        return ((j.meta && j.meta.videos) || []).filter(function (v) { return v.season > 0; }).map(function (v) {
          return { a: v.season, e: v.episode || v.number, n: /^episode \d+$/i.test(v.name || '') ? '' : v.name || '', s: String(v.thumbnail || '').replace(/\/w\d+\.jpg$/, '/w500.jpg') };
        }).sort(function (x, y) { return x.a - y.a || x.e - y.e; });
      });
      epMem[id].catch(function () { delete epMem[id]; });
    }
    return epMem[id].then(function (l) {
      var o = {}, own = l.filter(function (v) { return v.a === Number(season); });
      // some long anime are one single season on 30nama and many there: count straight through
      if (Number(season) === 1 && count > own.length * 1.5) l.forEach(function (v, i) { o[i + 1] = v; }); else own.forEach(function (v) { o[v.e] = v; });
      return o;
    }).catch(function () { return {}; });
  };
  // Where the intro and the recap of an episode are, for a file of which 30nama does not say so: {intro: [from, to], recap: [from, to]} in seconds,
  // each null when unknown. IntroDB first (it may refuse a web page), then TheIntroDB. They get the IMDb number, season and episode, nothing else.
  var skipMem = {};
  function span(x) {
    var best = null;
    [].concat(x || []).forEach(function (v) {
      if (!v || !(v.end_ms > 0)) return;
      var a = (v.start_ms || 0) / 1000, b = v.end_ms / 1000, n = b - a;
      if (n >= 5 && n <= 300 && (!best || n > best[1] - best[0])) best = [a, b]; // longer is not an intro but a mistake
    });
    return best;
  }
  // the credits at the end: where they start, and where they stop when something follows them
  function tail(x) {
    var all = [].concat(x || []).filter(function (v) { return v && v.start_ms > 0 && !(v.end_ms > 0 && v.end_ms - v.start_ms < 5000); }).sort(function (a, b) { return b.start_ms - a.start_ms; })[0];
    return all ? { at: all.start_ms / 1000, end: all.end_ms > 0 ? all.end_ms / 1000 : 0 } : null;
  }
  D.skips = function (post, item, count) {
    var info = item.info || {}, s = parseInt(info.season, 10) || 1, e = parseInt(info.episode, 10), key = post.id + ':' + s + 'x' + e;
    if (!opts(post).is_series || !(e > 0)) return Promise.resolve(null);
    if (!skipMem[key]) skipMem[key] = Promise.all([N.trailer.imdb(post, 'series'), D.episodes(post, s, count)]).then(function (r) {
      if (!r[0]) return null;
      var v = r[1][e] || { a: s, e: e }, q = '?imdb_id=' + r[0] + '&season=' + v.a + '&episode=' + v.e;
      function ask(url) { return fetch(url + q).then(function (x) { return x.ok ? x.json() : null; }).catch(function () { return null; }); }
      return ask('https://api.introdb.app/segments').then(function (a) {
        var x = { intro: span(a && a.intro), recap: span(a && a.recap), credits: tail(a && a.outro) };
        if (x.credits && a.post_credits && [].concat(a.post_credits).length) x.credits.more = true;
        if ((x.intro || (a && a.no_intro)) && (x.credits || (a && a.no_outro))) return x;
        return ask('https://api.theintrodb.org/v4/media').then(function (b) { if (!a && !b) return null; if (!a || !a.no_intro) x.intro = x.intro || span(b && b.intro); x.recap = x.recap || span(b && b.recap); x.credits = x.credits || tail(b && b.credits); return x; });
      });
    }).catch(function () { return null; }).then(function (x) { if (!x) delete skipMem[key]; return x; });
    return skipMem[key];
  };

  /* ---------- loading, one list at a time in the background ---------- */
  function whenIdle() { return new Promise(function (res) { (function wait() { if (N.player && N.player.open) setTimeout(wait, 5000); else res(); })(); }); }
  // two failures in a row end this round; the rest is tried the next time Home opens
  function step(key, age, work) {
    if (fails >= 2 || fresh(key, age)) return Promise.resolve();
    return whenIdle().then(work).then(function (ps) {
      fails = 0; open().lists[key] = { t: Date.now(), p: uniq(ps).slice(0, KEEP).map(slim) }; save(); notify();
    }, function () { fails++; });
  }
  function run() {
    var WK = 8 * DAY, seq = Promise.resolve();
    fails = 0; noCharts = false; open();
    function add(fn) { seq = seq.then(fn); }
    if (N.isLoggedIn()) [['favorite', favKey], ['watchlist', savedKey]].forEach(function (x) {
      add(function () { return N.profiles.id ? null : step(x[1](), DAY, function () { return get('user_list', N.lib.listParams(x[0], 1)).then(postsOf); }); });
    });
    [['movie', season()], ['series', 0]].forEach(function (x) {
      var key = 'month:' + month() + ':' + x[0];
      add(function () { return step(key, DAY, function () {
        // added to over the month, so it grows into the best of everything that arrived
        return pages({ type: x[0], min: x[1], sort: 'update' }, 1, 3).then(function (ps) { return uniq(ps.concat(list(key))).sort(by(buzz)); });
      }); });
    });
    ['movie', 'series'].forEach(function (k) {
      add(function () { return step('year:' + k, WK, function () { return pages({ type: k, min: season(), max: thisYear(), score: 7 }, 1, 2).then(function (ps) { return uniq(ps).sort(by(acclaim)); }); }); });
    });
    if (!N.tmdb.enabled()) add(function () { return step('trending', DAY, trending); }); // with TMDB connected its own trending row is used
    add(function () {
      return pickQueries(taste()).reduce(function (pr, x) { return pr.then(function () { return step(x.key, WK, function () { return paged(x.q, 1 + weekNow() % 3); }); }); }, Promise.resolve());
    });
    add(function () {
      return anchors(taste()).reduce(function (pr, a) { return pr.then(function () { return step('because:' + a.p.id, WK, function () { return similar(a.p); }); }); }, Promise.resolve());
    });
    awards().forEach(function (a) { add(function () { return step('award:' + a.id, WK, function () { return winners(a); }); }); });
    add(function () { return step('nominees:' + yearOfDay(), WK, function () { return matchSome(nominees(yearOfDay()), 30); }); });
    N.catalogue.services.forEach(function (s) { add(function () { return runService(s); }); });
    studios().forEach(function (s) { add(function () { return step('studio:' + s.id, WK, function () { return studioFilms(s); }); }); });
    add(function () { return step('imdb:movie', WK, function () { return topRated('movie', 25000); }); });
    add(function () { return step('imdb:series', WK, function () { return topRated('series', 10000); }); });
    add(function () {
      if (allowed) return;
      return get('advanced_search_parameters', {}).then(function (r) {
        function vals(k) { return ((r && r[k]) || []).map(function (x) { return String(x && typeof x === 'object' ? x.value : x); }); }
        allowed = { genre: vals('genre'), language: vals('language'), channel: vals('channel') };
      }, function () {});
    });
    add(function () {
      return themePool().reduce(function (pr, t) { return pr.then(function () { if (goodThemes().length < THEMES) return step('theme:' + t.id, WK, function () { return runTheme(t); }); }); }, Promise.resolve());
    });
    // last, so it never holds up a row: anything newer than the bundled lists
    add(function () { return refreshNews(4); });
    return seq;
  }
  D.start = function (h) {
    if (h) home = h;
    if (running) { again = true; return; }
    running = true; again = false; started = true;
    function done() { running = false; if (again) D.start(); }
    run().then(done, done);
  };

  /* ---------- the two-hour change ---------- */
  D.slot = slot;
  // the next part of a list every two hours, best first; once all parts were shown they are mixed anew
  function turn(ps, n) {
    var parts = Math.max(1, Math.ceil(ps.length / n)), round = Math.floor(slot() / parts), at = (slot() % parts) * n, all = [], i;
    if (ps.length <= n) return ps.slice().sort(by(function (p) { return rnd(String(p.id), slot()); })); // too short to split: another order
    var mix = ps.slice().sort(by(function (p) { return rnd(String(p.id), round); }));
    for (i = 0; i < n; i++) all.push(mix[(at + i) % mix.length]);
    return all.sort(function (x, y) { return ps.indexOf(x) - ps.indexOf(y); });
  }
  function shownOf(key) { return list(key).filter(function (p) { return !T.hidden(p); }); }
  // everything known, ranked by your taste
  function ranked(P) {
    var pool = [], cnt = {}, w = weekNow(), near = {}; if (!P.ready) return [];
    anchors(P).forEach(function (a) { shownOf('because:' + a.p.id).forEach(function (p) { near[p.id] = 0.25; }); }); // close to what you just liked
    pickQueries(P).forEach(function (x) { pool = pool.concat(shownOf(x.key)); });
    Object.keys(open().lists).forEach(function (k) { if (k.indexOf('favorites:') && k.indexOf('watchlist:') && k.indexOf('pick:')) pool = pool.concat(shownOf(k)); });
    pool = uniq(pool.concat((home.suggested && home.suggested.posts) || [])).filter(function (p) { return !P.seen[p.id] && !T.hidden(p) && !opts(p).coming_soon; });
    return pool.map(function (p) { return { p: p, s: P.score(p, w) + (near[p.id] || 0) }; }).sort(function (a, b) { return b.s - a.s; }).map(function (x) { return x.p; })
      .filter(function (p) { var k = kind(p); cnt[k] = (cnt[k] || 0) + 1; return cnt[k] <= PER * 8 / 3; }).slice(0, PER * 4); // keep a mix of kinds
  }

  /* ---------- carousel ---------- */
  // one well-reviewed title per slide; it stays for two hours and is swapped early only if it was watched or hidden
  D.heroes = function () {
    var c = open(), P = taste(), taken = {}, out = [], w = slot(), fa = N.lang === 'fa';
    if (c.slot !== w) { c.last = Object.keys(c.heroes).map(function (k) { return c.heroes[k]; }); c.heroes = {}; c.slot = w; }
    function firstReady(l, key) { for (var i = 0; i < l.length; i++) { var x = l[(w + i) % l.length]; if (shownOf(key + x.id).length >= 5) return x; } return null; }
    var sv = firstReady(N.catalogue.services, 'service:'), aw = w % 2 && shownOf('award:oscar-picture').length ? award('oscar-picture') : firstReady(awards(), 'award:'), im = w % 2 ? 'imdb:series' : 'imdb:movie';
    [['picks', ranked(P).slice(0, 24), N.t('picks')], ['imdb', shownOf(im), N.t(w % 2 ? 'imdbSeries' : 'imdbMovies')],
      sv && ['service', shownOf('service:' + sv.id), N.t('topOn').replace('%', fa ? sv.fa : sv.en)], aw && ['award', shownOf('award:' + aw.id), N.t('winnersOf').replace('%', D.awardName(aw))],
      ['month:movie', shownOf('month:' + month() + ':movie'), N.t('heroMonthMovie')], ['month:series', shownOf('month:' + month() + ':series'), N.t('heroMonthSeries')],
      ['year:movie', shownOf('year:movie'), N.t('heroYearMovie')], ['year:series', shownOf('year:series'), N.t('heroYearSeries')], ['trending', shownOf('trending'), N.t('trendingWeek')]].forEach(function (s) {
      if (!s) return;
      var ps = s[1].filter(function (p) { return !P.seen[p.id] && !taken[p.id]; }), pick = null;
      ps.forEach(function (p) { if (String(p.id) === String(c.heroes[s[0]])) pick = p; });
      if (!pick && ps.length) {
        var fresh2 = ps.filter(function (p) { return c.last.indexOf(p.id) < 0 && N.ui.coverUrl(p); });
        pick = (fresh2.length ? fresh2 : ps).slice().sort(by(acclaim)).slice(0, 12).sort(by(function (p) { return rnd(String(p.id), w); }))[0];
        c.heroes[s[0]] = pick.id; save();
      }
      if (!pick) return;
      taken[pick.id] = 1; out.push(Object.assign({}, pick, { _eb: s[2] }));
    });
    return out;
  };

  /* ---------- rows, in display order: [{key, title, kind, posts}] ---------- */
  D.rows = function () {
    var P = taste(), out = [], used = {}, fa = N.lang === 'fa';
    var good = shownOf;
    function hp(k) { return ((home[k] && home[k].posts) || []).filter(function (p) { return !T.hidden(p); }); }
    function add(key, title, ps, min, fewer, kd) {
      ps = uniq(ps);
      if (fewer) { var nu = ps.filter(function (p) { return !used[p.id]; }); if (nu.length >= 8) ps = nu; }
      if (ps.length < (min || 5)) return;
      if (kd !== 'top' && key !== 'again') ps = turn(ps, PER);
      ps = ps.slice(0, PER); ps.forEach(function (p) { used[p.id] = 1; });
      out.push({ key: key, title: title, kind: kd || 'poster', posts: ps });
    }
    if (P.ready) {
      add('picks', N.t('picks'), ranked(P));
    } else add('suggested', N.t('popular30'), hp('suggested'), 1);
    var bec = anchors(P);
    function because(i) {
      var a = bec[i]; if (!a) return;
      var name = fa && a.p.title && a.p.title.local ? a.p.title.local : N.tmdb._stripYear((a.p.title && a.p.title.english) || N.title(a.p));
      add('because:' + a.p.id, N.t(a.liked ? 'becauseLiked' : 'becauseWatched').replace('%', name), good('because:' + a.p.id).filter(function (p) { return !P.seen[p.id]; }), 5, true);
    }
    // this week's themes; the order changes daily and leans toward your taste
    var th = goodThemes().slice(0, THEMES).map(function (t) { return { t: t, s: P.fit(t.genre || []) + 0.6 * rnd(t.id, local()) }; }).sort(function (a, b) { return b.s - a.s; });
    function theme(i) { if (th[i]) add('theme:' + th[i].t.id, fa ? th[i].t.fa : th[i].t.en, good('theme:' + th[i].t.id), 5, true); }
    function awardRow(i) { var a = awards()[i]; if (a) add('award:' + a.id, N.t('winnersOf').replace('%', D.awardName(a)), good('award:' + a.id), 4); }
    function studio(i) { var s = studios()[i]; if (s) add('studio:' + s.id, N.t('bestOf').replace('%', fa ? s.fa : s.en), good('studio:' + s.id)); }
    var onService = {};
    function services() {
      N.catalogue.services.forEach(function (s) {
        var ps = good('service:' + s.id), nu = ps.filter(function (p) { return !onService[p.id]; }); // the same film is often on several services
        if (nu.length >= 8) ps = nu;
        ps.forEach(function (p) { onService[p.id] = 1; });
        add('service:' + s.id, N.t('topOn').replace('%', fa ? s.fa : s.en), ps);
      });
    }
    if (!N.tmdb.enabled()) add('trending', N.t('trendingWeek'), good('trending'), 4);
    add('month:movie', N.t('monthMovies'), good('month:' + month() + ':movie'));
    add('month:series', N.t('monthSeries'), good('month:' + month() + ':series'));
    add('again', N.t('watchAgain'), T.again().filter(function (p) { return !T.hidden(p); }), 1);
    awardRow(0);
    add('nominees:' + yearOfDay(), N.t('nomineesOf').replace('%', yearOfDay()), good('nominees:' + yearOfDay()));
    services();
    because(0);
    add('new_releases', N.t('new_releases'), hp('new_releases'), 1);
    theme(0); studio(0); awardRow(1);
    add('top_10', N.t('top_10'), hp('top_10').slice(0, 10), 1, false, 'top');
    theme(1);
    add('imdb:movie', N.t('imdbMovies'), good('imdb:movie'));
    studio(1); because(1); theme(2);
    add('imdb:series', N.t('imdbSeries'), good('imdb:series'));
    theme(3); studio(2); awardRow(2); theme(4);
    add('year:movie', N.t('yearMovies'), good('year:movie'));
    studio(3); theme(5);
    add('year:series', N.t('yearSeries'), good('year:series'));
    return out;
  };
})();
