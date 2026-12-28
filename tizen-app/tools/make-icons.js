// Regenerate the TV launcher sizes from the approved artwork on macOS.
const path = require('node:path');
const { execFileSync } = require('node:child_process');
const root = path.resolve(__dirname, '../..');
const source = path.join(root, 'branding', '30nama-approved.png');
for (const [size, file] of [[117, 'icon.png'], [512, 'icon-512.png']]) {
  execFileSync('sips', ['-z', String(size), String(size), source, '--out', path.join(root, 'tizen-app', file)]);
}
