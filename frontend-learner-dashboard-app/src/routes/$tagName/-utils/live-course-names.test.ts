// @vitest-environment jsdom
import { describe, expect, it } from "vitest";
import { renderHtmlSection } from "./catalogue-html";
import { applyLiveCourseNames, courseIdOfLink, courseNameMap, hasCourseNameHooks } from "./live-course-names";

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
