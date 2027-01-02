// @vitest-environment jsdom
import { afterEach, describe, expect, it, vi } from "vitest";

/**
 * The cart checkout's WhatsApp check. verify-generic-whatsapp-otp answers a
 * wrong code with HTTP 200 and `false`, so a check that only waits for the
 * request to succeed lets any code through. Only `true` may verify the number.
 */

const h = vi.hoisted(() => ({ post: vi.fn(), error: vi.fn(), success: vi.fn() }));

vi.mock("axios", () => ({
  default: {
    post: h.post,
    get: vi.fn(async () => ({ data: {} })),
    isAxiosError: (e: unknown) => !!(e as { isAxiosError?: boolean })?.isAxiosError,
  },
}));
vi.mock("sonner", () => ({ toast: { info: vi.fn(), error: h.error, success: h.success } }));
vi.mock("react-i18next", async (importOriginal) => ({
  ...(await importOriginal<typeof import("react-i18next")>()),
  useTranslation: () => ({ t: (key: string) => key, i18n: undefined }),
}));
vi.mock("react-phone-input-2", async () => {
  const { createElement } = await import("react");
  return {
    default: (props: { value: string; onChange: (value: string) => void }) =>
      createElement("input", {
        "data-testid": "phone",
        value: props.value,
        onChange: (e: { target: { value: string } }) => props.onChange(e.target.value),
      }),
  };
});
vi.mock("react-phone-input-2/lib/bootstrap.css", () => ({}));
vi.mock("@/components/common/checkout-tax/use-checkout-tax", () => ({ useCheckoutTax: () => ({ components: [] }) }));
vi.mock("@/lib/phone-validation", () => ({ isValidPhoneValue: () => true }));
vi.mock("@/hooks/use-preferred-phone-countries", () => ({
  phoneFieldHasInput: () => false,
  usePreferredPhoneCountries: () => ({ defaultCountry: "in", preferredCountries: [] }),
}));
vi.mock("@/lib/auth/sessionUtility", () => ({
  getAccessToken: async () => null,
  isTokenExpired: () => true,
}));
vi.mock("@capacitor/preferences", () => ({
  Preferences: { get: async () => ({ value: null }), set: async () => {} },
}));
vi.mock("@/components/common/layout-container/sidebar/utils", async (importOriginal) => ({
  ...(await importOriginal<typeof import("@/components/common/layout-container/sidebar/utils")>()),
  getTerminology: (_term: string, fallback: string) => fallback,
}));
vi.mock("../../-services/custom-fields-service", () => ({ getBooksPreferenceFieldId: async () => null }));
vi.mock("@/services/auth-cycle-service", () => ({ performFullAuthCycle: vi.fn() }));
vi.mock("@/services/signup-api", () => ({ loginEnrolledUser: vi.fn() }));
vi.mock("./AddressForm", () => ({ AddressForm: () => null }));

import React, { act } from "react";
import { createRoot, type Root } from "react-dom/client";
import { CheckoutForm } from "./CheckoutForm";

(globalThis as { IS_REACT_ACT_ENVIRONMENT?: boolean }).IS_REACT_ACT_ENVIRONMENT = true;

let root: Root | null = null;

const setInput = async (input: HTMLInputElement, value: string) => {
  await act(async () => {
    const setter = Object.getOwnPropertyDescriptor(HTMLInputElement.prototype, "value")!.set!;
    setter.call(input, value);
    input.dispatchEvent(new Event("input", { bubbles: true }));
  });
};
const button = (label: string) =>
  Array.from(document.querySelectorAll("button")).find((b) => b.textContent === label);
const click = async (el: HTMLElement) => {
  await act(async () => {
    el.click();
  });
};

/** Opens the checkout, sends the code to a number and types `code`. */
const enterCode = async (code: string) => {
  const host = document.createElement("div");
  document.body.appendChild(host);
  root = createRoot(host);
  await act(async () => {
    root!.render(
      React.createElement(CheckoutForm, {
        open: true,
        onOpenChange: () => {},
        instituteId: "inst-1",
        totalAmount: 100,
        items: [{ enrollInviteId: "inv-1" }],
      }),
    );
  });
  await setInput(document.querySelector('[data-testid="phone"]') as HTMLInputElement, "919876543210");
  await click(button("checkoutForm.buttons.verify")!);
  const otpInput = document.querySelector('input[placeholder="checkoutForm.placeholders.otp"]') as HTMLInputElement;
  await setInput(otpInput, code);
};

const verifyCalls = () =>
  h.post.mock.calls.filter(([url]) => String(url).includes("verify-generic-whatsapp-otp"));

afterEach(() => {
  act(() => root?.unmount());
  root = null;
  document.body.innerHTML = "";
  h.post.mockReset();
  h.error.mockReset();
  h.success.mockReset();
});

describe("cart checkout WhatsApp code", () => {
  it("does not verify the number when the server says the code is wrong", async () => {
    h.post.mockImplementation(async (url: string) =>
      String(url).includes("verify-generic-whatsapp-otp") ? { data: false } : { data: "sent" },
    );
    await enterCode("000000");
    await click(button("checkoutForm.buttons.verifyOtp")!);

    expect(verifyCalls()).toHaveLength(1);
    expect(verifyCalls()[0][1]).toEqual(expect.objectContaining({ phone_number: "919876543210", otp: "000000" }));
    expect(h.error).toHaveBeenCalledWith("checkoutForm.toast.otpInvalid");
    expect(h.success).not.toHaveBeenCalledWith("checkoutForm.toast.phoneVerified");
    // The code box and its button stay, so the buyer can try again.
    expect(button("checkoutForm.buttons.verifyOtp")).toBeDefined();
  });

  it("verifies the number when the server confirms the code", async () => {
    h.post.mockImplementation(async (url: string) =>
      String(url).includes("verify-generic-whatsapp-otp") ? { data: true } : { data: "sent" },
    );
    await enterCode("123456");
    await click(button("checkoutForm.buttons.verifyOtp")!);

    expect(h.success).toHaveBeenCalledWith("checkoutForm.toast.phoneVerified");
    expect(h.error).not.toHaveBeenCalled();
    expect(button("checkoutForm.buttons.verifyOtp")).toBeUndefined();
  });

  it("treats a refused request as a wrong code", async () => {
    h.post.mockImplementation(async (url: string) => {
      if (String(url).includes("verify-generic-whatsapp-otp")) {
        throw Object.assign(new Error("Bad Request"), { isAxiosError: true, response: { status: 400 } });
      }
      return { data: "sent" };
    });
    await enterCode("111111");
    await click(button("checkoutForm.buttons.verifyOtp")!);

    expect(h.error).toHaveBeenCalledWith("checkoutForm.toast.otpInvalid");
    expect(h.success).not.toHaveBeenCalledWith("checkoutForm.toast.phoneVerified");
  });
});
