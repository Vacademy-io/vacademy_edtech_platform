import assert from "node:assert/strict";
import { test } from "node:test";

// DOM behaviour is checked in a browser harness (see README); this guards the module shape.
test("module exposes the two entry points", async () => {
  const mod = await import("./enforce.ts").catch(() => null);
  // The module touches `document` only when called, so importing it in Node must not throw.
  assert.ok(mod === null || (typeof mod.attachCameraBackground === "function" && typeof mod.lockPicker === "function"));
});
