import assert from "node:assert/strict";
import { test } from "node:test";
import { blankPdf, whiteboardName } from "./blankPdf.ts";

test("one page object per page, and the xref offsets point at the objects", () => {
  const pdf = blankPdf(30);
  assert.equal(pdf.match(/\/Type \/Page /g)?.length, 30);
  assert.match(pdf, /\/Count 30 /);
  const start = Number(/startxref\n(\d+)/.exec(pdf)?.[1]);
  assert.equal(pdf.slice(start, start + 4), "xref");
  const offsets = [...pdf.matchAll(/^(\d{10}) 00000 n $/gm)].map((m) => Number(m[1]));
  assert.equal(offsets.length, 33);
  offsets.forEach((offset, i) => assert.ok(pdf.startsWith(`${i + 1} 0 obj\n`, offset)));
});

test("a second whiteboard gets its own name", () => {
  assert.equal(whiteboardName([]), "Whiteboard.pdf");
  assert.equal(whiteboardName(["Whiteboard.pdf"]), "Whiteboard 2.pdf");
  assert.equal(whiteboardName(["Whiteboard.pdf", "Whiteboard 2.pdf"]), "Whiteboard 3.pdf");
});
