import { describe, expect, it } from "vitest";
import { liveSessionsToCatalogRows, resolveCatalogLiveSessions } from "./catalog-live-session-rows";
import type { CatalogueLiveSession } from "@/services/live-session-catalogue";

const session = (over: Partial<CatalogueLiveSession> = {}): CatalogueLiveSession => ({
  session_id: "s1",
  schedule_id: "sch1",
  title: "Test Webinar",
  subject: null,
  description_text: null,
  starts_at: "2026-12-23T12:30:00Z",
  ends_at: "2026-12-23T13:00:00Z",
  timezone: "Asia/Kolkata",
  is_paid: false,
  price: null,
  currency: null,
  registration_url: "https://learning.example.org/register/live-class?sessionId=s1",
  image_url: "https://cdn.example.org/poster.png",
  ...over,
});

const when = () => "Dec 23, 2026, 6:00 PM IST";

describe("resolveCatalogLiveSessions", () => {
  it("is off unless enabled is true", () => {
    expect(resolveCatalogLiveSessions(undefined)).toBeNull();
    expect(resolveCatalogLiveSessions({})).toBeNull();
    expect(resolveCatalogLiveSessions({ enabled: false, tags: "x" })).toBeNull();
  });

  it("defaults the tag, window and limit, and caps them", () => {
    expect(resolveCatalogLiveSessions({ enabled: true })).toEqual({ tags: "live sessions", days: 90, limit: 24 });
    expect(resolveCatalogLiveSessions({ enabled: true, tags: " webinar ", days: 9999, limit: 500 })).toEqual({
      tags: "webinar",
      days: 365,
      limit: 50,
    });
  });
});

describe("liveSessionsToCatalogRows", () => {
  it("maps a free class to a row tagged for the category, opening its registration page", () => {
    const [row] = liveSessionsToCatalogRows([session()], { tags: "live sessions" }, when);
    expect(row).toMatchObject({
      id: "s1",
      title: "Test Webinar",
      package_name: "Test Webinar",
      price: 0,
      min_plan_actual_price: 0,
      comma_separeted_tags: "live sessions",
      thumbnail: "https://cdn.example.org/poster.png",
      course_preview_image_media_id: "https://cdn.example.org/poster.png",
      description: "Dec 23, 2026, 6:00 PM IST",
      createdAt: "2026-12-23T12:30:00Z",
      liveSessionRegistrationUrl: "https://learning.example.org/register/live-class?sessionId=s1",
    });
  });

  it("prices paid classes, adds the description, and falls back for a missing image and URL", () => {
    const [row] = liveSessionsToCatalogRows(
      [session({ is_paid: true, price: 499, currency: "INR", description_text: "Ask the doctor", image_url: null, registration_url: null })],
      { tags: "live sessions" },
      when,
    );
    expect(row.price).toBe(499);
    expect(row.currency).toBe("INR");
    expect(row.description).toBe("Dec 23, 2026, 6:00 PM IST · Ask the doctor");
    expect(row.thumbnail).toBe("/api/placeholder/300/200");
    expect(row.course_preview_image_media_id).toBeNull();
    expect(row.liveSessionRegistrationUrl).toBe("/register/live-class?sessionId=s1");
  });

  it("lists a class with several dates once, at its soonest date", () => {
    const rows = liveSessionsToCatalogRows(
      [
        session({ schedule_id: "b", starts_at: "2026-12-30T12:30:00Z" }),
        session({ schedule_id: "a", starts_at: "2026-12-23T12:30:00Z" }),
        session({ session_id: "s2", schedule_id: "c", title: "Other" }),
      ],
      { tags: "live sessions" },
      when,
    );
    expect(rows.map((r) => [r.id, r.createdAt])).toEqual([
      ["s1", "2026-12-23T12:30:00Z"],
      ["s2", "2026-12-23T12:30:00Z"],
    ]);
  });
});
