import html as html_lib
import base64
import hashlib
import hmac
import ipaddress
import json
import os
import re
import shutil
import socket
import subprocess
import tempfile
import threading
import time
import uuid
from pathlib import Path
from typing import Dict, List, Optional, Tuple
from urllib.parse import quote, urlparse
from urllib.request import Request as UrlRequest, urlopen

from fastapi import Depends, FastAPI, Header, HTTPException
from fastapi.responses import FileResponse
from pydantic import BaseModel, Field

app = FastAPI(title="BaixaJá Server", version="1.0.0")

def _env_int(name: str, default: int) -> int:
    raw = os.environ.get(name, "").strip()
    if not raw:
        return default
    try:
        return int(raw)
    except ValueError:
        return default


API_KEY = os.environ.get("API_KEY", "").strip()
MAX_CONCURRENT_DOWNLOADS = max(1, min(4, _env_int("MAX_CONCURRENT_DOWNLOADS", 2)))
JOB_TTL_SECONDS = max(300, _env_int("JOB_TTL_SECONDS", 1200))
JOBS_ROOT = Path(tempfile.gettempdir()) / "baixaja_jobs"
CACHE_ROOT = Path(tempfile.gettempdir()) / "baixaja_info_cache"
JOBS_ROOT.mkdir(parents=True, exist_ok=True)
CACHE_ROOT.mkdir(parents=True, exist_ok=True)

SPEED_REGEX = re.compile(r"at\s+([0-9.]+[KMGTP]?i?B/s)", re.IGNORECASE)
PROGRESS_REGEX = re.compile(r"\[download\]\s+([0-9]+(?:\.[0-9]+)?)%")
ETA_REGEX = re.compile(r"ETA\s+(?:(\d+):)?(\d{1,2}):(\d{2})", re.IGNORECASE)

download_semaphore = threading.Semaphore(MAX_CONCURRENT_DOWNLOADS)
youtube_lock = threading.Lock()
last_youtube_hit_ts = 0.0
jobs_lock = threading.Lock()
jobs: Dict[str, dict] = {}
processes: Dict[str, subprocess.Popen] = {}


class AnalyzeRequest(BaseModel):
    url: str = Field(..., min_length=4, max_length=2048)
    cookies_text: Optional[str] = Field(default=None, max_length=500_000)


class DownloadRequest(BaseModel):
    url: str = Field(..., min_length=4, max_length=2048)
    format_selector: str = Field(default="bestvideo+bestaudio/best", max_length=512)
    is_audio_only: bool = False
    title: str = Field(default="", max_length=256)
    cookies_text: Optional[str] = Field(default=None, max_length=500_000)


def verify_api_key(x_api_key: Optional[str] = Header(default=None)) -> None:
    if not API_KEY:
        return
    if not x_api_key or not hmac.compare_digest(x_api_key.strip(), API_KEY):
        raise HTTPException(status_code=401, detail="API key inválida ou ausente.")


def validate_public_url(raw_url: str) -> str:
    url = raw_url.strip()
    parsed = urlparse(url)
    if parsed.scheme not in ("http", "https") or not parsed.hostname:
        raise HTTPException(status_code=400, detail="URL inválida. Use http:// ou https://")
    host = parsed.hostname.lower()
    if host in ("localhost", "localhost.localdomain"):
        raise HTTPException(status_code=400, detail="Host não permitido.")
    try:
        infos = socket.getaddrinfo(host, None)
        for info in infos:
            ip = ipaddress.ip_address(info[4][0])
            if (
                ip.is_private
                or ip.is_loopback
                or ip.is_link_local
                or ip.is_reserved
                or ip.is_multicast
            ):
                raise HTTPException(status_code=400, detail="Endereço de rede não permitido.")
    except HTTPException:
        raise
    except OSError:
        # Let yt-dlp surface clear DNS errors if hostname cannot resolve right now.
        pass
    return url


def is_youtube_url(url: str) -> bool:
    lower = url.lower()
    return "youtube.com" in lower or "youtu.be/" in lower


def is_dedicated_playlist_url(url: str) -> bool:
    lower = url.lower()
    if "/playlist" in lower:
        return True
    has_list = "list=" in lower
    has_video = ("v=" in lower) or ("youtu.be/" in lower) or ("/shorts/" in lower)
    return has_list and not has_video


