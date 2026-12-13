"""Suite-wide test hygiene."""
import os
import sys

import pytest

# Tests run without JWT_SECRET_KEY: let create_app() start with a random key, as
# local development does. Production sets JWT_SECRET_KEY.
os.environ.setdefault("SECURITY_JWT_ALLOW_EPHEMERAL_KEY", "true")


@pytest.fixture(autouse=True)
def _reset_ai_video_drain_flag():
    """A test that runs the real app lifespan ends it — and shutdown drains the
    process's AI-video legs, which marks the process as draining for good (in
    production the process exits next). Clear it so later tests' resumers
    still scan."""
    yield
    mod = sys.modules.get("app.services.ai_video_run_lease")
    if mod is not None:
        mod._draining.clear()
