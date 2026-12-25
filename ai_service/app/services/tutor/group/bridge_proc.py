"""The class room bridge, seen from the main service.

`classroom_bridge/bridge.py` is the teacher's seat in one room. It runs as a
child process in its own Python environment (the room and avatar kits need a
newer protobuf than this service can carry, and a crash in their native code
must not take the service down). This module starts one, talks to it in JSON
lines, and reports when it dies. It knows nothing about lessons.

Env: CLASSROOM_BRIDGE_PYTHON = the python of the bridge's environment
(default /opt/classroom/bin/python, made by the Dockerfile). When it is not
there the feature stays dark.
"""
from __future__ import annotations

import asyncio
import json
import logging
import os
from collections import deque
from pathlib import Path
from typing import Any, Callable, Deque, Dict, Optional

logger = logging.getLogger(__name__)

DEFAULT_PYTHON = "/opt/classroom/bin/python"
# One line from the bridge is small (a learner's message, a seat list).
STDOUT_LINE_LIMIT = 4 * 1024 * 1024
STOP_WAIT_SECONDS = 6.0
# What may wait to be written to a bridge that is not reading (the room is
# slow, or the bridge is stuck). Past this, messages for the room are refused
# (every device is sent the class as it stands once the room is back); the
# teacher's voice and the commands that keep the seat are never refused. A
# bridge that stops answering is replaced within half a minute anyway.
OUT_MAX_BYTES = 48 * 1024 * 1024
# What the child may see of our environment: nothing with a secret in it.
_PASS_ENV = ("PATH", "HOME", "LANG", "LC_ALL", "TZ", "SSL_CERT_FILE", "SSL_CERT_DIR", "REQUESTS_CA_BUNDLE",
             "HTTPS_PROXY", "HTTP_PROXY", "NO_PROXY", "https_proxy", "http_proxy", "no_proxy", "TMPDIR")


def bridge_python() -> str:
    return (os.environ.get("CLASSROOM_BRIDGE_PYTHON") or DEFAULT_PYTHON).strip()


def bridge_script() -> Path:
    # .../ai_service/app/services/tutor/group/bridge_proc.py -> .../ai_service/classroom_bridge/bridge.py
    return Path(__file__).resolve().parents[4] / "classroom_bridge" / "bridge.py"


def available() -> bool:
    py = bridge_python()
    return bool(py) and os.path.isfile(py) and os.access(py, os.X_OK) and bridge_script().is_file()


