"""Vacancy Alert checker.

Visits every source in sources.json, finds notices for entry-level English
teaching posts (Assistant Professor / Lecturer / Guest faculty), and writes:
  data/vacancies.json  - the list the app shows
  data/health.json     - which sources worked on the last run
  data/link_cache.json - links already examined, so PDFs are not re-read
"""

import datetime as dt
import hashlib
import io
import json
import os
import re
import ssl
import sys
import warnings
from urllib.parse import urljoin, urldefrag

import requests
from bs4 import BeautifulSoup

try:
    from pypdf import PdfReader
except ImportError:  # PDF reading is optional
    PdfReader = None

warnings.filterwarnings("ignore")
ROOT = os.path.dirname(os.path.dirname(os.path.abspath(__file__)))
DATA = os.path.join(ROOT, "data")
IST = dt.timezone(dt.timedelta(hours=5, minutes=30))
TODAY = dt.datetime.now(IST).date()

HEADERS = {
    "User-Agent": "Mozilla/5.0 (Linux; Android 14) AppleWebKit/537.36 "
                  "(KHTML, like Gecko) Chrome/124.0 Mobile Safari/537.36",
    "Accept-Language": "en-IN,en;q=0.9,hi;q=0.8",
}
MAX_DETAIL_FETCHES = 80          # documents opened per run (keeps runs short)
MAX_PDF_BYTES = 15 * 1024 * 1024
KEEP_DAYS = 90                   # drop posts older than this (unless still open)

# ---------- keyword rules ----------
POST_RE = re.compile(
    r"assistant\s*professor|asst\.?\s*prof|asstt\.?\s*prof|lecturer|"
    r"guest\s*faculty|contractual\s*faculty|teaching\s*faculty|"
    r"सहायक\s*आचार्य|सहायक\s*प्राध्यापक|असिस्टेंट\s*प्रोफेसर|"
    r"अतिथि\s*(विद्वान|प्राध्यापक|शिक्षक)",
    re.I)
SCHOOL_RE = re.compile(
    r"\b(tgt|pgt|prt)\b|school|inter\s*college|intermediate|\bgic\b|"
    r"polytechnic|\biti\b|nursing|medical\s*college|\baiims\b|"
    r"विद्यालय|इंटर\s*कॉलेज", re.I)
NOT_VACANCY_RE = re.compile(
    r"result|answer\s*key|admit\s*card|call\s*letter|cut\s*-?\s*off|"
    r"merit\s*list|syllabus|exam\s*(date|schedule|city)|"
    r"interview\s*(schedule|programme|program|letter)|"
    r"document\s*verification|score\s*card|\bmarks\b|"
    r"परिणाम|उत्तर\s*कुंजी|प्रवेश\s*पत्र|साक्षात्कार\s*कार्यक्रम",
    re.I)
NEWS_RE = re.compile(
    r"\bjoins?\b|appointed|alumn|congratulat|award|felicitat|story|obituary|"
    r"condolence|seminar|conference|workshop|webinar|\blecture\b|"
    r"memorial|newsletter|press\s*note|achievement", re.I)
VACANCY_RE = re.compile(
    r"advertisement|advt|recruitment|vacanc|application|apply|walk[\s-]*in|"
    r"notification|engagement|empanel|invit|online\s*form|\bposts?\b|"
    r"विज्ञापन|भर्ती|रिक्त|आवेदन", re.I)
ENGLISH_RE = re.compile(r"\benglish\b|अंग्रेजी|अंग्रेज़ी|अंग्रेज़ी", re.I)
OTHER_SUBJECTS = [
    "hindi", "sanskrit", "urdu", "history", "geography", "economics",
    "political science", "sociology", "psychology", "philosophy",
    "mathematics", "physics", "chemistry", "botany", "zoology", "commerce",
    "education", "home science", "music", "computer", "law", "biotechnology",
    "statistics", "physical education", "fine arts", "geology",
]
MANY_SUBJECTS_RE = re.compile(
    r"various\s*subjects|different\s*subjects|multiple\s*subjects|"
    r"all\s*subjects|विभिन्न\s*विषय", re.I)
CONTRACT_RE = re.compile(
    r"guest|ad[\s-]?hoc|contract|temporary|visiting|part[\s-]?time|"
    r"on\s*tenure|अतिथि|संविदा|अस्थायी", re.I)

MONTHS = {m: i for i, m in enumerate(
    ["jan", "feb", "mar", "apr", "may", "jun",
     "jul", "aug", "sep", "oct", "nov", "dec"], start=1)}
