// @vitest-environment jsdom
import { afterEach, beforeEach, describe, expect, it, vi } from "vitest";
import React from "react";
import { act } from "react";
import { createRoot, type Root } from "react-dom/client";
import { emitLeadCaptured, leadIdFromResponse, metaUserData, useCatalogueTracking } from "./catalogue-tracking";

/**
 * Meta counts a lead twice when it arrives from the browser pixel and from a
 * server (Conversions API) with no shared event id. Every Lead the site sends
 * carries one: the saved lead's id when the submit endpoint returned it.
 */

describe("leadIdFromResponse", () => {
  it("reads the id a submit endpoint returns", () => {
    expect(leadIdFromResponse("3f2b1c9e-8a7d-4e6f-9b0a-1c2d3e4f5a6b")).toBe("3f2b1c9e-8a7d-4e6f-9b0a-1c2d3e4f5a6b");
    expect(leadIdFromResponse('  "3f2b1c9e-8a7d-4e6f-9b0a-1c2d3e4f5a6b"\n')).toBe("3f2b1c9e-8a7d-4e6f-9b0a-1c2d3e4f5a6b");
  });

  it("ignores sentences, errors and non-strings", () => {
    expect(leadIdFromResponse("You have already submitted this form")).toBeUndefined();
    expect(leadIdFromResponse("error: invalid audience")).toBeUndefined();
    // An institute's duplicate-rejection text can be one word.
    expect(leadIdFromResponse("Duplicate")).toBeUndefined();
    expect(leadIdFromResponse("same-list-repeat")).toBeUndefined();
    expect(leadIdFromResponse("")).toBeUndefined();
    expect(leadIdFromResponse({ id: "x" })).toBeUndefined();
    expect(leadIdFromResponse(undefined)).toBeUndefined();
  });
});

describe("the Lead event a capture sends", () => {
  let root: Root | null = null;
  const fbq = vi.fn();
  const gtag = vi.fn();

  const Tracker = () => {
    useCatalogueTracking({ gtmId: "GTM-TEST" });
    return null;
  };

  beforeEach(async () => {
    fbq.mockReset();
    gtag.mockReset();
    window.fbq = fbq as unknown as Window["fbq"];
    window.gtag = gtag as unknown as Window["gtag"];
    window.dataLayer = [];
    const host = document.createElement("div");
    document.body.appendChild(host);
    root = createRoot(host);
    await act(async () => root!.render(React.createElement(Tracker)));
  });

  afterEach(() => {
    act(() => root?.unmount());
    root = null;
    document.body.innerHTML = "";
  });

  const lastLeadPush = () =>
    (window.dataLayer as Record<string, unknown>[]).filter((e) => e.event === "lead_submitted").pop();

  it("sends the saved lead's id as the pixel eventID and the dataLayer event_id", () => {
    emitLeadCaptured({ sourceType: "WEBSITE_FORM", sourceId: "home:contact", leadId: "lead-1234abcd" });
    expect(fbq).toHaveBeenCalledWith("track", "Lead", { content_name: "home:contact" }, { eventID: "lead-1234abcd" });
    expect(lastLeadPush()).toMatchObject({ lead_id: "lead-1234abcd", event_id: "lead-1234abcd" });
  });

  it("still sends one id per lead when the server returned none (repeat submission, WhatsApp click)", () => {
    emitLeadCaptured({ sourceType: "WHATSAPP_CLICK", sourceId: "button" });
    const options = fbq.mock.calls.at(-1)?.[3] as { eventID?: string } | undefined;
    expect(options?.eventID).toEqual(expect.any(String));
    expect(options?.eventID?.length).toBeGreaterThan(8);
    expect(lastLeadPush()).toMatchObject({ event_id: options?.eventID });
  });

  it("gives two leads two different ids", () => {
    emitLeadCaptured({ sourceType: "WHATSAPP_CLICK", sourceId: "button" });
    emitLeadCaptured({ sourceType: "WHATSAPP_CLICK", sourceId: "button" });
    const [a, b] = fbq.mock.calls.slice(-2).map((c) => (c[3] as { eventID: string }).eventID);
    expect(a).not.toBe(b);
  });
});

describe("metaUserData", () => {
  it("normalises what the visitor typed the way Meta expects", () => {
    expect(
      metaUserData({ email: "  Asha.K@Example.COM ", phone: "+91 98765-43210", fullName: " Asha  Kumari", city: "New Delhi" }),
    ).toEqual({ em: "asha.k@example.com", ph: "919876543210", fn: "asha", ct: "newdelhi" });
  });

  it("drops values that are not usable and returns nothing when none are", () => {
    expect(metaUserData({ email: "not-an-email", phone: "12", fullName: "  ", city: "" })).toBeUndefined();
    expect(metaUserData(undefined)).toBeUndefined();
    expect(metaUserData({ phone: "9876543210" })).toEqual({ ph: "9876543210" });
  });
});

describe("Meta advanced matching on the Lead event", () => {
  let root: Root | null = null;
  const fbq = vi.fn();
  const contact = { email: "asha@example.com", phone: "+91 98765 43210", fullName: "Asha Kumari", city: "Pune" };

  const mount = async (metaAdvancedMatching?: boolean) => {
    const Tracker = () => {
      useCatalogueTracking({ metaPixelId: "1234567890", metaAdvancedMatching });
      return null;
    };
    const host = document.createElement("div");
    document.body.appendChild(host);
    root = createRoot(host);
    await act(async () => root!.render(React.createElement(Tracker)));
  };

  beforeEach(() => {
    fbq.mockReset();
    window.fbq = fbq as unknown as Window["fbq"];
    window.dataLayer = [];
  });

  afterEach(() => {
    act(() => root?.unmount());
    root = null;
    document.body.innerHTML = "";
  });

  it("re-inits the site's Pixel with the typed details right before the Lead when the site turned it on", async () => {
    await mount(true);
    fbq.mockReset();
    emitLeadCaptured({ sourceType: "AUDIENCE_CAMPAIGN", sourceId: "aud-1", leadId: "lead-1234abcd", contact });
    expect(fbq.mock.calls).toEqual([
      ["init", "1234567890", { em: "asha@example.com", ph: "919876543210", fn: "asha", ct: "pune" }],
      ["track", "Lead", { content_name: "aud-1" }, { eventID: "lead-1234abcd" }],
    ]);
  });

  it("sends no personal details when the site has not turned it on", async () => {
    await mount(undefined);
    fbq.mockReset();
    emitLeadCaptured({ sourceType: "AUDIENCE_CAMPAIGN", sourceId: "aud-1", leadId: "lead-1234abcd", contact });
    expect(fbq.mock.calls).toEqual([["track", "Lead", { content_name: "aud-1" }, { eventID: "lead-1234abcd" }]]);
  });

  it("never puts the typed details on the window event or in the dataLayer", async () => {
    await mount(true);
    const seen: unknown[] = [];
    const spy = (e: Event) => seen.push((e as CustomEvent).detail);
    window.addEventListener("vacademy:lead-captured", spy);
    emitLeadCaptured({ sourceType: "AUDIENCE_CAMPAIGN", sourceId: "aud-1", contact });
    window.removeEventListener("vacademy:lead-captured", spy);
    expect(JSON.stringify(seen)).not.toContain("asha");
    expect(JSON.stringify(window.dataLayer)).not.toContain("asha");
  });
});