_SOCIAL_WEB_UA = (
    "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 "
    "(KHTML, like Gecko) Chrome/133.0.0.0 Safari/537.36"
)
_TG_PUBLIC_RE = re.compile(r"^/(?:s/)?([a-zA-Z0-9_]{3,})(?:/\d+)?/(\d+)/?$")
_VIDEO_SRC_RE = re.compile(r'<video\b[^>]*\bsrc=["\']([^"\']+)["\']', re.IGNORECASE)
_SOURCE_SRC_RE = re.compile(r'<source\b[^>]*\bsrc=["\']([^"\']+)["\']', re.IGNORECASE)
_TG_OWNER_RE = re.compile(
    r'class=["\'][^"\']*tgme_widget_message_owner_name[^"\']*["\'][^>]*>([\s\S]*?)</a>',
    re.IGNORECASE,
)
_TG_TEXT_RE = re.compile(
    r'class=["\'][^"\']*tgme_widget_message_text[^"\']*["\'][^>]*>([\s\S]*?)</div>',
    re.IGNORECASE,
)
_TG_THUMB_RE = re.compile(
    r'tgme_widget_message_video_thumb[^>]*style=["\'][^"\']*background-image:url\(["\']?([^"\')]+)["\']?\)',
    re.IGNORECASE,
)
_TG_OG_IMG_RE = re.compile(
    r'<meta[^>]*property=["\']og:image["\'][^>]*content=["\']([^"\']+)["\']',
    re.IGNORECASE,
)
_TG_DUR_RE = re.compile(
    r'class=["\'][^"\']*message_video_duration[^"\']*["\'][^>]*>\s*([0-9:]+)\s*</',
    re.IGNORECASE,
)


def _is_tiktok_url(url: str) -> bool:
    host = (urlparse(url).hostname or "").lower().removeprefix("www.").removeprefix("m.")
    return (
        host == "tiktok.com"
        or host.endswith(".tiktok.com")
        or host in ("vm.tiktok.com", "vt.tiktok.com")
    )


def _parse_telegram_post_ref(url: str) -> Optional[Tuple[str, str]]:
    parsed = urlparse(url.strip())
    host = (parsed.hostname or "").lower().removeprefix("www.")
    if host not in ("t.me", "telegram.me", "telegram.org"):
        return None
    path = parsed.path or ""
    if path.startswith(("/c/", "/+", "/joinchat/")):
        return None
    m = _TG_PUBLIC_RE.match(path)
    if not m:
        return None
    channel, post_id = m.group(1), m.group(2)
    if channel.lower() in ("c", "s"):
        return None
    return channel, post_id


def _http_get_text(url: str, referer: str, accept: str = "text/html,*/*;q=0.8", timeout: int = 10) -> str:
    req = UrlRequest(
        url,
        headers={
            "User-Agent": _SOCIAL_WEB_UA,
            "Accept": accept,
            "Referer": referer,
            "Accept-Language": "pt-BR,pt;q=0.9,en-US;q=0.8,en;q=0.7",
        },
    )
    with urlopen(req, timeout=timeout) as resp:
        return resp.read().decode("utf-8", errors="replace")


def _strip_tg_html(raw: str) -> str:
    no_br = re.sub(r"<br\s*/?>", " ", raw, flags=re.IGNORECASE)
    no_tags = re.sub(r"<[^>]+>", "", no_br)
    return html_lib.unescape(no_tags)


def _parse_duration_sec(text: str) -> float:
    parts = [int(p) for p in text.strip().split(":") if p.isdigit()]
    if len(parts) == 2:
        return float(parts[0] * 60 + parts[1])
    if len(parts) == 3:
        return float(parts[0] * 3600 + parts[1] * 60 + parts[2])
    return 0.0


def _parse_telegram_embed_html(requested_url: str, channel: str, post_id: str, html_text: str) -> Optional[str]:
    candidates: List[str] = []
    for regex in (_VIDEO_SRC_RE, _SOURCE_SRC_RE):
        for m in regex.finditer(html_text):
            u = html_lib.unescape(m.group(1).strip())
            if u.startswith(("http://", "https://")) and u not in candidates:
                candidates.append(u)
    if not candidates:
        return None
    candidates.sort(key=lambda u: (3 if "telesco.pe" in u.lower() else (2 if ".mp4" in u.lower() else 1)), reverse=True)
    owner_m = _TG_OWNER_RE.search(html_text)
    owner = _strip_tg_html(owner_m.group(1)).strip() if owner_m else ""
    owner = owner or channel
    text_m = _TG_TEXT_RE.search(html_text)
    caption = re.sub(r"\s+", " ", _strip_tg_html(text_m.group(1))).strip()[:100] if text_m else ""
    caption = caption or f"Vídeo de {owner} #{post_id}"
    thumb_m = _TG_THUMB_RE.search(html_text) or _TG_OG_IMG_RE.search(html_text)
    thumb = html_lib.unescape(thumb_m.group(1).strip()) if thumb_m else ""
    dur_m = _TG_DUR_RE.search(html_text)
    duration = _parse_duration_sec(dur_m.group(1)) if dur_m else 0.0
    headers = {"User-Agent": _SOCIAL_WEB_UA, "Referer": "https://t.me/"}
    formats = [
        {
            "format_id": "tg_video" if i == 0 else f"tg_video_{i}",
            "format_note": "Telegram MP4",
            "ext": "mp4",
            "protocol": "https",
            "vcodec": "h264",
            "acodec": "aac",
            "url": v_url,
            "http_headers": headers,
        }
        for i, v_url in enumerate(candidates)
    ]
    payload = {
        "id": f"{channel}_{post_id}",
        "title": caption,
        "uploader": owner,
        "channel": owner,
        "extractor": "Telegram",
        "extractor_key": "Telegram",
        "webpage_url": requested_url,
        "duration": duration,
        "formats": formats,
    }
    if thumb.startswith("http"):
        payload["thumbnail"] = thumb
    return json.dumps(payload, ensure_ascii=False)