class BridgeProcess:
    """One running bridge. `on_event` gets every event the bridge sends, in
    order, plus a last {"ev": "exit", "code": n} when the process is gone.
    It is called on the event loop and must not block."""

    def __init__(self, on_event: Callable[[Dict[str, Any]], None], *, label: str = "",
                 python: Optional[str] = None, script: Optional[str] = None) -> None:
        self._on_event = on_event
        self._label = label
        self._python = python or bridge_python()
        self._script = str(script or bridge_script())
        self._proc: Optional[asyncio.subprocess.Process] = None
        self._out: "asyncio.Queue[Optional[bytes]]" = asyncio.Queue()
        self._waiting_bytes = 0
        self.refused = 0                   # messages not queued because too much was waiting
        self._tasks: list = []
        self._stderr_tail: Deque[str] = deque(maxlen=30)
        self._exited = asyncio.Event()

    @property
    def running(self) -> bool:
        return self._proc is not None and self._proc.returncode is None

    @property
    def stderr_tail(self) -> str:
        return "\n".join(self._stderr_tail)

    async def start(self) -> None:
        env = {k: os.environ[k] for k in _PASS_ENV if k in os.environ}
        env["PYTHONUNBUFFERED"] = "1"
        level = os.environ.get("CLASSROOM_BRIDGE_LOG")
        if level:
            env["CLASSROOM_BRIDGE_LOG"] = level
        # -I: isolated mode, so nothing from our own environment or working
        # directory is imported into the bridge's.
        self._proc = await asyncio.create_subprocess_exec(
            self._python, "-I", self._script,
            stdin=asyncio.subprocess.PIPE, stdout=asyncio.subprocess.PIPE, stderr=asyncio.subprocess.PIPE,
            limit=STDOUT_LINE_LIMIT, env=env, cwd="/",
        )
        self._tasks = [asyncio.ensure_future(self._read()), asyncio.ensure_future(self._read_err()),
                       asyncio.ensure_future(self._write())]

    def send(self, op: str, **fields: Any) -> bool:
        """Queue one command. False when the bridge is gone."""
        if not self.running:
            return False
        if op == "data" and self._waiting_bytes > OUT_MAX_BYTES:
            self.refused += 1
            return False
        line = json.dumps({"op": op, **fields}, ensure_ascii=False, separators=(",", ":")).encode("utf-8") + b"\n"
        self._waiting_bytes += len(line)
        self._out.put_nowait(line)
        return True

    async def _write(self) -> None:
        assert self._proc is not None and self._proc.stdin is not None
        stdin = self._proc.stdin
        try:
            while True:
                line = await self._out.get()
                if line is None:
                    break
                self._waiting_bytes -= len(line)
                stdin.write(line)
                await stdin.drain()
            stdin.close()                  # end of input: the bridge leaves by itself
        except (BrokenPipeError, ConnectionResetError, asyncio.CancelledError):
            pass
        except Exception:  # noqa: BLE001
            logger.warning("class bridge %s: writing to it failed", self._label, exc_info=True)

    async def _read(self) -> None:
        assert self._proc is not None and self._proc.stdout is not None
        stdout = self._proc.stdout
        try:
            while True:
                try:
                    line = await stdout.readline()
                except ValueError:             # a line longer than the limit: skip it
                    logger.warning("class bridge %s: dropped an oversized line", self._label)
                    continue
                if not line:
                    break
                try:
                    ev = json.loads(line)
                except Exception:  # noqa: BLE001
                    continue
                if isinstance(ev, dict) and isinstance(ev.get("ev"), str):
                    self._deliver(ev)
        except asyncio.CancelledError:
            raise
        except Exception:  # noqa: BLE001
            logger.warning("class bridge %s: reading from it failed", self._label, exc_info=True)
        code = await self._proc.wait()
        self._exited.set()
        self._deliver({"ev": "exit", "code": code})

    def _deliver(self, ev: Dict[str, Any]) -> None:
        try:
            self._on_event(ev)
        except Exception:  # noqa: BLE001
            logger.exception("class bridge %s: handling %s failed", self._label, ev.get("ev"))

    async def _read_err(self) -> None:
        assert self._proc is not None and self._proc.stderr is not None
        try:
            while True:
                line = await self._proc.stderr.readline()
                if not line:
                    return
                text_ = line.decode("utf-8", "replace").rstrip()
                if not text_ or "libwebrtc" in text_:
                    continue
                self._stderr_tail.append(text_[:500])
                logger.debug("class bridge %s: %s", self._label, text_[:500])
        except (asyncio.CancelledError, ValueError):
            pass
        except Exception:  # noqa: BLE001
            pass

    async def stop(self, *, timeout: float = STOP_WAIT_SECONDS) -> None:
        """Ask it to leave the room and end; make sure it has."""
        proc = self._proc
        if proc is None:
            return
        if proc.returncode is None:
            self.send("close")
            self._out.put_nowait(None)
            try:
                await asyncio.wait_for(self._exited.wait(), timeout=timeout)
            except asyncio.TimeoutError:
                pass
        if proc.returncode is None:
            try:
                proc.terminate()
                await asyncio.wait_for(proc.wait(), timeout=3)
            except Exception:  # noqa: BLE001
                try:
                    proc.kill()
                except Exception:  # noqa: BLE001
                    pass
        for t in self._tasks:
            if not t.done():
                t.cancel()
        self._tasks = []


__all__ = ["BridgeProcess", "available", "bridge_python", "bridge_script"]
