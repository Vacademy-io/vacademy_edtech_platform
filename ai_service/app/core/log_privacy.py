"""E-mail addresses in log lines keep only their first two letters."""
import logging
import re

# Starts at a word boundary and stops at the first character that cannot be part of an address,
# so a long line costs one pass.
_ADDRESS = re.compile(r"(?<![\w.+-])(\w[\w.+-]?)[\w.+-]{0,62}(@|%40)(?=[\w-]+\.)")


def mask_addresses(text: str) -> str:
    if "@" not in text and "%40" not in text:
        return text
    return _ADDRESS.sub(r"\1***\2", text)


class AddressMaskingFormatter(logging.Formatter):
    """Wraps another formatter (or a format string) and masks the finished line."""

    def __init__(self, fmt: str | None = None, inner: logging.Formatter | None = None):
        super().__init__(fmt)
        self._inner = inner

    def format(self, record: logging.LogRecord) -> str:
        return mask_addresses(self._inner.format(record) if self._inner else super().format(record))


def mask_handlers(*logger_names: str) -> None:
    """Apply to loggers that bring their own handlers (the web server's)."""
    for name in logger_names:
        for handler in logging.getLogger(name).handlers:
            if not isinstance(handler.formatter, AddressMaskingFormatter):
                handler.setFormatter(AddressMaskingFormatter(inner=handler.formatter or logging.Formatter()))