def _fetch_telegram_public_json(url: str) -> Optional[str]:
    ref = _parse_telegram_post_ref(url)
    if not ref:
        return None
    channel, post_id = ref
    for target in (
        f"https://t.me/{channel}/{post_id}?embed=1&mode=tme",
        f"https://t.me/s/{channel}/{post_id}",
    ):
        try:
            body = _http_get_text(target, referer="https://t.me/", timeout=10)
        except Exception:
            continue
        snippet = body
        if "/s/" in target:
            marker = f'data-post="{channel}/{post_id}"'
            idx = body.lower().find(marker.lower())
            if idx >= 0:
                nxt = body.lower().find('data-post="', idx + len(marker))
                snippet = body[idx:nxt] if nxt > idx else body[idx:]
        parsed = _parse_telegram_embed_html(url, channel, post_id, snippet)
        if parsed:
            return parsed
    return None


def _fetch_tikwm_json(url: str) -> Optional[str]:
    try:
        api_url = f"https://www.tikwm.com/api/?url={quote(url, safe='')}&hd=1"
        body = _http_get_text(api_url, referer="https://www.tikwm.com/", accept="application/json", timeout=10)
        root = json.loads(body)
        if root.get("code") != 0:
            return None
        data = root.get("data") or {}
    except Exception:
        return None

    def abs_u(raw: str) -> str:
        raw = (raw or "").strip()
        if raw.startswith(("http://", "https://")):
            return raw
        if raw.startswith("/"):
            return f"https://www.tikwm.com{raw}"
        return ""

    headers = {"User-Agent": _SOCIAL_WEB_UA, "Referer": "https://www.tikwm.com/"}
    formats: List[dict] = []
    hd_u = abs_u(str(data.get("hdplay") or ""))
    play_u = abs_u(str(data.get("play") or ""))
    wm_u = abs_u(str(data.get("wmplay") or ""))
    music_u = abs_u(str(data.get("music") or ""))

    hd_size = int(data.get("hd_size") or 0)
    sd_size = int(data.get("size") or 0)
    wm_size = int(data.get("wm_size") or 0)
    same_hd_sd = hd_size > 0 and sd_size > 0 and hd_size == sd_size

    if hd_u and hd_u != play_u and not same_hd_sd:
        fmt = {
            "format_id": "hd",
            "format_note": "HD sem marca",
            "ext": "mp4",
            "protocol": "https",
            "vcodec": "h264",
            "acodec": "aac",
            "url": hd_u,
            "http_headers": headers,
        }
        if hd_size > 0:
            fmt["filesize"] = hd_size
        formats.append(fmt)
    if play_u:
        fmt = {
            "format_id": "sd",
            "format_note": "Padrão sem marca",
            "ext": "mp4",
            "protocol": "https",
            "vcodec": "h264",
            "acodec": "aac",
            "url": play_u,
            "http_headers": headers,
        }
        if sd_size > 0:
            fmt["filesize"] = sd_size
        formats.append(fmt)
    elif hd_u and not formats:
        fmt = {
            "format_id": "hd",
            "format_note": "HD sem marca",
            "ext": "mp4",
            "protocol": "https",
            "vcodec": "h264",
            "acodec": "aac",
            "url": hd_u,
            "http_headers": headers,
        }
        if hd_size > 0:
            fmt["filesize"] = hd_size
        formats.append(fmt)
    if wm_u and wm_u != play_u and wm_u != hd_u:
        fmt = {
            "format_id": "wm",
            "format_note": "Com marca d'água",
            "ext": "mp4",
            "protocol": "https",
            "vcodec": "h264",
            "acodec": "aac",
            "url": wm_u,
            "http_headers": headers,
        }
        if wm_size > 0:
            fmt["filesize"] = wm_size
        formats.append(fmt)
    if music_u:
        formats.append({
            "format_id": "music",
            "format_note": "Áudio original",
            "ext": "mp3",
            "protocol": "https",
            "vcodec": "none",
            "acodec": "mp3",
            "url": music_u,
            "http_headers": headers,
        })
    if not formats:
        return None
    author_obj = data.get("author") or {}
    author = (author_obj.get("nickname") or author_obj.get("unique_id") or "TikTok").strip()
    title = (data.get("title") or "").strip()[:120] or f"Vídeo do TikTok - {author}"
    thumb = abs_u(str(data.get("origin_cover") or data.get("cover") or ""))
    payload = {
        "id": str(data.get("id") or f"tiktok_{int(time.time())}"),
        "title": title,
        "uploader": author,
        "channel": author,
        "extractor": "TikTok",
        "extractor_key": "TikTok",
        "webpage_url": url,
        "duration": max(0.0, float(data.get("duration") or 0.0)),
        "formats": formats,
    }
    if thumb:
        payload["thumbnail"] = thumb
    return json.dumps(payload, ensure_ascii=False)


