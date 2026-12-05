import asyncio
import json
import re
import subprocess
import time
import urllib.request
import xml.etree.ElementTree as ET
from pathlib import Path

from websockets.asyncio.client import connect

PKG = 'org.beatrice.pdfreader'
OUT = Path('build/android-test')
OUT.mkdir(parents=True, exist_ok=True)


def adb(*args, capture=True):
    return subprocess.run(['adb', *args], timeout=45, check=True, capture_output=capture).stdout


def sample(path):
    contents = b'BT /F1 22 Tf 40 710 Td (Beatrice Android smoke test) Tj 0 -50 Td (Searchable sample document) Tj ET'
    objects = [b'<< /Type /Catalog /Pages 2 0 R >>', b'<< /Type /Pages /Kids [3 0 R] /Count 1 >>',
               b'<< /Type /Page /Parent 2 0 R /MediaBox [0 0 612 792] /Resources << /Font << /F1 4 0 R >> >> /Contents 5 0 R >>',
               b'<< /Type /Font /Subtype /Type1 /BaseFont /Helvetica >>',
               b'<< /Length %d >>\nstream\n' % len(contents) + contents + b'\nendstream']
    data = b'%PDF-1.4\n'; offsets = []
    for n, obj in enumerate(objects, 1):
        offsets.append(len(data)); data += b'%d 0 obj\n' % n + obj + b'\nendobj\n'
    xref = len(data)
    data += b'xref\n0 6\n0000000000 65535 f \n' + b''.join(b'%010d 00000 n \n' % offset for offset in offsets)
    path.write_bytes(data + b'trailer\n<< /Size 6 /Root 1 0 R >>\nstartxref\n%d\n%%%%EOF\n' % xref)


def tap_node(nodes, predicate):
    for node in nodes:
        if not predicate(node.attrib):
            continue
        x1, y1, x2, y2 = map(int, re.findall(r'\d+', node.get('bounds')))
        adb('shell', 'input', 'tap', str((x1+x2)//2), str((y1+y2)//2))
        return True
    return False


def pick_sample():
    time.sleep(2)
    for _ in range(8):
        try:
            adb('shell', 'uiautomator', 'dump', '/data/local/tmp/reader-window.xml')
            xml = adb('shell', 'cat', '/data/local/tmp/reader-window.xml')
        except subprocess.CalledProcessError:
            time.sleep(.8)
            continue
        (OUT / 'picker.xml').write_bytes(xml)
        nodes = list(ET.fromstring(xml).iter('node'))
        if tap_node(nodes, lambda n: n.get('text') == 'Reader-smoke.pdf'):
            return
        if not tap_node(nodes, lambda n: n.get('text') == 'Downloads' and n.get('resource-id', '').endswith('/title')):
            tap_node(nodes, lambda n: 'roots' in n.get('content-desc', '').lower() or n.get('content-desc') == 'Open navigation drawer')
        time.sleep(0.7)
    raise AssertionError('Android file picker did not show Reader-smoke.pdf')


async def exercise(socket):
    async with connect(socket, max_size=4_000_000, ping_interval=None) as ws:
        seq = 0
        async def rpc(method, **params):
            nonlocal seq
            seq += 1
            await ws.send(json.dumps(dict(id=seq, method=method, params=params)))
            while True:
                msg = json.loads(await asyncio.wait_for(ws.recv(), 10))
                if msg.get('id') != seq:
                    continue
                if 'error' in msg:
                    raise AssertionError(msg)
                return msg['result']
        async def js(expr):
            result = await rpc('Runtime.evaluate', expression=expr, returnByValue=True)
            if 'exceptionDetails' in result:
                raise AssertionError(result)
            return result['result'].get('value')
        async def until(expr):
            for _ in range(100):
                if await js(expr):
                    return
                await asyncio.sleep(.2)
            raise AssertionError((expr, await js('document.body?.innerText.slice(0, 1800)'), await js('navigator.userAgent')))
        await until('!!document.querySelector("#openDoc")')
        assert await js('typeof window.ReaderDocument.read === "function"')
        print(await js('navigator.userAgent'), flush=True)
        await rpc('Page.enable')
        await rpc('Page.addScriptToEvaluateOnNewDocument', source='delete Promise.withResolvers; delete AbortSignal.any;')
        await js('document.querySelector("#openDoc").click()')
        await asyncio.to_thread(pick_sample)
        await until('document.querySelector("#readerCount")?.textContent === "/ 1" && !!document.querySelector("canvas") && !document.querySelector("#readerWelcome")')
        assert await js('typeof Promise.withResolvers === "function" && typeof AbortSignal.any === "function"')
        print('PASS: Android picker, native import, WebView rendering', flush=True)
        for button, scale in [('fitWidth','page-width'), ('fitHeight','page-height')]:
            await js(f'document.querySelector("#readerFit").click();document.querySelector("#{button}").click()')
            assert await js(f'PDFViewerApplication.pdfViewer.currentScaleValue === "{scale}"')
        await js('document.querySelector("#readerFind").click();const f=document.querySelector("#findInput");f.value="Searchable";f.dispatchEvent(new Event("input"));')
        await until('PDFViewerApplication.findController.pageMatches.some(x=>x?.length)')
        assert await js('(()=>{const span=[...document.querySelectorAll(".textLayer span")].find(s=>s.textContent.includes("Beatrice"));if(!span)return false;const r=document.createRange();r.selectNodeContents(span);const s=getSelection();s.removeAllRanges();s.addRange(r);return s.toString().includes("Beatrice");})()')
        await js('getSelection().removeAllRanges();document.querySelector("#readerFind").click();document.querySelector("#readerFit").click();document.querySelector("#orientation").click()')
        await until('innerWidth > innerHeight')
        print('PASS: fit to width and height, text search and selection, Android landscape', flush=True)


try:
    p = OUT / 'Reader-smoke.pdf'; sample(p)
    adb('install', '-r', 'dist/PDF-Reader.apk', capture=False)
    adb('shell', 'mkdir', '-p', '/sdcard/Download')
    adb('push', str(p), '/sdcard/Download/Reader-smoke.pdf', capture=False)
    adb('shell', 'am', 'broadcast', '-a', 'android.intent.action.MEDIA_SCANNER_SCAN_FILE', '-d', 'file:///sdcard/Download/Reader-smoke.pdf')
    adb('shell', 'am', 'start', '-W', '-n', PKG + '/.ReaderActivity', capture=False)
    pid = adb('shell', 'pidof', PKG).decode().strip().split()[0]
    port = adb('forward', 'tcp:0', f'localabstract:webview_devtools_remote_{pid}').decode().strip()
    for _ in range(60):
        try:
            targets = json.load(urllib.request.urlopen(f'http://127.0.0.1:{port}/json', timeout=1))
            socket = next(t['webSocketDebuggerUrl'] for t in targets if t['type'] == 'page')
            break
        except (OSError, StopIteration):
            time.sleep(.4)
    else:
        raise AssertionError('Android WebView debugging socket not available')
    asyncio.run(exercise(socket))
finally:
    for name, command in [('logcat.txt', ('logcat', '-d', '-t', '1800')), ('screen.png', ('exec-out', 'screencap', '-p'))]:
        try:
            (OUT / name).write_bytes(adb(*command))
        except (subprocess.CalledProcessError, subprocess.TimeoutExpired) as error:
            print(f'Could not collect {name}: {error}', flush=True)
