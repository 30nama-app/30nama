#!/usr/bin/env bash
# Build dist/car: the screens of tizen-app/ as a website for a car's browser, with the touch controls from this folder
# and the rules a browser must follow on the site (firebase.json). Needs Node 20 or later. deploy.sh uploads it.
set -euo pipefail
ROOT="$(cd "$(dirname "${BASH_SOURCE[0]}")/.." && pwd)"
OUT="$ROOT/dist/car"; SITE="$OUT/site"
rm -rf "$SITE"; mkdir -p "$SITE/js/lib" "$SITE/css" "$SITE/fonts" "$SITE/host"
# Only these. A new kind of file must be added here on purpose before it can go online.
cp "$ROOT/tizen-app/index.html" "$ROOT/tizen-app/icon-512.png" "$ROOT/LICENSE" "$SITE/"
cp "$ROOT/tizen-app/css/"*.css "$SITE/css/"
cp "$ROOT/tizen-app/fonts/"*.woff2 "$SITE/fonts/"
cp "$ROOT/car-app/host/car.css" "$ROOT/car-app/host/car.js" "$SITE/host/"
# scripts: exactly the ones the page loads, so nothing local can come along
grep -o 'src="js/[^"]*"' "$ROOT/tizen-app/index.html" | sed 's/src="//;s/"$//' | while read -r f; do cp "$ROOT/tizen-app/$f" "$SITE/$f"; done

node - "$SITE" "$OUT/firebase.json" <<'JS'
const fs = require('fs'), [, , site, rules] = process.argv;
const swaps = {
  'index.html': [
    ['<script src="$WEBAPIS/webapis/webapis.js"></script>\n', ''],
    ['<object id="avplayObj" type="application/avplayer" style="position:absolute;left:0;top:0;width:1920px;height:1080px;display:none"></object>', '<div id="avplayObj" class="hidden"></div>'],
    ['<svg width="0" height="0" style="position:absolute" aria-hidden="true">', '<svg width="0" height="0" class="car-off" aria-hidden="true">\n  <symbol id="i-full" viewBox="0 0 24 24"><path d="M4 9V4h5M15 4h5v5M20 15v5h-5M9 20H4v-5"/></symbol>'],
    ['content="width=1920, height=1080, initial-scale=1"', 'content="width=device-width, initial-scale=1, viewport-fit=cover"'],
    ['<link rel="stylesheet" href="css/app.css">', '<meta name="robots" content="noindex, nofollow">\n<link rel="icon" type="image/png" href="icon-512.png">\n<link rel="stylesheet" href="css/app.css">\n<link rel="stylesheet" href="host/car.css">'],
    ['<script src="js/app.js"></script>', '<script src="js/app.js"></script>\n<script src="host/car.js"></script>'],
  ],
  'js/config.js': [
    ["useProxy: (location.hostname", 'useProxy: false && (location.hostname'],
    ['without: []', "without: ['ai', 'tmdb']"],
    [/discoveryUrls: \[[^\]]*\]/, 'discoveryUrls: []'],
  ],
};
for (const [name, list] of Object.entries(swaps)) {
  let text = fs.readFileSync(`${site}/${name}`, 'utf8');
  for (const [from, to] of list) {
    if (!(from instanceof RegExp ? from.test(text) : text.includes(from))) { console.error(`${name} changed: "${from}" is gone. Update the list in car-app/build.sh.`); process.exit(1); }
    text = text.replace(from, () => to);
  }
  fs.writeFileSync(`${site}/${name}`, text);
}
const page = fs.readFileSync(`${site}/index.html`, 'utf8');
if (/\sstyle=|\son\w+=|<script(?![^>]*\ssrc=")|(?:src|href)="(?:https?:)?\/\//.test(page)) { console.error('index.html has a style, a script or an address written into it. The rules below refuse those.'); process.exit(1); }
fs.writeFileSync(`${site}/404.html`, '<!DOCTYPE html>\n<meta charset="utf-8">\n<title>Not found</title>\n<p>Not found</p>\n');

// Everything the browser may do on the site. All that is not named is refused, also to a script somebody would smuggle in.
const servers = {
  // 30nama: the account and lists, the pictures, and the films
  api: ['https://world.hana-api.com', 'https://ir.kazem-api.com'],
  pictures: ['https://*.hana-api.com', 'https://*.kazem-api.com'],
  films: ['https://*.hailey-cdn.com'],
  // public lists, asked without any account detail
  lists: ['https://v3-cinemeta.strem.io', 'https://en.wikipedia.org', 'https://query.wikidata.org', 'https://raw.githubusercontent.com', 'https://api.theintrodb.org'],
  posters: ['https://images.metahub.space', 'https://episodes.metahub.space', 'https://image.tmdb.org'], // the second forwards to the third
};
const csp = {
  'default-src': ["'none'"], 'script-src': ["'self'"], 'style-src': ["'self'"], 'font-src': ["'self'"],
  'img-src': ["'self'", 'data:', ...servers.pictures, ...servers.posters],
  'media-src': ["'self'", 'blob:', ...servers.films],
  'connect-src': [...servers.api, ...servers.films, ...servers.lists],
  'object-src': ["'none'"], 'frame-src': ["'none'"], 'worker-src': ["'none'"], 'base-uri': ["'none'"], 'form-action': ["'none'"], 'frame-ancestors': ["'none'"],
};
const off = ['accelerometer', 'bluetooth', 'camera', 'display-capture', 'geolocation', 'gyroscope', 'hid', 'magnetometer', 'microphone', 'midi', 'payment', 'publickey-credentials-get', 'serial', 'usb'];
const headers = {
  'Content-Security-Policy': Object.entries(csp).map(([k, v]) => `${k} ${v.join(' ')}`).join('; '),
  'X-Content-Type-Options': 'nosniff', 'X-Frame-Options': 'DENY', 'Referrer-Policy': 'no-referrer',
  'Permissions-Policy': off.map(x => `${x}=()`).join(', '),
  'Cross-Origin-Opener-Policy': 'same-origin', 'Cross-Origin-Resource-Policy': 'same-origin',
  'X-Robots-Tag': 'noindex, nofollow',
  'Cache-Control': 'no-cache', // asked again each time, so an update is there at once
};
const list = o => Object.entries(o).map(([key, value]) => ({ key, value }));
fs.writeFileSync(rules, JSON.stringify({ hosting: { public: 'site', ignore: ['**/.*'], headers: [
  { source: '**', headers: list(headers) },
  { source: '/fonts/**', headers: list({ 'Cache-Control': 'public, max-age=604800' }) },
] } }, null, 2) + '\n');
JS
echo "Ready: dist/car ($(find "$SITE" -type f | wc -l | tr -d ' ') files)"