DATE_RES = [
    re.compile(r"(\d{1,2})[./-](\d{1,2})[./-](\d{4})"),
    re.compile(r"(\d{1,2})(?:st|nd|rd|th)?\s+([A-Za-z]{3,9})\.?,?\s+(\d{4})"),
    re.compile(r"([A-Za-z]{3,9})\.?\s+(\d{1,2})(?:st|nd|rd|th)?,?\s+(\d{4})"),
]
LAST_DATE_RE = re.compile(
    r"last\s*date|closing\s*date|end\s*date|apply\s*(?:before|by|till|upto|up\s*to)|"
    r"अंतिम\s*तिथि|अन्तिम\s*तिथि", re.I)


def norm(text):
    return re.sub(r"\s+", " ", text or "").strip()


def parse_date(s):
    """Return the date that appears first in s (or None)."""
    found = []
    for i, rx in enumerate(DATE_RES):
        m = rx.search(s)
        if m:
            found.append((m.start(), i, m))
    for _, i, m in sorted(found, key=lambda x: x[0]):
        try:
            if i == 0:
                d, mo, y = int(m.group(1)), int(m.group(2)), int(m.group(3))
            elif i == 1:
                d, mo, y = int(m.group(1)), MONTHS.get(m.group(2)[:3].lower()), int(m.group(3))
            else:
                mo, d, y = MONTHS.get(m.group(1)[:3].lower()), int(m.group(2)), int(m.group(3))
            if mo:
                return dt.date(y, mo, d)
        except ValueError:
            pass
    return None


def find_last_date(text):
    """Return the latest plausible date written just after 'last date'."""
    text = re.sub(r"posted\s*on\s*[A-Za-z]{3,9}\.?\s*\d{1,2},?\s*\d{4}", " ", text or "", flags=re.I)
    best = None
    for m in LAST_DATE_RE.finditer(text or ""):
        d = parse_date(text[m.end(): m.end() + 50])
        if d and TODAY - dt.timedelta(days=7) <= d <= TODAY + dt.timedelta(days=365):
            if best is None or d > best:
                best = d
    return best


def years_in(text):
    return [int(y) for y in re.findall(r"\b(20[0-4]\d)\b", text or "")]


def other_subjects(text):
    t = (text or "").lower()
    return [s for s in OTHER_SUBJECTS if re.search(r"\b" + re.escape(s) + r"\b", t)]


class LegacySSLAdapter(requests.adapters.HTTPAdapter):
    """Lets us talk to old government servers (e.g. HPPSC) with outdated TLS."""
    def init_poolmanager(self, *args, **kwargs):
        ctx = ssl.create_default_context()
        ctx.check_hostname = False
        ctx.verify_mode = ssl.CERT_NONE
        ctx.options |= getattr(ssl, "OP_LEGACY_SERVER_CONNECT", 0x4)
        try:
            ctx.set_ciphers("DEFAULT:@SECLEVEL=1")
        except ssl.SSLError:
            pass
        kwargs["ssl_context"] = ctx
        return super().init_poolmanager(*args, **kwargs)


LEGACY = requests.Session()
LEGACY.mount("https://", LegacySSLAdapter())


def fetch(url, stream=False):
    try:
        r = requests.get(url, headers=HEADERS, timeout=40, stream=stream)
    except requests.exceptions.SSLError:
        # Many government sites have broken or outdated certificates.
        r = LEGACY.get(url, headers=HEADERS, timeout=40, stream=stream, verify=False)
    r.raise_for_status()
    return r


def document_text(url):
    """Return (text, readable). Reads PDFs and HTML pages."""
    r = fetch(url, stream=True)
    ctype = r.headers.get("Content-Type", "").lower()
    if "pdf" in ctype or url.lower().split("?")[0].endswith(".pdf"):
        data = b""
        for chunk in r.iter_content(65536):
            data += chunk
            if len(data) > MAX_PDF_BYTES:
                return "", False, True
        if PdfReader is None:
            return "", False, True
        try:
            reader = PdfReader(io.BytesIO(data))
            parts = []
            for page in reader.pages[:40]:
                parts.append(page.extract_text() or "")
            text = norm(" ".join(parts))
        except Exception:
            return "", False, True
        return text, len(text) > 200, True   # scanned PDFs give almost no text
    html = r.content[:3_000_000]
    soup = BeautifulSoup(html, "html.parser")
    for tag in soup(["script", "style", "nav", "header", "footer", "aside", "form"]):
        tag.decompose()
    for tag in soup.find_all(attrs={"class": True}) + soup.find_all(attrs={"id": True}):
        if tag.decomposed if hasattr(tag, "decomposed") else False:
            continue
        label = " ".join(tag.get("class") or []) + " " + (tag.get("id") or "")
        if re.search(r"nav|menu|sidebar|footer|header|breadcrumb|marquee|ticker", label, re.I):
            tag.decompose()
    main_part = soup.find("article") or soup.find("main") or soup
    text = norm(main_part.get_text(" "))
    return text, len(text) > 200, False


