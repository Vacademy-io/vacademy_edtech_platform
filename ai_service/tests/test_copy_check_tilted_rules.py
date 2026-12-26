"""Ruled lines on a page photographed at a slight angle are not writing to the
blank-paper finder, as level ones are not; handwriting still is."""
import math

import cv2
import numpy as np

from app.services.copy_check import blank_space


def _ruled(tilt_deg: float) -> np.ndarray:
    ink = np.zeros((600, 800), np.uint8)
    k = math.tan(math.radians(tilt_deg))
    for y0 in range(60, 560, 30):
        for x in range(0, 800):
            y = int(round(y0 + k * x))
            if 0 <= y < 600:
                ink[y, x] = 1
    return ink


def test_tilted_ruled_lines_are_found_like_level_ones():
    for tilt in (0.0, 1.2, -2.4):
        ink = _ruled(tilt)
        found = blank_space._ruled_lines(ink)
        assert found.sum() >= ink.sum() * 0.95, tilt


def test_writing_is_not_taken_for_a_ruled_line():
    ink = np.zeros((200, 400), np.uint8)
    cv2.putText(ink, "Balance 7680", (10, 100), cv2.FONT_HERSHEY_SIMPLEX, 1.6, 1, 3)
    assert blank_space._ruled_lines(ink).sum() <= ink.sum() * 0.05
