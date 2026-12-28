/* Plays the opening sound (js/opening-sound.js) once when the app starts. Silent when the TV is not ready for sound. */
(function () {
  N.chime = { play: function () {
    var C = window.AudioContext || window.webkitAudioContext, ctx, t0 = Date.now();
    if (!C || !N.openingSound || !N.store.get('openSound', true)) return;
    function close() { try { if (ctx.state !== 'closed') ctx.close(); } catch (e) {} } // the TV gets its sound back for the player
    try {
      ctx = new C();
      var text = atob(N.openingSound), bytes = new Uint8Array(text.length); for (var i = 0; i < text.length; i++) bytes[i] = text.charCodeAt(i);
      ctx.decodeAudioData(bytes.buffer, function (sound) {
        function go() {
          if (Date.now() - t0 > 1500) { close(); return; } // too late is worse than silent
          var s = ctx.createBufferSource(), g = ctx.createGain(); g.gain.value = 0.65;
          s.buffer = sound; s.connect(g); g.connect(ctx.destination); s.onended = close; s.start();
        }
        if (ctx.state === 'running') go(); else ctx.resume().then(go, close);
      }, close);
      setTimeout(close, 7000);
    } catch (e) { if (ctx) close(); }
  } };
})();
