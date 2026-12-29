"""Pure-Python core logic shared by the SRA Windows Companion app and unit tests.

Mirrors the Android app's formats and rules:
- Proxy profile JSON/URI/line import & export (fully compatible with Android SRA backups)
- Multi-profile Auto Clicker (P1, P2, P3, ..., PN) matcher & Firebase signal parser
- Hot-Reader Arabic/English OTP extraction + RFC-822 raw MIME ("View message source") decoder
- MTOOL utilities: C-USER extractor, LIVE UID parser, and secure password generator
"""

from __future__ import annotations

import base64
import email
import html
import json
import quopri
import re
import secrets
import socket
import string
import urllib.parse
import uuid
from dataclasses import asdict, dataclass, field
from typing import Any, Callable, Dict, List, Optional, Tuple


# ---------------------------------------------------------------------------
# Proxy Profiles & Transfer
# ---------------------------------------------------------------------------

@dataclass
class ProxyProfile:
    id: str
    name: str
    type: str = "SOCKS5"  # "SOCKS5" or "HTTP"
    host: str = ""
    port: int = 1080
    username: str = ""
    password: str = ""
    dnsMode: str = "PROXY"

    @property
    def summary(self) -> str:
        return f"{self.type.upper()}  ·  {self.host}:{self.port}"

    def normalized(self) -> "ProxyProfile":
        ptype = "HTTP" if str(self.type).upper().startswith("HTTP") else "SOCKS5"
        dns = "DIRECT" if str(self.dnsMode).upper() == "DIRECT" else "PROXY"
        return ProxyProfile(
            id=self.id or str(uuid.uuid4()),
            name=(self.name or f"{self.host}:{self.port}").strip(),
            type=ptype,
            host=str(self.host).strip(),
            port=int(self.port),
            username=str(self.username or ""),
            password=str(self.password or ""),
            dnsMode=dns,
        )

    def dedup_key(self) -> Tuple[str, str, int, str, str]:
        return (self.type.upper(), self.host.lower(), int(self.port), self.username, self.password)


def export_profiles_json(profiles: List[ProxyProfile]) -> str:
    bundle = {
        "version": 1,
        "profiles": [asdict(p.normalized()) for p in profiles],
    }
    return json.dumps(bundle, indent=2, ensure_ascii=False)


def export_profiles_uri_lines(profiles: List[ProxyProfile]) -> str:
    lines: List[str] = []
    for raw in profiles:
        p = raw.normalized()
        scheme = "socks5" if p.type == "SOCKS5" else "http"
        auth = ""
        if p.username:
            auth = f"{urllib.parse.quote(p.username, safe='')}:{urllib.parse.quote(p.password, safe='')}@"
        host_part = f"[{p.host}]" if (":" in p.host and not p.host.startswith("[")) else p.host
        fragment = ""
        clean_name = p.name.strip()
        if clean_name and clean_name != f"{p.host}:{p.port}":
            fragment = f"#{urllib.parse.quote(clean_name, safe='')}"
        lines.append(f"{scheme}://{auth}{host_part}:{p.port}{fragment}")
    return "\n".join(lines)


def _profile_from_dict(data: Dict[str, Any], id_gen: Callable[[], str]) -> Optional[ProxyProfile]:
    host = str(data.get("host") or "").strip()
    try:
        port = int(data.get("port", 0))
    except (TypeError, ValueError):
        return None
    if not host or not (1 <= port <= 65535):
        return None
    raw_type = str(data.get("type") or "SOCKS5").upper()
    ptype = "HTTP" if raw_type.startswith("HTTP") else "SOCKS5"
    return ProxyProfile(
        id=str(data.get("id") or id_gen()),
        name=str(data.get("name") or f"{host}:{port}").strip(),
        type=ptype,
        host=host,
        port=port,
        username=str(data.get("username") or ""),
        password=str(data.get("password") or ""),
        dnsMode=str(data.get("dnsMode") or "PROXY"),
    ).normalized()


