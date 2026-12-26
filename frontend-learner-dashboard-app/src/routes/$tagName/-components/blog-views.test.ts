// @vitest-environment jsdom
import { afterEach, describe, expect, it, vi } from "vitest";
import { BlogService, cameFromSearch } from "../-services/blog-service";

describe("counting blog readers", () => {
  afterEach(() => vi.unstubAllGlobals());

  it("knows a search engine from the page the reader came from", () => {
    expect(cameFromSearch("https://www.google.com/")).toBe(true);
    expect(cameFromSearch("https://www.google.co.in/search?q=x")).toBe(true);
    expect(cameFromSearch("https://duckduckgo.com/")).toBe(true);
    expect(cameFromSearch("https://notgoogle.com/")).toBe(false);
    expect(cameFromSearch("https://facebook.com/")).toBe(false);
    expect(cameFromSearch("")).toBe(false);
  });

  it("sends the reader as a text/plain beacon (a JSON one would be dropped by CORS)", async () => {
    const sendBeacon = vi.fn(() => true);
    vi.stubGlobal("navigator", { sendBeacon });
    BlogService.recordView("post-1", "visitor-123", "https://www.google.com/");
    const [url, blob] = sendBeacon.mock.calls[0] as unknown as [string, Blob];
    expect(url).toMatch(/\/admin-core-service\/public\/catalogue-blog\/v1\/post\/view$/);
    expect(blob.type).toBe("text/plain");
    const text = await new Promise<string>((resolve) => {
      const r = new FileReader();
      r.onload = () => resolve(String(r.result));
      r.readAsText(blob);
    });
    expect(JSON.parse(text)).toEqual({ post_id: "post-1", visitor_key: "visitor-123", from_search: true });
  });
});
