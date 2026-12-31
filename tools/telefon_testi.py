#!/usr/bin/env python3
"""Sanal telefon testi: uygulamayı farklı telefon ayarlarında açar, düğmelere dokunur,
çökme arar, ekran görüntüsü alır. Anahtar ya da kişisel veri kullanmaz.
Fikir: github.com/pierridotite/mobile-agent-testers (MIT); kod bu proje için yazıldı.
Kullanım: python3 tools/telefon_testi.py <paket> <apk>   (açık bir emülatör gerekir)"""
import os, re, subprocess, sys, time
import xml.etree.ElementTree as ET

PKG, APK = sys.argv[1], sys.argv[2]
OUT = "telefon-testi"
DOKUNMA = 14  # senaryo başına en çok dokunma

SENARYOLAR = [  # ad, yazı boyu, karanlık, küçük ekran, internet, yatay çevir
    ("1-normal", 1.0, False, False, True, False),
    ("2-karanlik-buyuk-yazi", 1.3, True, False, True, False),
    ("3-dev-yazi", 2.0, False, False, True, False),
    ("4-kucuk-ekran", 1.0, False, True, True, False),
    ("5-internetsiz", 1.0, False, False, False, False),
    ("6-dondurme-ve-geri-donme", 1.0, False, False, True, True),
]


def adb(*a, bayt=False, sure=60):
    try:
        r = subprocess.run(["adb", *a], capture_output=True, timeout=sure)
    except subprocess.TimeoutExpired:
        return b"" if bayt else ""
    return r.stdout if bayt else r.stdout.decode("utf-8", "replace")


def sh(k, **kw):
    return adb("shell", k, **kw)


def ekran(klasor, sira, ad):
    png = adb("exec-out", "screencap", "-p", bayt=True)
    if png:
        ad = re.sub(r"[^A-Za-z0-9]+", "-", ad)[:30].strip("-")
        with open(f"{klasor}/{sira:02d}-{ad or 'ekran'}.png", "wb") as f:
            f.write(png)