def _parse_proxy_line(line: str, default_type: str, id_gen: Callable[[], str]) -> Optional[ProxyProfile]:
    s = line.lstrip("\ufeff").strip()
    if not s or s.startswith("#") or s.startswith("//"):
        return None

    # URI format: socks5://user:pass@host:port#Name or http://host:port
    if "://" in s:
        try:
            parsed = urllib.parse.urlsplit(s)
            scheme = parsed.scheme.lower()
            ptype = "HTTP" if scheme.startswith("http") else "SOCKS5"
            host = (parsed.hostname or "").strip()
            port = parsed.port
            if not host or not port or not (1 <= port <= 65535):
                return None
            user = urllib.parse.unquote(parsed.username or "")
            pw = urllib.parse.unquote(parsed.password or "")
            name = urllib.parse.unquote(parsed.fragment or "").strip() or f"{host}:{port}"
            return ProxyProfile(
                id=id_gen(), name=name, type=ptype, host=host, port=port, username=user, password=pw
            ).normalized()
        except ValueError:
            return None

    # Pipe format: type|host|port|user|pass|name
    if "|" in s:
        parts = [p.strip() for p in s.split("|")]
        if len(parts) >= 3:
            first_l = parts[0].lower()
            if first_l in ("socks5", "socks", "http", "https"):
                ptype = "HTTP" if first_l.startswith("http") else "SOCKS5"
                host = parts[1]
                port_str = parts[2]
                user = parts[3] if len(parts) > 3 else ""
                pw = parts[4] if len(parts) > 4 else ""
                name = parts[5] if len(parts) > 5 and parts[5] else f"{host}:{port_str}"
            else:
                ptype = default_type
                host = parts[0]
                port_str = parts[1]
                user = parts[2] if len(parts) > 2 else ""
                pw = parts[3] if len(parts) > 3 else ""
                name = parts[4] if len(parts) > 4 and parts[4] else f"{host}:{port_str}"
            try:
                port = int(port_str)
            except ValueError:
                return None
            if host and 1 <= port <= 65535:
                return ProxyProfile(
                    id=id_gen(), name=name, type=ptype, host=host, port=port, username=user, password=pw
                ).normalized()
            return None

    # user:pass@host:port
    if "@" in s:
        creds, endpoint = s.rsplit("@", 1)
        if ":" not in endpoint:
            return None
        host, port_str = endpoint.rsplit(":", 1)
        host = host.strip("[] ")
        try:
            port = int(port_str.strip())
        except ValueError:
            return None
        if not host or not (1 <= port <= 65535):
            return None
        if ":" in creds:
            user, pw = creds.split(":", 1)
        else:
            user, pw = creds, ""
        return ProxyProfile(
            id=id_gen(), name=f"{host}:{port}", type=default_type, host=host, port=port, username=user, password=pw
        ).normalized()

    # host:port or host:port:user:pass (password may contain ':')
    parts = s.split(":")
    if len(parts) >= 2:
        host = parts[0].strip()
        try:
            port = int(parts[1].strip())
        except ValueError:
            return None
        if not host or not (1 <= port <= 65535):
            return None
        user = parts[2] if len(parts) >= 3 else ""
        pw = ":".join(parts[3:]) if len(parts) >= 4 else ""
        return ProxyProfile(
            id=id_gen(), name=f"{host}:{port}", type=default_type, host=host, port=port, username=user, password=pw
        ).normalized()
    return None


def parse_proxy_import(
    raw_text: str,
    default_type: str = "SOCKS5",
    id_gen: Callable[[], str] = lambda: str(uuid.uuid4()),
) -> List[ProxyProfile]:
    cleaned = raw_text.lstrip("\ufeff").strip()
    if not cleaned:
        return []

    parsed: List[ProxyProfile] = []
    if cleaned.startswith("{") or cleaned.startswith("["):
        try:
            obj = json.loads(cleaned)
            if isinstance(obj, dict) and isinstance(obj.get("profiles"), list):
                items = obj["profiles"]
            elif isinstance(obj, list):
                items = obj
            elif isinstance(obj, dict):
                items = [obj]
            else:
                items = []
            for item in items:
                if isinstance(item, dict):
                    p = _profile_from_dict(item, id_gen)
                    if p is not None:
                        parsed.append(p)
        except json.JSONDecodeError:
            pass

    if not parsed:
        for line in cleaned.splitlines():
            p = _parse_proxy_line(line, default_type, id_gen)
            if p is not None:
                parsed.append(p)

    # Deduplicate inside batch
    seen = set()
    unique: List[ProxyProfile] = []
    for p in parsed:
        key = p.dedup_key()
        if key not in seen:
            seen.add(key)
            unique.append(p)
    return unique


