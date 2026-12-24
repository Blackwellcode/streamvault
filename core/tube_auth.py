#!/usr/bin/env python3
"""StreamVault authentication & RBAC integration helpers.

Accounts and roles are managed in the web UI (/admin/users).
"""

from __future__ import annotations

import logging
import re
from typing import Any

from flask_babel import gettext, lazy_gettext

from core import database

logger = logging.getLogger(__name__)

VALID_ROLES = {"admin", "viewer", "user", "member", "live_only"}
MEMBER_ROLE = "member"
LIVE_ONLY_ROLE = "live_only"
DEFAULT_REGISTER_ROLE = MEMBER_ROLE
USERNAME_RE = re.compile(r"^[a-zA-Z0-9_-]{3,32}$")
RESERVED_USERNAMES = {"admin", "root", "system", "anonymous", "guest", "bot"}
MIN_PASSWORD_LENGTH = 8
# UI labels
ROLE_LABELS = {
    "member": lazy_gettext("Member"),
    "live_only": lazy_gettext("Live-only"),
    "viewer": lazy_gettext("Viewer"),
    "user": lazy_gettext("Viewer"),
    "admin": lazy_gettext("Admin"),
}

# Seeded vod access bases (empty by default; configured per installation)
_VOD_ACCESS_SEED_BASES = frozenset()


def role_label(role: str | None) -> str:
    key = normalize_role(role, default="viewer")
    return str(ROLE_LABELS.get(key, key))


def is_member(role: str | None) -> bool:
    return str(role or "").strip().lower() == MEMBER_ROLE


def is_live_only(role: str | None) -> bool:
    return str(role or "").strip().lower() == LIVE_ONLY_ROLE


def role_can_access_vods(role: str | None) -> bool:
    """False for Live-only — may watch live streams, not archives/VODs/clips."""
    return not is_live_only(role)


def normalize_role(role: str | None, *, default: str = "viewer") -> str:
    value = str(role or default).strip().lower() or default
    if value == "user":
        return "viewer"
    if value not in VALID_ROLES:
        return default
    return value


def _slug_base(slug: str) -> str:
    return str(slug or "").strip().rstrip("_").lower()


def _expand_access_slugs(raw_slugs) -> set[str]:
    """Expand stored bases into common archive aliases."""
    slugs: set[str] = set()
    for raw in raw_slugs or []:
        text = str(raw or "").strip()
        if not text:
            continue
        base = _slug_base(text)
        if not base:
            continue
        slugs.add(base)
        slugs.add(f"{base}_")
        slugs.add(text)
        slugs.add(text.lower())
    return {s for s in slugs if s}


def list_default_vod_access_slugs() -> list[str]:
    try:
        rows = database.list_role_vod_access(MEMBER_ROLE)
    except database.DB_ACCESS_ERRORS as exc:
        logger.warning("VOD access defaults unreadable, using seed list: %s", exc)
        rows = []
    if rows:
        return list(rows)
    return sorted(_VOD_ACCESS_SEED_BASES)


def effective_vod_access_bases(role: str | None = None) -> list[str]:
    """Stored allowlist bases for a role (Member by default)."""
    role_key = normalize_role(role or MEMBER_ROLE, default=MEMBER_ROLE)
    if role_key != MEMBER_ROLE:
        # Only Member uses a restricted VOD allowlist.
        return []
    try:
        rows = database.list_role_vod_access(role_key)
        if rows:
            return rows
    except database.DB_ACCESS_ERRORS as exc:
        logger.warning("VOD access for role %s unreadable, using defaults: %s", role_key, exc)
    return list_default_vod_access_slugs()


def member_related_slugs(role: str | None = None) -> set[str]:
    """Slugs the Member role may access."""
    return _expand_access_slugs(effective_vod_access_bases(role or MEMBER_ROLE))


def streamer_allowed_for_member(
    streamer: str,
    related_slugs: list[str] | None = None,
    username: str | None = None,
    role: str | None = None,
) -> bool:
    # username kept for call-site compatibility; allowlist is per role.
    _ = username
    allow = member_related_slugs(role or MEMBER_ROLE)
    allow_bases = {_slug_base(s) for s in allow}
    candidates = set(related_slugs or [])
    raw = str(streamer or "").strip()
    if raw:
        candidates.add(raw)
        candidates.add(raw.rstrip("_"))
        candidates.add(f"{raw.rstrip('_')}_")
    for slug in candidates:
        if not slug:
            continue
        if slug in allow or _slug_base(slug) in allow_bases:
            return True
    return False


def approve_username(username: str) -> dict[str, Any]:
    from core import tube_rules
    from core import tube_terms

    row = database.get_user(username)
    if not row:
        raise ValueError(gettext("User not found."))
    if not tube_terms.user_has_accepted_current_consent(row):
        raise ValueError(
            gettext("Terms (version %(terms)s) including usage rules "
            "(%(rules)s) not yet accepted — "
            "approval only after consent on the website or on re-registration.", terms=tube_terms.current_version(), rules=tube_rules.current_version())
        )
    database.set_user_active(row["username"], True)
    role = normalize_role(row.get("role"), default=DEFAULT_REGISTER_ROLE)
    if role not in ("admin", "viewer", MEMBER_ROLE, LIVE_ONLY_ROLE):
        role = DEFAULT_REGISTER_ROLE
        database.set_user_role(row["username"], role)
    updated = database.get_user(row["username"]) or row
    return dict(updated)


def deny_username(username: str, *, delete: bool = True) -> dict[str, Any]:
    row = database.get_user(username)
    if not row:
        raise ValueError(gettext("User not found."))
    if delete:
        database.delete_user(row["username"])
    else:
        database.set_user_active(row["username"], False)
    return dict(row)


