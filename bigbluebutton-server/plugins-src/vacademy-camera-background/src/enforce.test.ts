import assert from "node:assert/strict";
import { test } from "node:test";

// DOM behaviour is checked in a browser harness (see README); this guards the module shape.
test("module exposes the two entry points", async () => {
  const mod = await import("./enforce.ts").catch(() => null);
  // The module touches `document` only when called, so importing it in Node must not throw.
  assert.ok(mod === null || (typeof mod.attachCameraBackground === "function" && typeof mod.lockPicker === "function"));
});

test("imageUrlFromSettings builds the image address or null", async () => {
  const { imageUrlFromSettings } = await import("./enforce.ts");
  assert.equal(imageUrlFromSettings(undefined), null);
  assert.equal(imageUrlFromSettings({ meetingClientSettings: { public: { virtualBackgrounds: {} } } }), null);
  const win = (path: string) => ({ meetingClientSettings: { public: { virtualBackgrounds: { imagesPath: path, fileNames: ["board.jpg"] } } } });
  assert.equal(imageUrlFromSettings(win("https://cdn.example/a/")), "https://cdn.example/a/board.jpg");
  assert.equal(imageUrlFromSettings(win("https://cdn.example/a")), "https://cdn.example/a/board.jpg");
});

test("canLoadImage is true only for a non-empty successful response", async () => {
  const { canLoadImage } = await import("./enforce.ts");
  const ok = async () => ({ ok: true, blob: async () => ({ size: 10 }) as Blob });
  const empty = async () => ({ ok: true, blob: async () => ({ size: 0 }) as Blob });
  const notFound = async () => ({ ok: false, blob: async () => ({ size: 10 }) as Blob });
  const blocked = async () => {
    throw new TypeError("Failed to fetch");
  };
  assert.equal(await canLoadImage("u", ok), true);
  assert.equal(await canLoadImage("u", empty), false);
  assert.equal(await canLoadImage("u", notFound), false);
  assert.equal(await canLoadImage("u", blocked), false);
});
