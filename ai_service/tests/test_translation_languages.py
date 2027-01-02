"""Every language the platform supports is a course translation language.

The UI languages and the report languages (admin-core LocaleRegistry +
InstituteReportLanguageService.LANGUAGES, which ContentTranslationLocales accepts)
must all be known here, with an English name for the prompt.
"""
from __future__ import annotations

import pytest

ts = pytest.importorskip("app.services.translation_service")

# Keep in step when either admin-core list grows.
PLATFORM_LANGUAGES = [
    "en", "ar", "hi", "ta", "te", "bn", "mr", "gu", "kn", "ml", "pa", "or", "as", "es", "fr",
    "sa", "ne", "de", "pt", "it", "id", "tr", "ru", "kk",
]


def test_every_platform_language_is_a_translation_language():
    router = pytest.importorskip("app.routers.translation")
    for code in PLATFORM_LANGUAGES:
        assert ts.LOCALE_NAMES.get(code), code
        assert code in router.SUPPORTED_LOCALES, code
        assert router._require_locale(code, "target_locale") == code