def sanitize_filename(raw: str) -> str:
    cleaned = re.sub(r'[\\/:*?"<>|\n\r]+', "_", (raw or "").strip())
    cleaned = re.sub(r"\s+", " ", cleaned).strip(" .")
    return (cleaned[:90] or f"video_{int(time.time())}")


def _get_env_cookies_text() -> Optional[str]:
    b64 = os.environ.get("YOUTUBE_COOKIES_B64", "").strip()
    if not b64:
        return None
    try:
        return base64.b64decode(b64).decode("utf-8", errors="ignore").strip() or None
    except Exception:
        return None


def _write_temp_cookies(cookies_text: Optional[str], work_dir: Path) -> Optional[Path]:
    content = (cookies_text or "").strip() or _get_env_cookies_text()
    if not content:
        return None
    path = work_dir / "cookies.txt"
    path.write_text(content, encoding="utf-8")
    return path


def _cache_key(url: str) -> str:
    return hashlib.sha256(url.strip().encode("utf-8")).hexdigest()[:24]


def _save_info_cache(url: str, raw_json: str, client_args: Optional[str]) -> None:
    try:
        key = _cache_key(url)
        (CACHE_ROOT / f"{key}.json").write_text(raw_json, encoding="utf-8")
        meta_path = CACHE_ROOT / f"{key}.client"
        if client_args:
            meta_path.write_text(client_args, encoding="utf-8")
        elif meta_path.exists():
            meta_path.unlink()
    except Exception:
        pass


def _load_info_cache(url: str) -> Optional[Tuple[Path, Optional[str]]]:
    key = _cache_key(url)
    json_path = CACHE_ROOT / f"{key}.json"
    if not json_path.exists():
        return None
    if (time.time() - json_path.stat().st_mtime) > 1800:
        json_path.unlink(missing_ok=True)
        (CACHE_ROOT / f"{key}.client").unlink(missing_ok=True)
        return None
    client_path = CACHE_ROOT / f"{key}.client"
    client_args = client_path.read_text(encoding="utf-8").strip() if client_path.exists() else None
    return json_path, (client_args or None)


_YT_WINNER_TTL_SECONDS = 900.0
_yt_winner_lock = threading.Lock()
_last_winning_yt_client: Optional[Tuple[Optional[str], bool, float]] = None


def _record_winning_yt_client(extractor_args: Optional[str], use_cookies: bool) -> None:
    global _last_winning_yt_client
    with _yt_winner_lock:
        _last_winning_yt_client = (extractor_args, use_cookies, time.monotonic())


def _get_winning_yt_client(has_cookies: bool) -> Optional[Tuple[Optional[str], bool]]:
    with _yt_winner_lock:
        entry = _last_winning_yt_client
    if entry is None:
        return None
    ext_args, use_cookies, ts = entry
    if (time.monotonic() - ts) > _YT_WINNER_TTL_SECONDS:
        return None
    if use_cookies and not has_cookies:
        return None
    return (ext_args, use_cookies)


def _youtube_attempt_chain(
    preferred_args: Optional[str],
    has_cookies: bool,
) -> List[Tuple[Optional[str], bool]]:
    chain: List[Tuple[Optional[str], bool]] = []
    if preferred_args:
        chain.append((preferred_args, False))
    winning = _get_winning_yt_client(has_cookies)
    if winning is not None:
        chain.append(winning)
    chain.append(("youtube:player_client=android_vr", False))
    if has_cookies:
        chain.append(("youtube:player_client=web_safari,mweb,web", True))
    chain.extend([
        (None, False),
        ("youtube:player_client=ios", False),
        ("youtube:player_client=tv_embedded", False),
    ])
    if has_cookies:
        chain.append((None, True))
    chain.append(("youtube:player_client=android_sdkless", False))
    seen = set()
    unique: List[Tuple[Optional[str], bool]] = []
    for item in chain:
        if item not in seen:
            seen.add(item)
            unique.append(item)
    return unique


def _parse_extractor_args(raw: Optional[str]) -> dict:
    if not raw or ":" not in raw:
        return {}
    parsed: dict = {}
    ie_key, kv_part = raw.split(":", 1)
    ie_key = ie_key.strip().lower()
    if not ie_key:
        return {}
    ie_map = parsed.setdefault(ie_key, {})
    for assignment in kv_part.split(";"):
        if "=" not in assignment:
            continue
        key, val = assignment.split("=", 1)
        clean_key = key.strip().lower()
        if not clean_key:
            continue
        ie_map[clean_key] = [v.strip() for v in val.split(",") if v.strip()]
    return parsed


class _SilentYtDlpLogger:
    def debug(self, msg: str) -> None:
        pass

    def info(self, msg: str) -> None:
        pass

    def warning(self, msg: str) -> None:
        pass

    def error(self, msg: str) -> None:
        pass


