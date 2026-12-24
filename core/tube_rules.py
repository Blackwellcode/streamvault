#!/usr/bin/env python3
"""Usage rules shown as an appendix to the terms of use (/terms).

These are neutral defaults. Operators adapt RULES_ITEMS and the lists in
RULES_TRANSLATIONS to their own instance, keep them in the same order and
length, and bump RULES_VERSION. Users are asked to accept again after a version change.
"""

from __future__ import annotations

import html
import os
import re
from typing import Any

# Bump this string whenever the rules change in a binding way.
RULES_VERSION = "2026-12-24-v1"
RULES_TITLE = "Usage rules"
RULES_ACCEPT_PHRASE = "ACCEPT"
RULES_FOOTER = "These rules supplement the terms of use."

RULES_ITEMS: list[str] = [
    "**Protect your account.** Login details are personal and must not be passed on.",
    "**Respect rights.** Copyright and the terms of each platform also apply to archived content.",
    "**Go easy on the server.** No automated bulk requests that disrupt the service.",
    "**Report problems.** Please tell the operator about bugs and security issues.",
    "**Misuse.** The operator may suspend access if these rules are broken.",
]

# Translations by UI language; every other language shows the English rules.
RULES_TRANSLATIONS: dict[str, dict[str, Any]] = {
    "de": {
        "title": "Nutzungsregeln",
        "accept_phrase": "AKZEPTIERE",
        "footer": "Diese Regeln ergänzen die Nutzungsbedingungen.",
        "items": [
            "**Konto schützen.** Zugangsdaten sind persönlich und werden nicht weitergegeben.",
            "**Rechte beachten.** Urheberrecht und die Bedingungen der jeweiligen Plattform gelten auch für archivierte Inhalte.",
            "**Server schonen.** Keine automatisierten Massenabrufe, die den Betrieb stören.",
            "**Probleme melden.** Fehler und Sicherheitslücken bitte dem Betreiber mitteilen.",
            "**Missbrauch.** Bei Verstößen kann der Betreiber den Zugang sperren.",
        ],
    },
}

LOGIN_RULES_HINT = os.environ.get("VOD_PUBLIC_BASE", "").strip().rstrip("/") + "/terms"


def current_version() -> str:
    return RULES_VERSION


def accept_phrase(lang: str | None = None) -> str:
    """Phrase shown to the user; English unless the rules are translated to ``lang``."""
    return RULES_TRANSLATIONS.get(lang or "", {}).get("accept_phrase", RULES_ACCEPT_PHRASE)


def _md_bold_to_html(text: str) -> str:
    return re.sub(r"\*\*(.+?)\*\*", r"<strong>\1</strong>", html.escape(text))


def rules_web_context(*, site_url: str = "", lang: str | None = None) -> dict[str, Any]:
    site = (site_url or "").rstrip("/")
    translated = RULES_TRANSLATIONS.get(lang or "", {})
    return {
        "rules_title": translated.get("title", RULES_TITLE),
        "rules_items": [_md_bold_to_html(item) for item in translated.get("items", RULES_ITEMS)],
        "rules_footer": translated.get("footer", RULES_FOOTER),
        "rules_version": RULES_VERSION,
        "rules_accept_phrase": accept_phrase(lang),
        "rules_url": f"{site}/terms" if site else "/terms",
    }


def normalize_accept_input(raw: str | None) -> str:
    return " ".join(str(raw or "").strip().upper().split())


def validate_accept_input(raw: str | None) -> None:
    # Every language's phrase counts: the user may switch the UI language mid-way.
    phrases = [RULES_ACCEPT_PHRASE, *(entry["accept_phrase"] for entry in RULES_TRANSLATIONS.values())]
    if normalize_accept_input(raw) not in phrases:
        allowed = " or ".join(f"`{phrase}`" for phrase in phrases)
        raise ValueError(f"Terms not accepted. Please enter exactly {allowed} (see {LOGIN_RULES_HINT}).")


def user_has_accepted_current_rules(row: dict | None) -> bool:
    if not row:
        return False
    version = str(row.get("rules_version") or "").strip()
    accepted_at = row.get("rules_accepted_at")
    try:
        accepted_ts = float(accepted_at or 0)
    except (TypeError, ValueError):
        accepted_ts = 0.0
    return bool(version == RULES_VERSION and accepted_ts > 0)


def status_for_user_row(row: dict | None) -> dict[str, Any]:
    row = row or {}
    return {
        "rules_version": str(row.get("rules_version") or ""),
        "rules_accepted_at": float(row.get("rules_accepted_at") or 0),
        "rules_ok": user_has_accepted_current_rules(row),
        "required_version": RULES_VERSION,
    }
