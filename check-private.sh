#!/bin/bash
# Look for the owner's personal values in everything that could become public:
# the files git would add, every old commit, and the built files in release/.
# The values come from private/ and this Mac, and are never printed. It ends with an error when one is found.
set -euo pipefail
cd "$(dirname "$0")"
exec python3 -I - <<'PY'
import getpass, gzip, io, os, re, subprocess, sys, zipfile

def run(*command):
    try: return subprocess.run(command, capture_output=True, check=True).stdout
    except (OSError, subprocess.CalledProcessError): return b''
def text(path):
    try: return open(path, encoding='utf-8').read()
    except FileNotFoundError: return ''

# What to look for
values = {os.path.expanduser('~'), getpass.getuser()} | {run('scutil', '--get', name).decode().strip() for name in ('ComputerName', 'LocalHostName')}
for path in ('private/tv.env', 'private/android-signing.properties', 'ios-app/Local.xcconfig'):
    for key, value in re.findall(r'^[ \t]*([A-Za-z_]+)[ \t]*=[ \t]*(\S.*?)[ \t]*$', text(path), re.M):
        if key not in ('storeFile', 'keyAlias'): values.add(value.strip('"\''))
own = text('private/never-publish.txt')
values |= {line.strip() for line in own.splitlines() if not line.startswith('#')}
values = sorted(v for v in values if len(v) >= 6)
if not own: print('Note: private/never-publish.txt is missing, so names, email and devices are not checked.')
print(f'Checking for {len(values)} personal values')
# Android and Apple files can hold text with two bytes per letter.
needles = [(number, form) for number, v in enumerate(values, 1) for form in {v.lower().encode(code) for code in ('utf-8', 'utf-16-le', 'utf-16-be')}]
private_key = re.compile(rb'-----begin [a-z ]*private key-----\s+[a-z0-9+/=\s:,-]{60}') # a real key, not a program that can read one

openai_key = re.compile(rb'\bsk-(?:proj-|svcacct-|admin-)?[a-z0-9_-]{32,}')

found = []
def look(name, data):
    data = data.lower()
    hits = sorted({number for number, form in needles if form in data})
    if hits: found.append(f'{name} (value {", ".join(map(str, hits))})')
    if private_key.search(data): found.append(f'{name} (a private key)')
    if openai_key.search(data): found.append(f'{name} (an OpenAI key)')
def unpack(name, data):
    look(name, data) # an Android signature sits outside the zip contents
    if data[:4] == b'PK\3\4':
        with zipfile.ZipFile(io.BytesIO(data)) as archive:
            for item in archive.infolist(): look(name, item.filename.encode()); unpack(f'{name}: {item.filename}', archive.read(item))
    elif data[:8] == b'!<arch>\n': # an LG package: a few parts, two of them packed
        at = 8
        while at + 60 <= len(data):
            size = int(data[at + 48:at + 58]); part = data[at + 60:at + 60 + size]; at += 60 + size + size % 2
            if part[:2] == b'\x1f\x8b': look(name, gzip.decompress(part))

# 1. Files that git has or would add
files = sorted({f.decode() for f in run('git', 'ls-files', '-z', '--cached', '--others', '--exclude-standard').split(b'\0') if f})
if not files: sys.exit('Git shows no files. Nothing was checked.')
secret = re.compile(r'(^|/)private/|\.(jks|keystore|p12|pwd|pem|cer|key|mobileprovision|ipa|wgt|ipk|apk|aab)$|(^|/)(Local\.xcconfig|tv\.env|local\.properties|tmdb-token\.js|dev-session\.js)$')
for path in files:
    if secret.search(path): found.append(f'{path} must stay out of git')
    look(path, path.encode())
    if os.path.isfile(path): unpack(path, open(path, 'rb').read())

# 2. Every commit: messages, names, emails, file names, and all versions of all files
objects = b'\n'.join(sorted({line.split()[0] for line in run('git', 'rev-list', '--all', '--objects').splitlines()}))
history = subprocess.run(['git', 'cat-file', '--batch'], input=objects, capture_output=True, check=True).stdout
look('the git history', history)
names = {line.split(b' ', 1)[1].decode() for line in run('git', 'rev-list', '--all', '--objects').splitlines() if b' ' in line}
found += [f'{name} is in an old commit' for name in names if secret.search(name)]

# 3. The built files
built = sorted(os.listdir('release')) if os.path.isdir('release') else []
for name in built: unpack(f'release/{name}', open(f'release/{name}', 'rb').read())

print(f'Checked {len(files)} files, {len(objects.splitlines())} objects in the git history and {len(built)} built files')
if found:
    print('FOUND something personal. Do not publish.', *sorted(set(found)), sep='\n  ')
    sys.exit(1)
print('Clean: nothing personal found.')
PY
