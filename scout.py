import re
import urllib.request
from urllib.error import URLError, HTTPError

HEADERS = {
    "User-Agent": (
        "Mozilla/5.0 (Linux; Android 15; TECNO KN3) "
        "AppleWebKit/537.36 (KHTML, like Gecko) "
        "Chrome/131.0.0.0 Mobile Safari/537.36"
    ),
    "Accept": "text/html,application/xhtml+xml,application/xml;q=0.9,*/*;q=0.8",
    "Accept-Language": "es-419,es;q=0.9,en;q=0.8",
}

URLS_TO_CHECK = [
    "https://mcpelife.com/",
    "https://mcpelife.com/minecraft-pe-26-70/",
    "https://mcpelife.com/minecraft-27-0-20/",
    "https://mcpelife.com/minecraft-pe-26-70/download/1",
    "https://mcpelife.com/minecraft-27-0-20/download/1",
]

def fetch_url(url: str) -> dict:
    req = urllib.request.Request(url, headers=HEADERS)
    try:
        with urllib.request.urlopen(req, timeout=15) as resp:
            final_url = resp.geturl()
            status = resp.status
            raw = resp.read()
            html = raw.decode("utf-8", errors="replace")
            return {
                "ok": True,
                "status": status,
                "final_url": final_url,
                "bytes": len(raw),
                "html": html,
            }
    except HTTPError as e:
        body = ""
        try:
            body = e.read().decode("utf-8", errors="replace")
        except Exception:
            pass
        return {
            "ok": False,
            "status": e.code,
            "final_url": e.geturl() if hasattr(e, "geturl") else url,
            "error": f"HTTP {e.code}: {e.reason}",
            "html": body,
        }
    except URLError as e:
        return {
            "ok": False,
            "status": None,
            "final_url": url,
            "error": f"URL Error: {e.reason}",
            "html": "",
        }
    except Exception as e:
        return {
            "ok": False,
            "status": None,
            "final_url": url,
            "error": f"Error: {e}",
            "html": "",
        }

def analyze_html(html: str) -> dict:
    title_match = re.search(r"<title[^>]*>(.*?)</title>", html, re.S | re.I)
    title = re.sub(r"\s+", " ", title_match.group(1)).strip() if title_match else "(sin title)"

    apk_links = sorted(set(re.findall(r'https?://[^\s"\'<>]+\.apk(?:\?[^\s"\'<>]*)?', html, re.I)))
    dl_domains = sorted(set(re.findall(r'https?://(?:dl\.|cdn\.|download\.)[^\s"\'<>]+', html, re.I)))
    ver_mentions = sorted(set(re.findall(r'\b(?:1\.)?2[5-9]\.\d+(?:\.\d+)?\b', html)))[:30]

    # Buscar pistas de temporizador o scripts de descarga
    timer_hints = []
    for pat in [r"countdown", r"timer", r"seconds", r"setTimeout", r"setInterval", r"download"]:
        matches = re.findall(rf".{{0,60}}{pat}.{{0,60}}", html, re.I)
        if matches:
            timer_hints.append((pat, len(matches), matches[0].strip()))

    return {
        "title": title,
        "apk_links": apk_links[:20],
        "dl_domains": dl_domains[:20],
        "ver_mentions": ver_mentions,
        "timer_hints": timer_hints,
    }

def main():
    out_lines = ["=== MCPELIFE SCOUT REPORT ===\n"]
    for url in URLS_TO_CHECK:
        out_lines.append(f"--- URL: {url} ---")
        res = fetch_url(url)
        if res["ok"]:
            out_lines.append(f"Status: {res['status']} | Bytes: {res['bytes']}")
            if res["final_url"] != url:
                out_lines.append(f"Redirect -> {res['final_url']}")
            info = analyze_html(res["html"])
            out_lines.append(f"Title: {info['title']}")
            out_lines.append(f"Versions found ({len(info['ver_mentions'])}): {', '.join(info['ver_mentions'])}")
            out_lines.append(f"Direct .apk links ({len(info['apk_links'])}):")
            for l in info["apk_links"]:
                out_lines.append(f"  * {l}")
            out_lines.append(f"Download-like domains ({len(info['dl_domains'])}):")
            for d in info["dl_domains"]:
                out_lines.append(f"  * {d}")
            if info["timer_hints"]:
                out_lines.append("Timer/Script hints:")
                for pat, cnt, sample in info["timer_hints"]:
                    clean_sample = re.sub(r"\s+", " ", sample)
                    out_lines.append(f"  * [{pat}] x{cnt}: {clean_sample}")
        else:
            out_lines.append(f"FAILED: {res['error']}")
            if res["html"]:
                out_lines.append(f"Error body snippet: {re.sub(r'\\s+', ' ', res['html'][:300])}")
        out_lines.append("")

    report_path = "/data/data/com.termux/files/home/mcpe-shizuku-tool/mcpelife_report.txt"
    with open(report_path, "w", encoding="utf-8") as f:
        f.write("\n".join(out_lines))
    print(f"Listo. Reporte guardado en: {report_path}")

if __name__ == "__main__":
    main()