def _extract_info_in_memory(
    url: str,
    extractor_args: Optional[str],
    cookie_path: Optional[Path],
    is_playlist: bool,
    timeout_s: int,
) -> Tuple[Optional[str], str, bool]:
    """
    Runs yt_dlp.YoutubeDL in-memory inside a daemon thread to avoid ~1-3s Python/yt-dlp
    subprocess startup per attempt. Returns (raw_json_or_none, error_text, fallback_to_cli).
    """
    try:
        import yt_dlp  # type: ignore
    except Exception:
        return None, "", True

    attempt_cookie: Optional[Path] = None
    if cookie_path and cookie_path.exists():
        try:
            fd, tmp_name = tempfile.mkstemp(prefix="ytc_", suffix=".txt")
            os.close(fd)
            attempt_cookie = Path(tmp_name)
            shutil.copyfile(cookie_path, attempt_cookie)
        except Exception:
            attempt_cookie = None

    ydl_opts: dict = {
        "skip_download": True,
        "quiet": True,
        "no_warnings": True,
        "noprogress": True,
        "logger": _SilentYtDlpLogger(),
        "remote_components": ["ejs:github"],
        "socket_timeout": 10,
        "retries": 1,
        "extractor_retries": 1,
        "extract_flat": "in_playlist" if is_playlist else False,
        "noplaylist": not is_playlist,
    }
    if extractor_args:
        parsed_args = _parse_extractor_args(extractor_args)
        if parsed_args:
            ydl_opts["extractor_args"] = parsed_args
    if attempt_cookie is not None:
        ydl_opts["cookiefile"] = str(attempt_cookie)

    result_box: dict = {"raw_json": None, "error": "", "fallback": False}

    def _worker() -> None:
        try:
            with yt_dlp.YoutubeDL(ydl_opts) as ydl:
                try:
                    info = ydl.extract_info(url, download=False)
                except Exception as exc:
                    result_box["error"] = str(exc) or "Falha ao analisar link."
                    return
                if info is None:
                    result_box["error"] = "Falha ao analisar link."
                    return
                sanitized = ydl.sanitize_info(info)
                result_box["raw_json"] = json.dumps(sanitized, ensure_ascii=False, default=str)
        except Exception as exc:
            # Unexpected init/option incompatibility (e.g., remote_components type): fall back cleanly to CLI.
            result_box["error"] = str(exc) or "Falha ao analisar link."
            result_box["fallback"] = True
        finally:
            if attempt_cookie is not None:
                attempt_cookie.unlink(missing_ok=True)

    worker = threading.Thread(target=_worker, daemon=True)
    worker.start()
    worker.join(timeout=timeout_s)
    if worker.is_alive():
        return None, "Tempo esgotado ao consultar o vídeo.", False
    return result_box["raw_json"], result_box["error"], bool(result_box["fallback"])


def _is_non_retryable(error_text: str) -> bool:
    lower = (error_text or "").lower()
    return any(
        token in lower
        for token in (
            "drm",
            "widevine",
            "fairplay",
            "members-only",
            "join this channel",
            "in your country",
            "geo-restricted",
            "video unavailable",
            "has been removed",
            "does not exist",
        )
    )


def _distinct_video_heights(raw_json_str: str) -> List[int]:
    try:
        obj = json.loads(raw_json_str)
    except Exception:
        return []
    if obj.get("_type") == "playlist":
        return []
    heights = set()
    for fmt in obj.get("formats") or []:
        if not isinstance(fmt, dict):
            continue
        vcodec = str(fmt.get("vcodec") or "none").strip().lower()
        h = fmt.get("height")
        if vcodec not in ("", "none", "null") and isinstance(h, (int, float)) and int(h) > 0:
            heights.add(int(h))
    return sorted(heights)


def _parse_eta_seconds(line: str) -> int:
    match = ETA_REGEX.search(line)
    if not match:
        return -1
    hours = int(match.group(1) or 0)
    minutes = int(match.group(2) or 0)
    seconds = int(match.group(3) or 0)
    return hours * 3600 + minutes * 60 + seconds


_cached_yt_dlp_version: Optional[str] = None
_cached_has_ffmpeg: Optional[bool] = None


def _get_yt_dlp_version() -> str:
    global _cached_yt_dlp_version
    if _cached_yt_dlp_version is None:
        try:
            import yt_dlp.version  # type: ignore
            _cached_yt_dlp_version = str(getattr(yt_dlp.version, "__version__", "")).strip() or "yt-dlp"
        except Exception:
            try:
                out = subprocess.check_output(["yt-dlp", "--version"], text=True, timeout=10)
                _cached_yt_dlp_version = out.strip() or "yt-dlp"
            except Exception:
                _cached_yt_dlp_version = "unknown"
    return _cached_yt_dlp_version


def _has_ffmpeg() -> bool:
    global _cached_has_ffmpeg
    if _cached_has_ffmpeg is None:
        _cached_has_ffmpeg = shutil.which("ffmpeg") is not None
    return _cached_has_ffmpeg


def _cleanup_expired_jobs() -> None:
    while True:
        time.sleep(120)
        now = time.time()
        expired_ids: List[str] = []
        with jobs_lock:
            for jid, data in list(jobs.items()):
                if now - data.get("updated_at", now) > JOB_TTL_SECONDS:
                    expired_ids.append(jid)
            for jid in expired_ids:
                jobs.pop(jid, None)
                proc = processes.pop(jid, None)
                if proc and proc.poll() is None:
                    proc.terminate()
        for jid in expired_ids:
            shutil.rmtree(JOBS_ROOT / jid, ignore_errors=True)
        for p in CACHE_ROOT.glob("*"):
            try:
                if now - p.stat().st_mtime > 2400:
                    p.unlink(missing_ok=True)
            except Exception:
                pass


