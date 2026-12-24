#!/usr/bin/env python3
"""Terms of use and privacy policy, read from the markdown files in content/.

The shipped files are templates: operators adapt content/terms.md and
content/privacy.md (English, shown by default) and their translations
(``<name>.<lang>.md``, e.g. terms.de.md), and decide which version applies.
Bump `termsVersion` in every file whenever the text changes in a binding way,
so users must accept again.
"""

from __future__ import annotations

import html as html_lib
import logging
import os
import re
import time
from functools import lru_cache
from typing import Any

from core import database
from core import tube_rules
from core.config import APP_DIR

logger = logging.getLogger(__name__)
# The documents live in content/ at the repository root, not next to this module.
TERMS_PATH = os.path.join(APP_DIR, "content", "terms.md")
PRIVACY_PATH = os.path.join(APP_DIR, "content", "privacy.md")
_FRONTMATTER_RE = re.compile(r"^---\s*\n(.*?)\n---\s*\n(.*)$", re.DOTALL)


def _parse_frontmatter(raw: str, *, path: str) -> tuple[dict[str, str], str]:
    match = _FRONTMATTER_RE.match(raw)
    if not match:
        raise ValueError(f"File without front matter: {path}")
    meta: dict[str, str] = {}
    for line in match.group(1).splitlines():
        if ":" not in line:
            continue
        key, value = line.split(":", 1)
        meta[key.strip()] = value.strip()
    return meta, match.group(2).strip() + "\n"


def display_lang() -> str:
    """UI language of the current web request ("de", "en", ...); "en" outside a request."""
    try:
        from flask import has_request_context
        from flask_babel import get_locale
    except ImportError:
        return "en"
    if not has_request_context():
        return "en"
    locale = get_locale()
    return str(locale).split("_", 1)[0] if locale else "en"


def _localized_path(path: str, lang: str | None) -> str:
    """Path of the ``lang`` translation, or ``path`` itself (English) if there is none."""
    if not lang:
        return path
    translated = f"{path[: -len('.md')]}.{lang}.md"
    return translated if os.path.isfile(translated) else path


def _load_document(path: str = TERMS_PATH) -> dict[str, Any]:
    with open(path, encoding="utf-8") as fh:
        raw = fh.read()
    meta, body = _parse_frontmatter(raw, path=path)
    version = str(meta.get("termsVersion") or "").strip()
    if not version:
        raise ValueError(f"{path}: termsVersion missing")
    lowered = raw.lower()
    if "[todo:" in lowered:
        raise ValueError(f"{path} still contains [TODO: ...] placeholders")
    return {
        "terms_version": version,
        "effective_date": str(meta.get("effectiveDate") or "").strip(),
        "title": str(meta.get("title") or "Terms of Use – StreamVault").strip(),
        "body_md": body,
        "raw": raw,
    }


@lru_cache(maxsize=4)
def _cached_document(path: str, mtime_ns: int) -> dict[str, Any]:
    return _load_document(path)


def load_document(*, force: bool = False, lang: str | None = None) -> dict[str, Any]:
    """Terms document; ``lang=None`` is the English default.

    A translation is only shown if it carries the same termsVersion, so the
    version users accept is always the one of the default document.
    """
    if force:
        _cached_document.cache_clear()
    try:
        default = _cached_document(TERMS_PATH, os.stat(TERMS_PATH).st_mtime_ns)
        path = _localized_path(TERMS_PATH, lang)
        if path == TERMS_PATH:
            return default
        translated = _cached_document(path, os.stat(path).st_mtime_ns)
        if translated["terms_version"] != default["terms_version"]:
            logger.warning("Ignoring %s: termsVersion differs from %s", path, TERMS_PATH)
            return default
        return translated
    except OSError:
        return {
            "terms_version": "v1.0",
            "effective_date": "2026-01-01",
            "title": "Terms of Use – StreamVault",
            "body_md": "## Terms of use\n\nFor authorised users only.",
            "raw": "",
        }


def current_version() -> str:
    return load_document()["terms_version"]


def effective_date() -> str:
    return load_document()["effective_date"]


def terms_title() -> str:
    return load_document()["title"]


def _md_inline(text: str) -> str:
    escaped = html_lib.escape(text)
    escaped = re.sub(r"`([^`]+)`", r"<code>\1</code>", escaped)
    escaped = re.sub(r"\*\*(.+?)\*\*", r"<strong>\1</strong>", escaped)
    escaped = re.sub(r"\[([^\]]+)\]\(([^)]+)\)", r'<a href="\2">\1</a>', escaped)
    return escaped


def markdown_to_html(body: str) -> str:
    """Minimal markdown → HTML for the legal texts (headings, lists, paragraphs)."""
    lines = body.replace("\r\n", "\n").split("\n")
    parts: list[str] = []
    list_type: str | None = None
    paragraph: list[str] = []

    def flush_paragraph() -> None:
        nonlocal paragraph
        if paragraph:
            parts.append("<p>" + _md_inline(" ".join(paragraph)) + "</p>")
            paragraph = []

    def close_list() -> None:
        nonlocal list_type
        if list_type:
            parts.append(f"</{list_type}>")
            list_type = None

    for raw_line in lines:
        line = raw_line.rstrip()
        if not line.strip():
            flush_paragraph()
            close_list()
            continue
        heading = re.match(r"^(#{2,3})\s+(.+)$", line)
        if heading:
            flush_paragraph()
            close_list()
            level = len(heading.group(1))
            title = heading.group(2).strip()
            slug = re.sub(r"[^a-z0-9]+", "-", title.lower()).strip("-")
            parts.append(f'<h{level} id="{html_lib.escape(slug)}">{_md_inline(title)}</h{level}>')
            continue
        ul_item = re.match(r"^[-*]\s+(.+)$", line)
        if ul_item:
            flush_paragraph()
            if list_type != "ul":
                close_list()
                parts.append("<ul>")
                list_type = "ul"
            parts.append(f"<li>{_md_inline(ul_item.group(1))}</li>")
            continue
        close_list()
        paragraph.append(line.strip())
    flush_paragraph()
    close_list()
    return "\n".join(parts)


