"""Suite-wide test hygiene."""
import logging
import os
import sys

import pytest

# Tests run without JWT_SECRET_KEY: let create_app() start with a random key, as
# local development does. Production sets JWT_SECRET_KEY.
os.environ.setdefault("SECURITY_JWT_ALLOW_EPHEMERAL_KEY", "true")

try:
    import anyio
    from starlette.testclient import WebSocketTestSession
except (ImportError, RuntimeError):  # a few tests on their own, with only the packages they need
    pass
else:
    async def _next_message(self):
        """What the app receives on a socket of starlette's test client. The client's own version
        looks for a message and then makes the event it waits for; a message sent between the two
        is never noticed, and the test waits for ever. This one looks again every millisecond."""
        while self._receive_queue.empty():
            await anyio.sleep(0.001)
        return self._receive_queue.get()

    WebSocketTestSession._asgi_receive = _next_message


@pytest.fixture(autouse=True)
def _app_loggers_take_the_level_of_the_root_logger():
    """A test reads what the app logs at the level it gives the root logger. The initializer of
    the OMR workers (services/omr/reader.init_worker) gives every logger of its process a level
    of its own; where a test runs it in this process, the tests after it would miss lines."""
    for name, logger in list(logging.root.manager.loggerDict.items()):
        if name.partition(".")[0] in ("app", "ai_service") and isinstance(logger, logging.Logger) and logger.level:
            logger.setLevel(logging.NOTSET)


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