threading.Thread(target=_cleanup_expired_jobs, daemon=True).start()


@app.api_route("/", methods=["GET", "HEAD"])
def root():
    return {
        "ok": True,
        "service": "BaixaJá Server",
        "health": "/health",
        "yt_dlp_version": _get_yt_dlp_version(),
        "ffmpeg": _has_ffmpeg(),
        "deno": shutil.which("deno") is not None,
    }


@app.api_route("/health", methods=["GET", "HEAD"])
def health():
    return {
        "ok": True,
        "yt_dlp_version": _get_yt_dlp_version(),
        "ffmpeg": _has_ffmpeg(),
        "deno": shutil.which("deno") is not None,
        "auth_required": bool(API_KEY),
    }


@app.post("/analyze", dependencies=[Depends(verify_api_key)])
def analyze(req: AnalyzeRequest):
    url = validate_public_url(req.url)
    work_dir = Path(tempfile.mkdtemp(prefix="analyze_", dir=str(CACHE_ROOT)))
    try:
        cookie_path = _write_temp_cookies(req.cookies_text, work_dir)
        is_yt = is_youtube_url(url)
        is_playlist = is_dedicated_playlist_url(url)
        is_tg_public = _parse_telegram_post_ref(url) is not None
        is_tiktok = _is_tiktok_url(url)

        if is_tg_public:
            tg_json = _fetch_telegram_public_json(url)
            if tg_json:
                _save_info_cache(url, tg_json, None)
                return {"ok": True, "raw_json": tg_json, "client": "telegram_embed"}

        attempts = (
            _youtube_attempt_chain(None, has_cookies=cookie_path is not None)
            if is_yt
            else [(None, cookie_path is not None)]
        )

        last_err = ""
        best_degraded: Optional[Tuple[str, str]] = None
        # Keep total /analyze wall-clock below Render's ~100s HTTP proxy timeout so we return
        # a clean JSON error instead of an upstream 502 Bad Gateway.
        deadline = time.monotonic() + 75.0
        for idx, (extractor_args, use_cookies) in enumerate(attempts):
            remaining = deadline - time.monotonic()
            if remaining <= 4.0:
                if not last_err:
                    last_err = "Tempo limite do servidor atingido ao analisar o vídeo."
                break
            if is_yt:
                with youtube_lock:
                    global last_youtube_hit_ts
                    elapsed = time.time() - last_youtube_hit_ts
                    if elapsed < 0.5:
                        time.sleep(0.5 - elapsed)
                    last_youtube_hit_ts = time.time()
            if idx > 0:
                time.sleep(0.3)

            per_attempt_timeout = max(5, min(16, int(deadline - time.monotonic())))
            raw_out = ""
            err_text = ""
            used_cookie_path = cookie_path if (use_cookies and cookie_path and cookie_path.exists()) else None
            in_mem_json, in_mem_err, fallback_to_cli = _extract_info_in_memory(
                url=url,
                extractor_args=extractor_args,
                cookie_path=used_cookie_path,
                is_playlist=is_playlist,
                timeout_s=per_attempt_timeout,
            )
            if not fallback_to_cli:
                raw_out = (in_mem_json or "").strip()
                err_text = (in_mem_err or "").strip()
            else:
                cmd = [
                    "yt-dlp",
                    "--dump-single-json",
                    "--skip-download",
                    "--no-warnings",
                    "--remote-components", "ejs:github",
                    "--socket-timeout", "10",
                    "--retries", "1",
                    "--extractor-retries", "1",
                ]
                if is_playlist:
                    cmd.append("--flat-playlist")
                else:
                    cmd.append("--no-playlist")
                if extractor_args:
                    cmd.extend(["--extractor-args", extractor_args])
                if used_cookie_path is not None:
                    cmd.extend(["--cookies", str(used_cookie_path)])
                cmd.append(url)
                try:
                    proc = subprocess.run(
                        cmd,
                        capture_output=True,
                        text=True,
                        timeout=per_attempt_timeout,
                        check=False,
                    )
                    if proc.returncode == 0:
                        raw_out = (proc.stdout or "").strip()
                    else:
                        err_text = (proc.stderr or proc.stdout or "Falha ao analisar link.").strip()
                except subprocess.TimeoutExpired:
                    last_err = "Tempo esgotado ao consultar o vídeo."
                    continue

            if raw_out:
                if is_yt and not is_playlist:
                    heights = _distinct_video_heights(raw_out)
                    if len(heights) <= 1 and (max(heights) if heights else 0) <= 360:
                        if best_degraded is None:
                            best_degraded = (raw_out, extractor_args or "default")
                        continue
                    _record_winning_yt_client(extractor_args, use_cookies)
                try:
                    parsed = json.loads(raw_out)
                    is_pl_obj = parsed.get("_type") == "playlist"
                    if not is_pl_obj:
                        _save_info_cache(url, raw_out, extractor_args)
                except Exception:
                    pass
                return {"ok": True, "raw_json": raw_out, "client": extractor_args or "default"}

            last_err = err_text or "Falha ao analisar link."
            if _is_non_retryable(last_err):
                break

        if best_degraded is not None:
            raw_out, used_client = best_degraded
            _save_info_cache(url, raw_out, None if used_client == "default" else used_client)
            return {"ok": True, "raw_json": raw_out, "client": used_client}

        if is_tiktok:
            tikwm_json = _fetch_tikwm_json(url)
            if tikwm_json:
                _save_info_cache(url, tikwm_json, None)
                return {"ok": True, "raw_json": tikwm_json, "client": "tikwm"}

        raise HTTPException(status_code=502, detail=last_err[:500])
    finally:
        shutil.rmtree(work_dir, ignore_errors=True)


