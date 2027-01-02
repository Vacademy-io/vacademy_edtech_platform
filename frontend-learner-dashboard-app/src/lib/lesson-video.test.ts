// @vitest-environment jsdom
import { beforeEach, describe, expect, it, vi } from "vitest";

const get = vi.fn();
const getPublicUrl = vi.fn();
vi.mock("@/lib/auth/axiosInstance", () => ({ default: { get: (...a: unknown[]) => get(...a) } }));
vi.mock("@/services/upload_file", () => ({ getPublicUrl: (id: string) => getPublicUrl(id) }));

import { getLessonVideoUrl, isLockedStream, plainLinkOf } from "./lesson-video";

describe("getLessonVideoUrl", () => {
    beforeEach(() => {
        get.mockReset();
        getPublicUrl.mockReset().mockResolvedValue("https://files/plain.mp4?sig");
    });

    it("uses the locked pieces when they are ready, without asking for the plain link", async () => {
        get.mockResolvedValue({ data: { streamPath: "/media-service/public/lesson-video/v1/index.m3u8?t=p" } });
        const url = await getLessonVideoUrl("f1");
        expect(isLockedStream(url)).toBe(true);
        expect(getPublicUrl).not.toHaveBeenCalled();
    });

    it("uses the ordinary link while a video is being prepared", async () => {
        get.mockResolvedValue({ data: { url: "https://files/a.mp4?sig" } });
        expect(await getLessonVideoUrl("f1")).toBe("https://files/a.mp4?sig");
    });

    it("falls back when the server does not know the route", async () => {
        get.mockRejectedValue(new Error("404"));
        expect(await getLessonVideoUrl("f1")).toBe("https://files/plain.mp4?sig");
    });

    it("leaves web addresses alone", async () => {
        expect(await getLessonVideoUrl("https://youtu.be/x")).toBe("https://youtu.be/x");
        expect(get).not.toHaveBeenCalled();
    });

    it("finds the file behind a locked video for the fallback", async () => {
        await plainLinkOf("https://x/media-service/public/lesson-video/v1/index.m3u8?t=f1.1800000000.sig");
        expect(getPublicUrl).toHaveBeenCalledWith("f1");
    });
});
