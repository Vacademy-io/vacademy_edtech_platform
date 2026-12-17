import logging
import time

from app.core.log_privacy import AddressMaskingFormatter, mask_addresses


def test_addresses_keep_two_letters():
    assert mask_addresses("user?userName=asha.rao@example.com ok") == "user?userName=as***@example.com ok"
    assert mask_addresses("e=ravi%40example.co.in") == "e=ra***%40example.co.in"
    assert mask_addresses("no address, model@v2 stays") == "no address, model@v2 stays"


def test_long_lines_are_quick():
    started = time.perf_counter()
    mask_addresses("a" * 1_000_000 + " @")
    assert time.perf_counter() - started < 2


def test_formatter_masks_arguments():
    record = logging.LogRecord("n", logging.INFO, "f", 1, "for %s", ("asha@example.com",), None)
    assert AddressMaskingFormatter("%(message)s").format(record) == "for as***@example.com"