def _update_job(job_id: str, **fields) -> None:
    with jobs_lock:
        if job_id in jobs:
            jobs[job_id].update(fields)
            jobs[job_id]["updated_at"] = time.time()


def _run_download_job(job_id: str, req: DownloadRequest, url: str) -> None:
    job_dir = JOBS_ROOT / job_id
    job_dir.mkdir(parents=True, exist_ok=True)
    cookie_path = _write_temp_cookies(req.cookies_text, job_dir)
    is_yt = is_youtube_url(url)
    has_ffmpeg = _has_ffmpeg()

    with download_semaphore:
        with jobs_lock:
            if jobs.get(job_id, {}).get("cancelled", True):
                shutil.rmtree(job_dir, ignore_errors=True)
                return

        _update_job(job_id, status="downloading", progress=0.0, speed="Iniciando…")

        cached = _load_info_cache(url)
        attempts: List[Tuple[Optional[Path], Optional[str], bool]] = []
        if cached:
            attempts.append((cached[0], cached[1], False))
        if is_yt:
            for ext_args, use_cookies in _youtube_attempt_chain(
                cached[1] if cached else None,
                has_cookies=cookie_path is not None,
            ):
                attempts.append((None, ext_args, use_cookies))
        else:
            attempts.append((None, None, cookie_path is not None))

        output_template = str(job_dir / "%(title).80s [%(id)s].%(ext)s")
        last_error = "Falha ao baixar no servidor."

        saw_403 = False
        saw_format_missing = False
        for info_file, extractor_args, use_cookies in attempts:
            with jobs_lock:
                if jobs.get(job_id, {}).get("cancelled", True):
                    shutil.rmtree(job_dir, ignore_errors=True)
                    return

            cmd = [
                "yt-dlp",
                "--newline",
                "--no-mtime",
                "--no-playlist",
                "--no-warnings",
                "--remote-components", "ejs:github",
                "--socket-timeout", "20",
                "--retries", "3",
                "--fragment-retries", "5",
                "--concurrent-fragments", "1" if saw_403 else "4",
                "--buffer-size", "16K",
                "-o", output_template,
            ]
            if not is_yt and not saw_403:
                cmd.extend(["--http-chunk-size", "10M"])
            if info_file and info_file.exists():
                cmd.extend(["--load-info-json", str(info_file)])
            elif extractor_args:
                cmd.extend(["--extractor-args", extractor_args])

            if req.is_audio_only:
                if has_ffmpeg:
                    cmd.extend([
                        "-f", req.format_selector or "bestaudio/best",
                        "-x",
                        "--audio-format", "mp3",
                        "--audio-quality", "0",
                    ])
                else:
                    cmd.extend(["-f", "bestaudio[ext=m4a]/bestaudio/best"])
            else:
                if has_ffmpeg:
                    selector = (
                        "bestvideo+bestaudio/best"
                        if saw_format_missing
                        else (req.format_selector or "bestvideo+bestaudio/best")
                    )
                    cmd.extend([
                        "-f", selector,
                        "--merge-output-format", "mp4",
                    ])
                else:
                    cmd.extend(["-f", "best[ext=mp4]/best"])

            if use_cookies and cookie_path and cookie_path.exists():
                cmd.extend(["--cookies", str(cookie_path)])

            if not (info_file and info_file.exists()):
                cmd.append(url)

            stderr_tail: List[str] = []
            try:
                proc = subprocess.Popen(
                    cmd,
                    stdout=subprocess.PIPE,
                    stderr=subprocess.STDOUT,
                    text=True,
                    bufsize=1,
                )
                with jobs_lock:
                    processes[job_id] = proc

                assert proc.stdout is not None
                for raw_line in proc.stdout:
                    line = raw_line.strip()
                    if not line:
                        continue
                    pm = PROGRESS_REGEX.search(line)
                    if pm:
                        pct = max(0.0, min(100.0, float(pm.group(1))))
                        sm = SPEED_REGEX.search(line)
                        speed = sm.group(1) if sm else ""
                        eta = _parse_eta_seconds(line)
                        _update_job(
                            job_id,
                            status="downloading",
                            progress=pct,
                            speed=speed,
                            eta_seconds=eta,
                        )
                    elif "[Merger]" in line or "[ExtractAudio]" in line:
                        _update_job(job_id, status="processing", progress=99.0, speed="Processando…")
                    else:
                        stderr_tail.append(line)
                        if len(stderr_tail) > 12:
                            stderr_tail.pop(0)

                ret = proc.wait()
            except Exception as exc:
                last_error = str(exc)
                continue
            finally:
                with jobs_lock:
                    processes.pop(job_id, None)

            with jobs_lock:
                if jobs.get(job_id, {}).get("cancelled", True):
                    shutil.rmtree(job_dir, ignore_errors=True)
                    return

            if ret == 0:
                media_files = [
                    p for p in job_dir.iterdir()
                    if p.is_file()
                    and p.name != "cookies.txt"
                    and not p.name.endswith(".part")
                    and not p.name.endswith(".ytdl")
                ]
                if media_files:
                    best = max(media_files, key=lambda p: p.stat().st_mtime)
                    ext = best.suffix.lstrip(".") or ("mp3" if req.is_audio_only else "mp4")
                    base_title = sanitize_filename(req.title) if req.title.strip() else sanitize_filename(best.stem)
                    display_filename = f"{base_title}.{ext}"
                    if is_yt and not (info_file and info_file.exists()):
                        _record_winning_yt_client(extractor_args, use_cookies)
                    _update_job(
                        job_id,
                        status="ready",
                        progress=100.0,
                        speed="Pronto",
                        eta_seconds=0,
                        filepath=str(best),
                        filename=display_filename,
                        filesize=best.stat().st_size,
                        error="",
                    )
                    return

            full_err_lower = "\n".join(stderr_tail).lower()
            last_error = "\n".join(stderr_tail[-4:]).strip() or f"yt-dlp saiu com código {ret}"
            if (
                "403" in full_err_lower
                or "forbidden" in full_err_lower
                or "requested format" in full_err_lower
                or "format is not available" in full_err_lower
            ):
                saw_403 = ("403" in full_err_lower or "forbidden" in full_err_lower) or saw_403
                saw_format_missing = (
                    "requested format" in full_err_lower or "format is not available" in full_err_lower
                ) or saw_format_missing
                for stale in job_dir.iterdir():
                    if stale.is_file() and (stale.name.endswith(".part") or stale.name.endswith(".ytdl")):
                        stale.unlink(missing_ok=True)
            if _is_non_retryable(full_err_lower):
                break

        _update_job(job_id, status="error", error=last_error[:400], speed="")


