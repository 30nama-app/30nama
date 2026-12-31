/* Local watch progress per title. 30nama's continue_watching is not always saved (we only report to it, we can't make it persist),
   so the player also records the last position here; Details resumes from whichever of the two is further into the title. */
(function () {
  var KEY = 'prog', MAX = 300, EPS = 'eps', MAXEPS = 4000;
  var W = N.progress = {};
  function all() { var m = N.store.get(KEY, null); return m && typeof m === 'object' && !(m instanceof Array) ? m : {}; }
  // item: the playing item (its info carries file_id / season / episode)
  // a film's credits start earlier than an episode's
  W.finished = function (r, post) { return !!(r && r.duration > 0 && r.time / r.duration >= (post && post.options && post.options.is_series ? 0.95 : 0.9)); };

  /* Every episode also keeps a place of its own: {title: {'2x5': [time, duration, when, watched, when that was decided]}}. Being watched is
     separate from the place: an episode that is started again stays watched. The same on the phones (sync.js puts them together, part by part). */
  function series(post) { return !!(post && post.options && post.options.is_series); }
  function eps() { var m = N.store.get(EPS, null); return m && typeof m === 'object' && !(m instanceof Array) ? m : {}; }
  W.epKey = function (season, episode) {
    var s = parseInt(String(season === undefined || season === null ? '' : season).replace(/^\D+/, ''), 10), e = String(episode === undefined || episode === null ? '' : episode).trim().replace(/\s*[,&+\-–]\s*/g, '–');
    return e ? (isNaN(s) ? 1 : s) + 'x' + (/^\d+$/.test(e) ? parseInt(e, 10) : e) : '';
  };
  // the titles used last stay; one title never pushes itself out
  W.keepEps = function (m, id) {
    var left = MAXEPS, n = {};
    Object.keys(m).map(function (k) { return { k: k, c: Object.keys(m[k]).length, t: k === String(id) ? Infinity : Object.keys(m[k]).reduce(function (t, e) { return Math.max(t, m[k][e][2], m[k][e][4]); }, 0) }; })
      .sort(function (a, b) { return b.t - a.t; }).forEach(function (x, i) { left -= x.c; if (!i || left >= 0) n[x.k] = m[x.k]; });
    N.store.set(EPS, n);
  };
  function putEp(id, info, change) {
    var k = W.epKey(info.season, info.episode), m, o; if (!k) return;
    m = eps(); o = m[id] || (m[id] = {}); o[k] = change(o[k] || [0, 0, 0, 0, 0], Date.now()); W.keepEps(m, id);
  }
  // for one title: a function that tells of an item {time, duration, done, at}, or null when it was never opened
  W.look = function (id) {
    var o = eps()[id] || {}, p = W.get(id);
    return function (item) {
      var info = (item && item.info) || {}, x = o[W.epKey(info.season, info.episode)];
      // played before episodes had their own place, or on a phone that does not know them yet: only the last one is known
      if (p && item && (p.ts || 0) > (x ? x[2] + 1000 : -1) && indexOf([item], p) === 0) return { time: p.time, duration: p.duration, done: !!(x && x[3]) || p.duration > 0 && p.time / p.duration >= 0.95 };
      return x ? { time: x[0], duration: x[1], done: !!x[3] } : null;
    };
  };
  function place(r) { return r && r.duration > 0 && r.time / r.duration < 0.95 ? r.time : 0; }
  // the second at which this episode goes on
  W.place = function (id, item) { return place(W.look(id)(item)); };
  // how far, 0 to 1, for the bar on its tile
  W.part = function (r) { return r && place(r) ? r.time / r.duration : 0; };
  W.setEpisode = function (id, item, on) {
    putEp(id, item.info || {}, function (x, now) { return [0, x[1], now, on ? 1 : 0, now]; });
    if (N.phone) N.phone.nudge();
  };
  // last: nothing follows this item, so finishing it means the whole title was watched
  W.save = function (postId, item, time, duration, post, last) {
    if (!postId || !(duration > 0) || !(time >= 1)) return;
    var info = (item && item.info) || {}, m = all(), ks, i;
    m[postId] = { file_id: info.file_id, season: info.season, episode: info.episode, time: Math.floor(time), duration: Math.floor(duration), ts: Date.now() };
    ks = Object.keys(m);
    if (ks.length > MAX) { ks.sort(function (a, b) { return (m[a].ts || 0) - (m[b].ts || 0); }); for (i = 0; i < ks.length - MAX; i++) delete m[ks[i]]; }
    N.store.set(KEY, m);
    if (series(post) && post.id) putEp(post.id, info, function (x, now) {
      var full = time / duration >= 0.95; return [Math.floor(time), Math.floor(duration), now, full || x[3] ? 1 : 0, full ? now : x[4]];
    });
    if (post && post.id) {
      var history = N.store.get('history', {}), card = {};
      ['id', 'title', 'image', 'info', 'score', 'options', 'genre'].forEach(function (k) { card[k] = post[k]; });
      history[postId] = { post: card, ts: Date.now() };
      ks = Object.keys(history).sort(function (a, b) { return history[b].ts - history[a].ts; });
      ks.slice(100).forEach(function (id) { delete history[id]; });
      N.store.set('history', history);
      if (last && W.finished(m[postId], post) && !N.taste.watched(post.id)) N.taste.setWatched(post, true);
    }
  };
  W.history = function (page) {
    var h = N.store.get('history', {}), ids = Object.keys(h).sort(function (a, b) { return h[b].ts - h[a].ts; }), size = 21;
    return { posts: ids.slice((page - 1)*size, page*size).map(function (id) { return h[id].post; }), total: ids.length, pages: Math.max(1, Math.ceil(ids.length/size)) };
  };
  W.clear = function () { N.store.del(KEY); N.store.del('history'); N.store.del(EPS); };
  W.get = function (postId) { return all()[postId] || null; };
  W.forget = function (postId) {
    var m = all(), h = N.store.get('history', {}); if (m[postId]) { delete m[postId]; N.store.set(KEY, m); }
    if (h[postId] && !N.taste.watched(postId)) { delete h[postId]; N.store.set('history', h); }
  };
  // index in items of a saved/backend position: by file_id, else by season + episode
  function indexOf(items, r) {
    var i, info;
    if (r.file_id !== undefined && r.file_id !== null && r.file_id !== '') for (i = 0; i < items.length; i++) { info = items[i].info; if (info && String(info.file_id) === String(r.file_id)) return i; }
    if (r.episode !== undefined && r.episode !== null) for (i = 0; i < items.length; i++) { info = items[i].info || {}; if (String(info.episode) === String(r.episode) && String(info.season || 1) === String(r.season || 1)) return i; }
    return -1;
  }
  // backend: continue_watching (or null); items sorted in episode order. Returns {file_id, time, duration, idx} or null.
  // After a finished episode it is the start of the next one. A finished film or last episode has nothing to resume.
  // It goes on where the viewer was last, also when that is an earlier episode than one seen before.
  // at: {s, e, t} as asked by a phone; it wins over both, and without t the episode goes on where it was left.
  W.pick = function (postId, backend, items, post, at) {
    var look = W.look(postId), named = at && at.e !== undefined && at.e !== '', j = at ? named ? indexOf(items, { season: at.s, episode: at.e }) : 0 : -1;
    if (j >= 0 && items[j] && (named || at.t !== undefined)) return { file_id: (items[j].info || {}).file_id, time: at.t !== undefined ? Math.max(0, at.t) : place(look(items[j])), duration: 0, idx: j };
    function spot(r, when) {
      var i = r ? indexOf(items, r) : -1;
      return i < 0 ? null : { file_id: (items[i].info || {}).file_id, time: Number(r.time) || 0, duration: Number(r.duration) || 0, idx: i, at: Number(when) || 0 };
    }
    var own = W.get(postId), a = spot(backend, backend && backend.at), b = spot(own, own && own.ts), best = a || b, seen;
    if (a && b) {
      if (a.idx === b.idx) best = a.time > b.time ? a : b;
      else if (a.at && b.at > a.at) best = b;
      // The other answer is newer. Where this TV had been just as far in that episode, it is an old report of our own, and the further one counts.
      else { seen = a.at && series(post) ? look(items[a.idx]) : null; best = a.at && series(post) && !(seen && a.time <= seen.time + 90) ? a : a.idx > b.idx ? a : b; }
    }
    if (!best) return null;
    var r = series(post) ? look(items[best.idx]) : null, i;
    if (!W.finished(best, post) && !(r && r.done && !r.time)) return best; // the last: marked as watched by hand
    i = best.idx + 1;
    return series(post) && items[i] ? { file_id: (items[i].info || {}).file_id, time: place(look(items[i])), duration: 0, idx: i } : null;
  };
})();
