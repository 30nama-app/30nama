/* Real HLS/VTT smoke test of the web player using synthetic media, no account or network. */
const { chromium } = require('playwright');
const fs = require('node:fs');
const path = require('node:path');
const os = require('node:os');
const { execFileSync } = require('node:child_process');
const assert = require('node:assert/strict');
const fixture = fs.mkdtempSync(path.join(os.tmpdir(), 'nama-playback-'));
const root = path.resolve(__dirname, '../tizen-app');
const types = { '.html': 'text/html', '.js': 'text/javascript', '.css': 'text/css', '.m3u8': 'application/vnd.apple.mpegurl', '.ts': 'video/mp2t', '.vtt': 'text/vtt', '.woff2': 'font/woff2', '.png': 'image/png' };
(async () => {
  let browser;
  try {
    for (const [size, name] of [['320x180','low'], ['640x360','high']]) {
      execFileSync('ffmpeg', ['-hide_banner','-loglevel','error','-f','lavfi','-i',`testsrc2=size=${size}:rate=24`,'-f','lavfi','-i','sine=frequency=440:sample_rate=48000','-t','12','-c:v','libx264','-pix_fmt','yuv420p','-g','48','-c:a','aac','-f','hls','-hls_time','2','-hls_playlist_type','vod',path.join(fixture,`${name}.m3u8`)]);
    }
    fs.writeFileSync(path.join(fixture, 'test.m3u8'), '#EXTM3U\n#EXT-X-STREAM-INF:BANDWIDTH=350000,RESOLUTION=320x180\nlow.m3u8\n#EXT-X-STREAM-INF:BANDWIDTH=1000000,RESOLUTION=640x360\nhigh.m3u8\n');
    fs.writeFileSync(path.join(fixture, 'test.vtt'), 'WEBVTT\n\n00:00:00.000 --> 00:00:10.000\nزیرنویس آزمایشی\n');
    browser = await chromium.launch({ executablePath: process.env.CHROME_PATH || '/Applications/Google Chrome.app/Contents/MacOS/Google Chrome', headless: true, args: ['--no-first-run','--autoplay-policy=no-user-gesture-required'] });
    const page = await browser.newPage({ viewport: { width: 1920, height: 1080 } });
    const errors = []; page.on('pageerror', e => errors.push(e.message));
    await page.route('**/*', async route => {
      const url = new URL(route.request().url());
      if (url.pathname.includes('$WEBAPIS')) return route.fulfill({contentType: 'text/javascript', body: ''});
      const parent = url.hostname === 'media.test' ? fixture : url.hostname === 'tv.test' ? root : null;
      if (!parent) return route.fulfill({status: 404,body:''});
      const file = path.resolve(parent, '.' + (url.pathname === '/' ? '/index.html' : url.pathname));
      if (!file.startsWith(parent + path.sep) || !fs.existsSync(file)) return route.fulfill({status: 404,body:''});
      let body = fs.readFileSync(file);
      if (url.pathname === '/js/api.js') body = body.toString() + '\nN.api.init=function(){return Promise.resolve();};N.api.get=function(){return Promise.resolve({});};';
      return route.fulfill({headers:{'access-control-allow-origin':'*'},contentType:types[path.extname(file)] || 'application/octet-stream',body});
    });
    await page.addInitScript(() => { localStorage.setItem('n30.guest','true'); localStorage.setItem('n30.playerEngine','"web"'); localStorage.setItem('n30.sub','"fa"'); });
    await page.goto('https://tv.test/');
    await page.waitForFunction(() => !!window.N && !!N.player && !!N.rail.root);
    await page.evaluate(() => N.player.start({id:1,title:{english:'Synthetic HLS test'}}, [{info:{file_id:1},file:{m3u8:'https://media.test/test.m3u8',subtitle:{fa:'https://media.test/test.vtt'}}}], 0));
    await page.waitForFunction(() => N.player.be && N.player.be.name === 'video' && !N.player.loading && document.getElementById('video').currentTime > 1, {timeout: 12000});
    await page.waitForFunction(() => document.getElementById('subtitle').textContent.includes('زیرنویس'));
    const quality = await page.evaluate(() => {
      const levels = N.player.be.qualityLevels();
      N.player.openMenu();
      const current = document.querySelector('#player-menu .opt.sel');
      const result = {height: levels[N.player.be.qualityLevel()].height, selected: current && current.textContent};
      N.player.closeMenu();
      return result;
    });
    assert.equal(quality.height, 360);
    assert.match(quality.selected, /Highest.*360p/);
    assert.equal(await page.evaluate(() => N.player.pickUrl([{label:'1080p',default:'https://media.test/lower.m3u8'},{label:'2160p',default:'https://media.test/higher.m3u8'}])), 'https://media.test/higher.m3u8');
    await page.keyboard.press('Enter');
    assert(await page.evaluate(() => document.getElementById('video').paused));
    await page.keyboard.press('Enter');
    await page.waitForFunction(() => !document.getElementById('video').paused);
    await page.evaluate(() => N.player.be.seek(5));
    await page.waitForFunction(() => document.getElementById('video').currentTime >= 5);
    await page.evaluate(() => N.player.close());
    assert(await page.evaluate(() => !N.player.open && document.getElementById('video').paused));
    assert.deepEqual(errors, []);
    console.log('PASS: highest HLS rendition pinned and checked in menu; real HLS decoding, Persian WebVTT, pause/resume, seek and close');
  } finally {
    if (browser) await browser.close();
    fs.rmSync(fixture, { recursive: true, force: true });
  }
})().catch(e => { console.error(e); process.exitCode = 1; });