def merge_proxy_profiles(
    existing: List[ProxyProfile],
    incoming: List[ProxyProfile],
    id_gen: Callable[[], str] = lambda: str(uuid.uuid4()),
) -> Tuple[List[ProxyProfile], int, int]:
    merged = list(existing)
    seen_keys = {p.dedup_key() for p in existing}
    used_ids = {p.id for p in existing}
    added = 0
    skipped = 0
    for item in incoming:
        if item.dedup_key() in seen_keys:
            skipped += 1
            continue
        pid = item.id if item.id not in used_ids else id_gen()
        while pid in used_ids:
            pid = id_gen()
        used_ids.add(pid)
        seen_keys.add(item.dedup_key())
        merged.append(ProxyProfile(**{**asdict(item), "id": pid}))
        added += 1
    return merged, added, skipped


def test_proxy_connection(profile: ProxyProfile, timeout_sec: float = 5.0) -> Tuple[bool, str]:
    """Quick TCP reachability + basic SOCKS5/HTTP greeting check."""
    try:
        with socket.create_connection((profile.host, int(profile.port)), timeout=timeout_sec) as sock:
            sock.settimeout(timeout_sec)
            if profile.type.upper() == "SOCKS5":
                greeting = b"\x05\x02\x00\x02" if profile.username else b"\x05\x01\x00"
                sock.sendall(greeting)
                reply = sock.recv(2)
                if len(reply) == 2 and reply[0] == 5 and reply[1] != 0xFF:
                    return True, f"SOCKS5 handshake OK (method {reply[1]})"
                return False, f"Unexpected SOCKS5 reply: {reply.hex()}"
            return True, f"TCP connected to {profile.host}:{profile.port}"
    except Exception as exc:
        return False, str(exc)


# ---------------------------------------------------------------------------
# Auto Clicker Profiles & Firebase Signal Parser
# ---------------------------------------------------------------------------

@dataclass
class ClickTarget:
    id: int
    x: int
    y: int
    delay_ms: int = 300


@dataclass
class AutoClickerProfile:
    id: str
    number: int
    name: str
    targets: List[ClickTarget] = field(default_factory=list)

    @property
    def short_badge(self) -> str:
        return f"P{self.number}"

    @property
    def firebase_node_name(self) -> str:
        return f"auto_clicker_p{self.number}"


def default_clicker_profiles() -> List[AutoClickerProfile]:
    return [
        AutoClickerProfile(id="profile1", number=1, name="Profile 1"),
        AutoClickerProfile(id="profile2", number=2, name="Profile 2"),
        AutoClickerProfile(id="profile3", number=3, name="Profile 3"),
    ]


def _extract_profile_number(compact_lower: str) -> Optional[int]:
    if compact_lower.isdigit():
        return int(compact_lower)
    m = re.match(r"^(?:autoclicker)?(?:start)?(?:click)?(?:profile|prof|p)(\d+)$", compact_lower)
    return int(m.group(1)) if m else None


def _extract_stop_profile_number(compact_lower: str) -> Optional[int]:
    m = re.match(r"^stop(?:autoclicker)?(?:click)?(?:profile|prof|p)(\d+)$", compact_lower)
    return int(m.group(1)) if m else None


def match_clicker_profile(profiles: List[AutoClickerProfile], raw_query: Optional[str]) -> Optional[AutoClickerProfile]:
    if not profiles or not raw_query or not raw_query.strip():
        return None
    cleaned = raw_query.strip().lower()
    compact = re.sub(r"[\s_-]+", "", cleaned)
    for p in profiles:
        if (
            p.id.lower() == cleaned
            or re.sub(r"[\s_-]+", "", p.id.lower()) == compact
            or p.name.lower() == cleaned
            or re.sub(r"[\s_-]+", "", p.name.lower()) == compact
        ):
            return p
    num = _extract_profile_number(compact)
    if num is None:
        num = _extract_stop_profile_number(compact)
    if num is not None:
        for p in profiles:
            if p.number == num:
                return p
    return None


