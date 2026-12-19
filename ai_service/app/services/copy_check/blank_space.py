"""Where a page of a scanned answer copy is really blank.

Used for copies whose writing comes close to the right edge: their total,
scores and remarks are written into blank paper on the page itself, never into
a column added beside it. A spot returned here covers no writing - neither the dark pixels on the
page nor the rows the layout read there - and nothing already written by the
checker.
"""
from __future__ import annotations

import logging
from typing import Any, Optional

logger = logging.getLogger(__name__)

# Side of one grid cell, in points.
_CELL = 2.0
# Clear space kept between the checker's pen and anything on the page, in points.
_CLEARANCE = 3.0
# How much darker than the paper around it a pixel must be to count as writing.
# Low enough for pencil, high enough to ignore paper grain and soft shadows.
_CONTRAST = 22
_DPI = 100
# A phone PDF can declare pages several times the size of A4; measured at _DPI
# those take hundreds of MB. No page is measured larger than this.
_MAX_SIDE_PX = 1600
# The most grid cells along a page's longer side, for the same pages.
_MAX_CELLS = 700
# A phone photo has the table around the sheet. Paper in shadow gets darker
# but keeps its tint; a table has another tint, or is far darker. Distances in
# OpenCV's 8-bit LAB.
_TINT_LIMIT = 8.0
_DARK_LIMIT = 70
# How much further below its line a remark may go than above it.
_BELOW_REACH = 1.8