def ogeler():
    """Ekrandaki öğeler: (paket, metin, x, y, sınırlar) — sadece dokunulabilenler."""
    sh("rm -f /sdcard/ui.xml; uiautomator dump /sdcard/ui.xml", sure=40)
    x = sh("cat /sdcard/ui.xml 2>/dev/null")
    try:
        kok = ET.fromstring(x[x.index("<?xml"):])
    except (ValueError, ET.ParseError):
        return None
    L = []
    for n in kok.iter("node"):
        s = list(map(int, re.findall(r"\d+", n.get("bounds", "")))) or [0] * 4
        if n.get("clickable") == "true" and n.get("enabled") == "true" and s[2] > s[0] and s[3] > s[1]:
            m = " ".join(t for c in n.iter("node") for t in (c.get("text"), c.get("content-desc")) if t)
            L.append((n.get("package"), m[:60], (s[0] + s[2]) // 2, (s[1] + s[3]) // 2, tuple(s)))
    return L


def ondeki():
    """Öndeki (paket, ekran). Birden çok sonuç gelirse (ör. ana ekran da listelenir) bu uygulamanınki seçilir."""
    L = re.findall(r"ResumedActivity[:=].*?\s([\w.]+)/([\w.$]+)", sh("dumpsys activity activities"))
    L.sort(key=lambda x: x[0] != PKG)
    if not L:
        return "", ""
    p, e = L[0]
    return p, p + e if e.startswith(".") else e


def sistem_penceresi():
    """Sanal telefonun kendi donma penceresini ("Pixel Launcher isn't responding" gibi) kapatır; uygulamanınkine dokunmaz."""
    donan = re.findall(r"Application Not Responding: ([\w.]+)", sh("dumpsys window windows"))
    if not donan or PKG in donan:
        return
    print("sistem penceresi kapatılıyor:", sorted(set(donan)), flush=True)
    for ad in ("close app", "wait"):
        for o in ogeler() or []:
            if o[1].strip().lower() == ad:
                sh(f"input tap {o[2]} {o[3]}")
                time.sleep(2)
                return


def ac():
    sh(f"monkey -p {PKG} -c android.intent.category.LAUNCHER 1")
    time.sleep(5)
    sistem_penceresi()


def cokmeler():
    """(çökme metinleri, donma sayısı) — sadece bu uygulama."""
    b = re.split(r"(?=FATAL EXCEPTION)", sh("logcat -b crash -d -v brief"))
    c = [p for p in b if f"Process: {PKG}," in p]
    return c, len(re.findall(rf"ANR in {re.escape(PKG)}", sh("logcat -d -v brief")))


def hazirla(yazi, karanlik, kucuk, net):
    sh(f"am force-stop {PKG}")
    sh(f"pm clear {PKG}")
    sh(f"settings put system font_scale {yazi}")
    sh(f"cmd uimode night {'yes' if karanlik else 'no'}")
    sh("wm size 720x1280; wm density 320" if kucuk else "wm size reset; wm density reset")
    sh("svc wifi enable; svc data enable" if net else "svc wifi disable; svc data disable")
    sh("settings put system accelerometer_rotation 0; settings put system user_rotation 0")
    sh("logcat -b all -c")
    time.sleep(4)


def senaryo(ad, yazi, karanlik, kucuk, net, dondur):
    klasor = f"{OUT}/{ad}"
    os.makedirs(klasor, exist_ok=True)
    hazirla(yazi, karanlik, kucuk, net)
    if ad != "1-normal":  # ilk senaryoda izin penceresi de görülsün
        sh(f"pm grant {PKG} android.permission.RECORD_AUDIO 2>/dev/null")
    ac()
    acildi = False
    for _ in range(6):  # yavaş sanal telefona ~1 dakika tanı
        acildi = ondeki()[0] == PKG or bool([o for o in ogeler() or [] if o[0] == PKG])
        if acildi:
            break
        print(ad, "bekleniyor, öndeki pencere:", re.findall(r"mCurrentFocus=.*", sh("dumpsys window"))[:3], flush=True)
        sistem_penceresi()
        time.sleep(5)
        ac()
    ekran(klasor, 0, "acilis")
    gorulen, ekranlar, n = set(), {ondeki()[1]}, 0
    while n < DOKUNMA:
        L = ogeler()
        p, e = ondeki()
        if L is None:
            time.sleep(2)
            n += 1
            continue
        yeni = [o for o in L if o[0] == PKG and (e, o[1], o[4]) not in gorulen]
        n += 1
        if not yeni:
            sistem_penceresi()
            sh("input keyevent KEYCODE_BACK")
            time.sleep(1.5)
            if ondeki()[0] != PKG:
                ac()
            continue
        o = yeni[0]
        gorulen.add((e, o[1], o[4]))
        sh(f"input tap {o[2]} {o[3]}")
        time.sleep(2.5)
        ekranlar.add(ondeki()[1])
        ekran(klasor, n, o[1])
        if cokmeler()[0]:
            break
    if dondur:
        for r in (1, 0):
            sh(f"settings put system user_rotation {r}")
            time.sleep(3)
            ekran(klasor, 90 + r, "yatay" if r else "dikey")
        sh("input keyevent KEYCODE_HOME")
        time.sleep(2)
        sh(f"am kill {PKG}")  # telefon belleği boşaltmış gibi
        ac()
        ekran(klasor, 95, "geri-donus")
    c, donma = cokmeler()
    return dict(ad=ad, acildi=acildi, dokunma=len(gorulen), cokme=c, donma=donma,
                ekranlar=sorted(x.split(".")[-1] for x in ekranlar if PKG in x))


def main():
    os.makedirs(OUT, exist_ok=True)
    r = subprocess.run(["adb", "install", "-r", APK], capture_output=True, text=True)
    if "Success" not in r.stdout:
        sys.exit("Kurulum başarısız: " + r.stdout + r.stderr)
    sh("settings put global hide_error_dialogs 1")  # donma pencereleri ekranı kapatmasın; çökme kayıttan okunur
    S = [senaryo(*s) for s in SENARYOLAR]
    Y = ["# Sanal telefon testi", "", "| Durum | Açıldı | Dokunma | Çökme | Donma | Görülen ekranlar |", "|---|---|---|---|---|---|"]
    for s in S:
        Y.append(f"| {s['ad']} | {'evet' if s['acildi'] else 'HAYIR'} | {s['dokunma']} | {len(s['cokme'])} | {s['donma']} | {', '.join(s['ekranlar'])} |")
    for s in S:
        for c in s["cokme"]:
            Y += ["", f"## Çökme: {s['ad']}", "```", c[:3000], "```"]
    Y += ["", "Donma, yavaş sanal telefondan da kaynaklanabilir; tek başına hata sayılmaz.",
          "Gemini anahtarı olmadığı için yapay zekâlı ekranlar tam denenmez."]
    metin = "\n".join(Y) + "\n"
    open(f"{OUT}/RAPOR.md", "w", encoding="utf-8").write(metin)
    print(metin)
    if os.environ.get("GITHUB_STEP_SUMMARY"):
        open(os.environ["GITHUB_STEP_SUMMARY"], "a", encoding="utf-8").write(metin)
    if any(s["cokme"] or not s["acildi"] or not s["dokunma"] for s in S):
        sys.exit("Sorun bulundu: RAPOR.md dosyasına bakın")


main()
