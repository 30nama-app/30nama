/* Downloading ahead on Samsung TVs. The helper (service/service.js) fetches a direct file faster and further than the
   TV's player does by itself, and goes on while paused. Everything here may fail: the player then opens the file itself. */
(function () {
  var A = N.ahead = {}, BASE = 'http://127.0.0.1:8130', misses = 0, starting = null;
  // only Samsung's own player has a version; the LG and Android TV stand-ins do not
  A.can = function () { try { return misses < 2 && !!(window.tizen && tizen.application && webapis.avplay.getVersion); } catch (e) { return false; } };
  function ask(path, o, ms) {
    return new Promise(function (ok, no) {
      var t = setTimeout(function () { no(new Error('timeout')); }, ms);
      fetch(BASE + path, o).then(function (r) { if (!r.ok) throw new Error('helper ' + r.status); return path === '/ping' ? r.text() : r.json(); })
        .then(function (v) { clearTimeout(t); ok(v); }, function (e) { clearTimeout(t); no(e); });
    });
  }
  function ping() { return ask('/ping', undefined, 1000).then(function (t) { return t === 'ok ahead'; }, function () { return false; }); }
  // start the helper if it is not running; resolves to true once it answers
  A.warm = function () {
    if (starting) return starting;
    var end = Date.now() + 5000, asked = false;
    return (starting = new Promise(function (done) {
      (function again() {
        ping().then(function (ok) {
          if (ok || Date.now() > end) { starting = null; done(ok); return; }
          if (!asked) { asked = true; try { tizen.application.launchAppControl(new tizen.ApplicationControl('http://tizen.org/appcontrol/operation/service'), 'Nama30TvAp.trailer', function () {}, function () {}); } catch (e) {} }
          setTimeout(again, 300);
        });
      })();
    }));
  };
  // resolves to {id, src, size, pos, ahead, cap}, or null when the file has to be opened directly; never rejects
  A.open = function (url) {
    return A.warm().then(function (ok) {
      if (!ok) throw new Error('no helper');
      return ask('/ahead', { method: 'POST', body: JSON.stringify({ url: url, agent: navigator.userAgent }) }, 8000);
    }).then(function (s) { s.src = BASE + '/ahead/' + s.id + '/film.' + (/\.(mp4|m4v)([?#]|$)/i.test(url) ? 'mp4' : 'mkv'); return s; }, function () { return null; });
  };
  // the length and the place in seconds, so that the helper can count in minutes of the film
  A.stat = function (id, secs, time) { return ask('/ahead/' + id + '?secs=' + Math.round(secs || 0) + '&time=' + Math.round(time || 0), undefined, 3000); };
  A.close = function (id) { ask('/ahead/' + id, { method: 'POST' }, 3000).catch(function () {}); };
  A.miss = function () { misses++; }; // the player could not use it; after two times it is left alone until the app restarts
})();
