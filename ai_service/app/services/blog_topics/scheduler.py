"""The researcher's background loop (one per ai_service replica, started from the app lifespan).

Every engine.TICK_S it runs the blog engines that are due (institutes that switched the Blog engine on,
at their hour and days; one run per institute per day, claimed so replicas never double it). Once a day
it deletes old cached search replies and signals. Nothing else runs in the background: Find topics and
Use this topic run when someone presses them.
"""
from __future__ import annotations

import asyncio
import logging
from typing import Optional

from . import db as btdb
from . import flags, store

logger = logging.getLogger(__name__)

RETENTION_EVERY_S = 24 * 3600
FIRST_RUN_DELAY_S = 120

_TASK: Optional[asyncio.Task] = None


def _retention() -> None:
    with btdb.session() as db:
        cache = store.delete_old_cache(db)
        signals = store.delete_old_signals(db)
    logger.info("blog topics retention: %d cached replies, %d old signals deleted", cache, signals)


async def _loop() -> None:
    from . import engine

    await asyncio.sleep(FIRST_RUN_DELAY_S)
    last_retention = 0.0
    loop = asyncio.get_running_loop()
    while True:
        try:
            if flags.platform_enabled():
                await engine.tick()
                if loop.time() - last_retention > RETENTION_EVERY_S:
                    last_retention = loop.time()
                    await asyncio.to_thread(_retention)
        except asyncio.CancelledError:
            raise
        except Exception:  # noqa: BLE001
            logger.warning("blog topics: background pass failed", exc_info=True)
        await asyncio.sleep(engine.TICK_S)


def start() -> None:
    global _TASK
    if _TASK is None or _TASK.done():
        _TASK = asyncio.get_event_loop().create_task(_loop(), name="blog-topics-background")
        logger.info("blog topics: background loop started (engine + retention)")


async def stop() -> None:
    global _TASK
    if _TASK is not None:
        _TASK.cancel()
        try:
            await _TASK
        except (asyncio.CancelledError, Exception):  # noqa: BLE001
            pass
        _TASK = None
