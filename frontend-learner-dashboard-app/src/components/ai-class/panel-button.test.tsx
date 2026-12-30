import { renderToStaticMarkup } from "react-dom/server";
import { describe, expect, it } from "vitest";

import { PanelButton } from "./PanelButton";

const classes = (button: React.ReactElement): string[] =>
  renderToStaticMarkup(button).match(/class="([^"]*)"/)![1].split(" ");

describe("a button in a narrow place", () => {
  it("gives a long label another line, and is never wider than its row", () => {
    for (const scale of ["large", "medium", "small"] as const) {
      const on = classes(<PanelButton scale={scale}>Hand the class back</PanelButton>);
      for (const one of ["h-auto", "max-w-full", "whitespace-normal"]) expect(on).toContain(one);
      expect(on.filter((c) => /^(whitespace-nowrap|h-\d+|h-control)$/.test(c))).toEqual([]);
    }
    expect(classes(<PanelButton scale="large">Hand back</PanelButton>)).not.toContain("min-w-60");
  });

  it("does as it is told about its size, and leaves a button that is only a sign as it is", () => {
    expect(classes(<PanelButton scale="large" className="min-h-12 min-w-28">Send</PanelButton>)).toEqual(expect.arrayContaining(["min-h-12", "min-w-28"]));
    const sign = classes(<PanelButton layoutVariant="icon" className="size-12">+</PanelButton>);
    expect(sign).toContain("size-12");
    expect(sign).not.toContain("h-auto");
  });
});
