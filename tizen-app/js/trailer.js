/* Official trailers. The IMDb number of a title is looked up in Stremio's public Cinemeta list; YouTube then says who
   uploaded each video, and only official ones count. Same rules as ios-app/Nama/Details/Trailer.swift. No account detail is sent. */
(function () {
  var X = N.trailer = {}, memo = {}, BASE = 'http://localhost:8130', K = N.keys, open = null;
  var STUDIO = /warner|universal|netflix|\bhbo\b|\bmax\b|marvel|sony|paramount|20th century|disney|\ba24\b|\bneon\b|lionsgate|focus features|searchlight|\bmgm\b|amazon|prime video|apple tv|hulu|\bamc\b|\bfx\b|crunchyroll|\bbbc\b|showtime|peacock|starz|magnolia|\bifc\b|studiocanal|path[eé]|miramax|\bdc\b|pixar|dreamworks|illumination|funimation|aniplex|\bviz\b|syfy|\btoho\b|yash raj|\bcbs\b|\bnbc\b|\babc\b|\bitv\b|channel 4|madman|gkids|roadside|bleecker|\bstx/i;
  function json(url) {
    return new Promise(function (ok, no) {
      var t = setTimeout(function () { no(new Error('timeout')); }, 10000);
      fetch(url).then(function (r) { if (!r.ok) throw new Error('http ' + r.status); return r.json(); }).then(function (j) { clearTimeout(t); ok(j); }, function (e) { clearTimeout(t); no(e); });
    });
  }
  function score(title, author, i) {
    var official = /official/i.test(title), studio = STUDIO.test(author), s = 0;
    if (!(official || studio) || /fan[- ]?made|reaction|concept|parody/i.test(title + ' ' + author)) return 0;
    if (/trailer/i.test(title)) s += 3; if (official) s += 2; if (studio) s += 3;
    if (/teaser/i.test(title)) s -= 1;
    if (/(trailer\s*#?|#)\s*[2-9]\b/i.test(title)) s -= 0.5;
    if (/season\s*([2-9]|\d\d)/i.test(title)) s -= 2;
    if (/sign language|audio descri|\bspot\b|\bclip\b|featurette|behind the scenes|review|tickets|encore|re-?release|b&w|policy|anniversary|restor(ed|ation)|remaster/i.test(title)) s -= 4;
    return s - i * 0.1;
  }
  function plain(t) { return String(t || '').toLowerCase().replace(/&/g, ' and ').replace(/[^a-z0-9]+/g, ' ').trim(); }
  // the IMDb number 30nama gives, else the title with the same name and year
  function imdb(post, type) {
    var im = post.score && post.score.imdb, m = /tt\d{6,10}/.exec(String((im && im.link) || post.imdb_id || ''));
    if (m) return Promise.resolve(m[0]);
    var name = N.tmdb._stripYear((post.title && post.title.english) || ''), year = parseInt(post.info && post.info.year, 10) || 0;
    if (!plain(name) || !year) return Promise.resolve('');
    return json('https://v3-cinemeta.strem.io/catalog/' + type + '/top/search=' + encodeURIComponent(name) + '.json').then(function (j) {
      var hit = ((j && j.metas) || []).filter(function (x) { return plain(x.name) === plain(name) && Math.abs((parseInt(x.releaseInfo, 10) || 0) - year) <= 1; })[0];
      return (hit && /^tt\d+$/.test(hit.id) && hit.id) || '';
    });
  }
  X.imdb = imdb;
  // resolves to YouTube ids, the best first, or an empty list when there is no official trailer; never rejects
  X.find = function (post) {
    var key = String(post.id), type = post.options && post.options.is_series ? 'series' : 'movie';
    if (memo[key] !== undefined) return Promise.resolve(memo[key]);
    return imdb(post, type).then(function (id) { return id ? json('https://v3-cinemeta.strem.io/meta/' + type + '/' + id + '.json') : null; }).then(function (j) {
      var ids = ((j && j.meta && j.meta.trailers) || []).map(function (t) { return t.source; }).filter(function (s, i, a) { return /^[\w-]{11}$/.test(s) && a.indexOf(s) === i; }).slice(0, 8);
      return Promise.all(ids.map(function (v, i) {
        return json('https://www.youtube.com/oembed?format=json&url=' + encodeURIComponent('https://www.youtube.com/watch?v=' + v))
          .then(function (o) { return { v: v, s: score(o.title || '', o.author_name || '', i) }; }, function () { return { v: v, s: 0 }; }); // removed, private or not allowed in other apps
      }));
    }).then(function (l) {
      return (memo[key] = l.filter(function (x) { return x.s > 0; }).sort(function (a, b) { return b.s - a.s; }).slice(0, 4).map(function (x) { return x.v; }));
    }, function () { return []; });
  };

  function helper(done) {
    var end = Date.now() + 9000, asked = false;
    function start() {
      asked = true;
      try { tizen.application.launchAppControl(new tizen.ApplicationControl('http://tizen.org/appcontrol/operation/service'), 'Nama30TvAp.trailer', function () {}, function () {}); } catch (e) {}
    }
    (function ping() {
      if (!open) return;
      fetch(BASE + '/ping').then(function (r) { if (!r.ok) throw 0; done(true); }).catch(function () {
        if (!asked) start();
        if (Date.now() > end) done(false); else setTimeout(ping, 400);
      });
    })();
  }
  X.close = function () {
    if (!open) return; var o = open; open = null;
    clearTimeout(o.timer); window.removeEventListener('message', o.msg); window.removeEventListener('blur', o.blur); document.removeEventListener('visibilitychange', o.hide);
    var i = N.nav.handlers.indexOf(o.keys); if (i >= 0) N.nav.handlers.splice(i, 1);
    if (o.el.parentNode) o.el.parentNode.removeChild(o.el);
  };
  // YouTube picks the quality by the size of the player: 1080p for this screen, 4K only when the player is that large
  function uhd() { try { return window.webapis.productinfo.isUdPanelSupported() && !(window.devicePixelRatio > 1); } catch (e) { return false; } }
  X.play = function (ids) {
    if (open || !ids || !ids.length) return;
    var box = N.el('div', 'trailer'), spin = N.el('div', 'tr-spin'), frame = null, o = open = { el: box };
    box.appendChild(spin); document.body.appendChild(box);
    function fail() { if (open !== o) return; X.close(); N.toast(N.t('trailerFail'), 3500); }
    function wait(ms) { clearTimeout(o.timer); o.timer = setTimeout(function () {
      if (open !== o) return;
      if (frame && frame.className) { frame.className = ''; wait(15000); return; } // too heavy at 4K: go on at the normal size
      fail();
    }, ms); }
    function send(d) { if (frame && frame.contentWindow) frame.contentWindow.postMessage(d, BASE); }
    o.keys = function (e) {
      var k = e.keyCode;
      if (k === K.BACK || k === K.ESC || k === K.STOP || k === K.BACKSPACE) X.close();
      else if (k === K.ENTER || k === K.PLAYPAUSE || k === K.PLAY || k === K.PAUSE) { if (!e.repeat) send({ cmd: 'toggle' }); }
      else if (k === K.LEFT || k === K.RW) send({ cmd: 'seek', by: -10 });
      else if (k === K.RIGHT || k === K.FF) send({ cmd: 'seek', by: 10 });
      return true;
    };
    o.msg = function (e) {
      if (!frame || e.source !== frame.contentWindow || !e.data) return;
      if (e.data.trailer === 'error') fail();
      if (e.data.trailer === 'start') wait(20000);
      if (e.data.trailer !== 'state') return;
      var v = e.data.value;
      if (v === 3) wait(15000); else if (v === 1 || v === 2) clearTimeout(o.timer);
      if (v > 0) spin.style.display = v === 3 ? '' : 'none';
      if (v === 0) { X.close(); N.toast(N.t('trailerEnd'), 2000); }
    };
    o.blur = function () { setTimeout(function () { if (open === o) window.focus(); }, 0); }; // the remote stays with the app
    o.hide = function () { send({ cmd: document.hidden ? 'pause' : 'play' }); if (document.hidden) clearTimeout(o.timer); }; // Home was pressed: it goes on afterwards
    N.nav.pushHandler(o.keys); window.addEventListener('message', o.msg); window.addEventListener('blur', o.blur); document.addEventListener('visibilitychange', o.hide);
    helper(function (ok) {
      if (open !== o) return; if (!ok) { fail(); return; }
      frame = document.createElement('iframe'); frame.setAttribute('allow', 'autoplay; encrypted-media; fullscreen'); frame.tabIndex = -1; if (uhd()) frame.className = 'uhd';
      frame.src = BASE + '/t/' + ids.join(',');
      box.insertBefore(frame, spin); wait(45000); // YouTube's own code and up to four lengths
    });
  };
})();
