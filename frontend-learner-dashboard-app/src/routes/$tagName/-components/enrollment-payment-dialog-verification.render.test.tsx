// @vitest-environment jsdom
import { act } from "react";
import { createRoot, type Root } from "react-dom/client";
import axios from "axios";
import { toast } from "sonner";
import { afterEach, beforeEach, describe, expect, it, vi } from "vitest";
import {
  checkVerificationCode,
  sendVerificationCode,
} from "@/routes/product-pages/$productPageCode/-services/field-verification-service";
import { LIVE_SESSION_REQUEST_OTP } from "@/constants/urls";
import { EnrollmentPaymentDialog } from "./EnrollmentPaymentDialog";

vi.mock("@/config/baseUrl", () => ({ BACKEND_BASE_URL: "https://api.test" }));
vi.mock("axios", async (original) => {
  const real = await original<typeof import("axios")>();
  return { ...real, default: Object.assign({}, real.default, { post: vi.fn() }) };
});
vi.mock("sonner", () => ({ toast: { success: vi.fn(), error: vi.fn() } }));
vi.mock("react-i18next", () => ({ useTranslation: () => ({ t: (key: string) => key }) }));
vi.mock("@/i18n", () => ({ default: { language: "en" } }));
vi.mock("@/components/common/layout-container/sidebar/utils", () => ({ getTerminology: () => "Book" }));
vi.mock("@/routes/product-pages/$productPageCode/-services/field-verification-service", () => ({
  sendVerificationCode: vi.fn(async () => {}),
  checkVerificationCode: vi.fn(async () => true),
}));
// A plain input in place of the country-code widget: it hands back digits, as the real one does.
vi.mock("react-phone-input-2", () => ({
  default: ({ value, onChange }: { value: string; onChange: (v: string) => void }) => (
    <input name="phone" value={value} onChange={(e) => onChange(e.target.value)} />
  ),
}));
vi.mock("@/hooks/use-preferred-phone-countries", () => ({
  usePreferredPhoneCountries: () => ({ defaultCountry: "in", preferredCountries: ["in"] }),
  phoneFieldHasInput: () => false,
}));
vi.mock("@stripe/stripe-js/pure", () => ({ loadStripe: vi.fn(async () => null) }));
vi.mock("@stripe/react-stripe-js", () => ({
  Elements: () => null,
  CardElement: () => null,
  useStripe: () => null,
  useElements: () => null,
}));
vi.mock("@/components/common/enroll-by-invite/-components/razorpay-checkout-form", () => ({
  RazorpayCheckoutForm: () => null,
}));
vi.mock("@/components/common/enroll-by-invite/-components/cashfree-checkout-form", () => ({
  CashfreeCheckoutForm: () => null,
}));
vi.mock("@/services/cashfree-payment", () => ({ getCashfreeReturnUrl: () => "" }));
vi.mock("@/lib/http/clientCache", () => ({ cachedGet: vi.fn(async () => ({})) }));
vi.mock("@/components/common/coupon/use-coupons-enabled", () => ({ useCouponsEnabled: () => false }));
vi.mock("@/components/common/checkout-tax/use-checkout-tax", () => ({ useCheckoutTax: () => null }));
vi.mock("@/components/common/checkout-tax/checkout-tax", () => ({ taxBreakup: () => null }));
const coupon = { state: { appliedCode: null, discount: 0 }, clear: () => {}, setCode: () => {}, apply: () => {} };
vi.mock("@/components/common/coupon/use-checkout-coupon", () => ({ useCheckoutCoupon: () => coupon }));
vi.mock("@/components/common/coupon/CouponInput", () => ({ CouponInput: () => null }));
vi.mock("@/components/common/enroll-by-invite/-services/enroll-invite-services", () => ({
  fetchCpoSchedule: vi.fn(),
}));
vi.mock("@/lib/auth/existing-account-sign-in", () => ({
  isExistingAccountWithoutSession: () => false,
  sendExistingAccountToSignIn: vi.fn(),
}));

(globalThis as Record<string, unknown>).IS_REACT_ACT_ENVIRONMENT = true;

const typeInto = (input: HTMLInputElement, value: string) => {
  const setter = Object.getOwnPropertyDescriptor(HTMLInputElement.prototype, "value")!.set!;
  setter.call(input, value);
  input.dispatchEvent(new Event("input", { bubbles: true }));
};

const button = (text: string) =>
  Array.from(document.body.querySelectorAll("button")).find((b) => b.textContent?.trim() === text) as
    | HTMLButtonElement
    | undefined;

const text = () => document.body.textContent ?? "";

