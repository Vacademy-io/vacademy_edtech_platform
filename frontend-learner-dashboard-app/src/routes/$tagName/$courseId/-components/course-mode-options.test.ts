// @vitest-environment jsdom
import { afterEach, describe, expect, it, vi } from "vitest";

const api = vi.hoisted(() => ({ invite: vi.fn(), schedule: vi.fn() }));
vi.mock("../../-services/course-levels-service", () => ({
  getOpenEnrollInvite: api.invite,
  invitePaymentEntryFor: (invite: any) => invite.package_session_to_payment_options[0],
}));
vi.mock("@/components/common/enroll-by-invite/-services/enroll-invite-services", () => ({
  fetchCpoSchedule: api.schedule,
}));

import React, { act } from "react";
import { createRoot, type Root } from "react-dom/client";
import { CourseModeOptions, type ModePurchase } from "./CourseModeOptions";

(globalThis as any).IS_REACT_ACT_ENVIRONMENT = true;
(globalThis as any).ResizeObserver = class {
  observe() {}
  unobserve() {}
  disconnect() {}
};

const invite = (psId: string, type: string, price: number, availability = "AVAILABLE") => ({
  availability_status: availability,
  package_session_to_payment_options: [
    {
      package_session_id: psId,
      payment_option: { id: `opt-${psId}`, type, payment_plans: [{ actual_price: price, elevated_price: 0, currency: "INR" }] },
    },
  ],
});
const schedule = {
  fee_types: [
    {
      assigned_fee_value: {
        amount: 10000,
        installments: [
          { installment_number: 1, amount: 5000, due_date: "2027-06-07" },
          { installment_number: 2, amount: 5000, due_date: "2027-12-07" },
        ],
      },
    },
  ],
};
const version = (psId: string, sessionName: string) =>
  ({ packageSessionId: psId, sessionName, enrollInviteId: `full-${psId}`, source: "catalogue" }) as any;

let root: Root | null = null;
let box: HTMLDivElement;
const render = async (props: Partial<React.ComponentProps<typeof CourseModeOptions>> = {}) => {
  const bought: ModePurchase[] = [];
  box = document.body.appendChild(document.createElement("div"));
  root = createRoot(box);
  await act(async () => {
    root!.render(
      React.createElement(CourseModeOptions, {
        instituteId: "i",
        versions: [version("on", "Online"), version("off", "Offline")],
        installmentInvites: { on: "inst-on" },
        onPurchase: (p) => bought.push(p),
        ...props,
      }),
    );
  });
  await act(async () => {});
  return bought;
};
const buyButton = () => [...box.querySelectorAll("button")].find((b) => /Buy|courseDetails\.modes\.buy/.test(b.textContent ?? ""));
const radios = () => box.querySelectorAll('[role="radio"]').length;

afterEach(() => {
  act(() => root?.unmount());
  root = null;
  document.body.innerHTML = "";
});

describe("CourseModeOptions", () => {
  it("sells an AVAILABLE invite, in full or in instalments", async () => {
    api.invite.mockImplementation(async (_i: string, id: string) =>
      id === "inst-on" ? invite("on", "CPO", 10000) : invite(id.replace("full-", ""), "ONE_TIME", 9000),
    );
    api.schedule.mockResolvedValue(schedule);
    const bought = await render();
    expect(radios()).toBe(2);
    act(() => buyButton()!.click());
    expect(bought).toEqual([{ packageSessionId: "on", enrollInviteId: "full-on", price: 9000 }]);
  });

  it("offers a fee-plan batch in instalments only", async () => {
    api.invite.mockImplementation(async (_i: string, id: string) => invite(id.replace("full-", ""), "CPO", 10000));
    api.schedule.mockResolvedValue(schedule);
    const bought = await render({ installmentInvites: undefined });
    expect(radios()).toBe(1);
    act(() => buyButton()!.click());
    expect(bought).toEqual([{ packageSessionId: "on", enrollInviteId: "full-on", price: 10000 }]);
  });

  it("opens on the batch the page is on", async () => {
    api.invite.mockImplementation(async (_i: string, id: string) => invite(id.replace("full-", ""), "ONE_TIME", 100));
    const bought = await render({ installmentInvites: undefined, initialPackageSessionId: "off" });
    act(() => buyButton()!.click());
    expect(bought[0]?.packageSessionId).toBe("off");
  });

  it("shows no button for a closed invite", async () => {
    api.invite.mockImplementation(async (_i: string, id: string) => invite(id.replace("full-", ""), "ONE_TIME", 100, "EXPIRED"));
    await render({ installmentInvites: undefined });
    expect(buyButton()).toBeUndefined();
  });
});
