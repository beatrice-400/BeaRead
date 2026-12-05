from pathlib import Path
import base64
import hashlib
import shutil
import subprocess
import sys
import tarfile
import urllib.request
import zipfile

VERSION = '6.5.438'
DIGEST = '55138aa33b5f1f6f68809895338b947f395f344eb6381d424b2420d6daa6a844'
BASE = Path(__file__).resolve().parent
cache = BASE.parent / 'build' / 'vendor' / 'pdfjs.zip'
cache.parent.mkdir(parents=True, exist_ok=True)
if not cache.exists():
    url = f'https://github.com/mozilla/pdf.js/releases/download/v{VERSION}/pdfjs-{VERSION}-legacy-dist.zip'
    with urllib.request.urlopen(url, timeout=60) as resp, cache.with_suffix('.tmp').open('wb') as out:
        shutil.copyfileobj(resp, out)
    cache.with_suffix('.tmp').replace(cache)
if hashlib.sha256(cache.read_bytes()).hexdigest() != DIGEST:
    raise SystemExit(f'PDF.js archive checksum mismatch: {cache}')
assets = Path(sys.argv[1])
assets.mkdir(parents=True, exist_ok=True)
with zipfile.ZipFile(cache) as z:
    for name in z.namelist():
        if not name.lower().endswith('.pdf'):
            z.extract(name, assets)
compiler = cache.parent / 'esbuild-0.25.12'
if not compiler.exists():
    # Linux x64 build-time tool only; the APK contains no esbuild code.
    archive = cache.parent / 'esbuild.tgz'
    url = 'https://registry.npmjs.org/@esbuild/linux-x64/-/linux-x64-0.25.12.tgz'
    with urllib.request.urlopen(url, timeout=60) as resp, archive.open('wb') as out:
        shutil.copyfileobj(resp, out)
    valid = 'uqZMTLr/zR/ed4jIGnwSLkaHmPjOjJvnm6TVVitAa08SLS9Z0VM8wIRx7gWbJB5/J54YuIMInDquWyYvQLZkgw=='
    if base64.b64encode(hashlib.sha512(archive.read_bytes()).digest()).decode() != valid:
        raise SystemExit('esbuild archive checksum mismatch')
    with tarfile.open(archive) as tar, compiler.open('wb') as out:
        shutil.copyfileobj(tar.extractfile('package/bin/esbuild'), out)
    compiler.chmod(0o755)
    archive.unlink()
for module in sorted(assets.rglob('*.mjs')):
    result = subprocess.run([str(compiler.resolve()), '--loader=js', '--target=chrome89', '--legal-comments=inline'],
                            input=module.read_bytes(), stdout=subprocess.PIPE, check=True)
    module.write_bytes(result.stdout)
web = assets / 'web'
for name in ['compat.js', 'app.js', 'app.css']:
    shutil.copyfile(BASE / name, web / name)
html = web / 'viewer.html'
text = html.read_text(encoding='utf-8')
marker = '<script src="viewer.mjs" type="module"></script>'
assert text.count(marker) == 1
core = '<script src="../build/pdf.mjs" type="module"></script>'
assert text.count(core) == 1
html.write_text(text.replace(core, '').replace(marker, '<link rel="stylesheet" href="app.css">\n<script src="compat.js"></script>\n<script src="app.js"></script>').replace('connect-src * blob: data:', "connect-src 'self' blob: data:"), encoding='utf-8')