@app.post("/download", dependencies=[Depends(verify_api_key)])
def start_download(req: DownloadRequest):
    url = validate_public_url(req.url)
    job_id = uuid.uuid4().hex
    with jobs_lock:
        jobs[job_id] = {
            "job_id": job_id,
            "status": "queued",
            "progress": 0.0,
            "speed": "Na fila do servidor…",
            "eta_seconds": -1,
            "filename": "",
            "filesize": 0,
            "filepath": "",
            "error": "",
            "cancelled": False,
            "updated_at": time.time(),
        }
    t = threading.Thread(target=_run_download_job, args=(job_id, req, url), daemon=True)
    t.start()
    return {"job_id": job_id, "status": "queued"}


@app.get("/download/{job_id}/status", dependencies=[Depends(verify_api_key)])
def download_status(job_id: str):
    with jobs_lock:
        data = jobs.get(job_id)
        if not data:
            raise HTTPException(status_code=404, detail="Job não encontrado ou expirado.")
        return {
            "job_id": data["job_id"],
            "status": data["status"],
            "progress": data["progress"],
            "speed": data["speed"],
            "eta_seconds": data["eta_seconds"],
            "filename": data["filename"],
            "filesize": data["filesize"],
            "error": data["error"],
        }


@app.get("/download/{job_id}/file", dependencies=[Depends(verify_api_key)])
def download_file(job_id: str):
    with jobs_lock:
        data = jobs.get(job_id)
        if not data:
            raise HTTPException(status_code=404, detail="Arquivo não encontrado ou expirado.")
        if data["status"] != "ready" or not data["filepath"]:
            raise HTTPException(status_code=409, detail="Arquivo ainda não está pronto.")
        filepath = Path(data["filepath"])
        filename = data["filename"] or filepath.name
        data["updated_at"] = time.time()

    if not filepath.exists():
        raise HTTPException(status_code=404, detail="Arquivo removido do servidor.")

    return FileResponse(
        path=str(filepath),
        filename=filename,
        media_type="application/octet-stream",
    )


@app.delete("/download/{job_id}", dependencies=[Depends(verify_api_key)])
def cancel_download(job_id: str):
    with jobs_lock:
        data = jobs.get(job_id)
        if data:
            data["cancelled"] = True
        jobs.pop(job_id, None)
        proc = processes.pop(job_id, None)
        if proc and proc.poll() is None:
            proc.terminate()
    shutil.rmtree(JOBS_ROOT / job_id, ignore_errors=True)
    return {"ok": True}