def terms_html(lang: str | None = None) -> str:
    return markdown_to_html(load_document(lang=lang)["body_md"])


@lru_cache(maxsize=4)
def _cached_privacy(path: str, mtime_ns: int) -> dict[str, Any]:
    with open(path, encoding="utf-8") as fh:
        raw = fh.read()
    meta, body = _parse_frontmatter(raw, path=path)
    version = str(meta.get("privacyVersion") or "").strip()
    if not version:
        raise ValueError(f"{path}: privacyVersion missing")
    return {
        "privacy_version": version,
        "effective_date": str(meta.get("effectiveDate") or "").strip(),
        "title": str(meta.get("title") or "Privacy Policy – StreamVault").strip(),
        "body_md": body,
        "raw": raw,
    }


def load_privacy_document(*, force: bool = False, lang: str | None = None) -> dict[str, Any]:
    """Privacy policy; ``lang=None`` is the English default, see load_document()."""
    if force:
        _cached_privacy.cache_clear()
    try:
        default = _cached_privacy(PRIVACY_PATH, os.stat(PRIVACY_PATH).st_mtime_ns)
    except OSError as exc:
        raise FileNotFoundError(f"Privacy policy file missing: {PRIVACY_PATH}") from exc
    path = _localized_path(PRIVACY_PATH, lang)
    if path == PRIVACY_PATH:
        return default
    try:
        translated = _cached_privacy(path, os.stat(path).st_mtime_ns)
    except OSError as exc:
        logger.warning("Privacy translation %s unreadable, showing default: %s", path, exc)
        return default
    if translated["privacy_version"] != default["privacy_version"]:
        logger.warning("Ignoring %s: privacyVersion differs from %s", path, PRIVACY_PATH)
        return default
    return translated


def privacy_html(lang: str | None = None) -> str:
    return markdown_to_html(load_privacy_document(lang=lang)["body_md"])


def privacy_web_context(*, site_url: str = "") -> dict[str, Any]:
    site = (site_url or "").rstrip("/")
    lang = display_lang()
    doc = load_privacy_document(lang=lang)
    return {
        "privacy_title": doc["title"],
        "privacy_version": doc["privacy_version"],
        "privacy_effective_date": doc["effective_date"],
        "privacy_html": privacy_html(lang),
        "privacy_url": f"{site}/privacy" if site else "/privacy",
    }


def terms_web_context(*, site_url: str = "") -> dict[str, Any]:
    site = (site_url or "").rstrip("/")
    lang = display_lang()
    doc = load_document(lang=lang)
    rules_ctx = tube_rules.rules_web_context(site_url=site, lang=lang)
    privacy = privacy_web_context(site_url=site)
    return {
        "terms_title": doc["title"],
        "terms_version": doc["terms_version"],
        "terms_effective_date": doc["effective_date"],
        "terms_html": terms_html(lang),
        "terms_url": f"{site}/terms" if site else "/terms",
        "terms_accept_phrase": rules_ctx["rules_accept_phrase"],
        "rules_title": rules_ctx["rules_title"],
        "rules_items": rules_ctx["rules_items"],
        "rules_footer": rules_ctx["rules_footer"],
        "rules_version": rules_ctx["rules_version"],
        "privacy_url": privacy["privacy_url"],
        "privacy_version": privacy["privacy_version"],
    }


def user_has_accepted_current_terms(row: dict | None) -> bool:
    if not row:
        return False
    version = str(row.get("terms_version") or "").strip()
    accepted_at = row.get("terms_accepted_at")
    try:
        accepted_ts = float(accepted_at or 0)
    except (TypeError, ValueError):
        accepted_ts = 0.0
    return bool(version == current_version() and accepted_ts > 0)


def user_has_accepted_current_consent(row: dict | None) -> bool:
    """True when the current terms and usage rules are both accepted."""
    return user_has_accepted_current_terms(row) and tube_rules.user_has_accepted_current_rules(row)


def record_terms_acceptance(
    username: str,
    *,
    version: str | None = None,
    source: str = "web",
) -> dict | None:
    username = str(username or "").strip()
    if not username:
        return None
    ver = str(version or current_version()).strip() or current_version()
    now = time.time()
    database.set_user_terms_acceptance(
        username,
        terms_version=ver,
        terms_accepted_at=now,
        rules_version=tube_rules.current_version(),
        rules_accepted_at=now,
    )
    database.add_terms_acceptance(
        username=username,
        terms_version=ver,
        rules_version=tube_rules.current_version(),
        accepted_at=now,
        source=source,
    )
    return database.get_user(username)


def status_for_user_row(row: dict | None) -> dict[str, Any]:
    row = row or {}
    rules = tube_rules.status_for_user_row(row)
    return {
        "terms_version": str(row.get("terms_version") or ""),
        "terms_accepted_at": float(row.get("terms_accepted_at") or 0),
        "terms_ok": user_has_accepted_current_terms(row),
        "required_version": current_version(),
        "consent_ok": user_has_accepted_current_consent(row),
        "rules_version": rules["rules_version"],
        "rules_accepted_at": rules["rules_accepted_at"],
        "rules_ok": rules["rules_ok"],
        "rules_required_version": rules["required_version"],
    }
