"""يولّد smart/smart.m3u: فقط الروابط الصادرة من خوادم الجهة الناشرة أو شبكة التوزيع المتعاقدة معها."""
import glob, re, sys, urllib.request, urllib.error
from concurrent.futures import ThreadPoolExecutor
from urllib.parse import urlparse

HOSTS = ("getaj.net", "live.france24.com", "static.france24.com", "live.alarabiya.net", "stream.skynewsarabia.com",
         "live-stream.skynewsarabia.com", "mangomolo.com", "tv-trtarabi.medya.trt.com.tr", "cgtn.com",
         "qmcconnect.qa", "jrtv-live.ercdn.net", "dwamdstream103.akamaized.net")
ARAB = "ae sa qa kw om bh jo lb sy iq eg ma dz tn ly ps sd ye".split()
FOREIGN = re.compile(r"arabi|arabic|عربي", re.I)
CHECK = "--no-check" not in sys.argv

def entries(root):
    for f in sorted(glob.glob(root + "/*.m3u")):
        code = f.rsplit("/", 1)[1].split(".")[0].split("_")[0]
        info, extra = None, False
        for line in open(f, encoding="utf-8"):
            line = line.strip()
            if line.startswith("#EXTINF"): info, extra = line.rsplit(",", 1)[-1], False
            elif line.startswith("#"): extra = True
            elif line and info:
                host = urlparse(line).hostname or ""
                ok = any(host == h or host.endswith("." + h) for h in HOSTS)
                # الروابط التي تحتاج ترويسات خاصة تُستبعد
                if ok and not extra and (code in ARAB or FOREIGN.search(info)): yield info, line
                info = None

def alive(entry):
    if not CHECK: return True
    try:
        req = urllib.request.Request(entry[1], headers={"User-Agent": "Mozilla/5.0"})
        urllib.request.urlopen(req, timeout=12).close()
        return True
    except urllib.error.HTTPError as e:
        return e.code in (403, 451)  # حجب جغرافي لخادم GitHub وليس تعطلاً
    except Exception:
        return False

found = list({url: (name, url) for name, url in entries(sys.argv[1])}.values())
with ThreadPoolExecutor(8) as pool:
    good = [e for e, ok in zip(found, pool.map(alive, found)) if ok]
print(len(found), "found,", len(good), "kept")
if len(good) < 10: sys.exit("too few channels, keeping the old list")
with open("smart/smart.m3u", "w", encoding="utf-8") as out:
    out.write("#EXTM3U\n")
    for name, url in sorted(good):
        out.write(f'#EXTINF:-1 group-title="Smart",{name}\n{url}\n')
