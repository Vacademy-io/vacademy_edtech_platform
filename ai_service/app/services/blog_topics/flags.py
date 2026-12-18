"""Platform switches for the blog topic researcher (ai_platform_settings, 30 s cache).

An institute opts in itself: an admin turns on "Blog topic suggestions" in Settings -> AI Settings,
which creates (or resumes) its agent; nothing runs and nothing is spent for an institute that has not.
These platform switches are Vacademy's override on top: by default every institute may opt in;
blog_topics.enabled off stops every agent, and blog_topics.institutes can narrow who may opt in.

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
            description=("On (default) = institutes may turn on Blog topic suggestions in their AI Settings, "
                         "and the agents of those that did run. Off = no institute's researcher searches, calls "
                         "a paid API or AI, and the setting is hidden. Takes up to 30 s."),
            type="bool", default=lambda: True,
        ),
        SettingSpec(
            key=INSTITUTES_KEY, group="blog_topics", label="Blog topic researcher: institutes (JSON)",
            description=('JSON array of institute ids that may turn the researcher on, or ["*"] (default) = '
                         'every institute. Nothing runs for an institute until its admin turns it on.'),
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
    """The platform switch is on AND the institute may opt in. Whether it did is its agent."""
    return platform_enabled() and institute_allowed(institute_id)


def model() -> str:
    return str(_platform(MODEL_KEY, "") or "").strip()


__all__ = ["ALL_INSTITUTES", "platform_enabled", "allowed_institutes", "institute_allowed", "available", "model"]
