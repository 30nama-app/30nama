// Makes the opening sound: a swell, one deep hit and a wide chord that fades. Writes js/opening-sound.js.
// Usage: node tools/make-sound.js [sound.wav]   (needs ffmpeg for the MP3)
var fs = require('fs'), os = require('os'), path = require('path'), cp = require('child_process');
var R = 48000, LEN = 3.6, HIT = 0.6, n = Math.round(R * LEN), TAU = 2 * Math.PI;
var seed = 7; function noise() { seed = (seed * 16807) % 2147483647; return seed / 1073741823.5 - 1; } // the same every time
function lane() { return [new Float64Array(n), new Float64Array(n)]; }
function ease(x) { x = Math.max(0, Math.min(1, x)); return x * x * (3 - 2 * x); }
// two-pole low-pass whose cutoff moves with time
function lowpass(b, cut) {
  var a = 0, z = 0;
  for (var i = 0; i < n; i++) { var k = 1 - Math.exp(-TAU * cut(i / R) / R); a += k * (b[i] - a); z += k * (a - z); b[i] = z; }
}
var dry = lane(), wet = lane(), i, t, c;

// 1. The deep hit: a tone that falls, driven a little so that small TV speakers show it too
var p1 = 0, p2 = 0;
for (i = 0; i < n; i++) {
  t = i / R - HIT; if (t < 0) continue;
  p1 += TAU * (41 + 75 * Math.exp(-t * 16)) / R; p2 += TAU * (82.4 + 120 * Math.exp(-t * 22)) / R;
  var on = Math.min(1, t / 0.004), s = Math.tanh(2.4 * Math.sin(p1) * Math.exp(-t * 1.9)) * 0.62 + Math.sin(p2) * Math.exp(-t * 3.4) * 0.42;
  for (c = 0; c < 2; c++) { dry[c][i] += s * on; wet[c][i] += s * on * 0.12; }
}
// 2. The body of the hit: a short burst, like a large drum in a hall
var skin = lane();
for (c = 0; c < 2; c++) { for (i = 0; i < n; i++) { t = i / R - HIT; skin[c][i] = t < 0 ? 0 : noise() * Math.exp(-t * 20); } lowpass(skin[c], function (x) { return 260 + 1500 * Math.exp(-Math.max(0, x - HIT) * 30); }); }
// 3. The chord: low E with its fifth and ninth. It grows out of silence, opens at the hit and fades
var chord = lane(), NOTES = [[82.41, 1], [123.47, 0.8], [164.81, 0.75], [207.65, 0.34], [246.94, 0.42], [369.99, 0.2]];
NOTES.forEach(function (m) {
  [-9, -4, 3, 8].forEach(function (cents, v) {
    var f = m[0] * Math.pow(2, cents / 1200), ph = (v * 0.37 + m[0] * 0.013) % 1, right = v % 2 ? 0.85 : 0.35;
    for (var j = 0; j < n; j++) { ph = (ph + f / R) % 1; var w = (2 * ph - 1) * m[1] * 0.12; chord[0][j] += w * (1 - right); chord[1][j] += w * right; }
  });
});
for (c = 0; c < 2; c++) {
  lowpass(chord[c], function (x) { return x < HIT ? 120 + 700 * Math.pow(x / HIT, 3) : 300 + 2300 * Math.exp(-(x - HIT) * 2.3); });
  for (i = 0; i < n; i++) { t = i / R; chord[c][i] *= t < HIT ? 0.5 * Math.pow(t / HIT, 2.5) : 0.5 + 1.1 * Math.min(1, (t - HIT) / 0.03) * Math.exp(-(t - HIT) * 1.25); if (t > HIT) chord[c][i] *= 1 - ease((t - HIT - 0.9) / (LEN - HIT - 1)); }
}
// 4. Air rushing in before the hit
var air = lane();
for (c = 0; c < 2; c++) { for (i = 0; i < n; i++) { t = i / R; air[c][i] = t < HIT ? noise() * Math.pow(t / HIT, 4) : 0; } lowpass(air[c], function (x) { return 300 + 3200 * Math.pow(Math.min(1, x / HIT), 2); }); }
for (c = 0; c < 2; c++) for (i = 0; i < n; i++) {
  dry[c][i] += skin[c][i] * 1.1 + chord[c][i] * 1.25 + air[c][i] * 0.3;
  wet[c][i] += skin[c][i] * 0.9 + chord[c][i] * 0.55 + air[c][i] * 0.3;
}
// 5. The hall: eight echoes that feed themselves, then two that blur them
function hall(b, spread) {
  var out = new Float64Array(n);
  [1557, 1617, 1491, 1422, 1277, 1356, 1188, 1116].forEach(function (d) {
    d = Math.round((d + spread) * 1.9); var buf = new Float64Array(d), at = 0, low = 0;
    for (var j = 0; j < n; j++) { var y = buf[at]; low = y * 0.65 + low * 0.35; buf[at] = b[j] + low * 0.86; at = (at + 1) % d; out[j] += y * 0.125; }
  });
  [556, 225].forEach(function (d) { d += spread; var buf = new Float64Array(d), at = 0; for (var j = 0; j < n; j++) { var y = buf[at], x = out[j]; buf[at] = x + y * 0.5; out[j] = y - x; at = (at + 1) % d; } });
  return out;
}
var rooms = [hall(wet[0], 0), hall(wet[1], 23)], top = 0;
for (c = 0; c < 2; c++) for (i = 0; i < n; i++) {
  var v = Math.tanh((dry[c][i] + rooms[c][i] * 0.85) * 0.95) * (1 - ease((i / R - LEN + 0.7) / 0.68)); dry[c][i] = v; top = Math.max(top, Math.abs(v));
}
var wav = Buffer.alloc(44 + n * 4); wav.write('RIFF', 0); wav.writeUInt32LE(36 + n * 4, 4); wav.write('WAVEfmt ', 8); wav.writeUInt32LE(16, 16); wav.writeUInt16LE(1, 20); wav.writeUInt16LE(2, 22);
wav.writeUInt32LE(R, 24); wav.writeUInt32LE(R * 4, 28); wav.writeUInt16LE(4, 32); wav.writeUInt16LE(16, 34); wav.write('data', 36); wav.writeUInt32LE(n * 4, 40);
for (i = 0; i < n; i++) for (c = 0; c < 2; c++) wav.writeInt16LE(Math.round(dry[c][i] / top * 0.86 * 32767), 44 + i * 4 + c * 2);
var dir = fs.mkdtempSync(path.join(os.tmpdir(), 'sound-')), src = process.argv[2] || path.join(dir, 'a.wav'), mp3 = path.join(dir, 'a.mp3');
fs.writeFileSync(src, wav);
cp.execFileSync('ffmpeg', ['-v', 'error', '-y', '-i', src, '-map_metadata', '-1', '-fflags', '+bitexact', '-flags:a', '+bitexact', '-c:a', 'libmp3lame', '-b:a', '112k', mp3]);
fs.writeFileSync(path.join(__dirname, '../js/opening-sound.js'), '/* The opening sound, an MP3 made by tools/make-sound.js. */\nN.openingSound = \'' + fs.readFileSync(mp3).toString('base64') + '\';\n');
console.log('MP3 bytes:', fs.statSync(mp3).size); fs.rmSync(dir, { recursive: true });
