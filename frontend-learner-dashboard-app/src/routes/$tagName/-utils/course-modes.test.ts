import { describe, expect, it } from "vitest";
import { courseModesOf, installmentPlanOf, modeVersionsOf } from "./course-modes";
import { buildCatalogCards } from "../-components/components/catalog/catalog-cards";
import { resolveCatalogDiscovery } from "../-components/components/catalog/catalog-config";

const version = (packageSessionId: string, sessionName: string | null, enrollInviteId = "inv") => ({
  packageSessionId,
  sessionName,
  enrollInviteId,
});

describe("courseModesOf", () => {
  it("is off unless the site enables it and names two modes", () => {
    const sessions = ["Online", "Offline"];
    expect(courseModesOf(undefined)).toBeNull();
    expect(courseModesOf({ courseModes: { enabled: false, sessions } })).toBeNull();
    expect(courseModesOf({ courseModes: { enabled: true } })).toBeNull();
    expect(courseModesOf({ courseModes: { enabled: true, sessions: ["Online"] } })).toBeNull();
    expect(courseModesOf({ courseModes: { enabled: true, sessions } })).toEqual({ enabled: true, sessions });
  });
});

describe("modeVersionsOf", () => {
  const settings = { enabled: true, sessions: ["Online", "Offline"] };

  it("orders the modes as configured", () => {
    const versions = [version("a", "Offline"), version("b", "Online")];
    expect(modeVersionsOf(versions, settings).map((v) => v.packageSessionId)).toEqual(["b", "a"]);
  });

  it("takes only the named sessions, and only batches that can be enrolled through", () => {
    const batches = [version("a", "2027-2028"), version("b", "online "), version("c", "Offline", "")];
    expect(modeVersionsOf(batches, settings)).toEqual([]);
    const withBoth = [...batches, version("d", "Offline")];
    expect(modeVersionsOf(withBoth, settings).map((v) => v.packageSessionId)).toEqual(["b", "d"]);
  });

  it("pairs the modes of the level on screen", () => {
    const at = (id: string, session: string, levelName: string) => ({ ...version(id, session), levelName });
    const versions = [at("a", "Online", "11"), at("b", "Offline", "11"), at("c", "Online", "12"), at("d", "Offline", "12")];
    expect(modeVersionsOf(versions, settings, "d").map((v) => v.packageSessionId)).toEqual(["c", "d"]);
  });

  it("offers no choice for a single mode, or when the site is not opted in", () => {
    expect(modeVersionsOf([version("a", "Online")], settings)).toEqual([]);
    expect(modeVersionsOf([version("a", "Online"), version("b", "Offline")], null)).toEqual([]);
  });
});

describe("catalogue cards with course modes", () => {
  const row = (id: string, packageSessionId: string, sessionName: string) => ({
    id,
    packageSessionId,
    sessionName,
    title: id,
    description: "",
    price: 100,
    level: "default",
    rating: 0,
    instructor: "",
  });
  const cards = (rows: ReturnType<typeof row>[]) =>
    buildCatalogCards(rows, { grouping: false, languages: [], modeSessions: ["Online", "Offline"] });

  it("merges a course's modes into one card", () => {
    const result = cards([row("polity", "on", "Online"), row("polity", "off", "Offline")]);
    expect(result.map((c) => [c.courseId, c.rows.length])).toEqual([["polity", 2]]);
  });

  it("keeps other batches and other levels on their own cards, under the course's id", () => {
    const class12 = { ...row("polity", "on12", "Online"), level: "Class 12" };
    const result = cards([
      row("gs", "g1", "November 2026-2027"),
      row("polity", "off", "Offline"),
      row("polity", "on", "Online"),
      row("polity", "old", "2025"),
      class12,
    ]);
    expect(result.map((c) => [c.courseId, c.primary.packageSessionId, c.rows.length])).toEqual([
      ["gs", "g1", 1],
      ["polity", "on", 2],
      ["polity", "old", 1],
      ["polity", "on12", 1],
    ]);
  });

  it("does not switch language grouping on, and changes nothing on a site without modes", () => {
    const off = resolveCatalogDiscovery({}, {});
    const on = resolveCatalogDiscovery({}, { courseModes: { enabled: true, sessions: ["Online", "Offline"] } });
    expect([off.grouping, off.modeSessions]).toEqual([false, undefined]);
    expect([on.grouping, on.active, on.modeSessions]).toEqual([false, off.active, ["Online", "Offline"]]);
  });
});

describe("installmentPlanOf", () => {
  const head = (installments: Array<{ installment_number: number; amount: number; due_date?: string }>) => ({
    assigned_fee_value: { installments },
  });

  it("adds fee heads together by instalment number", () => {
    const plan = installmentPlanOf({
      fee_types: [
        head([
          { installment_number: 2, amount: 4500, due_date: "2027-06-07" },
          { installment_number: 1, amount: 4500, due_date: "2027-01-07" },
        ]),
        head([
          { installment_number: 1, amount: 500, due_date: "2027-01-07" },
          { installment_number: 2, amount: 500, due_date: "2027-06-07" },
        ]),
      ],
    });
    expect(plan).toEqual({
      parts: [
        { amount: 5000, dueDate: "2027-01-07" },
        { amount: 5000, dueDate: "2027-06-07" },
      ],
      total: 10000,
    });
  });

  it("puts a one-off fee into the first instalment, as the server bills it on joining", () => {
    const plan = installmentPlanOf({
      fee_types: [
        head([
          { installment_number: 1, amount: 5000 },
          { installment_number: 2, amount: 5000 },
        ]),
        { assigned_fee_value: { amount: 1000, installments: [] } },
      ],
    });
    expect(plan?.parts.map((p) => p.amount)).toEqual([6000, 5000]);
    expect(plan?.total).toBe(11000);
  });

  it("is null for a flexible plan (no template) and for a single instalment", () => {
    expect(installmentPlanOf({ fee_types: [head([])] })).toBeNull();
    expect(installmentPlanOf({ fee_types: [head([{ installment_number: 1, amount: 100 }])] })).toBeNull();
    expect(installmentPlanOf(null)).toBeNull();
  });
});
