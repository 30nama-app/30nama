/* Local watch progress per title. 30nama's continue_watching is not always saved (we only report to it, we can't make it persist),
   so the player also records the last position here; Details resumes from whichever of the two is further into the title. */
(function () {
  var KEY = 'prog', MAX = 300;
  var W = N.progress = {};
  function all() { var m = N.store.get(KEY, null); return m && typeof m === 'object' && !(m instanceof Array) ? m : {}; }
  // item: the playing item (its info carries file_id / season / episode)
  // a film's credits start earlier than an episode's
  W.finished = function (r, post) { return !!(r && r.duration > 0 && r.time / r.duration >= (post && post.options && post.options.is_series ? 0.95 : 0.9)); };
  // last: nothing follows this item, so finishing it means the whole title was watched
  W.save = function (postId, item, time, duration, post, last) {
    if (!postId || !(duration > 0) || !(time >= 1)) return;
    var info = (item && item.info) || {}, m = all(), ks, i;
    m[postId] = { file_id: info.file_id, season: info.season, episode: info.episode, time: Math.floor(time), duration: Math.floor(duration), ts: Date.now() };
    ks = Object.keys(m);
    if (ks.length > MAX) { ks.sort(function (a, b) { return (m[a].ts || 0) - (m[b].ts || 0); }); for (i = 0; i < ks.length - MAX; i++) delete m[ks[i]]; }
    N.store.set(KEY, m);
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
  W.clear = function () { N.store.del(KEY); N.store.del('history'); };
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
  // at: {s, e, t} as asked by a phone; it wins over both, and without t only the episode is chosen.
  W.pick = function (postId, backend, items, post, at) {
    var j = at ? at.e === undefined || at.e === '' ? 0 : indexOf(items, { season: at.s, episode: at.e }) : -1;
    if (j >= 0 && at.t !== undefined) return { file_id: (items[j].info || {}).file_id, time: Math.max(0, at.t), duration: 0, idx: j };
    var c = [backend, W.get(postId)], best = null;
    c.forEach(function (r) {
      if (!r) return;
      var i = indexOf(items, r); if (i < 0) return;
      var t = Number(r.time) || 0;
      if (!best || i > best.idx || (i === best.idx && t > best.time)) best = { file_id: (items[i].info || {}).file_id, time: t, duration: Number(r.duration) || 0, idx: i };
    });
    if (!W.finished(best, post)) return best;
    var next = post && post.options && post.options.is_series && items[best.idx + 1];
    return next ? { file_id: (next.info || {}).file_id, time: 0, duration: 0, idx: best.idx + 1 } : null;
  };
})();
