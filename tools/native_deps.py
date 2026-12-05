import hashlib
import io
from pathlib import Path
import urllib.request
import zipfile

root = Path('build/native')
root.mkdir(parents=True, exist_ok=True)
base = 'https://repo.maven.apache.org/maven2/'
r8 = root / 'r8-8.13.17.jar'
if not r8.exists():
    with urllib.request.urlopen('https://dl.google.com/dl/android/maven2/com/android/tools/r8/8.13.17/r8-8.13.17.jar', timeout=60) as f:
        r8.write_bytes(f.read())
if hashlib.sha256(r8.read_bytes()).hexdigest() != 'd31fd0dc751d48740009cdd9a485126acb1d0d14c59b9f05579479940f4adf74':
    raise SystemExit('D8 checksum mismatch')
packages = {
    'io/legere/pdfiumandroid/2.0.3/pdfiumandroid-2.0.3.aar': '1f07a9160c9a5975d6efff72404c5e49217d46f2651bfe02c67c8afb133e02d7',
    'io/legere/pdfiumandroid-api/2.0.3/pdfiumandroid-api-2.0.3.aar': 'a47a0cc8210d3d435996ccb47a3c666361f8c7cb774efbe58ab02ac478731f3f',
    'io/legere/pdfiumandroid-core/2.0.3/pdfiumandroid-core-2.0.3.aar': 'f80b8d2166f226e0ed0a50b7014cea91e297952c5e0ac158f10ff62c74d7e318',
    'org/jetbrains/kotlin/kotlin-stdlib/2.4.10/kotlin-stdlib-2.4.10.jar': '4ec0293bc3751423b203f1d8493251c57c42e73eb6377a6b8560d0974ff0a6df',
    'org/jetbrains/kotlinx/kotlinx-coroutines-core-jvm/1.11.0/kotlinx-coroutines-core-jvm-1.11.0.jar': 'd1d75aa01dffbb4d1c520e67e4c4e7f5f6174718e7cb4632412503f2f0e604fa',
    'com/google/guava/guava/33.6.0-android/guava-33.6.0-android.jar': '9532ca9ba8aceb4cd2067171f981c799988b7f5844e3e274811a3bb757034bc4',
}
for path, digest in packages.items():
    dst = root / Path(path).name
    if not dst.exists():
        with urllib.request.urlopen(base + path, timeout=60) as f:
            data = f.read()
        if hashlib.sha256(data).hexdigest() != digest:
            raise SystemExit(f'Checksum mismatch: {path}')
        dst.write_bytes(data)
    if hashlib.sha256(dst.read_bytes()).hexdigest() != digest:
        raise SystemExit(f'Checksum mismatch: {dst}')
    if dst.suffix == '.aar':
        with zipfile.ZipFile(dst) as z:
            dst.with_suffix('.jar').write_bytes(z.read('classes.jar'))

# Strip desktop-only multi-release/module definitions before D8, retaining licenses.
for name in packages:
    jar = (root / Path(name).name).with_suffix('.jar')
    with zipfile.ZipFile(jar) as z:
        if any(n.startswith('META-INF/versions/') or n.endswith('module-info.class') for n in z.namelist()):
            raw = io.BytesIO()
            with zipfile.ZipFile(raw, 'w', zipfile.ZIP_DEFLATED) as out:
                for n in z.namelist():
                    if not n.startswith('META-INF/versions/') and not n.endswith('module-info.class'):
                        out.writestr(n, z.read(n))
            jar.with_name(jar.stem + '.dex-input.jar').write_bytes(raw.getvalue())
        else:
            jar.with_name(jar.stem + '.dex-input.jar').write_bytes(jar.read_bytes())
