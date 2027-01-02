// @vitest-environment jsdom
/**
 * The page's own description replaces the index.html placeholder in the
 * browser (instead of sitting second behind it), and a canonical is added only
 * when the page has none — never a second one.
 */
import React, { act } from "react";
import { createRoot, type Root } from "react-dom/client";
import { afterEach, beforeEach, describe, expect, it } from "vitest";

import { useHideStaticDescription, useSelfCanonical } from "./catalogue-seo-dom";

let container: HTMLDivElement;
let root: Root;
const Probe: React.FC<{ description: string; path: string }> = ({ description, path }) => {
  useHideStaticDescription(description);
  useSelfCanonical(path);
  return null;
};
const frames = async () => {
  await act(async () => {
    await new Promise((r) => requestAnimationFrame(() => requestAnimationFrame(() => r(null))));
  });
};

beforeEach(() => {
  document.head.innerHTML = '<meta name="description" content="Learning Platform" /><title>Course Catalogue</title>';
  container = document.createElement("div");
  document.body.appendChild(container);
  root = createRoot(container);
});
afterEach(() => {
  act(() => root.unmount());
  container.remove();
  document.head.innerHTML = "";
});

const staticDescs = () => document.head.querySelectorAll('meta[name="description"]:not([data-react-helmet])').length;
const canonicals = () => Array.from(document.head.querySelectorAll<HTMLLinkElement>('link[rel="canonical"]'));

describe("description placeholder", () => {
  it("is taken out while the page sets its own description, and put back after", async () => {
    await act(async () => root.render(React.createElement(Probe, { description: "Own text", path: "/a" })));
    expect(staticDescs()).toBe(0);
    act(() => root.unmount());
    expect(staticDescs()).toBe(1);
    root = createRoot(container);
  });

  it("stays when the page has no description of its own", async () => {
    await act(async () => root.render(React.createElement(Probe, { description: "", path: "/a" })));
    expect(staticDescs()).toBe(1);
  });

  it("leaves Helmet's own description tag alone", async () => {
    const helmet = document.createElement("meta");
    helmet.name = "description";
    helmet.content = "Own text";
    helmet.setAttribute("data-react-helmet", "true");
    document.head.appendChild(helmet);
    await act(async () => root.render(React.createElement(Probe, { description: "Own text", path: "/a" })));
    expect(Array.from(document.head.querySelectorAll('meta[name="description"]')).map((m) => (m as HTMLMetaElement).content)).toEqual(["Own text"]);
  });
});

describe("self canonical", () => {
  it("is added when the page has none, at this address", async () => {
    window.history.replaceState({}, "", "/commerce?utm_source=x");
    await act(async () => root.render(React.createElement(Probe, { description: "d", path: "/commerce" })));
    await frames();
    expect(canonicals().map((l) => l.href)).toEqual([`${window.location.origin}/commerce`]);
  });

  it("keeps the site language, as the edge does", async () => {
    window.history.replaceState({}, "", "/commerce?lang=hi");
    await act(async () => root.render(React.createElement(Probe, { description: "d", path: "/commerce?lang=hi" })));
    await frames();
    expect(canonicals().map((l) => l.href)).toEqual([`${window.location.origin}/commerce?lang=hi`]);
  });

  it("is never added next to an existing canonical (edge or shop page)", async () => {
    const edge = document.createElement("link");
    edge.rel = "canonical";
    edge.href = "https://site.example/commerce";
    document.head.appendChild(edge);
    await act(async () => root.render(React.createElement(Probe, { description: "d", path: "/commerce" })));
    await frames();
    expect(canonicals().map((l) => l.href)).toEqual(["https://site.example/commerce"]);
  });

  it("is removed again when the page goes away", async () => {
    window.history.replaceState({}, "", "/ipm");
    await act(async () => root.render(React.createElement(Probe, { description: "d", path: "/ipm" })));
    await frames();
    expect(canonicals()).toHaveLength(1);
    act(() => root.unmount());
    expect(canonicals()).toHaveLength(0);
    root = createRoot(container);
  });
});
