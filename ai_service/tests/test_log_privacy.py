import logging
import time

from app.core.log_privacy import AddressMaskingFormatter, mask_addresses, mask_phones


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


def test_phones_keep_last_four_digits():
    assert mask_phones("to=919876543210 ok") == "to=91******3210 ok"
    assert mask_phones('"9876543210"') == '"******3210"'
    assert mask_phones("+971501234567") == "+971******4567"


def test_other_long_numbers_stay():
    for text in ("ts=1797515662647", "6c7fced0-b8a7-4df1-8aaf-987654321012", "id 109876543210987", "0.9876543210"):
        assert mask_phones(text) == text