describe("EnrollmentPaymentDialog buyer verification", () => {
  let host: HTMLDivElement;
  let root: Root;
  let quietConsole: { mockRestore: () => void };

  const open = async (verification?: "email" | "whatsapp") => {
    await act(async () =>
      root.render(
        <EnrollmentPaymentDialog
          open
          onOpenChange={() => {}}
          instituteId="inst-1"
          courseData={{ id: "c-1", title: "Nursing Foundations", price: 499, packageSessionId: "ps-1", enrollInviteId: "inv-1" }}
          onSuccess={() => {}}
          verification={verification}
        />,
      ),
    );
    // The dialog resets its form a moment after opening.
    await act(async () => {
      vi.advanceTimersByTime(150);
    });
  };

  const click = async (el: HTMLElement | undefined) => {
    expect(el).toBeTruthy();
    await act(async () => {
      el!.click();
    });
  };

  const phoneInput = () => document.body.querySelector('input[name="phone"]') as HTMLInputElement;
  const codeInput = () =>
    document.body.querySelector('input[placeholder="enrollmentPaymentDialog.enterOtpPlaceholder"]') as HTMLInputElement | null;
  const continueButton = () => button("enrollmentPaymentDialog.continueToPayment");

  beforeEach(() => {
    vi.useFakeTimers();
    // The invite lookup fails, so no payment plan loads: the email step is all there is.
    vi.stubGlobal("fetch", vi.fn(() => Promise.reject(new Error("offline"))));
    quietConsole = vi.spyOn(console, "error").mockImplementation(() => {});
    host = document.body.appendChild(document.createElement("div"));
    root = createRoot(host);
    vi.mocked(sendVerificationCode).mockClear();
    vi.mocked(checkVerificationCode).mockReset();
    vi.mocked(axios.post).mockReset();
    vi.mocked(toast.error).mockClear();
  });

  afterEach(async () => {
    await act(async () => root.unmount());
    host.remove();
    vi.unstubAllGlobals();
    quietConsole.mockRestore();
    vi.useRealTimers();
  });

  it("sends the code to WhatsApp and lets the buyer pay only once that number is verified", async () => {
    await open("whatsapp");

    expect(text()).toContain("enrollmentPaymentDialog.whatsappVerificationHeading");
    expect(text()).toContain("enrollmentPaymentDialog.whatsappNumberLabel");
    expect(text()).not.toContain("enrollmentPaymentDialog.emailVerificationHeading");
    expect(button("enrollmentPaymentDialog.sendWhatsappCode")?.disabled).toBe(true);
    expect(continueButton()?.disabled).toBe(true);

    await act(async () => typeInto(phoneInput(), "919876543210"));
    expect(button("enrollmentPaymentDialog.sendWhatsappCode")?.disabled).toBe(false);
    await click(button("enrollmentPaymentDialog.sendWhatsappCode"));

    expect(sendVerificationCode).toHaveBeenCalledWith({ channel: "WHATSAPP", value: "919876543210", instituteId: "inst-1" });
    expect(axios.post).not.toHaveBeenCalled();
    expect(text()).toContain("enrollmentPaymentDialog.enterWhatsappCode");

    // A wrong code is an answer (false), not an error: the buyer stays on this step.
    vi.mocked(checkVerificationCode).mockResolvedValueOnce(false);
    await act(async () => typeInto(codeInput()!, "111111"));
    await click(button("enrollmentPaymentDialog.verifyWhatsappCode"));
    expect(checkVerificationCode).toHaveBeenCalledWith({ channel: "WHATSAPP", value: "919876543210", code: "111111" });
    expect(toast.error).toHaveBeenCalledWith("enrollmentPaymentDialog.whatsappCodeWrong");
    expect(continueButton()?.disabled).toBe(true);

    vi.mocked(checkVerificationCode).mockResolvedValueOnce(true);
    await act(async () => typeInto(codeInput()!, "123456"));
    await click(button("enrollmentPaymentDialog.verifyWhatsappCode"));
    expect(text()).toContain("enrollmentPaymentDialog.whatsappVerified");
    expect(continueButton()?.disabled).toBe(false);

    // A different number is not the verified one.
    await act(async () => typeInto(phoneInput(), "919876543211"));
    expect(text()).not.toContain("enrollmentPaymentDialog.whatsappVerified");
    expect(continueButton()?.disabled).toBe(true);
    expect(button("enrollmentPaymentDialog.sendWhatsappCode")).toBeTruthy();
  });

  it("keeps the email code when the site has not asked for WhatsApp", async () => {
    vi.mocked(axios.post).mockResolvedValue({ data: {} });
    await open();

    expect(text()).toContain("enrollmentPaymentDialog.emailVerificationHeading");
    expect(text()).toContain("enrollmentPaymentDialog.phoneNumberLabel");

    await act(async () =>
      typeInto(document.body.querySelector('input[type="email"]') as HTMLInputElement, "asha@example.com"),
    );
    await click(button("leadCollectionModal.sendOtp"));

    expect(axios.post).toHaveBeenCalledWith(
      LIVE_SESSION_REQUEST_OTP,
      { to: "asha@example.com" },
      expect.objectContaining({ params: { instituteId: "inst-1" } }),
    );
    expect(sendVerificationCode).not.toHaveBeenCalled();
    expect(text()).toContain("enrollmentPaymentDialog.enterSixDigitOtp");
  });
});