def parse_profile_node_signal(
    profile_key: str,
    raw_value: Any,
) -> Optional[Tuple[str, str, Optional[int]]]:
    """Returns `(command, profile_key, custom_delay_ms)` where command is `'start'` or `'stop'`."""
    clean_key = (profile_key or "").strip()
    if not clean_key:
        return None

    action_raw: Any = None
    delay_raw: Any = None
    if isinstance(raw_value, dict):
        for k in ("action", "command", "status", "state", "running", "enabled"):
            if raw_value.get(k) is not None:
                action_raw = raw_value.get(k)
                break
        delay_raw = raw_value.get("delay") if raw_value.get("delay") is not None else raw_value.get("delay_ms")
    else:
        action_raw = raw_value

    delay_ms: Optional[int] = None
    if isinstance(delay_raw, (int, float)) and not isinstance(delay_raw, bool) and delay_raw > 0:
        delay_ms = int(delay_raw)
    elif isinstance(delay_raw, str) and delay_raw.strip().isdigit():
        val = int(delay_raw.strip())
        if val > 0:
            delay_ms = val

    if isinstance(action_raw, bool):
        return ("start" if action_raw else "stop", clean_key, delay_ms)
    if isinstance(action_raw, (int, float)):
        return ("start" if action_raw > 0 else "stop", clean_key, delay_ms)

    compact = re.sub(r"[\s_-]+", "", str(action_raw or "").strip().lower())
    if compact in ("startclick", "start", "click", "run", "running", "on", "active", "enable", "enabled", "true", "1"):
        return ("start", clean_key, delay_ms)
    if compact in ("stopclick", "stop", "pause", "paused", "off", "disable", "disabled", "false", "0", "idle"):
        return ("stop", clean_key, delay_ms)
    if compact and _extract_profile_number(compact) is not None:
        return ("start", clean_key, delay_ms)
    if compact and _extract_stop_profile_number(compact) is not None:
        return ("stop", clean_key, delay_ms)
    return None


def parse_proxy_signal_value(raw_value: Any) -> Optional[str]:
    if isinstance(raw_value, dict):
        raw_action = raw_value.get("action")
    else:
        raw_action = raw_value
    action = str(raw_action or "").strip().lower()
    if action in ("connect", "on", "start"):
        return "connect"
    if action in ("disconnect", "off", "stop"):
        return "disconnect"
    return None


# ---------------------------------------------------------------------------
# Hot-Reader OTP Extraction (Arabic + English + Raw MIME Source)
# ---------------------------------------------------------------------------

_EASTERN_ARABIC_DIGITS = str.maketrans("٠١٢٣٤٥٦٧٨٩۰۱۲۳۴۵۶۷۸۹", "01234567890123456789")
_ARABIC_DIACRITICS = re.compile(r"[\u0610-\u061A\u064B-\u065F\u0670\u06D6-\u06ED\u0640]")
_ALEF_VARIANTS = re.compile(r"[أإآٱ]")
_BIDI_CHARS = re.compile(r"[\u200B-\u200F\u202A-\u202E\u2066-\u2069\uFEFF]")
_URL_RE = re.compile(r"https?://\S+", re.IGNORECASE)
_PREFIXED_OTP_RE = re.compile(r"\b(?:FB|G|IG|WA|TG)[-\s]?(\d{4,8})\b", re.IGNORECASE)
_HYPHEN_OTP_RE = re.compile(r"(?<![\d\-])(\d{3}-\d{3})(?![\d\-])")

