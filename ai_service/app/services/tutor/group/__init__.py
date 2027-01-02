"""Group AI class: one teacher, one compiled lesson, a whole batch.

The one-to-one tutor (`routers/tutor_ws.py`) runs a teacher per learner. A
group class runs ONE conductor (`engine.ClassEngine`) per scheduled session:
it walks the same compiled plan once and sends the room a small timeline
(board, captions, quiz open/close, results). Every learner's device draws the
board itself; nothing here is per-learner model work.

Pure parts (no I/O, unit tested): `scoring`, `rounds`, `doubts`, `lines`.
The engine talks to the outside only through the ports in `ports`.
"""
