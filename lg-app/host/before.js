/* Runs before the TV app's own scripts and stands in for the Samsung parts it expects: the app controls, the video player
   and direct access to other servers. The helper on the TV is lg-app/service/service.js. */
(function () {
  var version = window.__version, HELPER = 'luna://app.nama30.lg.service/', calls = [];
  delete window.__version;

  /* ---------- the TV's message bus ---------- */
  function luna(uri, data, got) {
    var Bridge = window.WebOSServiceBridge || window.PalmServiceBridge, b;
    if (!Bridge) { setTimeout(function () { got({ returnValue: false, errorText: 'No bridge' }); }, 0); return null; }
    b = new Bridge(); calls.push(b); // kept until it answers, or the browser may drop it
    b.onservicecallback = function (text) {
      var r; try { r = JSON.parse(text); } catch (e) { r = { returnValue: false, errorText: 'Bad answer' }; }
      if (!data.subscribe) drop(b);
      got(r);
    };
    b.call(uri, JSON.stringify(data)); return b;
  }
  function drop(b) { var i = calls.indexOf(b); if (i >= 0) calls.splice(i, 1); }
  var staying = null;
  function stay() {
    if (staying) return;
    staying = luna(HELPER + 'stay', { subscribe: true }, function (r) { if (r.returnValue === false) { drop(staying); staying = null; } });
  }
  stay();

  /* ---------- requests to other servers ----------
     The browser tries first. A server that refuses a page without a web address is asked by the helper, now and from then on. */
  var own = window.fetch.bind(window), SAVED = 'n30.lgHelperHosts', way = {};
  try { (JSON.parse(localStorage.getItem(SAVED)) || []).forEach(function (h) { way[h] = 'helper'; }); } catch (e) {}
  function remember(host) {
    way[host] = 'helper';
    try { localStorage.setItem(SAVED, JSON.stringify(Object.keys(way).filter(function (h) { return way[h] === 'helper'; }).slice(-60))); } catch (e) {}
  }
  function aborted() { var e = new Error('Aborted'); e.name = 'AbortError'; return e; }
  function bytes(text) { var s = atob(text), out = new Uint8Array(s.length); for (var i = 0; i < s.length; i++) out[i] = s.charCodeAt(i); return out; }
  function ask(url, o) {
    return new Promise(function (ok, no) {
      var headers = { 'User-Agent': navigator.userAgent }, given = o.headers || {}, part = false, call;
      Object.keys(given).forEach(function (k) { headers[k] = String(given[k]); if (/^range$/i.test(k)) part = true; });
      if (o.signal) o.signal.addEventListener('abort', function () { if (call) drop(call); no(aborted()); });
      call = luna(HELPER + 'fetch', { url: url, method: o.method || 'GET', headers: headers, body: o.body === undefined || o.body === null ? '' : String(o.body), strict: o.redirect === 'error', bytes: part, patient: /^https:\/\/api\.openai\.com\//.test(url) }, function (r) {
        if (r.returnValue === false || !r.status) { no(new TypeError(r.errorText || 'Connection lost')); return; }
        var empty = r.status === 204 || r.status === 205 || r.status === 304;
        ok(new Response(empty ? null : part ? bytes(r.body || '') : r.body || '', { status: r.status, headers: r.headers || {} }));
      });
    });
  }
  window.fetch = function (input, init) {
    var url = new URL(String(input && input.url || input), location.href), o = init || {};
    if (url.protocol !== 'https:') return own(input, init);
    if (o.signal && o.signal.aborted) return Promise.reject(aborted());
    if (way[url.host] === 'helper') return ask(url.href, o);
    return own(url.href, o).then(function (r) { way[url.host] = 'browser'; return r; }, function (e) {
      if (way[url.host] === 'browser' || (o.signal && o.signal.aborted)) throw e; // it answers this page, so this is a real failure
      return ask(url.href, o).then(function (r) { remember(url.host); return r; });
    });
  };

  /* ---------- app controls ---------- */
  window.tizen = {
    application: {
      getCurrentApplication: function () { return { exit: function () { window.close(); } }; },
      getAppInfo: function () { return { version: version }; },
      launchAppControl: stay // the trailer page
    },
    ApplicationControl: function () {},
    tvinputdevice: { registerKey: function () {} }
  };
  var uhd = false;
  luna('luna://com.webos.service.tv.systemproperty/getSystemInfo', { keys: ['UHD'] }, function (r) { uhd = String(r.UHD) === 'true'; });

  /* ---------- video ----------
     LG's own player behind the page, in a <video> that takes the place of Samsung's player object. When a stream fails
     in it, the app goes on with its web player by itself. */
  var v = null, run = 0, state = {}, listener = {};
  function nothing() {}
  function isFile(url) { return /\.(mkv|mp4|m4v)([?#]|$)/i.test(url); }
  function tracks() { return (v && v.audioTracks) || []; }
  // LG's player starts a stream low and climbs. Given only one version of it, it has nothing lower to start with.
  // Which one follows the viewer's choice in Settings; with Auto the player gets them all.
  function best(url) {
    return Promise.race([window.fetch(url).then(function (r) { if (!r.ok) throw new Error('Playlist'); return r.text(); }), new Promise(function (ok, no) { setTimeout(no, 6000); })]).then(function (text) {
      var list = [], top, m, re = /^#EXT-X-STREAM-INF:([^\r\n]+)[\r\n]+(?:#[^\r\n]*[\r\n]+)*([^#\r\n][^\r\n]*)/gm;
      while ((m = re.exec(text))) {
        var h = /(?:^|,)RESOLUTION=\d+x(\d+)/i.exec(m[1]), b = /(?:^|,)BANDWIDTH=(\d+)/i.exec(m[1]);
        var x = { height: h ? +h[1] : 0, bandwidth: b ? +b[1] : 0, sound: /(?:^|,)AUDIO=/i.test(m[1]), url: new URL(m[2].trim(), url).href };
        list.push(x);
      }
      top = list[N.player.pickLevel(list)];
      if (!top) return { url: url };
      return top.sound ? { url: url, rate: top.bandwidth, height: top.height } : { url: top.url }; // with separate sound, the full list is needed
    }).catch(function () { return { url: url }; });
  }
  function clear() { while (v.firstChild) v.removeChild(v.firstChild); v.removeAttribute('src'); }
  function open(src, stream) {
    clear();
    if (!stream) { v.src = src.url; v.load(); return; }
    var s = document.createElement('source'), type = 'application/vnd.apple.mpegurl';
    if (src.rate) type += ';mediaOption=' + encodeURIComponent(JSON.stringify({ option: { adaptiveStreaming: { maxWidth: 3840, maxHeight: src.height || 2160, bps: { start: src.rate } } } }));
    s.src = src.url; s.type = type;
    s.onerror = function () { if (v.onerror) v.onerror(); };
    v.appendChild(s); v.load();
  }
  window.webapis = {
    productinfo: { isUdPanelSupported: function () { return uhd; } },
    avplay: {
      open: function (url) {
        v = document.getElementById('avplayObj'); state = { id: ++run, url: url };
        N.player.be.buffered = function () {
          try { for (var i = 0, b = v.buffered, t = v.currentTime; i < b.length; i++) if (b.start(i) <= t + 0.5 && b.end(i) >= t) return b.end(i); } catch (e) {}
          return 0;
        };
      },
      setListener: function (l) { listener = l; },
      setDisplayRect: nothing, setDisplayMethod: nothing, setStreamingProperty: nothing, setBufferingParam: nothing,
      prepareAsync: function (ok, no) {
        var mine = state, l = listener;
        function on(name, fn) { v['on' + name] = function () { if (state === mine) fn(); }; }
        on('loadedmetadata', function () {
          if (mine.ready) return;
          mine.ready = mine.checking = true;
          try { ok(); } finally { mine.checking = false; }
        });
        on('error', function () {
          if (mine.failed) return; mine.failed = true;
          var why = 'LG player ' + (v.error ? v.error.code : ''); if (mine.ready) l.onerror(why); else no(why);
        });
        on('waiting', function () { l.onbufferingstart(); });
        on('playing', function () { l.onbufferingcomplete(); });
        on('timeupdate', function () { if (!v.seeking) l.oncurrentplaytime(v.currentTime * 1000); });
        on('ended', function () { l.onstreamcompleted(); });
        if (isFile(mine.url)) open({ url: mine.url }, false);
        else best(mine.url).then(function (src) { if (state === mine) open(src, true); });
      },
      getCurrentStreamInfo: function () { return []; },
      getTotalTrackInfo: function () {
        var list = tracks(), out = [];
        for (var i = 0; i < list.length; i++) out.push({ index: i, type: 'AUDIO', extra_info: JSON.stringify({ language: list[i].language || list[i].label || '' }) });
        // Files with sound that this TV cannot play are ruled out by name, so no list means only that the TV does not say.
        return out.length || !state.checking ? out : [{ index: 0, type: 'AUDIO', extra_info: '{}' }];
      },
      getDuration: function () { return isFinite(v.duration) ? v.duration * 1000 : 0; },
      play: function () { var p = v.play(); if (p && p.catch) p.catch(nothing); }, // a real failure also arrives as an error
      pause: function () { v.pause(); },
      seekTo: function (ms) { v.currentTime = ms / 1000; },
      setSelectTrack: function (type, id) { var list = tracks(); if (type === 'AUDIO') for (var i = 0; i < list.length; i++) list[i].enabled = i === Number(id); },
      setSpeed: function (x) { v.playbackRate = x; },
      stop: function () { if (!v) return; state = {}; v.pause(); clear(); v.load(); },
      close: nothing
    }
  };
})();