_OTP_KEYWORDS = (
    r"(?:الرمز|رمزك|رمز|الكود|كودك|كود|التاكيد|للتاكيد|لتاكيد|تاكيد|التحقق|للتحقق|تحقق|"
    r"استرداد|استعادة|استعاده|الامان|امان|الدخول|ادخل|المؤقت|مؤقت|تفعيل|الرقم السري|"
    r"اعادة تعيين|كلمة السر|كلمة المرور|"
    r"code|otp|verification|confirmation|security|passcode|pin|verify|confirm|login|mã)"
)
_KW_BEFORE_RE = re.compile(
    rf"{_OTP_KEYWORDS}[^\d]{{0,80}}?(?<![\d/:\-])(\d{{4,8}}|\d{{3}}\s\d{{3}})(?![\d/:\-])(?!\.\d)",
    re.IGNORECASE,
)
_CODE_BEFORE_RE = re.compile(
    rf"(?<![\d/:\-])(?<!\d\.)(\d{{4,8}}|\d{{3}}\s\d{{3}})(?![\d/:\-])(?!\.\d)[^\d]{{0,80}}?{_OTP_KEYWORDS}",
    re.IGNORECASE,
)
_PLAIN_OTP_RE = re.compile(r"(?<![\d/:\-])(?<!\d\.)(\d{4,8})(?![\d/:\-])(?!\.\d)")
_YEAR_RE = re.compile(r"^(?:19\d{2}|20\d{2})$")
_NON_OTP_NUMS = {"94025", "94028", "1601"}


def normalize_for_otp(text: str) -> str:
    s = html.unescape(text or "")
    s = _BIDI_CHARS.sub("", s)
    s = s.translate(_EASTERN_ARABIC_DIGITS)
    s = _ARABIC_DIACRITICS.sub("", s)
    s = _ALEF_VARIANTS.sub("ا", s)
    s = s.replace("ى", "ي").replace("ة", "ه")
    return s


def html_to_plain_text(raw: str) -> str:
    if not raw:
        return ""
    cleaned = re.sub(r"(?is)<(script|style).*?>.*?</\1>", " ", raw)
    cleaned = re.sub(r"(?i)<br\s*/?>", "\n", cleaned)
    cleaned = re.sub(r"(?i)</(?:p|div|tr|li|h[1-6]|td)>", "\n", cleaned)
    cleaned = re.sub(r"<[^>]+>", " ", cleaned)
    cleaned = html.unescape(cleaned)
    cleaned = re.sub(r"[ \t\r\f\v]+", " ", cleaned)
    cleaned = re.sub(r"\n{3,}", "\n\n", cleaned)
    return cleaned.strip()


def extract_plain_text_from_mime_source(raw_mime: str) -> str:
    """Extracts decoded text/plain (preferred) or stripped text/html from raw RFC-822 mail source."""
    if not raw_mime:
        return ""
    try:
        msg = email.message_from_string(raw_mime)
        plain_parts: List[str] = []
        html_parts: List[str] = []
        if msg.is_multipart():
            for part in msg.walk():
                ctype = part.get_content_type().lower()
                if part.get_content_disposition() == "attachment":
                    continue
                payload = part.get_payload(decode=True)
                if payload is None:
                    continue
                charset = part.get_content_charset() or "utf-8"
                try:
                    decoded = payload.decode(charset, errors="replace")
                except LookupError:
                    decoded = payload.decode("utf-8", errors="replace")
                if ctype == "text/plain":
                    plain_parts.append(decoded)
                elif ctype == "text/html":
                    html_parts.append(decoded)
        else:
            payload = msg.get_payload(decode=True)
            if payload is not None:
                charset = msg.get_content_charset() or "utf-8"
                try:
                    decoded = payload.decode(charset, errors="replace")
                except LookupError:
                    decoded = payload.decode("utf-8", errors="replace")
                if msg.get_content_type().lower() == "text/html":
                    html_parts.append(decoded)
                else:
                    plain_parts.append(decoded)
        if plain_parts:
            return "\n\n".join(p.strip() for p in plain_parts if p.strip())
        if html_parts:
            return html_to_plain_text("\n\n".join(html_parts))
    except Exception:
        pass
    # Fallback for partially truncated raw source
    unquoted = quopri.decodestring(raw_mime.encode("utf-8", errors="ignore")).decode("utf-8", errors="replace")
    return html_to_plain_text(unquoted)


