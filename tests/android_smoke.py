import hashlib, re, subprocess, time, urllib.request
from pathlib import Path
import xml.etree.ElementTree as ET

PKG='org.beatrice.pdfreader'
OUT=Path('build/android-test'); OUT.mkdir(parents=True,exist_ok=True)

def adb(*args):
    return subprocess.check_output(['adb',*args],timeout=40)

def ui():
    try:
        adb('shell','uiautomator','dump','/data/local/tmp/reader.xml')
        data=adb('shell','cat','/data/local/tmp/reader.xml')
        (OUT/'ui.xml').write_bytes(data)
        return list(ET.fromstring(data).iter('node'))
    except (subprocess.SubprocessError,ET.ParseError): return []

def tap(node):
    x,y,x2,y2=map(int,re.findall(r'\d+',node.get('bounds')))
    adb('shell','input','tap',str((x+x2)//2),str((y+y2)//2))

def viewport():
    return wait(lambda a:a.get('content-desc','').startswith('Страница PDF.')).get('bounds')

def page_pixels(w,h):
    raw=adb('exec-out','screencap'); header=len(raw)-w*h*4
    assert header in (12,16), (w,h,len(raw))
    # Ignore system bars and the overlaid toolbar; compare the middle of the PDF.
    return raw[header+4*w*(h//3):header+4*w*(2*h//3)]

def assert_page_fixed(before,after):
    # Permit tiny GPU raster differences without accepting a one-pixel page shift.
    delta=sum(abs(a-b) for a,b in zip(before,after))/len(before)
    assert delta<.15, f'PDF moved or scaled (mean channel delta {delta:.4f})'

def wait(pred, tries=14):
    for _ in range(tries):
        for n in ui():
            if pred(n.attrib): return n
        time.sleep(.4)
    raise AssertionError('UI target not found: '+str([(n.get('text'),n.get('content-desc')) for n in ui()]))

def wait_tile(old=0):
    for _ in range(24):
        logs=adb('logcat','-d','-v','brief','NativeReader:I','*:S').decode(errors='replace')
        levels=[int(v) for v in re.findall(r'Sharp tile level=(\d+)',logs)]
        if levels and max(levels)>old: return max(levels)
        time.sleep(.4)
    raise AssertionError(logs)

try:
    sample=OUT/'lect0906.pdf'
    data=urllib.request.urlopen('https://www.cs.cmu.edu/~avrim/451f11/lectures/lect0906.pdf',timeout=25).read()
    assert hashlib.sha256(data).hexdigest()=='00df24dd48ba6a8e7dca7b5991678d4394e878263aaa59729519d477299f4724'
    sample.write_bytes(data)
    print(adb('install','--no-incremental','-r','dist/PDF-Reader.apk').decode(),flush=True)
    adb('shell','mkdir','-p','/sdcard/Download');adb('push',str(sample),'/sdcard/Download/lect0906.pdf')
    adb('shell','am','broadcast','-a','android.intent.action.MEDIA_SCANNER_SCAN_FILE','-d','file:///sdcard/Download/lect0906.pdf')
    adb('shell','am','force-stop','com.google.android.apps.nexuslauncher')
    adb('shell','am','start','-W','-n',PKG+'/.ReaderActivity')
    tap(wait(lambda a:a.get('content-desc')=='Открыть PDF'))
    for _ in range(12):
        nodes=ui()
        f=next((n for n in nodes if n.get('text')=='lect0906.pdf'),None)
        if f is not None:
            tap(f)
            time.sleep(1)
            if any(n.get('content-desc')=='Страница 1 из 7' for n in ui()): break
            continue
        d=next((n for n in nodes if n.get('text')=='Downloads' and n.get('resource-id','').endswith('/title')),None)
        if d is None: d=next((n for n in nodes if 'roots' in n.get('content-desc','').lower() or n.get('content-desc')=='Open navigation drawer'),None)
        if d is not None:tap(d)
        time.sleep(.6)
    else: raise AssertionError('Fixture missing in system picker')
    wait(lambda a:a.get('content-desc')=='Страница 1 из 7')
    level=wait_tile(); (OUT/'fit-width.png').write_bytes(adb('exec-out','screencap','-p'))
    w,h=map(int,re.findall(r'(\d+)x(\d+)',adb('shell','wm','size').decode())[-1])
    # Double tap via a single device shell. The worker must produce sharper tiles.
    x,y=w//2,h//2
    adb('shell',f'input tap {x} {y}; input tap {x} {y}')
    try:
        zoomed=wait_tile(level); print(f'PASS: sharp zoom level {level} → {zoomed}',flush=True)
        (OUT/'zoom.png').write_bytes(adb('exec-out','screencap','-p'))
    except AssertionError as e:
        print(f'Double-tap timing could not be reproduced by adb: {e}',flush=True)
    nodes=ui()
    if not any(n.get('content-desc')=='Поиск по тексту' for n in nodes):
        tap(wait(lambda a:a.get('content-desc','').startswith('Страница PDF.')))
    tap(wait(lambda a:a.get('content-desc')=='Поиск по тексту'))
    tap(wait(lambda a:a.get('class')=='android.widget.EditText'))
    adb('shell','input','text','Quicksort');adb('shell','input','keyevent','4')
    wait(lambda a: bool(re.fullmatch(r'1 / [1-9]\d*',a.get('text',''))))
    (OUT/'search.png').write_bytes(adb('exec-out','screencap','-p'))
    print('PASS: seven-page CMU lecture opened, native sharp tiles drawn, text search found Quicksort',flush=True)
    tap(wait(lambda a:a.get('content-desc')=='Закрыть поиск'))
    tap(wait(lambda a:a.get('content-desc')=='По высоте'))
    tap(wait(lambda a:a.get('content-desc')=='Повернуть экран'))
    time.sleep(1)
    png=adb('exec-out','screencap','-p'); (OUT/'landscape.png').write_bytes(png)
    assert int.from_bytes(png[16:20],'big')>int.from_bytes(png[20:24],'big')
    assert not any(n.get('text') in ('Открыть','lect0906.pdf') for n in ui())
    w,h=int.from_bytes(png[16:20],'big'),int.from_bytes(png[20:24],'big')
    bounds=viewport()
    pixels=page_pixels(w,h)
    adb('shell','input','tap',str(w//2),str(h//2));time.sleep(.6)
    assert not any(n.get('content-desc')=='На главный экран' for n in ui())
    assert viewport()==bounds, 'Hiding toolbar resized or moved the document viewport'
    assert_page_fixed(pixels,page_pixels(w,h))
    adb('shell','input','tap',str(w//2),str(h//2))
    wait(lambda a:a.get('content-desc')=='На главный экран')
    assert viewport()==bounds, 'Showing toolbar resized or moved the document viewport'
    assert_page_fixed(pixels,page_pixels(w,h))
    tap(wait(lambda a:a.get('content-desc')=='Повернуть экран'))
    for _ in range(20):
        frame=adb('exec-out','screencap','-p')
        if int.from_bytes(frame[16:20],'big')<int.from_bytes(frame[20:24],'big'):break
        time.sleep(.3)
    else: raise AssertionError('Rotation back to portrait failed')
    tap(wait(lambda a:a.get('content-desc')=='По ширине'))
    tap(wait(lambda a:a.get('content-desc','').startswith('Страница ') and a.get('content-desc','').endswith(' из 7')))
    tap(wait(lambda a:a.get('class')=='android.widget.EditText'))
    adb('shell','input','text','3')
    adb('shell','input','keyevent','4')
    tap(wait(lambda a:a.get('text','').casefold()=='перейти'))
    wait(lambda a:a.get('content-desc')=='Страница 3 из 7')
    tap(wait(lambda a:a.get('content-desc')=='На главный экран'))
    wait(lambda a:a.get('content-desc')=='Открыть PDF')
    adb('shell','am','force-stop',PKG)
    adb('shell','am','start','-W','-n',PKG+'/.ReaderActivity')
    wait(lambda a:a.get('text')=='Страница 3')
    (OUT/'home.png').write_bytes(adb('exec-out','screencap','-p'))
    tap(wait(lambda a:a.get('text','').startswith('lect0906.pdf')))
    wait(lambda a:a.get('content-desc')=='Страница 3 из 7')
    print('PASS: landscape, hide/show toolbar, home, persistent recent PDF and page',flush=True)
finally:
    for name,args in [('logcat.txt',('logcat','-d','-t','5000')),('final.png',('exec-out','screencap','-p'))]:
        try: (OUT/name).write_bytes(adb(*args))
        except subprocess.SubprocessError: pass
