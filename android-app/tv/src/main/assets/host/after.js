/* Runs after the player and the trailer scripts, and adapts what they say and choose to this device. */
(function () {
  var P = N.player, X = N.trailer, D = N.direct, t = N.t, play = X.play, close = X.close, audioOf = D.audioOf, awake = false;
  // "any" tries ExoPlayer first and VLC when it fails, before the page hears of an error.
  P.mode = function () { var v = N.store.get('playerEngine', 'any'); return v === 'avplay' || v === 'vlc' ? v : 'any'; };
  P.engineOptions = function () { return [{ v: 'any', label: N.t('auto') }, { v: 'avplay', label: 'ExoPlayer' }, { v: 'vlc', label: 'VLC' }]; };
  N.t = function (k) { return k === 'switchingPlayer' ? (N.lang === 'fa' ? 'در حال امتحان VLC…' : 'Trying VLC…') : t(k); };
  // VLC plays DTS and TrueHD, which a Samsung TV cannot, so those files stay in the list.
  D.audioOf = function (name) { var v = audioOf(name); return v === 'bad' ? 'unknown' : v; };
  function stay(on) { if (on !== awake) { awake = on; window.__nama.post('awake', { on: on }); } }
  X.play = function (v) { play(v); if (document.querySelector('.trailer')) stay(true); };
  X.close = function () { close(); stay(false); };
})();