def candidate_links(page_url, html):
    soup = BeautifulSoup(html, "html.parser")
    out = {}
    for a in soup.find_all("a", href=True):
        href = a["href"].strip()
        if href.startswith(("javascript:", "mailto:", "tel:", "#")):
            continue
        url = urldefrag(urljoin(page_url, href))[0]
        if not url.startswith("http"):
            continue
        text = norm(a.get_text(" ") + " " + (a.get("title") or ""))
        context = ""
        node = a.parent
        for _ in range(3):              # nearest small container (row / list item)
            if node is None:
                break
            t = norm(node.get_text(" "))
            if len(t) > 350:
                break
            context = t
            node = node.parent
        if len(text) < 4 and not context:
            continue
        combined = norm(text + " | " + context)
        if url not in out or len(combined) > len(out[url]["combined"]):
            out[url] = {"url": url, "text": text or context[:200], "combined": combined}
    return list(out.values())


def first_filter(link):
    """Quick decision from the link text alone. Returns None to skip."""
    c = link["combined"]
    if not POST_RE.search(c):
        return None
    own = link["text"] if len(link["text"]) >= 15 else c
    if SCHOOL_RE.search(own) or NOT_VACANCY_RE.search(own) or NEWS_RE.search(own):
        return None
    if not VACANCY_RE.search(c):
        return None
    ys = years_in(c)
    if ys and max(ys) < (TODAY - dt.timedelta(days=150)).year:
        return None   # clearly an old notice
    return link


SUBJECT_CTX_RE = re.compile(r"subjects?\b|discipline|विषय", re.I)
EXAM_RE = re.compile(
    r"written\s*(exam|examination|test)|screening\s*test|objective[\s-]*type|"
    r"competitive\s*exam|preliminary\s*exam|main\s*exam|recruitment\s*(exam|test)|"
    r"lecturer\s*exam|computer[\s-]*based\s*test|\bCBT\b|लिखित\s*परीक्षा|स्क्रीनिंग\s*परीक्षा", re.I)
INTERVIEW_RE = re.compile(r"interview|walk[\s-]*in|viva|साक्षात्कार", re.I)


def english_near_post(text):
    """True if 'English' sits near the post name or a subject list (not in a menu)."""
    for m in ENGLISH_RE.finditer(text or ""):
        win = text[max(0, m.start() - 300): m.end() + 300]
        if POST_RE.search(win) or SUBJECT_CTX_RE.search(win):
            return True
    return False


def qualification(text):
    """Short summary like "Master's (55%) + NET/SET, or PhD", or None."""
    t = text or ""
    pg = re.search(r"master'?s?\s*degree|post[\s-]*graduat|\bM\.\s?A\.?\b|\bPG\s*degree", t, re.I)
    pct = re.search(r"\b(5[05])\s*(%|per\s*cent)", t, re.I)
    net = re.search(r"\bNET\b|\bSLET\b|\bSET\b|\bJRF\b", t)
    phd = re.search(r"Ph\.?\s?D", t, re.I)
    if not (pg or pct or net or phd):
        return None
    base = "Master's" + (" (" + pct.group(1) + "%)" if pct else "")
    if net and phd:
        return base + " + NET/SET, or PhD"
    if net:
        return base + " + NET/SET"
    if phd:
        return base + " + PhD"
    return base


def selection(text):
    t = text or ""
    exam, interview = bool(EXAM_RE.search(t)), bool(INTERVIEW_RE.search(t))
    if re.search(r"walk[\s-]*in", t, re.I) and not exam:
        return "Interview only (walk-in)"
    if exam and interview:
        return "Written exam + interview"
    if exam:
        return "Written exam"
    if interview:
        return "Interview only"
    return None


def decide(link, budget):
    """Decide whether a link is an English post.
    Returns a dict, None (not English / not wanted) or "retry" (out of time)."""
    c = link["combined"]
    in_title = bool(ENGLISH_RE.search(c))
    others = other_subjects(c)
    if not in_title and others and not MANY_SUBJECTS_RE.search(c):
        return None   # a specific other subject, e.g. "Assistant Professor (Chemistry)"
    info = {"english": "yes" if in_title else "unknown",
            "multi": bool(others) or bool(MANY_SUBJECTS_RE.search(c)),
            "doc_text": "", "pdf": False}
    if budget["left"] <= 0:
        return info if in_title else "retry"
    budget["left"] -= 1
    try:
        text, readable, is_pdf = document_text(link["url"])
    except Exception:
        text, readable, is_pdf = "", False, False
    info["doc_text"], info["pdf"] = text[:200000], is_pdf
    if in_title:
        if len(other_subjects(text)) >= 2:
            info["multi"] = True
        return info
    if not readable:
        return info                    # scanned PDF or unreachable: English unknown
    if english_near_post(text):
        info["english"] = "likely"
        info["multi"] = True
        return info
    return None                        # readable notice with no English post