class BlankPage:
    """The free space of one page, updated as the checker writes on it."""

    def __init__(self, page: Any, sheet: Any, boxes: list, paper_rows: Optional[dict] = None):
        import cv2
        import fitz
        import numpy as np

        self.sheet = fitz.Rect(sheet) & page.rect
        width, height = page.rect.width, page.rect.height
        self.cell = max(_CELL, max(width, height) / _MAX_CELLS)
        self.cols = max(1, int(width / self.cell))
        self.rows = max(1, int(height / self.cell))

        scale = min(_DPI / 72.0, _MAX_SIDE_PX / max(width, height))
        pix = page.get_pixmap(matrix=fitz.Matrix(scale, scale), colorspace=fitz.csRGB, alpha=False)
        rgb = np.frombuffer(pix.samples, np.uint8).reshape(
            pix.height, pix.stride // 3, 3)[:, :pix.width].copy()
        gray = cv2.cvtColor(rgb, cv2.COLOR_RGB2GRAY)
        # The paper as it would look with the strokes taken off, so a shadow or
        # a dim photo is not read as writing.
        background = cv2.morphologyEx(gray, cv2.MORPH_CLOSE, np.ones((15, 15), np.uint8))
        ink = (cv2.subtract(background, gray) > _CONTRAST).astype(np.uint8)
        # Ruled lines are not writing: a teacher writes across them.
        rules = cv2.morphologyEx(ink, cv2.MORPH_OPEN, np.ones((1, 61), np.uint8))
        ink = cv2.subtract(ink, rules)
        # Specks of paper grain are not writing either, nor are the flat dashes
        # of a dashed or dotted ruling.
        count, labels, stats, _ = cv2.connectedComponentsWithStats(ink, connectivity=8)
        if count > 1:
            wide, tall = stats[:, cv2.CC_STAT_WIDTH], stats[:, cv2.CC_STAT_HEIGHT]
            # A dash is flat AND has others level with it along the same ruling; a lone
            # short flat stroke (a fraction bar, a minus sign) is writing.
            flat = (tall <= 3) & (wide >= 3 * tall)
            flat[0] = False
            level = (stats[:, cv2.CC_STAT_TOP] + tall // 2) // 4
            dashes = np.zeros(count, bool)
            if flat.any():
                rows, seen = np.unique(level[flat], return_counts=True)
                per_row = dict(zip(rows.tolist(), seen.tolist()))
                near = {r for r in per_row if sum(per_row.get(r + d, 0) for d in (-1, 0, 1)) >= 4}
                dashes = flat & np.isin(level, list(near))
            keep = (stats[:, cv2.CC_STAT_AREA] >= 6) & ~dashes
            keep[0] = False
            ink = keep[labels].astype(np.uint8)
        shrunk = cv2.resize(ink * 255, (self.cols, self.rows), interpolation=cv2.INTER_AREA)
        grow = max(1, int(round(_CLEARANCE / self.cell))) * 2 + 1
        self.used = cv2.dilate((shrunk > 8).astype(np.uint8),
                               np.ones((grow, grow), np.uint8)).astype(bool)

        self.used |= self._not_paper(rgb, boxes or [], pix.width / width, pix.height / height)
        for box in boxes or []:
            self.take(box)
        self._block_outside(self.sheet)
        if paper_rows and paper_rows.get("mask") is not None:
            mask = paper_rows["mask"].astype(np.uint8)
            full_w = int(round(paper_rows["cols"] * paper_rows["sx"] / self.cell))
            full_h = int(round(paper_rows["rows"] * paper_rows["sy"] / self.cell))
            if full_w > 0 and full_h > 0:
                grid = cv2.resize(mask, (full_w, full_h), interpolation=cv2.INTER_NEAREST)
                h, w = min(self.rows, full_h), min(self.cols, full_w)
                self.used[:h, :w] |= ~grid[:h, :w].astype(bool)

    def _not_paper(self, rgb: Any, boxes: list, sx: float, sy: float) -> Any:
        """Cells that are not the sheet, judged against the paper around the
        writing. Nothing is judged on a page with no writing to compare with."""
        import cv2
        import numpy as np

        lab = cv2.cvtColor(rgb, cv2.COLOR_RGB2LAB)
        lab = cv2.merge([cv2.medianBlur(lab[:, :, i], 15) for i in range(3)])
        written = [lab[max(0, int(b.y0 * sy)):int(b.y1 * sy) + 1,
                       max(0, int(b.x0 * sx)):int(b.x1 * sx) + 1].reshape(-1, 3) for b in boxes]
        written = [w for w in written if w.size]
        if not written:
            return np.zeros((self.rows, self.cols), bool)
        paper = np.median(np.concatenate(written), axis=0)
        diff = lab.astype(np.float32) - paper
        off = ((np.hypot(diff[:, :, 1], diff[:, :, 2]) > _TINT_LIMIT)
               | (diff[:, :, 0] < -_DARK_LIMIT)).astype(np.uint8)
        return cv2.resize(off, (self.cols, self.rows), interpolation=cv2.INTER_NEAREST).astype(bool)

    def _cells(self, rect: Any) -> tuple[int, int, int, int]:
        x0 = max(0, min(self.cols, int(rect.x0 / self.cell)))
        y0 = max(0, min(self.rows, int(rect.y0 / self.cell)))
        x1 = max(0, min(self.cols, int(rect.x1 / self.cell) + 1))
        y1 = max(0, min(self.rows, int(rect.y1 / self.cell) + 1))
        return x0, y0, x1, y1

    def _block_outside(self, sheet: Any) -> None:
        x0, y0, x1, y1 = self._cells(sheet)
        inside = self.used[y0:y1, x0:x1].copy()
        self.used[:] = True
        self.used[y0:y1, x0:x1] = inside

    def take(self, rect: Any) -> None:
        """Mark `rect` as written on."""
        x0, y0, x1, y1 = self._cells(rect)
        self.used[y0:y1, x0:x1] = True

    def _covered(self, cw: int, ch: int) -> Any:
        """Used cells under a `cw` x `ch` box, for every place it can go."""
        import numpy as np

        total = np.zeros((self.rows + 1, self.cols + 1), np.int32)
        total[1:, 1:] = self.used.astype(np.int32).cumsum(axis=0).cumsum(axis=1)
        return total[ch:, cw:] - total[:-ch, cw:] - total[ch:, :-cw] + total[:-ch, :-cw]

    def least_covered(self, width: float, height: float) -> Optional[Any]:
        """The `width` x `height` box with the least under it, upper right first
        among equals - for a mark that must be written even on a page with no
        blank paper. None only when the box is bigger than the page."""
        import fitz
        import numpy as np

        cw, ch = int(width / self.cell) + 1, int(height / self.cell) + 1
        if cw >= self.cols or ch >= self.rows:
            return None
        covered = self._covered(cw, ch)
        rows, cols = np.nonzero(covered == covered.min())
        best = np.lexsort((-cols, rows))[0]
        x, y = cols[best] * self.cell, rows[best] * self.cell
        return fitz.Rect(x, y, x + width, y + height)

    def find(self, width: float, height: float, near_y: float, max_dy: float,
             y_min: Optional[float] = None, x_weight: float = 0.12,
             below_k: Optional[float] = None) -> Optional[Any]:
        """The blank `width` x `height` box nearest `near_y` (its top), or None.

        Below `near_y` is preferred to above it, and the right of the page to
        the left - where a marker writes. `max_dy` is how far above it may go;
        below, where the space under an answer is, it may go further. `y_min`
        keeps it from climbing above something it must follow. `below_k` replaces the usual
        reach below (a fraction of `max_dy`): a small one keeps a remark from sliding down into
        the next question's lines.
        """
        import fitz
        import numpy as np

        cw, ch = int(width / self.cell) + 1, int(height / self.cell) + 1
        if cw >= self.cols or ch >= self.rows:
            return None
        free = self._covered(cw, ch) == 0
        if not free.any():
            return None
        ys = np.arange(free.shape[0]) * self.cell
        xs = np.arange(free.shape[1]) * self.cell
        dy = ys - near_y
        allowed = (dy >= -max_dy) & (dy <= max_dy * (_BELOW_REACH if below_k is None else below_k))
        if y_min is not None:
            allowed &= ys >= y_min
        if not allowed.any():
            return None
        cost_y = np.where(dy >= 0, dy, -dy * 1.5)
        cost = cost_y[:, None] + x_weight * (self.sheet.x1 - (xs + width))[None, :]
        cost = np.where(free & allowed[:, None], cost, np.inf)
        row, col = np.unravel_index(int(np.argmin(cost)), cost.shape)
        if not np.isfinite(cost[row, col]):
            return None
        return fitz.Rect(xs[col], ys[row], xs[col] + width, ys[row] + height)
