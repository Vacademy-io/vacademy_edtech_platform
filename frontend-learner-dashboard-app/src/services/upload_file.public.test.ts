import { beforeEach, describe, expect, it, vi } from "vitest";

const post = vi.hoisted(() =>
  vi.fn(async () => ({ data: { id: "f1", url: "https://upload.example/put" } }))
);
const put = vi.hoisted(() => vi.fn(async () => ({})));

vi.mock("axios", () => ({ default: { post, put } }));
vi.mock("@/constants/urls", () => ({ GET_SIGNED_URL_PUBLIC: "/public/get-signed-url" }));
vi.mock("@/lib/auth/axiosInstance", () => ({ default: {} }));
vi.mock("@/lib/http/etagClient", () => ({ getWithETag: vi.fn() }));
vi.mock("@/lib/download/save-file", () => ({ saveFile: vi.fn() }));

import { UploadFilePublic } from "./upload_file";

const sentBody = () => (post.mock.calls.at(-1) as unknown[] | undefined)?.[1] as Record<string, unknown>;
const file = () => new File(["x"], "My CV.pdf", { type: "application/pdf" });

describe("UploadFilePublic", () => {
  beforeEach(() => {
    post.mockClear();
    put.mockClear();
  });

  it("asks for an upload link tied to the form it is given", async () => {
    await expect(UploadFilePublic(file(), "CUSTOM_FIELD", "PUBLIC_UPLOAD", "aud-1")).resolves.toBe("f1");
    expect(sentBody()).toMatchObject({ source: "CUSTOM_FIELD", source_id: "PUBLIC_UPLOAD", form_id: "aud-1" });
  });

  it("sends no form id when the page has none", async () => {
    await UploadFilePublic(file());
    expect(sentBody()).not.toHaveProperty("form_id");
    expect(put).toHaveBeenCalledWith("https://upload.example/put", expect.any(File));
  });
});
