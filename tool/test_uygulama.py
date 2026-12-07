#!/usr/bin/env python3
"""Yükle Detayla otomatik testleri (Playwright, Chromium).

Arayüzü (app/src/main/assets) yerel sunucuyla açar:
1) Girişsiz: giriş ekranı ve giriş düğmeleri görünür.
2) Sahte üyeyle (telefon köprüsü taklit edilir): ana menü açılır, menüdeki
   her bölüme dokunulur ve geri dönülür.
Sayfada JavaScript hatası olursa test kalır. Elle: python3 tool/test_uygulama.py
"""
import functools, http.server, json, os, socketserver, sys, threading
from playwright.sync_api import sync_playwright

KOK = os.path.join(os.path.dirname(os.path.abspath(__file__)), '..', 'app', 'src', 'main', 'assets')
YOK_SAY = ('Failed to fetch', 'NetworkError', 'cdnjs', 'pdfjs', 'ERR_', 'Load failed', 'workers.dev')
UYE = json.dumps({'uid': 'test-uid', 'name': 'Test Üye', 'email': 'test@example.com', 'provider': 'Google'})
KOPRU = """window.Android={getUser:function(){return %s},signIn:function(){},signOut:function(){},
deleteAccount:function(){},emailAuth:function(){},showInterstitial:function(){},getIdToken:function(){},
shareImage:function(){},shareText:function(){},exitApp:function(){},setReminders:function(){},logErr:function(){}};"""
sonuc = []


def dene(ad, kosul, ek=''):
    sonuc.append((ad, bool(kosul)))
    print(('✓ ' if kosul else '✗ ') + ad + (('  ' + ek) if ek and not kosul else ''))


def main():
    class Sessiz(http.server.SimpleHTTPRequestHandler):
        def log_message(self, *a): pass
    srv = socketserver.TCPServer(('127.0.0.1', 0), functools.partial(Sessiz, directory=KOK))
    adres = f'http://127.0.0.1:{srv.server_address[1]}/index.html'
    threading.Thread(target=srv.serve_forever, daemon=True).start()
    hatalar = []
    with sync_playwright() as p:
        tar = p.chromium.launch()
        for durum, uye in [('girişsiz', "''"), ('üye', json.dumps(UYE))]:
            ctx = tar.new_context(viewport={'width': 390, 'height': 844})
            ctx.add_init_script(KOPRU % uye)
            s = ctx.new_page()
            s.on('pageerror', lambda e: None if any(k in str(e) for k in YOK_SAY) else hatalar.append(str(e)))
            s.goto(adres)
            s.wait_for_timeout(2500)
            t = s.inner_text('#app')
            if durum == 'girişsiz':
                dene('Girişsiz: giriş ekranı görünüyor', 'Google' in t and 'E-posta' in t, t[:200])
            else:
                dene('Üye: ana menü açıldı', 'Google' not in t or 'Belgelerim' in t or 'PDF' in t, t[:200])
                eylemler = s.evaluate("""[...new Set([...document.querySelectorAll('#app [data-act]')]
                    .map(e=>e.dataset.act).filter(a=>!/signOut|delete|exit|upload|pick|file/i.test(a)))]""")
                dene('Üye: ana menüde düğmeler var', len(eylemler) >= 3, str(eylemler))
                for a in eylemler[:12]:
                    try:
                        s.evaluate(f"document.querySelector('#app [data-act=\"{a}\"]')?.click()")
                        s.wait_for_timeout(500)
                        acik = len(s.inner_text('#app').strip()) > 0
                        s.evaluate("window.appBack && window.appBack()")
                        s.wait_for_timeout(300)
                        s.evaluate("document.querySelectorAll('#modalRoot *').length && document.getElementById('modalRoot').replaceChildren()")
                        dene(f'Üye: "{a}" açıldı', acik)
                    except Exception as e:
                        dene(f'Üye: "{a}" açıldı', False, str(e)[:150])
            ctx.close()
        tar.close()
    srv.shutdown()
    dene('Sayfada JavaScript hatası yok', not hatalar, ' | '.join(hatalar[:5]))
    gecen = sum(1 for _, k in sonuc if k)
    print(f'\n{gecen}/{len(sonuc)} test geçti.')
    sys.exit(0 if gecen == len(sonuc) else 1)


if __name__ == '__main__':
    main()
