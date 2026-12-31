/* Player: Tizen AVPlay when available, else <video> + hls.js. Own WebVTT overlay. */
(function () {
  var K = N.keys, $ = N.$, ui = N.ui;
  var P = N.player = {
    open: false, items: [], index: 0, post: null, be: null, paused: false,
    speed: 1, cues: [], subLang: 'off', subCache: {}, hbTimer: null, tickTimer: null, osdTimer: null,
    menuOpen: false, seekAcc: 0, seekTimer: null, skip: null, resume: null, last: null, reportT: null
  };
  var hasAV = function () { return !!(window.webapis && window.webapis.avplay); };
  P.mode = function () { var v = N.store.get('playerEngine', 'auto'); return v === 'web' || v === 'avplay' ? v : 'auto'; };
  P.engineOptions = function () {
    var a = [{ v: 'auto', label: N.t('auto') }];
    if (hasAV()) a.push({ v: 'avplay', label: N.t('nativePlayer') });
    a.push({ v: 'web', label: N.t('webPlayer') }); return a;
  };
  function preferAV() { return hasAV() && P.mode() !== 'web'; }

  /* ---------- backends ---------- */
  function avBackend() {
    var av = webapis.avplay, state = { dur: 0, cur: 0 }, active = true, run = 0;
    // a direct file read through the helper: near = {id, src, size, pos, ahead, cap}; held = waiting until enough is ready
    var near = null, nearT = null, prepT = null, blame = false, plain = false, ready = false, held = false, until = 0, calm = 0;
    function leave() { clearInterval(nearT); clearTimeout(prepT); if (near) N.ahead.close(near.id); near = null; held = ready = false; }
    function release() { held = false; calm = Date.now() + 8000; P.spin(false); if (!P.paused) { try { av.play(); } catch (e) {} } }
    function watch() {
      var id = near.id, busy = false;
      nearT = setInterval(function () {
        if (busy) return; busy = true;
        N.ahead.stat(id, state.dur, state.cur).catch(function () { return null; }).then(function (s) {
          busy = false; if (!active || !near || near.id !== id) return;
          if (s) ['size', 'pos', 'ahead', 'cap'].forEach(function (k) { near[k] = s[k]; });
          if (!held) return;
          var goal = Math.min(near.cap * 0.8, state.dur ? near.size / state.dur * 20 : Infinity);
          if (near.ahead >= goal || near.pos + near.ahead >= near.size || Date.now() > until || (s && s.bad)) release();
        });
      }, 1000);
    }
    // The link is slower than the film. One longer wait for 20 seconds of film is better than a stop every few seconds.
    // The player also says it is loading while the picture goes on; stopped = the picture really stands still.
    function hold(stopped) {
      if (!near || !ready || held || P.paused || Date.now() < calm || near.ahead > (stopped ? 8388608 : 2097152)) return;
      try { av.pause(); } catch (e) { return; }
      held = true; until = Date.now() + 25000;
    }
    return {
      name: 'avplay',
      load: function (url, startSec, cb) {
        var self = this;
        if (!isDirectUrl(url) || !N.ahead || !N.ahead.can()) { self.begin(url, url, startSec, cb); return; }
        N.ahead.open(url).then(function (s) {
          if (!active) { if (s) N.ahead.close(s.id); return; }
          near = s; if (s) watch();
          self.begin(url, s ? s.src : url, startSec, cb);
        });
      },
      // src is the address the player opens: the helper's for a direct file, else the same as url
      begin: function (url, src, startSec, cb) {
        var self = this, mine = ++run, real = false;
        try { real = !!av.getVersion; } catch (e) {} // the LG and Android TV stand-ins have no 4K mode
        function live() { return active && mine === run; }
        function fail(err) {
          if (!live()) return;
          // The TV refuses older formats (XviD in an MKV) in 4K mode and calls it a failed connection. The same file once more without that mode.
          if (!ready && !plain && real && isDirectUrl(url) && /PLAYER_ERROR/.test(String(err))) {
            run++; plain = true; clearTimeout(prepT); P.spin(true);
            setTimeout(function () { if (active) self.begin(url, src, startSec, cb); }, 0); return;
          }
          if (!near) { P.onError(String(err)); return; }
          if (!ready) plain = false; // neither way worked through the helper: both once more without it
          run++; blame = !ready; leave(); P.spin(true); // the helper is to blame only when the same file opens without it
          setTimeout(function () { if (active) self.begin(url, url, Math.max(state.cur, startSec || 0), cb); }, 0);
        }
        ready = false;
        if (near) prepT = setTimeout(function () { fail('helper timeout'); }, 25000);
        $('avplayObj').style.display = 'block';
        document.body.classList.add('av'); document.documentElement.classList.add('avh');
        try { av.close(); } catch (e) {}
        try { av.open(String(src)); } catch (e) { fail('open ' + (e && e.message || e)); return; }
        av.setDisplayRect(0, 0, 1920, 1080);
        try { av.setDisplayMethod('PLAYER_DISPLAY_MODE_LETTER_BOX'); } catch (e) {}
        // Pin the HLS rendition to the highest manifest bitrate when available.
        if (!isDirectUrl(url)) {
          var level = P.streamLevel(url), rate = level && level.bandwidth;
          if (level) try { av.setStreamingProperty('ADAPTIVE_INFO', 'STARTBITRATE=HIGHEST|SKIPBITRATE=HIGHEST' + (rate ? '|BITRATES=' + rate : '')); } catch (e) {}
        }
        // Direct download files (mkv/mp4, often 4K HDR remuxes): allow UHD decode and buffer deeper for high bitrates
        if (isDirectUrl(url)) {
          if (!plain) try { av.setStreamingProperty('SET_MODE_4K', 'TRUE'); } catch (e) {}
          // The helper keeps plenty, so ask for the least (4). 15 seconds of a large film may not fit in the player's own 32 MB, and then it reports loading again and again.
          try { av.setBufferingParam('PLAYER_BUFFER_FOR_PLAY', 'PLAYER_BUFFER_SIZE_IN_SECOND', near ? 4 : 10); } catch (e) {}
          try { av.setBufferingParam('PLAYER_BUFFER_FOR_RESUME', 'PLAYER_BUFFER_SIZE_IN_SECOND', near ? 4 : 15); } catch (e) {}
        }
        av.setListener({
          onbufferingstart: function () { if (live()) { P.spin(true); hold(false); } },
          onbufferingcomplete: function () { if (live() && !held) P.spin(false); },
          oncurrentplaytime: function (ms) { if (live()) state.cur = ms / 1000; },
          onstreamcompleted: function () { if (live()) P.onEnded(); },
          onevent: function () {},
          onerror: function (err) { fail(err); },
          onsubtitlechange: function () {}
        });
        av.prepareAsync(function () {
          if (!live()) return;
          clearTimeout(prepT); if (blame) { blame = false; N.ahead.miss(); }
          if (isDirectUrl(url)) { // TVs can't decode DTS / TrueHD: no playable audio track = skip this file
            var chk = null;
            try {
              var ci = -1; try { var cs = av.getCurrentStreamInfo(); for (var q = 0; q < cs.length; q++) if (cs[q].type === 'AUDIO') ci = cs[q].index; } catch (e) {}
              chk = N.direct.audioCheck(av.getTotalTrackInfo(), ci);
            } catch (e) {}
            if (chk) {
              N.direct.setVerdict(url, chk.ok ? 'ok' : 'bad');
              if (!chk.ok) { P.onError('no playable audio'); return; }
              if (chk.select >= 0) { try { av.setSelectTrack('AUDIO', chk.select); } catch (e) {} }
            }
          }
          try { state.dur = av.getDuration() / 1000; } catch (e) {}
          av.play();
          // the place may come from a longer version of the film: past the end of this one it starts at the beginning
          if (startSec > 5 && !(state.dur > 0 && startSec > state.dur - 5)) { try { av.seekTo(Math.floor(startSec * 1000)); } catch (e) {} }
          ready = true; calm = Date.now() + 8000; P.spin(false);
          if (cb) cb();
        }, fail);
      },
      play: function () { if (!held) { try { av.play(); } catch (e) {} } },
      pause: function () { try { av.pause(); } catch (e) {} },
      seek: function (sec) { calm = Date.now() + 8000; if (held) release(); try { state.cur = sec; av.seekTo(Math.max(0, Math.floor(sec * 1000))); } catch (e) {} },
      time: function () { return state.cur; },
      stalled: function () { hold(true); },
      ready: function () { return near && ready ? near.ahead : 0; },
      // counted from the bytes: the place in the file does not tell the time, because some scenes are larger
      buffered: function () { return near && ready && near.size ? Math.min(state.dur, state.cur + near.ahead / near.size * state.dur) : 0; },
      duration: function () { return state.dur; },
      audioTracks: function () {
        var out = [];
        try {
          var info = av.getTotalTrackInfo();
          for (var i = 0; i < info.length; i++) if (info[i].type === 'AUDIO') {
            var lang = ''; try { lang = JSON.parse(info[i].extra_info).language; } catch (e) {}
            out.push({ id: info[i].index, label: langName(lang) || ('Track ' + (out.length + 1)) });
          }
        } catch (e) {}
        return out;
      },
      setAudio: function (id) { try { av.setSelectTrack('AUDIO', id); } catch (e) {} },
      // Speed: AVPlay's setSpeed() is documented for integer factors only (-8..8). Many models throw on 1.25/1.5
      // (and some mute audio at 2x), so we try the value as given, and report failure so the caller can fall back to 1x.
      setSpeed: function (x) { try { av.setSpeed(x); return true; } catch (e) { return false; } },
      stop: function () {
        active = false; leave();
        try { av.stop(); } catch (e) {}
        try { av.close(); } catch (e) {}
        $('avplayObj').style.display = 'none'; document.body.classList.remove('av'); document.documentElement.classList.remove('avh');
      }
    };
  }
  function videoBackend() {
    var v = $('video'), hls = null, active = true;
    return {
      name: 'video',
      load: function (url, startSec, cb) {
        var started = false;
        function go() {
          if (started || !active) return; started = true;
          if (startSec > 5) { try { v.currentTime = startSec; } catch (e) {} }
          var pr = v.play(); if (pr && pr.catch) pr.catch(function () { if (active) P.onError('video play'); });
          P.spin(false); if (cb) cb();
        }
        v.onwaiting = function () { P.spin(true); };
        v.onplaying = function () { P.spin(false); };
        v.onended = function () { P.onEnded(); };
        v.onerror = function () { P.onError('video error'); };
        v.onloadedmetadata = go;
        var src = N.proxied(url);
        if (isDirectUrl(url)) { v.src = src; } // plain mp4/mkv file: no hls.js
        else if (window.Hls && Hls.isSupported()) {
          hls = new Hls({ enableWorker: false, autoStartLoad: false, capLevelToPlayerSize: false, capLevelOnFPSDrop: false });
          hls.on(Hls.Events.ERROR, function (ev, d) { if (active && d && d.fatal) P.onError('hls ' + d.details); });
          hls.on(Hls.Events.MANIFEST_PARSED, function () {
            if (!active) return;
            var levels = hls.levels || [], best = P.pickLevel(levels);
            if (best >= 0) { hls.startLevel = best; hls.loadLevel = best; }
            if (hls.startLoad) hls.startLoad(startSec > 5 ? startSec : -1);
            setTimeout(go, 0);
          });
          hls.loadSource(src); hls.attachMedia(v);
        } else { v.src = src; }
      },
      play: function () { v.play(); },
      pause: function () { v.pause(); },
      seek: function (s) { v.currentTime = Math.max(0, s); },
      time: function () { return v.currentTime || 0; },
      buffered: function () { try { var b = v.buffered, t = v.currentTime || 0; for (var i = 0; i < b.length; i++) if (b.start(i) <= t + 0.5 && b.end(i) >= t) return b.end(i); } catch (e) {} return 0; },
      duration: function () { return isFinite(v.duration) ? v.duration : 0; },
      audioTracks: function () {
        if (!hls || !hls.audioTracks) return [];
        return hls.audioTracks.map(function (t, i) { return { id: i, label: langName(t.lang) || t.name || ('Track ' + (i + 1)) }; });
      },
      setAudio: function (id) { if (hls) hls.audioTrack = id; },
      qualityLevels: function () { return hls && hls.levels || []; },
      qualityLevel: function () { return hls ? (hls.currentLevel >= 0 ? hls.currentLevel : hls.loadLevel) : -1; },
      setQualityLevel: function (level) { if (hls) hls.currentLevel = level; },
      setSpeed: function (x) { try { v.playbackRate = x; v.defaultPlaybackRate = x; return true; } catch (e) { return false; } },
      stop: function () {
        active = false;
        v.onwaiting = v.onplaying = v.onended = v.onerror = v.onloadedmetadata = null;
        try { v.pause(); } catch (e) {}
        if (hls) { hls.destroy(); hls = null; }
        v.removeAttribute('src'); try { v.load(); } catch (e) {}
      }
    };
  }
  var LANGS = { eng: 'English', en: 'English', per: 'Persian', fas: 'Persian', fa: 'Persian', fre: 'French', fra: 'French', ger: 'German', deu: 'German', spa: 'Spanish', jpn: 'Japanese', ja: 'Japanese', kor: 'Korean', tur: 'Turkish', ara: 'Arabic', rus: 'Russian' };
  function langName(l) { if (!l) return ''; var s = String(l).toLowerCase(); return LANGS[s] || LANGS[s.slice(0, 3)] || String(l); }

  /* m3u8 may be a string, or an array of quality entries {label, default|6ch|2ch} (original app maps over it, 'Auto' = adaptive). */
  function entryUrl(e) {
    if (!e) return null;
    if (typeof e === 'string') return e;
    if (e instanceof Array) return entryUrl(e[0]);
    return entryUrl(e['default'] || e.file || e.url || e.src || e.link || e.m3u8 || e.path || e.source);
  }
  var isDirectUrl = function (u) { return /\.(mkv|mp4|m4v)([?#]|$)/i.test(String(u)); };
  var trim = function (s) { return N.direct.trim(s); };
  function isAuto(e) { return !!e && /^(auto|خودکار)$/i.test(String(e.label || '')); }
  var manifestInfo = {};
  function compareLevels(a, b) {
    return ((b.height || 0) - (a.height || 0)) || ((b.bitrate || b.bandwidth || 0) - (a.bitrate || a.bandwidth || 0));
  }
  function highestLevel(levels) {
    var best = -1;
    levels.forEach(function (level, i) { if (best < 0 || compareLevels(level, levels[best]) < 0) best = i; });
    return best;
  }
  // Read only the playlist, never media segments. This discovers unlabelled HLS variants before ranking sources.
  function inspectManifest(url) {
    if (manifestInfo[url]) return Promise.resolve();
    var ctl = typeof AbortController !== 'undefined' ? new AbortController() : null;
    var timer, request = fetch(N.proxied(url), { signal: ctl && ctl.signal }).then(function (r) {
      if (!r.ok) throw new Error('Playlist unavailable'); return r.text();
    });
    var deadline = new Promise(function (res, rej) { timer = setTimeout(function () { if (ctl) ctl.abort(); rej(new Error('Playlist timeout')); }, 6000); });
    return Promise.race([request, deadline]).then(function (text) {
      var levels = [], match, re = /^#EXT-X-STREAM-INF:([^\r\n]+)/gm;
      while ((match = re.exec(text))) {
        var b = /(?:^|,)BANDWIDTH=(\d+)/i.exec(match[1]), h = /(?:^|,)RESOLUTION=\d+x(\d+)/i.exec(match[1]);
        if (b) levels.push({ bandwidth: Number(b[1]), height: h ? Number(h[1]) : 0 });
      }
      levels.sort(compareLevels);
      manifestInfo[url] = { height: levels[0] ? levels[0].height : 0, bandwidth: levels[0] ? levels[0].bandwidth : 0, levels: levels };
    }).catch(function () {}).then(function () { clearTimeout(timer); });
  }
  function hlsEntries(m) {
    var all = m instanceof Array ? m : m ? [m] : [], out = [];
    all.forEach(function (e) {
      var u = entryUrl(e); if (!u || (e && e.direct)) return;
      u = trim(u); if (!/^https:\/\//i.test(u)) return;
      var label = e.label || 'HLS', manifest = manifestInfo[u] || {};
      out.push({ url: u, label: label, height: manifest.height || Number(e.height || e.h) || N.direct.height(label) || N.direct.height(N.direct.fname(u)), bitrate: manifest.bandwidth || Number(e.bitrate) || 0, adaptive: isAuto(e), e: e });
    });
    return out;
  }
  function inspectSources(m, selected) {
    var hls = hlsEntries(m), list = hls.filter(function (x) { return selected ? x.url === selected : x.adaptive || !x.height; });
    return Promise.all(list.map(function (x) { return inspectManifest(x.url); }));
  }
  P.hasHls = function (item) { return hlsEntries(item && item.file && item.file.m3u8).length > 0; };
  P.hasDirect = function (item) { var m = item && item.file && item.file.m3u8; return m instanceof Array && m.some(function (e) { return e && e.direct; }); };
  P.playable = function (item) { return P.hasHls(item) || P.hasDirect(item); };
  P.directOrder = function (m) {
    var cs = N.direct.cands(m, P.failed);
    if (preferAV()) return cs;
    // Browser playback supports MP4/M4V and may support Matroska according to the device's media engine.
    var video = $('video'), mkv = video && video.canPlayType('video/x-matroska');
    return cs.filter(function (x) { return /\.(mp4|m4v)(?:[?#]|$)/i.test(x.url) || !!mkv; });
  };
  function rankedSources(m, noDirect) {
    var streams = hlsEntries(m).map(function (x) { return { url: x.url, label: (x.height ? x.height + 'p' : x.label) + ' · ' + N.t('streamQ'), height: x.height, bitrate: x.bitrate, adaptive: x.adaptive, direct: false }; });
    var files = noDirect ? [] : P.directOrder(m).map(function (x) { return { url: x.url, label: [N.direct.short(x.e.p) || (x.e.h ? x.e.h + 'p' : N.t('fileQ')), x.e.src, x.e.size].filter(Boolean).join(' · '), height: Number(x.e.h) || 0, bitrate: 0, direct: true }; });
    var sources = files.concat(streams).filter(function (x) { return !P.failed || !P.failed[x.url]; });
    sources.sort(function (a, b) { return (b.height - a.height) || (Number(b.direct) - Number(a.direct)) || (b.bitrate - a.bitrate) || (Number(a.adaptive || false) - Number(b.adaptive || false)); });
    return sources;
  }
  /* ---------- the quality a title starts with (Settings): 'max', 'auto' (a stream that follows the connection), or at most 1080, 720 or 480 lines ---------- */
  P.startQualities = function () { return [{ v: 'max', label: N.t('maxQ') }, { v: 'auto', label: N.t('qAuto') }].concat([1080, 720, 480].map(function (h) { return { v: h, label: N.t('upTo').replace('%', h + 'p') }; })); };
  P.startQuality = function () { return N.store.get('startQuality', 'max'); };
  // Which version of a stream to play: its place in the list, or -1 to leave it to the player. A quality chosen by hand is not limited.
  P.pickLevel = function (levels) {
    var want = P.auto ? P.startQuality() : 'max', best = highestLevel(levels), low = best;
    if (want === 'auto') return levels.length > 1 ? -1 : best;
    if (want === 'max' || best < 0) return best;
    best = -1;
    levels.forEach(function (l, i) {
      if (compareLevels(l, levels[low]) > 0) low = i;
      if (l.height && l.height <= want && (best < 0 || compareLevels(l, levels[best]) < 0)) best = i;
    });
    return best < 0 ? low : best;
  };
  // The same for a stream whose list was read: that version, or null when the player may choose for itself.
  P.streamLevel = function (url) {
    var levels = (manifestInfo[url] || {}).levels || [], at = P.pickLevel(levels);
    return at >= 0 ? levels[at] : levels.length ? null : { height: 0, bandwidth: 0 };
  };
  // Best first, then ordered by that setting: what fits it, what does not say, and the least above it. Nothing is left out, in case the rest fails.
  function wished(list) {
    var want = P.startQuality(); if (want === 'max') return list;
    return list.map(function (x, i) {
      var levels = (manifestInfo[x.url] || {}).levels || [], h = x.height, group;
      if (want === 'auto') return { x: x, i: i, g: !x.direct && (x.adaptive || levels.length > 1) ? 0 : 1, h: 0 };
      levels.forEach(function (l) { if (l.height && l.height <= want && (h > want || l.height > h)) h = l.height; });
      group = !h ? 1 : h <= want ? 0 : 2;
      return { x: x, i: i, g: group, h: group === 2 ? h : -h };
    }).sort(function (a, b) { return a.g - b.g || a.h - b.h || (want === 'auto' ? 0 : Number(b.x.direct) - Number(a.x.direct)) || a.i - b.i; }).map(function (o) { return o.x; });
  }
  P.pickUrl = function (m, noDirect) { var best = wished(rankedSources(m, noDirect))[0]; return best && best.url; };
  P.qualities = function (item) {
    var m = item && item.file && item.file.m3u8, sources = rankedSources(m), out = [], seen = {};
    sources.forEach(function (source, i) {
      if (seen[source.url] || seen['quality:' + source.direct + ':' + source.height] && source.direct && source.url !== P.curUrl) return;
      seen[source.url] = true; seen['quality:' + source.direct + ':' + source.height] = true;
      source.highest = i === 0;
      if (source.highest) source.label = N.t('maxQ') + ' · ' + source.label;
      out.push(source);
    });
    if (P.curUrl && !seen[P.curUrl]) out.push({ url: P.curUrl, label: N.t('currentQuality'), height: 0 });
    return out;
  };

  // for the title page: everything this movie or episode can be played in, best first, without starting it
  P.choices = function (item) {
    var m = item && item.file && item.file.m3u8;
    return inspectSources(m).then(function () {
      var seen = {}; P.failed = {}; // links that failed during an earlier playback count again
      return rankedSources(m).filter(function (x) { return seen[x.label] ? false : (seen[x.label] = true); });
    });
  };

  /* ---------- subtitles ---------- */
  function subUrl(v) {
    if (!v) return null;
    if (typeof v === 'string') return v;
    if (v instanceof Array) return subUrl(v[0]);
    return v.url || v.file || v.src || v.link || v.vtt || null;
  }
  function ts(s) {
    var m = /^(?:(\d+):)?(\d+):(\d+)[.,](\d+)$/.exec(s.trim()); if (!m) return null;
    return (+m[1] || 0) * 3600 + (+m[2]) * 60 + (+m[3]) + Number('0.' + m[4]);
  }
  P.parseVTT = function (text) {
    var cues = [], blocks = text.replace(/\r/g, '').replace(/^﻿/, '').split(/\n\n+/);
    blocks.forEach(function (b) {
      var lines = b.split('\n'), i = 0;
      while (i < lines.length && lines[i].indexOf('-->') < 0) i++;
      if (i >= lines.length) return;
      var parts = lines[i].split('-->'), s = ts(parts[0]), e = ts(parts[1].trim().split(/\s+/)[0]);
      if (s === null || e === null) return;
      var txt = lines.slice(i + 1).join('\n').replace(/<[^>]+>/g, '').replace(/&amp;/g, '&').replace(/&lt;/g, '<').replace(/&gt;/g, '>').replace(/&nbsp;/g, ' ').replace(/\{\\an?\d\}/g, '');
      cues.push({ s: s, e: e, t: txt });
    });
    cues.sort(function (a, b) { return a.s - b.s; });
    return cues;
  };
  P.setSub = function (lang) {
    var request = P.subRequest = {};
    P.subLang = lang; P.cues = []; $('subtitle').textContent = '';
    if (lang === 'off') return Promise.resolve();
    var item = P.items[P.index], u = item && item.file && subUrl(item.file.subtitle && item.file.subtitle[lang]);
    if (!u || !/^https:\/\//i.test(u)) return Promise.resolve();
    if (P.subCache[u]) { P.cues = P.subCache[u]; return Promise.resolve(); }
    return fetch(N.proxied(u)).then(function (r) { if (!r.ok) throw new Error('Subtitle unavailable'); return r.text(); }).then(function (t) {
      P.subCache[u] = P.parseVTT(t); if (P.open && P.subRequest === request) P.cues = P.subCache[u];
    }).catch(function () { N.toast(N.t('subFailed')); });
  };
  // subtitle sync offset (s, + = subtitles later), remembered per title + source (stream vs each download file)
  function offKey() {
    var item = P.items[P.index], id = (item && item.info && item.info.file_id) || '';
    return id + '|' + (P.curDirect ? decodeURIComponent(String(P.curUrl || '').split(/[?#]/)[0].split('/').pop()) : 'hls');
  }
  P.subOff = function () { return Number((N.store.get('subOff', {}) || {})[offKey()]) || 0; };
  P.setSubOff = function (v) {
    var m = N.store.get('subOff', {}) || {}, k = offKey(); v = Math.round(v * 10) / 10;
    delete m[k]; if (v) m[k] = v;
    var ks = Object.keys(m); while (ks.length > 300) delete m[ks.shift()];
    N.store.set('subOff', m); P.subOffV = v; renderSub(P.be ? P.be.time() : 0);
  };
  // For a phone: everything the subtitle menu and Settings can change, read and set by name. Only offered values are taken.
  P.subSizes = function () { return [{ v: 38, label: N.t('small') }, { v: 46, label: N.t('medium') }, { v: 54, label: N.t('large') }]; };
  P.subLook = function () { return { off: P.subOffV || 0, size: N.store.get('subSize', 46), color: N.store.get('subColor', '#ffffff'), dim: P.subDimGet() }; };
  P.setSubLook = function (name, v) {
    function offered(list) { return list.some(function (o) { return o.v === v; }); }
    if (name === 'off' && typeof v === 'number' && Math.abs(v) <= 600) { P.setSubOff(v); return; }
    if (name === 'size' && offered(P.subSizes())) N.store.set('subSize', v);
    else if (name === 'color' && offered(P.subColors())) N.store.set('subColor', v);
    else if (name === 'dim' && offered(P.subDims())) N.store.set('subDim', v);
    else return;
    dressSub();
  };
  function dressSub() { $('subtitle').style.fontSize = N.store.get('subSize', 46) + 'px'; $('subtitle').style.color = P.subColor(); }
  function renderSub(t) {
    var cs = P.cues, txt = ''; t -= P.subOffV || 0;
    if (cs.length) {
      var lo = 0, hi = cs.length - 1, idx = -1;
      while (lo <= hi) { var mid = (lo + hi) >> 1; if (cs[mid].s <= t) { idx = mid; lo = mid + 1; } else hi = mid - 1; }
      for (var j = idx; j >= 0 && j > idx - 4; j--) if (cs[j].e > t) { txt = cs[j].t; break; }
    }
    var el = $('subtitle'); if (el._t !== txt) { el._t = txt; el.textContent = txt; }
  }
  function availableSubs(item) {
    var s = item && item.file && item.file.subtitle, out = [];
    if (s) ['en', 'fa'].forEach(function (l) { if (subUrl(s[l])) out.push(l); });
    return out;
  }
  P.subs = availableSubs;

  /* ---------- lifecycle ---------- */
  var SCRUB_W = 1728, glyphT = null, unState = null, epsOpen = false;
  // preset hex scaled by the brightness setting, so dimmed white reads as gray (bright HDR scenes hurt with pure white)
  P.subColor = function () {
    var c = N.store.get('subColor', '#ffffff'), k = N.store.get('subDim', 1);
    return 'rgb(' + [1, 3, 5].map(function (i) { return Math.round(parseInt(c.substr(i, 2), 16) * k); }).join(',') + ')';
  };
  // shared by Settings > Playback and the player's subtitle tab
  P.subColors = function () { return [{ v: '#ffffff', label: N.t('cWhite') }, { v: '#ffeb3b', label: N.t('cYellow') }, { v: '#4dd0e1', label: N.t('cCyan') }, { v: '#81c784', label: N.t('cGreen') }]; };
  P.subDims = function () { return [1, 2, 3, 4, 5, 6, 7, 8, 9, 10].map(function (k) { return { v: k / 10, label: k * 10 + '%' }; }); };
  P.subDimGet = function () { return Math.round(N.store.get('subDim', 1) * 10) / 10; }; // snaps values saved by older builds (0.85)
  // The big loading ring is for opening a title. During playback it is small, in the corner, and only there when the
  // picture has really stopped: players also report loading while they still have enough to show.
  var waiting = false, movedAt = 0, lastT = -1;
  P.spin = function (on) { waiting = on; drawSpin(); };
  function drawSpin() {
    var s = $('player-spin'), now = Date.now(), t = P.be ? P.be.time() : 0, stopped;
    if (t !== lastT || P.paused || P.loading) { lastT = t; movedAt = now; }
    stopped = waiting && !P.loading && !P.paused && now - movedAt > 1500;
    s.classList.toggle('mini', !P.loading); s.classList.toggle('hidden', !(waiting && P.loading || stopped));
    if (stopped && P.be && P.be.stalled) P.be.stalled();
  }
  function readyText() { // how much of a direct file is downloaded ahead
    var b = P.be && P.be.ready ? P.be.ready() : 0, s = b ? Math.max(0, P.be.buffered() - P.be.time()) : 0;
    return N.t('quality') + (b ? '  \u00b7  ' + fmtDelta(s) + ' ' + N.t('readyAhead') + ' (' + Math.round(b / 1048576) + ' MB)' : '');
  }
  // url (optional): a quality chosen on the title page, for this playback only
  P.start = function (post, items, index, resume, url) {
    if (N.rail && N.rail.open) N.rail.close(false);
    P.post = post; P.items = items; P.resume = resume || null; P.open = true;
    $('player').classList.remove('hidden');
    dressSub();
    document.body.classList.add('playing');
    N.nav.pushHandler(P.onKey);
    P.playIndex(index, url ? { url: url } : undefined);
    clearInterval(P.tickTimer); P.tickTimer = setInterval(P.tick, 250);
  };
  function seriesLine(item, i) {
    var info = item.info || {};
    if (P.items.length > 1 || info.season) return 'S' + (info.season || 1) + ' · E' + N.ui.epLabel(info.episode, i + 1) + (N.ui.epName(item) ? ' — ' + N.ui.epName(item) : '');
    return '';
  }
  // o (optional): {url, start, keepSub} for quality switches / fallback
  P.playIndex = function (i, o) {
    o = o || {};
    var item = P.items[i]; if (!item) return;
    P.vTok = null;
    P.reportNow(i === P.index + 1 && inCredits()); // on to the next one during the credits: this one was seen
    clearTimeout(P.reportT);
    clearTimeout(P.loadT); clearInterval(P.hbTimer);
    if (P.be) P.be.stop(); P.be = null;
    if (!o.keepFail) { P.failed = {}; P.tries = 0; P.fromZero = P.opened = false; }
    P.openedAt = 0; P.broken = '';
    if (!o.keepSub) P.speed = 1; // speed resets per playback (new title / episode); quality switches and fallbacks keep it
    P.index = i; P.paused = false; P.cues = []; P.subLang = o.keepSub ? P.subLang : N.store.get('sub', 'off');
    $('subtitle').textContent = ''; P.hideSkip(); P.hideUpNext(true); P.closeEps(true);
    var media = item.file && item.file.m3u8;
    if (preferAV() && N.ahead && N.ahead.can() && P.hasDirect(item)) N.ahead.warm();
    if (!o.qualityReady) {
      var qualityToken = P.vTok = {}; P.loading = true; P.spin(true);
      inspectSources(media, o.url).then(function () {
        if (P.open && P.vTok === qualityToken) P.playIndex(i, Object.assign({}, o, { qualityReady: true, keepFail: true }));
      });
      return;
    }
    if (!o.url) o.auto = true; P.auto = !!o.auto; // chosen by the app, not by the viewer
    var m3u8 = o.url || P.pickUrl(media);
    if (m3u8 && !isDirectUrl(m3u8) && !manifestInfo[m3u8] && !o.sourceInspected) {
      var sourceToken = P.vTok = {}; P.loading = true; P.spin(true);
      inspectManifest(m3u8).then(function () {
        if (P.open && P.vTok === sourceToken) P.playIndex(i, Object.assign({}, o, { url: m3u8, sourceInspected: true, keepFail: true }));
      });
      return;
    }
    if (typeof m3u8 === 'string') m3u8 = trim(m3u8);
    if (!m3u8 || typeof m3u8 !== 'string' || !/^https:\/\//i.test(m3u8)) { N.toast(N.t('noStream'), 6000); return P.close(); }
    // download file: make sure it really holds this episode (some uploads carry the wrong SxxEyy); swap to the right file, or skip it
    if (isDirectUrl(m3u8) && item.info && Number(item.info.episode) > 0 && !o.verified) {
      var tok = P.vTok = {}; P.spin(true);
      N.direct.resolve(P.items, i, m3u8).then(function (u) {
        if (P.vTok !== tok || !P.open) return;
        var ok = !!u; // resolve's answer is already checked; the next pick after a skip is not
        if (!u) { P.failed[m3u8] = 1; u = P.pickUrl(item.file.m3u8); }
        P.playIndex(i, Object.assign({}, o, { url: u, verified: ok, keepFail: true }));
      });
      return;
    }
    P.vTok = null;
    $('osd-title').textContent = N.title(P.post);
    $('osd-sub').textContent = seriesLine(item, i);
    $('osd-hint').textContent = P.items.length > 1 ? N.t('hintPlayerEps') : N.t('hintPlayer');
    var start = 0, info = item.info || {};
    if (P.resume && (P.resume.idx === i || (info.file_id !== undefined && String(P.resume.file_id) === String(info.file_id)))) start = Number(P.resume.time) || 0;
    else if (P.post && P.post.options && P.post.options.is_series) {
      // every episode goes on where it was left; near the end it starts again, because its credits would jump on to the next
      start = N.progress.place(P.post.id, item); if (N.progress.part(N.progress.look(P.post.id)(item)) > 0.9) start = 0;
    }
    P.resume = null;
    if (!(tn((item.options || {}).intro_end) > 0 && tn((item.options || {}).end) > 0)) N.discover.skips(P.post || {}, item, P.items.filter(function (x) { return (x.info || {}).season === info.season; }).length).then(function (x) { item.skips = x; });
    if (o.start !== undefined) start = o.start;
    if (!P.tries && !P.fromZero) P.first = m3u8;
    P.curUrl = m3u8; P.curDirect = isDirectUrl(m3u8); P.loadStart = start; P.subOffV = P.subOff();
    P.be = preferAV() && !o.forceWeb ? avBackend() : videoBackend();
    P.spin(true); P.glyph(false);
    clearTimeout(P.loadT);
    var be0 = P.be;
    P.loadT = setTimeout(function () { if (P.be === be0 && P.loading) P.onError('timeout'); }, P.curDirect ? (P.be.name === 'avplay' && N.ahead && N.ahead.can() ? 75000 : 45000) : 25000); // the helper gets its own chance first
    P.loading = true;
    try { P.be.load(m3u8, start, function () {
      if (P.be !== be0 || !P.open) return;
      P.loading = false; P.openedAt = Date.now(); P.opened = true; clearTimeout(P.loadT);
      var subs = availableSubs(item);
      var want = P.subLang; if (want !== 'off' && subs.indexOf(want) < 0) want = 'off';
      P.setSub(want); P.applySpeed(P.speed, true); P.showOsd();
      // The first regular heartbeat is 10 s away. Report shortly after playback
      // begins so a newly autoplayed episode is persisted even when it is exited
      // before that first heartbeat.
      clearTimeout(P.reportT);
      P.reportT = setTimeout(function () { if (P.be === be0) P.report(); }, 3000);
      clearInterval(P.hbTimer); P.hbTimer = setInterval(P.report, N.config.heartbeatMs);
    }); } catch (e) { P.onError(String(e && e.message || e)); }
    P.seekAcc = 0; P.seekN = 0; P.seekDir = 0; $('scrub').classList.remove('seeking');
    P.tick();
  };
  // apply playback speed to the backend; if it refuses (AVPlay fractional), revert to 1x and tell the user
  P.applySpeed = function (x, quiet) {
    if (!P.be || !P.be.setSpeed) return false;
    if (x === 1 && quiet) return true; // nothing to restore
    if (P.be.setSpeed(x)) { P.speed = x; return true; }
    P.speed = 1; P.be.setSpeed(1);
    if (!quiet) N.toast(N.t('speedNA'), 3000);
    return false;
  };
  // left during the credits of the last episode: the series is done, and leaves Continue watching
  function creditsLeft() {
    var p = P.post, d = P.be && !P.loading ? P.be.duration() : 0;
    if (!p || !p.id || !N.isLoggedIn() || !(p.options && p.options.is_series) || P.index !== P.items.length - 1 || !(d > 0) || P.be.time() / d < 0.9 || N.taste.watched(p.id)) return;
    N.taste.setWatched(p, true); N.wp.dismiss(p.id).catch(function () {});
  }
  P.close = function () {
    if (!P.open) return;
    P.vTok = null;
    // a throw here would leave P.open set and every later Back stuck on a dead player
    try { P.reportNow(); creditsLeft(); } catch (e) {}
    clearInterval(P.hbTimer); clearInterval(P.tickTimer); clearTimeout(P.osdTimer); clearTimeout(P.seekTimer); clearTimeout(P.loadT); clearTimeout(P.reportT);
    try { if (P.be) P.be.stop(); } catch (e) {}
    P.be = null; P.loading = false;
    P.closeMenu(true); P.closeEps(true); P.hideUpNext(true); P.hideSkip();
    P.open = false; $('player').classList.add('hidden'); document.body.classList.remove('playing');
    $('player').classList.remove('osd-on'); $('osd').classList.add('off');
    $('subtitle').textContent = '';
    N.nav.popHandler(P.onKey);
    if (N.onPlayerClosed) N.onPlayerClosed();
  };
  P.onError = function (m) {
    if (!P.open || !P.be) return;
    if (P.mode() === 'auto' && P.be.name === 'avplay' && !P.curDirect) {
      var pos = Math.max(P.be.time() || 0, P.loadStart || 0);
      N.toast(N.t('switchingPlayer'), 4000);
      P.playIndex(P.index, { url: P.curUrl, auto: P.auto, start: pos, keepSub: true, keepFail: true, forceWeb: true }); return;
    }
    // Another file, best first: the same resolution or higher, and a lower one only when the title never got going. The viewer is told which one plays.
    var item = P.items[P.index], t = Math.max(P.be.time() || 0, P.loadStart || 0), cm = item && item.file && item.file.m3u8;
    var current = rankedSources(cm).filter(function (x) { return x.url === P.curUrl; })[0], going = P.openedAt && Date.now() - P.openedAt > 20000;
    P.failed[trim(P.curUrl)] = 1;
    var left = P.auto ? wished(rankedSources(cm)) : rankedSources(cm), same = left.filter(function (x) { return m === 'no playable audio' || (current && current.height && x.height >= current.height); })[0], next = same || (going ? null : left[0]);
    if (next && P.tries++ < 5) {
      N.toast(same ? N.t('dlFallback') : N.t('lowerFallback').replace('%', next.label), same ? 4000 : 7000);
      P.playIndex(P.index, { url: next.url, auto: P.auto, start: t, keepSub: true, keepFail: true }); return;
    }
    // Nothing plays from the place it was left. Perhaps only the jump there fails.
    if (P.opened && !going && t > 5 && !P.fromZero) {
      P.fromZero = true; P.lostAt = t; P.failed = {}; P.tries = 0; N.toast(N.t('fromStart'), 7000);
      P.playIndex(P.index, { start: 0, keepSub: true, keepFail: true }); return;
    }
    P.lostAt = P.fromZero && !going ? P.lostAt : t; // where "try again" goes on
    P.loading = false; clearTimeout(P.loadT); P.broken = why(m); P.paused = true; P.spin(false); N.toast(P.broken, 12000);
    inside(P.first || P.curUrl);
    $('osd-sub').textContent = P.broken; $('osd-hint').textContent = N.t('hintAgain'); P.showOsd(); // stays, like during a pause
  };
  // what the best file holds, for the viewer and for a report
  function inside(url) {
    var said = P.broken; if (!isDirectUrl(url)) return;
    N.direct.inside(url).then(function (x) {
      if (!x || !P.open || P.broken !== said) return;
      // the file itself could be read, so it is not the connection, whatever the player says
      if (!/^HTTP/.test(x)) said = said.replace(N.t('playErrNet'), N.t('playErrKind'));
      P.broken = said + ' \u00b7 ' + x; $('osd-sub').textContent = P.broken; N.toast(P.broken, 12000);
    });
  }
  // in plain words, with the player's own code for a report; never an address
  function why(m) {
    m = String(m || ''); m = (/PLAYER_ERROR_[A-Z_]+/.exec(m) || [m])[0]; var code = /^[A-Za-z_ ]{3,60}$/.test(m) ? ' (' + m + ')' : '';
    return N.t(/timeout|CONNECTION|NETWORK|frag|manifestLoad/i.test(m) ? 'playErrNet' : /SUPPORT|FORMAT|audio|DECOD/i.test(m) ? 'playErrKind' : 'playErr') + code;
  }
  P.onEnded = function () { if (N.store.get('autoplay', true) && P.index + 1 < P.items.length) P.playIndex(P.index + 1); else P.close(); };

  /* ---------- progress reporting (observer) ---------- */
  var wpChain = Promise.resolve(), wpBusy = 0, sent = null;
  // when 30nama has the last position; never rejects and never takes long
  P.settled = function () { return Promise.race([wpChain.then(function () { return sent; }), new Promise(function (r) { setTimeout(r, 6000); })]); };
  function sameEpisode(p) {
    var item = P.items[P.index], info = item && item.info;
    return !!(info && info.file_id !== undefined && String(info.file_id) === String(p.file_id));
  }
  function sendReport(p, final, tryNo, accountToken) {
    if (!N.session || N.session.token !== accountToken) return;
    sent = N.api.call('observer', p).then(function (j) {
      if (!j || !j.success) throw new Error((j && j.msg) || 'observer failed');
    }).catch(function (e) {
      // A heartbeat will soon replace a failed non-final report. Retrying an episode
      // after playback moved on could make that old episode look like the last seen.
      if (final && tryNo < 2 && (!P.open || sameEpisode(p))) {
        setTimeout(function () { sendReport(p, true, tryNo + 1, accountToken); }, 2000);
      } else {
        try { console.warn('observer failed', e && e.message || e); } catch (x) {}
      }
    });
  }
  P.report = function (final, done) {
    if (!P.be || P.loading) return;
    var at = done ? P.be.duration() : P.be.time();
    var item = P.items[P.index]; if (!item) return;
    if (!N.isLoggedIn()) return;
    var info = item.info || {}, u = N.session.user || {}, accountToken = N.session.token, post = P.post;
    try { N.progress.save(info.post_id || (post && post.id), item, at, P.be.duration(), post, P.index === P.items.length - 1); } catch (e) {}
    if (info.file_id === undefined || info.file_id === null || info.file_id === '') return; // synthesized from download links: nothing to report against
    var time = Math.floor(at), duration = Math.floor(P.be.duration());
    if (!isFinite(time) || !isFinite(duration) || time < 1 || duration <= 0) return;
    var p = {
      post_id: info.post_id || (P.post && P.post.id), file_id: info.file_id,
      user_id: u.user_id || u.id || '', time: time, duration: duration,
      token: (item.options && item.options.token) || ''
    };
    // Details can use this immediately after Back, before a fresh stream response.
    P.last = { post_id: p.post_id, file_id: p.file_id, time: time, duration: duration, at: Date.now() };
    if (N.profiles.id) { N.wp.keep(p, info, post); return; } // only the account's own profile reports to 30nama
    // N.wp.sync reads the server's value before storing ours. Reports stay in order on one chain; a heartbeat
    // that finds the previous one still syncing is dropped (the next comes soon), final reports always queue.
    if (wpBusy && !final) return;
    wpBusy++;
    function send() { wpBusy--; sendReport(p, !!final, 0, accountToken); }
    wpChain = wpChain.then(function () { if (N.session && N.session.token === accountToken) return N.wp.sync(p, info, post); }).then(send, send);
  };
  P.reportNow = function (done) { if (P.be && P.be.time() > 1) P.report(true, done); };
  function inCredits() {
    var it = P.items[P.index], d = P.be && !P.loading ? P.be.duration() : 0, at = it && d ? creditsAt(it.options || {}, (it.skips || {}).credits, d).at : 0;
    return at > 0 && P.be.time() >= at;
  }

  /* ---------- scrubber / OSD ---------- */
  function setT(id, txt) { var e = $(id); if (e._t !== txt) { e._t = txt; e.textContent = txt; } }
  function drawScrub(t, d, buf) {
    var f = d ? Math.max(0, Math.min(1, t / d)) : 0, b = d ? Math.max(0, Math.min(1, buf / d)) : 0, sc = $('scrub');
    sc.querySelector('.fill').style.transform = 'scaleX(' + f.toFixed(4) + ')';
    sc.querySelector('.buf').style.transform = 'scaleX(' + b.toFixed(4) + ')';
    var x = f * SCRUB_W; sc.querySelector('.thumb').style.transform = 'translateX(' + x.toFixed(1) + 'px)';
    return x;
  }
  function clockNow() { var d = new Date(), h = d.getHours(), m = d.getMinutes(); return (h < 10 ? '0' : '') + h + ':' + (m < 10 ? '0' : '') + m; }
  function tn(v) { if (typeof v === 'string' && v.indexOf(':') > 0) { var p = v.split(':'), r = 0; for (var i = 0; i < p.length; i++) r = r * 60 + (parseFloat(p[i]) || 0); return r; } return Number(v); }
  function fmtDelta(s) {
    s = Math.round(s); var u = function (k) { return N.t(k); }, h = Math.floor(s / 3600), m = Math.floor(s % 3600 / 60), r = s % 60;
    if (h) return h + u('uH') + (m ? ' ' + m + u('uM') : '');
    if (m) return m + u('uM') + (r ? ' ' + r + u('uS') : '');
    return r + u('uS');
  }
  P.tick = function () {
    drawSpin();
    if (!P.be) return;
    if (P.menuOpen && P.menuTab === 'quality' && P.menuHead) P.menuHead.textContent = readyText();
    var t = P.be.time(), d = P.be.duration(), tt = t;
    renderSub(t);
    if (P.seekAcc && d) tt = Math.max(0, Math.min(d, t + P.seekAcc));
    var x = drawScrub(tt, d, P.be.buffered());
    setT('osd-t1', N.fmtTime(tt)); setT('osd-t2', d ? '-' + N.fmtTime(Math.max(0, d - tt)) : '');
    setT('osd-clock', clockNow());
    if (P.seekAcc) {
      setT('bub-t', N.fmtTime(tt)); setT('bub-d', (P.seekAcc > 0 ? '+' : '-') + fmtDelta(Math.abs(P.seekAcc)));
      $('scrub').querySelector('.bubble').style.transform = 'translateX(' + x.toFixed(1) + 'px)';
    }
    var it = P.items[P.index] || {}, o = it.options || {}, found = it.skips || {}, show = null;
    // what 30nama says about its own file comes first
    var intro = tn(o.intro_end) > 0 ? [tn(o.intro_start) || 0, tn(o.intro_end)] : found.intro, recap = tn(o.previously_end) > 0 ? [tn(o.previously_start) || 0, tn(o.previously_end)] : found.recap;
    var inside = function (x) { return x && t >= x[0] && t < x[1] - 1; };
    if (inside(intro)) show = { label: N.t('skipIntro'), to: intro[1] };
    else if (inside(recap)) show = { label: N.t('skipRecap'), to: recap[1] };
    if (show && (!P.skip || P.skip.to !== show.to)) P.skipFocus = !P.paused; // it has just appeared
    P.skip = show;
    if (show) P.showSkip(show.label); else P.hideSkip();
    // up next at credits
    var cr = creditsAt(o, found.credits, d);
    if (cr.at && P.index + 1 < P.items.length && !P.loading && t >= cr.at && !unState) P.showUpNext(cr.more);
    else if (unState && t < cr.at - 3) P.hideUpNext(true);
    countUpNext();
  };
  // Where the credits start: 30nama's own time, else the one from outside when it fits this file, else the last seconds.
  // `more`: a scene follows them, so the next episode must not start by itself there.
  var NEXT_MS = 5000;
  function creditsAt(o, c, d) {
    if (tn(o.end) > 0) return { at: tn(o.end) };
    if (c && d && c.at > d * 0.6 && c.at < d - 6) return { at: c.at, more: !!c.more || c.end > 0 && d - c.end > 30 };
    return { at: d > 120 ? d - NEXT_MS / 1000 - 1 : 0 };
  }
  // The pill and the Up Next card are selected as soon as they appear, so OK skips or plays the next episode. Down lets go of
  // them and OK pauses again; Up selects them again. While paused OK always plays on.
  P.skipFocus = false;
  P.showSkip = function (label) {
    var b = $('skip-btn'), txt = P.skipFocus ? 'OK  \u00b7  ' + label + '  \u23ed' : '\u25b2  ' + label;
    if (b._l !== txt) { b._l = txt; b.textContent = txt; }
    b.classList.toggle('focus', P.skipFocus); b.classList.add('show');
  };
  P.hideSkip = function () { P.skipFocus = false; var b = $('skip-btn'); b.classList.remove('show', 'focus'); b._l = null; P.skip = null; };
  P.setSkipFocus = function (on) { P.skipFocus = on; if (P.skip) P.showSkip(P.skip.label); };
  P.showOsd = function () {
    $('osd').classList.remove('off'); $('player').classList.add('osd-on'); $('scrub').classList.add('act'); clearTimeout(P.osdTimer);
    var g = $('pglyph').classList; if (P.paused && !g.contains('pulse')) g.add('hold'); // Back hid the pause icon with the controls
    P.osdTimer = setTimeout(function () {
      if (!P.paused && !P.menuOpen && !epsOpen) { $('osd').classList.add('off'); $('player').classList.remove('osd-on'); $('scrub').classList.remove('act'); }
    }, 4000);
  };
  P.hideChrome = function () {
    clearTimeout(P.osdTimer); $('osd').classList.add('off'); $('player').classList.remove('osd-on'); $('scrub').classList.remove('act'); P.glyph(false);
    if ($('upnext').classList.contains('show')) P.hideUpNext(); // keeps autoplay countdown semantics: dismissed
  };
  P.glyph = function (kind) { // kind: 'play' | 'pause' | false
    var g = $('pglyph'); clearTimeout(glyphT);
    g.classList.remove('pulse', 'hold');
    if (!kind) return;
    N.ui.setIcon(g.firstChild, kind);
    void g.offsetWidth;
    if (kind === 'pause') { g.classList.add('pulse'); glyphT = setTimeout(function () { g.classList.remove('pulse'); g.classList.add('hold'); }, 600); }
    else g.classList.add('pulse');
  };
  P.togglePause = function () {
    if (P.broken) { P.playIndex(P.index, { start: P.lostAt, keepSub: true }); return; } // everything once more
    if (!P.be) return;
    P.paused = !P.paused;
    if (P.paused) P.be.pause(); else P.be.play();
    P.glyph(P.paused ? 'pause' : 'play');
    P.setSkipFocus(!!P.skip && !P.paused); if (unState) { unState.active = !P.paused; uSel(); }
    P.showOsd();
  };
  P.restart = function () {
    if (!P.be || P.loading) return;
    clearTimeout(P.seekTimer); P.seekAcc = 0; P.seekN = 0; P.seekDir = 0; $('scrub').classList.remove('seeking');
    P.hideUpNext(true); P.be.seek(0); if (P.paused) P.togglePause(); else P.showOsd();
  };
  var SEEK_STEPS = [10, 10, 10, 10, 10, 20, 30, 60, 120, 180, 300]; // per consecutive press; last repeats (cap 300s, x3 for FF/RW -> cap 600s)
  P.seekN = 0; P.seekDir = 0;
  P.seekBy = function (dir, mult) {
    if (!P.be) return;
    if (dir !== P.seekDir) { P.seekDir = dir; P.seekN = 0; }
    var sec = dir * Math.min(SEEK_STEPS[Math.min(P.seekN++, SEEK_STEPS.length - 1)] * (mult || 1), 600);
    P.seekAcc += sec; clearTimeout(P.seekTimer);
    $('scrub').classList.add('seeking'); P.showOsd(); P.tick();
    P.seekTimer = setTimeout(function () {
      var d = P.be.duration(), t = P.be.time() + P.seekAcc; P.seekAcc = 0; P.seekN = 0; P.seekDir = 0;
      $('scrub').classList.remove('seeking');
      if (d) t = Math.min(t, d - 2);
      P.be.seek(Math.max(0, t));
    }, 700);
  };

  /* ---------- up next ---------- */
  P.showUpNext = function (stay) { // stay: it does not go on by itself
    var next = P.items[P.index + 1]; if (!next) return;
    var u = $('upnext'), auto = !stay && N.store.get('autoplay', true);
    var info = next.info || {};
    u.querySelector('.u1').textContent = N.t('nextEpisode');
    u.querySelector('.u2').textContent = 'S' + (info.season || 1) + ' · E' + N.ui.epLabel(info.episode, P.index + 2);
    var u3 = N.ui.mq(N.ui.epName(next) || N.title(P.post), 'u3'), o3 = u.querySelector('.u3'); o3.parentNode.replaceChild(u3, o3);
    var cv = N.ui.coverUrl(P.post) || N.ui.posterUrl(P.post);
    u.querySelector('.th').style.backgroundImage = cv ? 'url("' + cv + '")' : '';
    $('un-play').lastChild.textContent = N.t('playNow'); $('un-cred').textContent = N.t('credits');
    unState = { sel: 'play', dismissed: false, auto: auto, active: !P.paused, left: NEXT_MS, at: Date.now() };
    uSel();
    u.classList.remove('hold', 'count'); u.classList.add('show'); N.ui.mqFit(u3);
    if (auto) { void u.offsetWidth; u.classList.add('count'); }
  };
  // Counts by itself: TVs before 2022 do not report the end of an animation to a handler property, so the bar filled up
  // and nothing followed. It waits only while the viewer is choosing something or has paused.
  function countUpNext() {
    if (!unState || !unState.auto || unState.dismissed) return;
    var now = Date.now(), wait = unState.active && unState.sel === 'cred' || P.paused || P.menuOpen || epsOpen || !!P.seekAcc;
    $('upnext').classList.toggle('hold', wait);
    if (!wait) unState.left -= Math.min(1000, now - unState.at);
    unState.at = now;
    if (unState.left <= 0) { P.hideUpNext(true); P.playIndex(P.index + 1); }
  }
  function uSel() {
    var on = !!unState && unState.active;
    $('un-play').classList.toggle('focus', on && unState.sel === 'play');
    $('un-cred').classList.toggle('focus', on && unState.sel === 'cred');
  }
  P.hideUpNext = function (force) {
    var u = $('upnext');
    u.classList.remove('show', 'count', 'hold');
    if (force) unState = null; else if (unState) unState.dismissed = true;
  };

  /* ---------- menu (audio / subs) : end-side sheet ---------- */
  // Up menu: a row of icon tabs (quality, audio, speed, subtitles, player engine); the focused tab shows its options below.
  P.openMenu = function () {
    var m = $('player-menu'); m.innerHTML = ''; var item = P.items[P.index], tabs = [], cur = null;
    var bar = N.el('div', 'pm-tabs'), head = N.el('div', 'pm-h'), body = N.el('div', 'pm-body'), w = N.el('div', 'pm-in');
    P.menuHead = head; m.appendChild(bar); m.appendChild(head); m.appendChild(body); body.appendChild(w);
    w.reveal = function (e) { ui.vscroll(w, e, 160); }; // clipped by pm-body; scrolled with translateY as focus moves
    function opts(list, onPick) {
      return function () {
        list.forEach(function (o) {
          var b = N.el('div', 'opt f fl' + (o.sel ? ' sel' : '')); b.appendChild(N.ui.icon('check')); b.appendChild(N.el('span', '', o.label));
          b.onclick = function () { onPick(o); P.closeMenu(); };
          w.appendChild(b);
        });
      };
    }
    function stepRow(label, list, get, set, wrap) {
      var r = N.el('div', 'opt f fl sync'), val = N.el('span', 'v');
      var idx = function () { var c = get(); for (var i = 0; i < list.length; i++) if (list[i].v === c) return i; return 0; };
      var paint = function () { val.textContent = '‹ ' + list[idx()].label + ' ›'; };
      var go = function (d) { var i = idx(), j = wrap ? (i + d + list.length) % list.length : Math.max(0, Math.min(list.length - 1, i + d)); if (j !== i) { set(list[j].v); paint(); } };
      r.appendChild(N.ui.icon('check')); r.appendChild(N.el('span', '', label)); r.appendChild(val); paint();
      r.onnav = function (dir) { if (dir === 'left' || dir === 'right') { go(ui.step(dir)); return true; } return false; };
      r.onclick = function () { go(1); };
      w.appendChild(r);
    }
    function tab(key, icon, title, fill, enter) { tabs.push({ key: key, icon: icon, title: title, fill: fill, enter: enter }); }

    var q = P.qualities(item), currentUrl = P.curUrl, levels = P.be.qualityLevels ? P.be.qualityLevels() : [], activeLevel = P.be.qualityLevel ? P.be.qualityLevel() : -1;
    // A master playlist can expose extra selectable renditions within the same URL in the web player.
    if (levels.length > 1) {
      var maxLevel = highestLevel(levels), master = q.filter(function (x) { return x.url === currentUrl; })[0];
      q = q.filter(function (x) { return x.url !== currentUrl; }).concat(levels.map(function (l, i) {
        return { url: currentUrl, level: i, height: l.height || 0, label: (master && master.highest && i === maxLevel ? N.t('maxQ') + ' · ' : '') + (l.height ? l.height + 'p' : N.t('streamQ')) + (l.bitrate ? ' · ' + Math.round(l.bitrate / 1000) + ' kbps' : ''), sel: i === activeLevel };
      }));
      q.sort(function (a, b) { return Number(b.highest || b.level === maxLevel && master && master.highest) - Number(a.highest || a.level === maxLevel && master && master.highest) || (b.height || 0) - (a.height || 0); });
    }
    q.forEach(function (x) { if (x.level === undefined) x.sel = x.url === currentUrl; });
    if (q.length) tab('quality', 'hd', N.t('quality'), opts(q, function (o) {
      if (o.sel) return;
      if (o.level !== undefined && P.be.setQualityLevel) P.be.setQualityLevel(o.level);
      else P.playIndex(P.index, { url: o.url, start: P.be.time(), keepSub: true });
    }));
    var audio = P.be.audioTracks();
    if (audio.length) tab('audio', 'audio', N.t('audio'), opts(audio, function (o) { P.be.setAudio(o.id); }));
    tab('speed', 'speed', N.t('speed'), opts([1, 1.25, 1.5, 2].map(function (x) { return { id: x, label: x + 'x', sel: P.speed === x }; }), function (o) { P.applySpeed(o.id); }));
    var sopts = [{ id: 'off', label: N.t('off'), sel: P.subLang === 'off' }];
    availableSubs(item).forEach(function (l) { sopts.push({ id: l, label: l === 'en' ? N.t('english') : N.t('persian'), sel: P.subLang === l }); });
    var subFill = opts(sopts, function (o) { N.store.set('sub', o.id); P.setSub(o.id); });
    tab('subs', 'cc', N.t('subtitles'), function () {
      subFill();
      if (P.subLang === 'off') return;
      var r = N.el('div', 'opt f fl sync'), val = N.el('span', 'v');
      var paint = function () { var v = P.subOffV || 0; val.textContent = '\u2039 ' + (v > 0 ? '+' : '') + v.toFixed(1) + 's \u203a'; };
      r.appendChild(N.ui.icon('check')); r.appendChild(N.el('span', '', N.t('subSync'))); r.appendChild(val); paint();
      r.onnav = function (dir) { if (dir === 'left' || dir === 'right') { P.setSubOff((P.subOffV || 0) + 0.5 * ui.step(dir)); paint(); return true; } return false; };
      r.onclick = function () { P.setSubOff(0); paint(); };
      w.appendChild(r);
      // color / brightness: left/right step, applied live; brightness stops at the ends, color wraps
      stepRow(N.t('subColor'), P.subColors(), function () { return N.store.get('subColor', '#ffffff'); }, function (v) { N.store.set('subColor', v); dressSub(); }, true);
      stepRow(N.t('subBright'), P.subDims(), P.subDimGet, function (v) { N.store.set('subDim', v); dressSub(); }, false);
    });
    if (hasAV()) tab('engine', 'settings', N.t('playerEngine'), opts(P.engineOptions().map(function (o) {
      return { id: o.v, label: o.label, sel: P.mode() === o.v };
    }), function (o) {
      var start = P.be.time(), url = P.curUrl; N.store.set('playerEngine', o.id);
      if (o.id === 'web' && P.curDirect) url = P.pickUrl(item.file.m3u8, true) || url;
      P.playIndex(P.index, { url: url, auto: P.auto, start: start, keepSub: true });
    }));
    if (N.phone.can()) tab('phone', 'phone', N.t('phoneKey'), opts([{ label: N.t('phoneCode') }], function () { setTimeout(N.phone.show, 0); }), function () { P.closeMenu(); N.phone.show(); });
    function show(t) {
      if (cur === t) return; cur = t; if (!t.act) P.menuTab = t.key;
      tabs.forEach(function (x) { x.el.classList.toggle('cur', x === t); });
      head.textContent = t.key === 'quality' ? readyText() : t.title; w.innerHTML = ''; w._ty = null; w.style.transform = ''; t.fill();
      var first = w.querySelector('.opt');
      if (first) { var own = first.onnav; first.onnav = function (dir) { if (dir === 'up') return t.el; return own ? own(dir) : false; }; }
    }
    function into() { return w.querySelector('.opt.sel') || w.querySelector('.opt') || true; }
    var act = function (key, icon, title, go) { tab(key, icon, title, function () {}, function () { P.closeMenu(); go(); }); tabs[tabs.length - 1].act = true; };
    if (P.index > 0) act('prev', 'prev', N.t('prevEpisode'), function () { P.playIndex(P.index - 1); });
    act('restart', 'restart', N.t('fromBeginning'), P.restart);
    tabs = tabs.filter(function (t) { return t.act; }).concat(tabs.filter(function (t) { return !t.act; })); // these two do something at once, so they stand apart in front
    tabs.forEach(function (t, i) {
      var b = t.el = N.el('div', 'pmt f fl'); b.appendChild(N.ui.icon(t.icon)); bar.appendChild(b); if (t.act && !tabs[i + 1].act) b.classList.add('act-end');
      b.onfocus2 = function () { show(t); };
      b.onclick = function () { if (t.enter) t.enter(); else { var d = into(); if (d !== true) N.nav.focus(d); } };
      b.onnav = function (dir) {
        if (dir === 'down') return into();
        if (dir === 'up') return true;
        var n = tabs[i + ui.step(dir)]; return n ? n.el : true;
      };
    });
    var start = tabs.filter(function (t) { return !t.act; })[0];
    tabs.forEach(function (t) { if (t.key === P.menuTab) start = t; });
    show(start);
    m.classList.add('open'); P.menuOpen = true; N.nav.pushScope(m);
    N.nav.focus(start.el);
    $('osd').classList.remove('off'); $('player').classList.add('osd-on');
  };
  P.closeMenu = function (silent) {
    if (!P.menuOpen) return;
    $('player-menu').classList.remove('open'); P.menuOpen = false; N.nav.popScope(); N.nav.clear(); if (!silent) P.showOsd();
  };

  /* ---------- episodes sheet (series, Down) ---------- */
  P.openEps = function () {
    if (P.items.length < 2) return;
    var box = $('player-eps'), tr = box.querySelector('.eptrack'), cur = P.items[P.index], curS = (cur.info && cur.info.season) || 1, shown = null, tiles = [];
    var hd = box.querySelector('.peps-h'); if (!hd) { hd = N.el('div', 'peps-h'); box.insertBefore(hd, tr); }
    var tabs = box.querySelector('.tabs'); if (!tabs) { tabs = N.el('div', 'tabs'); box.insertBefore(tabs, tr); }
    tabs.innerHTML = '';
    var map = {}, seasons = [];
    P.items.forEach(function (it, i) { var s = (it.info && it.info.season) || 1; if (!map[s]) { map[s] = []; seasons.push(s); } map[s].push(i); });
    var multi = seasons.length > 1; box.classList.toggle('ms', multi);
    // tile to focus when entering a season: the playing episode if it is in there, else the first
    function target() { for (var q = 0; q < tiles.length; q++) if (tiles[q]._idx === P.index) return tiles[q]; return tiles[0]; }
    var look = N.progress.look(P.post.id);
    function build(s) {
      shown = s; tr.innerHTML = ''; tiles = [];
      map[s].forEach(function (i) {
        var it = P.items[i], t = N.ui.epTile(it, i, { seen: look(it) }); t._idx = i; t.onclick = function () { P.closeEps(); if (i === P.index) { if (P.paused) P.togglePause(); } else P.playIndex(i); };
        t.onfocus2 = function () { N.ui.slideTo(tr, t._x); N.ui.epNear(tiles, tiles.indexOf(t)); };
        if (multi) t.onnav = function (dir) {
          if (dir !== 'up') return false;
          for (var q = 0; q < tabs.children.length; q++) if (tabs.children[q]._s === shown) return tabs.children[q];
          return true;
        };
        if (i === P.index) { t.classList.add('now'); t.appendChild(N.el('div', 'np', N.t('nowPlaying'))); }
        tr.appendChild(t); tiles.push(t);
      });
      for (var q = 0; q < tabs.children.length; q++) if (tabs.children[q].classList.toggle('cur', tabs.children[q]._s === s) && tabs.reveal) tabs.reveal(tabs.children[q], !box.classList.contains('open'));
      hd.textContent = (multi ? '' : N.t('season') + ' ' + s + '  ·  ') + N.ui.epCount(map[s].map(function (i) { return P.items[i]; }), look);
      N.ui.layoutTrack(tr, tiles, tiles.map(function () { return 360; }));
      tiles._at = Math.max(0, tiles.indexOf(target())); N.ui.epPics(P.post, s, tiles);
      // start from a clean transform (nothing left over from a previous season); put the target episode at the start edge without animating
      var f0 = target();
      tr.style.transition = 'none'; tr.style.transform = ''; tr._s = null; N.ui.slideTo(tr, f0 ? f0._x : 184); void tr.offsetWidth; tr.style.transition = '';
    }
    if (multi) seasons.forEach(function (s, si) {
      var t = N.ui.pill(N.t('season') + ' ' + s, function () { N.nav.focus(target(), true); }, false); t._s = s;
      t.onfocus2 = function () { if (s !== shown) build(s); };
      t.onnav = function (dir) {
        if (dir === 'down') return target() || true;
        if (dir === 'up') return true;
        return tabs.children[si + N.ui.step(dir)] || true;
      };
      tabs.appendChild(t);
    });
    if (multi) N.ui.tabStrip(tabs, 1220);
    build(curS);
    box.classList.add('open'); epsOpen = true; N.nav.pushScope(box);
    N.nav.focus(target(), true); $('osd').classList.remove('off'); $('player').classList.add('osd-on');
  };
  P.closeEps = function (silent) {
    if (!epsOpen) return;
    $('player-eps').classList.remove('open'); epsOpen = false; N.nav.popScope(); N.nav.clear(); if (!silent) P.showOsd();
  };

  /* ---------- keys ---------- */
  P.onKey = function (e) {
    if (!P.open) return false;
    var k = e.keyCode;
    if (P.menuOpen) {
      if (k === K.BACK || k === K.ESC || k === K.BACKSPACE) { P.closeMenu(); return true; }
      return false; // let spatial nav handle arrows/enter inside the menu scope
    }
    if (epsOpen) {
      if (k === K.BACK || k === K.ESC || k === K.BACKSPACE) { P.closeEps(); return true; }
      if (k === K.DOWN && !(N.nav.cur && N.nav.cur.classList.contains('pill'))) { P.closeEps(); return true; } // Down on the season row falls through to nav (-> episodes)
      return false;
    }
    if (k === K.BACK || k === K.ESC || k === K.BACKSPACE) {
      // Back first dismisses whatever is on screen (controls / up-next card); only a bare player exits
      if (!$('osd').classList.contains('off') || $('upnext').classList.contains('show')) { P.hideChrome(); return true; }
      P.close(); return true;
    }
    if (k === K.STOP) { P.close(); return true; }
    if (!P.be) return true;
    var bare = $('osd').classList.contains('off');
    P.showOsd();
    var unShown = unState && $('upnext').classList.contains('show');
    if (k === K.UP && !P.skipFocus && !(unShown && unState.active) && (unShown || P.skip)) {
      // Up focuses the pill / Up Next card (instead of opening the audio menu)
      if (unShown) { unState.active = true; uSel(); } else P.setSkipFocus(true);
      return true;
    }
    if (P.skipFocus) {
      if (k === K.ENTER) { if (P.skip) P.be.seek(P.skip.to); P.hideSkip(); if (P.paused) P.togglePause(); return true; }
      if (k === K.DOWN) { P.setSkipFocus(false); return true; }
    }
    if (unShown && unState.active) {
      if (k === K.DOWN) { unState.active = false; uSel(); return true; }
    }
    if (unShown) {
      if (k === K.ENTER && unState.active) {
        var sel = unState.sel; P.hideUpNext(sel !== 'cred');
        if (sel === 'play') P.playIndex(P.index + 1);
        return true;
      }
      // between the two buttons; past the edge the key seeks as usual
      var to = unState.active && (k === K.LEFT || k === K.RIGHT) ? (unState.sel === 'cred' ? 1 : 0) + ui.step(k === K.LEFT ? 'left' : 'right') : -1;
      if (to === 0 || to === 1) { unState.sel = to ? 'cred' : 'play'; uSel(); return true; }
    }
    if (k === K.PLAYPAUSE) { P.togglePause(); return true; }
    if (k === K.PLAY) { if (P.paused) P.togglePause(); return true; }
    if (k === K.PAUSE) { if (!P.paused) P.togglePause(); return true; }
    if (k === K.ENTER) { P.togglePause(); return true; }
    if (k === K.LEFT) { P.seekBy(-1); return true; }
    if (k === K.RIGHT) { P.seekBy(1); return true; }
    if (k === K.RW) { P.seekBy(-1, 3); return true; }
    if (k === K.FF) { P.seekBy(1, 3); return true; }
    if (k === K.UP) { P.openMenu(); return true; }
    if (k === K.DOWN) { if (!bare && P.items.length > 1) P.openEps(); return true; } // the first Down only shows the controls
    return true;
  };
})();
