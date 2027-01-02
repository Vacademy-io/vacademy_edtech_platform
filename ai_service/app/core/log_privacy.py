"""E-mail addresses in log lines keep their first two letters, phone numbers their last four digits."""
import logging
import re

# Starts at a word boundary and stops at the first character that cannot be part of an address,
# so a long line costs one pass.
_ADDRESS = re.compile(r"(?<![\w.+-])(\w[\w.+-]?)[\w.+-]{0,62}(@|%40)(?=[\w-]+\.)")

_PHONE = re.compile(
    r"(?:(?<![\w.+-])|(?<=%2B))(\+?(?:91)?)[6-9]\d{5}(\d{4})(?!\w)"
    r"|(?<![\w.+-])(\+\d{1,3})\d{4,8}(\d{4})(?!\w)",
    re.ASCII,
)


def mask_phones(text: str) -> str:
    return _PHONE.sub(lambda m: f"{m[1] or m[3] or ''}******{m[2] or m[4]}", text)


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
        return mask_phones(mask_addresses(self._inner.format(record) if self._inner else super().format(record)))


def mask_handlers(*logger_names: str) -> None:
    """Apply to loggers that bring their own handlers (the web server's)."""
    for name in logger_names:
        for handler in logging.getLogger(name).handlers:
            if not isinstance(handler.formatter, AddressMaskingFormatter):
                handler.setFormatter(AddressMaskingFormatter(inner=handler.formatter or logging.Formatter()))
