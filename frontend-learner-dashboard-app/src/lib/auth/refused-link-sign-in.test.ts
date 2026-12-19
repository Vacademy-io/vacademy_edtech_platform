import { describe, expect, it } from "vitest";
import { refusedLinkSignInHref } from "./refused-link-sign-in";

describe("refusedLinkSignInHref", () => {
  it("fills in the username and returns to the class link", () => {
    const url = new URL(
      refusedLinkSignInHref("ravi+1@x.com", "/study-library/live-class/ravi+1%40x.com"),
      "https://learn.example.com",
    );
    expect(url.pathname).toBe("/login");
    expect(url.searchParams.get("username")).toBe("ravi+1@x.com");
    expect(url.searchParams.get("redirect")).toBe("/study-library/live-class/ravi+1@x.com");
  });

  it("keeps a path that is not valid percent encoding", () => {
    expect(refusedLinkSignInHref("a", "/go/100%")).toBe("/login?username=a&redirect=%2Fgo%2F100%25");
  });
});
