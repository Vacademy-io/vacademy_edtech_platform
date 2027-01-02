"""Platform switches for the blog topic researcher (ai_platform_settings, 30 s cache).

Find topics sits on Blog -> New post for every institute; research runs only when someone presses it,
and each run is charged to the institute's AI credits. These switches are Vacademy's override:
blog_topics.enabled off hides the button everywhere and refuses every run; blog_topics.institutes can
narrow which institutes see it.

Readers never raise: a settings outage reads as the default. Like the Lead Agent, the institutes
list is a JSON STRING: json.dumps(["<institute id>"]) or ["*"].
"""
from __future__ import annotations

import logging
from typing import Any, FrozenSet, Union

from ..lead_agent.flags import ALL_INSTITUTES, parse_allowlist

logger = logging.getLogger(__name__)

ENABLED_KEY = "blog_topics.enabled"
INSTITUTES_KEY = "blog_topics.institutes"
MODEL_KEY = "blog_topics.model"


def _register_specs() -> None:
    try:
        from ..platform_settings_service import SETTING_SPECS, SettingSpec
    except Exception:  # noqa: BLE001 - settings module unavailable: readers fall back to defaults
        return
    specs = (
        SettingSpec(
            key=ENABLED_KEY, group="blog_topics", label="Blog topic researcher: on (platform kill switch)",
            description=("On (default) = Find topics shows on Blog -> New post; each press runs one search "
                         "charged to the institute's AI credits. Off = the button is hidden and nothing runs. "
                         "Takes up to 30 s."),
            type="bool", default=lambda: True,
        ),
        SettingSpec(
            key=INSTITUTES_KEY, group="blog_topics", label="Blog topic researcher: institutes (JSON)",
            description=('JSON array of institute ids that see Find topics, or ["*"] (default) = every '
                         'institute.'),
            type="string", default=lambda: '["*"]', max_length=6000,
        ),
        SettingSpec(
            key=MODEL_KEY, group="blog_topics", label="Blog topic researcher: model",
            description=("Model for the niche brief and for grouping signals into topics. Empty = the "
                         "'blog_topics' use-case chain."),
            type="string", default=lambda: "", max_length=120,
        ),
    )
    for spec in specs:
        SETTING_SPECS.setdefault(spec.key, spec)


_register_specs()


def _platform(key: str, default: Any) -> Any:
    try:
        from ..platform_settings_service import get_platform_setting
        value = get_platform_setting(key, default=default)
        return default if value in (None, "") else value
    except Exception:  # noqa: BLE001 - a settings outage must read as "off"
        return default


def platform_enabled() -> bool:
    v = _platform(ENABLED_KEY, True)
    if isinstance(v, str):
        return v.strip().lower() in ("1", "true", "yes", "on")
    return bool(v)


def allowed_institutes() -> Union[FrozenSet[str], str]:
    return parse_allowlist(_platform(INSTITUTES_KEY, '["*"]'))


def institute_allowed(institute_id: str | None) -> bool:
    if not institute_id:
        return False
    allowed = allowed_institutes()
    return allowed == ALL_INSTITUTES or institute_id in allowed


def available(institute_id: str | None) -> bool:
    """The platform switch is on AND the institute is allowed."""
    return platform_enabled() and institute_allowed(institute_id)


def model() -> str:
    return str(_platform(MODEL_KEY, "") or "").strip()


__all__ = ["ALL_INSTITUTES", "platform_enabled", "allowed_institutes", "institute_allowed", "available", "model"]
