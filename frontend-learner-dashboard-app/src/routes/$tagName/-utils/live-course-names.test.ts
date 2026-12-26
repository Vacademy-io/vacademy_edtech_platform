// @vitest-environment jsdom
import { describe, expect, it, vi } from "vitest";
import { renderHtmlSection } from "./catalogue-html";
import {
  applyLiveCourseImages,
  applyLiveCourseNames,
  courseIdOfLink,
  courseImageMap,
  courseNameMap,
  hasCourseImageHooks,
  hasCourseNameHooks,
} from "./live-course-names";

const A = "7dd3acb3-d73a-4b62-8f41-05c436f46b50";
const B = "305897b3-653b-46e1-8ee8-3e5141c16e13";
const names = courseNameMap([
  { id: A, package_name: "ONLINE FOUNDATION course Class 6" },
  { id: A, package_name: "second version row, ignored" },
  { package_id: B, package_name: " Online Target 90% Plus Class 6 " },
  { id: "c0000000-0000-4000-8000-000000000000", package_name: "" },
]);

const render = (html: string) => {
  const host = document.createElement("div");
  renderHtmlSection(host, html, "");
  return host.shadowRoot!;
};

describe("live course names", () => {
  it("finds the hook in markup", () => {
    expect(hasCourseNameHooks('<p data-vacademy="course-name">x</p>')).toBe(true);
    expect(hasCourseNameHooks("<p data-vacademy='course-name'>x</p>")).toBe(true);
    expect(hasCourseNameHooks('<p data-vacademy="card-search">x</p>')).toBe(false);
    expect(hasCourseNameHooks(undefined)).toBe(false);
  });

  it("reads the course id from a card link", () => {
    expect(courseIdOfLink(`/programs/${A}?enrollInviteId=1&level=DEFAULT`)).toBe(A);
    expect(courseIdOfLink(`https://pro.example.com/programs/${A.toUpperCase()}/#top`)).toBe(A);
    expect(courseIdOfLink("/programs/school-class-6")).toBeNull();
    expect(courseIdOfLink(null)).toBeNull();
  });

  it("keeps the first name per course and skips blank names", () => {
    expect(names.get(A)).toBe("ONLINE FOUNDATION course Class 6");
    expect(names.get(B)).toBe("Online Target 90% Plus Class 6");
    expect(names.size).toBe(2);
  });

  it("puts the current name into marked names only", () => {
    const root = render(
      `<a class="card" href="/programs/${A}?x=1"><p data-vacademy="course-name">ONLINE FOUNDATION BATCH (Class 6)</p><p class="d">Class 6</p></a>` +
        `<div><p data-vacademy="course-name" data-course="${B}">Old name</p></div>` +
        `<a href="/programs/${A}"><p>Unmarked old name</p></a>` +
        `<a href="https://learn.example.com/course/d0000000-0000-4000-8000-000000000000"><p data-vacademy="course-name">Outside course</p></a>`,
    );
    applyLiveCourseNames(root, names);
    const texts = Array.from(root.querySelectorAll("p"), (p) => p.textContent);
    expect(texts).toEqual([
      "ONLINE FOUNDATION course Class 6",
      "Class 6",
      "Online Target 90% Plus Class 6",
      "Unmarked old name",
      "Outside course",
    ]);
  });

  it("leaves the written names while the list is not loaded", () => {
    const root = render(`<a href="/programs/${A}"><p data-vacademy="course-name">Written</p></a>`);
    applyLiveCourseNames(root, null);
    applyLiveCourseNames(root, new Map());
    expect(root.querySelector("p")!.textContent).toBe("Written");
  });
});

describe("live course images", () => {
  const CDN = "https://d1om4dxj9e7kkd.cloudfront.net/inst/COURSES/";
  const images = courseImageMap([
    { id: A, course_preview_image_media_id: "file-new" },
    { id: A, course_preview_image_media_id: "file-other-version" },
    { package_id: B, course_preview_image_media_id: "file-same" },
    { id: "c0000000-0000-4000-8000-000000000000", course_preview_image_media_id: " " },
  ]);
  const flush = () => new Promise((r) => setTimeout(r, 0));
  const card = (id: string, media: string, src = `${CDN}old.png`) =>
    `<a href="/programs/${id}?x=1"><img src="${src}" alt="" data-vacademy="course-image" data-media="${media}"><p>n</p></a>`;

  it("finds the hook in markup and keeps the first image per course", () => {
    expect(hasCourseImageHooks('<img data-vacademy="course-image" src="x">')).toBe(true);
    expect(hasCourseImageHooks('<p data-vacademy="course-name">x</p>')).toBe(false);
    expect(images.get(A)).toBe("file-new");
    expect(images.get(B)).toBe("file-same");
    expect(images.size).toBe(2);
  });

  it("keeps data-media through the sanitizer", () => {
    const root = render(card(A, "file-old"));
    expect(root.querySelector("img")!.getAttribute("data-media")).toBe("file-old");
  });

  it("loads the current image only for a changed file", async () => {
    const root = render(
      card(A, "file-old") + card(B, "file-same", `${CDN}same.png`) +
        `<a href="/programs/${A}"><img src="${CDN}unmarked.png" alt=""></a>`,
    );
    const resolve = vi.fn(async (id: string) => `${CDN}${id}.png`);
    applyLiveCourseImages(root, images, resolve);
    await flush();
    expect(resolve).toHaveBeenCalledTimes(1);
    expect(resolve).toHaveBeenCalledWith("file-new");
    const srcs = Array.from(root.querySelectorAll("img"), (i) => i.getAttribute("src"));
    expect(srcs).toEqual([`${CDN}file-new.png`, `${CDN}same.png`, `${CDN}unmarked.png`]);
    applyLiveCourseImages(root, images, resolve);
    expect(resolve).toHaveBeenCalledTimes(1);
  });

  it("updates copies made before the URL arrived, and keeps the old image on failure", async () => {
    const root = render(card(A, "file-old"));
    const source = document.createElement("div");
    source.innerHTML = card(A, "file-old");
    applyLiveCourseImages(source, images, async () => `${CDN}fresh.png`, root);
    root.querySelector("a")!.after(source.firstElementChild!.cloneNode(true));
    await flush();
    expect(Array.from(root.querySelectorAll("img"), (i) => i.getAttribute("src"))).toEqual([
      `${CDN}old.png`,
      `${CDN}fresh.png`,
    ]);

    const other = render(card(A, "file-old"));
    applyLiveCourseImages(other, images, async () => "");
    applyLiveCourseImages(other, null, async () => "x");
    await flush();
    expect(other.querySelector("img")!.getAttribute("src")).toBe(`${CDN}old.png`);
  });
});