def load(name, default):
    try:
        with open(os.path.join(DATA, name), encoding="utf-8") as f:
            return json.load(f)
    except Exception:
        return default


def save(name, obj):
    os.makedirs(DATA, exist_ok=True)
    with open(os.path.join(DATA, name), "w", encoding="utf-8") as f:
        json.dump(obj, f, ensure_ascii=False, indent=1)


def main():
    with open(os.path.join(ROOT, "sources.json"), encoding="utf-8") as f:
        sources = json.load(f)
    old = load("vacancies.json", {"posts": []})
    posts = {}
    for p in old.get("posts", []):     # re-apply today's filters to old entries
        if first_filter({"text": p["title"], "combined": p["title"]}):
            posts[p["id"]] = p
    cache = load("link_cache.json", {})       # url -> "skip" | "post"
    budget = {"left": MAX_DETAIL_FETCHES}
    health = []

    phone_sources = [{"name": s["name"], "urls": s["urls"]}
                     for s in sources if s.get("where") in ("phone", "both")]
    for src in sources:
        if src.get("where") == "phone":
            continue                   # these sites block GitHub; the app checks them
        h = {"source": src["name"], "ok": True, "links": 0, "matches": 0, "error": ""}
        for page in src["urls"]:
            try:
                r = fetch(page)
                links = candidate_links(r.url, r.content)
            except Exception as e:
                h["ok"] = False
                h["error"] = type(e).__name__ + ": " + str(e)[:150]
                continue
            h["links"] += len(links)
            for link in links:
                if not first_filter(link):
                    continue
                pid = hashlib.sha1(link["url"].encode()).hexdigest()[:12]
                if pid in posts:
                    h["matches"] += 1
                    continue
                if cache.get(link["url"]) == "skip":
                    continue
                info = decide(link, budget)
                if info == "retry":
                    continue           # out of budget; try again next run
                if info is None:
                    cache[link["url"]] = "skip"
                    continue
                cache[link["url"]] = "post"
                text_for_type = link["combined"] + " " + info["doc_text"][:3000]
                details = link["combined"] + " " + info["doc_text"]
                last = find_last_date(link["text"])
                if not last and info["pdf"]:   # web pages carry unrelated dates
                    last = find_last_date(info["doc_text"])
                posts[pid] = {
                    "id": pid,
                    "title": link["text"][:220],
                    "source": src["name"],
                    "url": link["url"],
                    "type": "contractual" if CONTRACT_RE.search(text_for_type) else "permanent",
                    "english": info["english"],
                    "multi_subject": bool(info["multi"]),
                    "subject_unconfirmed": info["english"] == "unknown",
                    "qualification": qualification(details),
                    "selection": selection(details),
                    "last_date": last.isoformat() if last else None,
                    "first_seen": TODAY.isoformat(),
                }
                h["matches"] += 1
        health.append(h)
        print(f"{'OK ' if h['ok'] else 'ERR'} {src['name']}: {h['links']} links, "
              f"{h['matches']} matches {h['error']}", flush=True)

    # Drop old posts unless their last date is still ahead.
    cutoff = TODAY - dt.timedelta(days=KEEP_DAYS)
    kept = []
    for p in posts.values():
        seen = dt.date.fromisoformat(p["first_seen"])
        last = dt.date.fromisoformat(p["last_date"]) if p.get("last_date") else None
        if seen >= cutoff or (last and last >= TODAY):
            kept.append(p)
    kept.sort(key=lambda p: (p["first_seen"], p["title"]), reverse=True)

    now = dt.datetime.now(IST).replace(microsecond=0).isoformat()
    status = {h["source"]: h["ok"] for h in health}
    all_sources = [{"name": s["name"], "url": s["urls"][0], "where": s.get("where", "server"),
                    "ok": status.get(s["name"])} for s in sources]
    save("vacancies.json", {"updated": now, "posts": kept, "phone_sources": phone_sources,
                            "all_sources": all_sources})
    save("health.json", {"checked": now, "sources": health})
    if len(cache) > 20000:      # keep the cache file small
        cache = dict(list(cache.items())[-15000:])
    save("link_cache.json", cache)
    print(f"Done: {len(kept)} posts listed.")


if __name__ == "__main__":
    sys.exit(main())