def extract_otp_code(raw_text: str) -> str:
    if not raw_text:
        return ""
    if "Content-Type:" in raw_text or "Content-Transfer-Encoding:" in raw_text:
        source_text = extract_plain_text_from_mime_source(raw_text)
    elif "<html" in raw_text.lower() or "<div" in raw_text.lower() or "<table" in raw_text.lower():
        source_text = html_to_plain_text(raw_text)
    else:
        source_text = raw_text

    normalized = _URL_RE.sub(" ", normalize_for_otp(source_text))

    # 1. Prefixed codes (FB-12345, G-123456, etc.)
    m = _PREFIXED_OTP_RE.search(normalized)
    if m:
        return m.group(1)

    # 2. Hyphenated 3-3 codes (123-456)
    m = _HYPHEN_OTP_RE.search(normalized)
    if m:
        return m.group(1).replace("-", "")

    # 3. Keyword-near code (Arabic & English)
    for rx in (_KW_BEFORE_RE, _CODE_BEFORE_RE):
        for match in rx.finditer(normalized):
            digits = re.sub(r"\s+", "", match.group(1))
            if digits not in _NON_OTP_NUMS and not _YEAR_RE.match(digits):
                return digits

    # 4. Standalone 4-8 digits (prefer 5-8 first)
    candidates = [
        m.group(1)
        for m in _PLAIN_OTP_RE.finditer(normalized)
        if m.group(1) not in _NON_OTP_NUMS and not _YEAR_RE.match(m.group(1))
    ]
    for c in candidates:
        if 5 <= len(c) <= 8:
            return c
    for c in candidates:
        if len(c) == 4:
            return c
    return ""


# ---------------------------------------------------------------------------
# MTOOL Utilities
# ---------------------------------------------------------------------------

_C_USER_RE = re.compile(r"c_user=(\d+)")


def extract_c_users(cookie_text: str) -> List[str]:
    result: List[str] = []
    for line in (cookie_text or "").splitlines():
        m = _C_USER_RE.search(line)
        if m:
            result.append(m.group(1))
    return result


def parse_uid_inputs(raw_input: str) -> List[Tuple[str, str]]:
    items: List[Tuple[str, str]] = []
    for line in (raw_input or "").splitlines():
        trimmed = line.strip()
        if not trimmed:
            continue
        m = _C_USER_RE.search(trimmed)
        if m:
            uid = m.group(1)
        else:
            first_pipe = trimmed.split("|", 1)[0].strip()
            uid = first_pipe if first_pipe.isdigit() else trimmed
        if uid.isdigit():
            items.append((uid, trimmed))
    return items


def generate_passwords(
    length: int = 16,
    uppercase: bool = True,
    lowercase: bool = True,
    numbers: bool = True,
    symbols: bool = True,
    quantity: int = 5,
) -> List[str]:
    safe_len = max(4, min(128, int(length)))
    safe_qty = max(1, min(50, int(quantity)))
    pools: List[str] = []
    if uppercase:
        pools.append(string.ascii_uppercase)
    if lowercase:
        pools.append(string.ascii_lowercase)
    if numbers:
        pools.append(string.digits)
    if symbols:
        pools.append("!@#$%^&*")
    if not pools:
        pools.append(string.ascii_lowercase)
    combined = "".join(pools)

    output: List[str] = []
    for _ in range(safe_qty):
        chars: List[str] = []
        if safe_len >= len(pools):
            for pool in pools:
                chars.append(secrets.choice(pool))
        while len(chars) < safe_len:
            chars.append(secrets.choice(combined))
        # Cryptographic Fisher-Yates shuffle
        for i in range(len(chars) - 1, 0, -1):
            j = secrets.randbelow(i + 1)
            chars[i], chars[j] = chars[j], chars[i]
        output.append("".join(chars))
    return output


def normalize_email(raw: str) -> str:
    return (raw or "").strip().lower()


def decode_base64_safely(value: str) -> str:
    padded = value + "=" * (-len(value) % 4)
    return base64.b64decode(padded.encode("ascii")).decode("utf-8", errors="replace")
