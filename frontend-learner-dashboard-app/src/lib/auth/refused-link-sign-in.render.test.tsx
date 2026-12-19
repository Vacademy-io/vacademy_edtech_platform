// @vitest-environment jsdom
import { act } from "react";
import { createRoot, type Root } from "react-dom/client";
import axios from "axios";
import { afterEach, beforeEach, describe, expect, it, vi } from "vitest";
import { RefusedLinkSignIn } from "@/routes/study-library/live-class/$username/components/RefusedLinkSignIn";

vi.mock("react-i18next", () => ({
  useTranslation: () => ({
    t: (key: string) => key,
  }),
}));

(globalThis as Record<string, unknown>).IS_REACT_ACT_ENVIRONMENT = true;

describe("RefusedLinkSignIn", () => {
  let host: HTMLDivElement;
  let root: Root;
  const onSignedIn = vi.fn(async () => {});
  const post = vi.spyOn(axios, "post");

  const button = (label: string) =>
    Array.from(host.querySelectorAll("button")).find((b) => b.textContent?.includes(label))!;
  const click = (el: Element) => act(async () => void el.dispatchEvent(new MouseEvent("click", { bubbles: true })));
  const typeCode = (value: string) =>
    act(async () => {
      const input = host.querySelector("input")!;
      Object.getOwnPropertyDescriptor(HTMLInputElement.prototype, "value")!.set!.call(input, value);
      input.dispatchEvent(new Event("input", { bubbles: true }));
    });
  const submit = () =>
    act(async () => {
      const form = host.querySelector("form")!;
      // twice, as a double tap does
      form.dispatchEvent(new Event("submit", { bubbles: true, cancelable: true }));
      form.dispatchEvent(new Event("submit", { bubbles: true, cancelable: true }));
    });

  beforeEach(async () => {
    vi.spyOn(console, "error").mockImplementation(() => {});
    window.history.replaceState(null, "", "/study-library/live-class/asha");
    host = document.body.appendChild(document.createElement("div"));
    root = createRoot(host);
    await act(async () => root.render(<RefusedLinkSignIn username="asha" instituteId="i-1" onSignedIn={onSignedIn} />));
  });

  afterEach(async () => {
    await act(async () => root.unmount());
    host.remove();
    post.mockReset();
    onSignedIn.mockClear();
  });

  it("sends a code, says the same for any link and signs in once", async () => {
    expect(post).not.toHaveBeenCalled();
    post.mockResolvedValueOnce({ data: { sent_to: "the address on your account" } });
    await click(button("sendCode"));
    expect(host.textContent).toContain("linkSignIn.codeSent");
    expect(host.textContent).not.toContain("the address on your account");
    expect(host.querySelector("a")!.textContent).toContain("otherWay");

    post.mockResolvedValue({ data: { accessToken: "a", refreshToken: "r" } });
    await typeCode("12 34 56");
    await submit();

    expect(post).toHaveBeenCalledTimes(2);
    expect(post.mock.calls[1][0]).toContain("/learner/v1/link-otp/login");
    expect(post.mock.calls[1][1]).toEqual({ username: "asha", institute_id: "i-1", otp: "123456" });
    expect(onSignedIn).toHaveBeenCalledTimes(1);
  });

  it("a wrong code can be tried again", async () => {
    post.mockResolvedValueOnce({ data: { sent_to: "the address on your account" } });
    await click(button("sendCode"));
    post.mockRejectedValueOnce(new Error("401"));
    await typeCode("000000");
    await submit();
    expect(host.querySelector('[role="alert"]')?.textContent).toContain("otpInvalid");
    expect(onSignedIn).not.toHaveBeenCalled();
    expect(host.querySelector("input")!.value).toBe("");
  });

  it("always leaves the normal sign-in, which comes back to this link", async () => {
    post.mockRejectedValueOnce(new Error("429"));
    await click(button("sendCode"));
    expect(host.querySelector('[role="alert"]')?.textContent).toContain("sendFailed");
    expect(host.querySelector("a")!.getAttribute("href")).toBe(
      "/login?username=asha&redirect=%2Fstudy-library%2Flive-class%2Fasha",
    );
  });
});
