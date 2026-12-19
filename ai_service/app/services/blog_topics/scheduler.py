"""The researcher's housekeeping loop (one per ai_service replica, started from the app lifespan).

Research never runs in the background: it runs only when someone presses Find topics (finder.py).
This loop only deletes old cached search replies and signals once a day, and spends nothing.
"""
from __future__ import annotations

import asyncio
import logging
from typing import Optional

from . import db as btdb
from . import flags, store

logger = logging.getLogger(__name__)

RETENTION_EVERY_S = 24 * 3600
FIRST_RUN_DELAY_S = 600

_TASK: Optional[asyncio.Task] = None


def _retention() -> None:
    with btdb.session() as db:
        cache = store.delete_old_cache(db)
        signals = store.delete_old_signals(db)
    logger.info("blog topics retention: %d cached replies, %d old signals deleted", cache, signals)


async def _loop() -> None:
    await asyncio.sleep(FIRST_RUN_DELAY_S)
    while True:
        try:
            if flags.platform_enabled():
                await asyncio.to_thread(_retention)
        except asyncio.CancelledError:
            raise
        except Exception:  # noqa: BLE001
            logger.warning("blog topics: retention failed", exc_info=True)
        await asyncio.sleep(RETENTION_EVERY_S)


def start() -> None:
    global _TASK
    if _TASK is None or _TASK.done():
        _TASK = asyncio.get_event_loop().create_task(_loop(), name="blog-topics-retention")
        logger.info("blog topics: retention loop started")


async def stop() -> None:
    global _TASK
    if _TASK is not None:
        _TASK.cancel()
        try:
            await _TASK
        except (asyncio.CancelledError, Exception):  # noqa: BLE001
            pass
        _TASK = None
