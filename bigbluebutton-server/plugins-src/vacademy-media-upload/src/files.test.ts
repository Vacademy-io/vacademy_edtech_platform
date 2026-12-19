import assert from "node:assert/strict";
import { test } from "node:test";
import { MAX_MP3_BYTES, MAX_MP4_BYTES, checkFile, errorMessage } from "./files.ts";

test("only MP3 and MP4, any letter case", () => {
  assert.equal(checkFile("song.mp3", 10), null);
  assert.equal(checkFile("CLIP.MP4 ", 10), null);
  assert.equal(checkFile("notes.pdf", 10), "unsupported_type");
  assert.equal(checkFile("song.mp3.exe", 10), "unsupported_type");
});

test("size limits differ by type", () => {
  assert.equal(checkFile("a.mp3", MAX_MP3_BYTES), null);
  assert.equal(checkFile("a.mp3", MAX_MP3_BYTES + 1), "too_large");
  assert.equal(checkFile("a.mp4", MAX_MP3_BYTES + 1), null);
  assert.equal(checkFile("a.mp4", MAX_MP4_BYTES + 1), "too_large");
  assert.equal(checkFile("a.mp4", 0), "empty");
});

test("unknown server codes still get a readable message", () => {
  assert.match(errorMessage("something_new"), /try again/i);
});
