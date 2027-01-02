// @vitest-environment jsdom
import { act } from "react";
import { createRoot, type Root } from "react-dom/client";
import { afterEach, beforeEach, expect, it } from "vitest";

import { useKeepPlace } from "./use-keep-place";

(globalThis as { IS_REACT_ACT_ENVIRONMENT?: boolean }).IS_REACT_ACT_ENVIRONMENT = true;

let page: HTMLDivElement;
let elsewhere: HTMLInputElement;
let root: Root;

interface Row {
  id: string;
  button?: boolean;
  /** The button is there, and switched off. */
  off?: boolean;
}
const List: React.FC<{ rows: Row[] }> = ({ rows }) => (
  <div ref={useKeepPlace<HTMLDivElement>()} tabIndex={-1} id="list">
    {rows.map(({ id, button = true, off }) => (
      <div key={id} tabIndex={-1} id={id}>
        {button && <button type="button" disabled={off}>{id}</button>}
      </div>
    ))}
  </div>
);
const show = (...rows: Row[]) => act(async () => root.render(<List rows={rows} />));
const button = (id: string) => page.querySelector<HTMLButtonElement>(`#${id} button`)!;
/** Who has the keyboard, by name. */
const held = () => document.activeElement?.id;

beforeEach(async () => {
  page = document.body.appendChild(document.createElement("div"));
  elsewhere = document.body.appendChild(document.createElement("input"));
  elsewhere.id = "elsewhere";
  root = createRoot(page);
  await show({ id: "one" }, { id: "two" });
});
afterEach(() => {
  act(() => root.unmount());
  page.remove();
  elsewhere.remove();
});

it("gives the keyboard to the row when the button in it goes, and to the list when the row goes too", async () => {
  button("one").focus();
  await show({ id: "one", button: false }, { id: "two" });
  expect(held()).toBe("one");
  await show({ id: "one", button: false }, { id: "two" }, { id: "three" });
  button("two").focus();
  await show({ id: "one", button: false }, { id: "three" });
  expect(held()).toBe("list");
});

it("knows the button that was pressed where a press does not give it the keyboard, as in Safari", async () => {
  button("one").click();
  expect(held()).toBe("");
  await show({ id: "one", button: false }, { id: "two" });
  expect(held()).toBe("one");
});

it("leaves the place to the browser while a button is only switched off, and has it when that goes after all", async () => {
  button("one").focus();
  await show({ id: "one", off: true }, { id: "two" });
  expect(document.activeElement).toBe(button("one"));
  button("one").blur(); // as Chrome does with one that is switched off
  await show({ id: "one", off: true }, { id: "two" }, { id: "three" });
  expect(held()).toBe("");
  await show({ id: "one", button: false }, { id: "two" }, { id: "three" });
  expect(held()).toBe("one");
});

it("leaves alone whoever has gone on by themselves", async () => {
  elsewhere.focus();
  button("one").click();
  await show({ id: "two" });
  expect(held()).toBe("elsewhere");
  // Also when they have left that place again, and are nowhere.
  button("two").focus();
  elsewhere.focus();
  elsewhere.blur();
  await show();
  expect(held()).toBe("");
});
