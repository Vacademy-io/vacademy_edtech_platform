// @vitest-environment jsdom
import { describe, expect, it } from "vitest";
import { folderCourseCount, type PublicFolderNode } from "./folder-library-service";

const folder = (children: PublicFolderNode[]): PublicFolderNode => ({
  id: "folder",
  node_type: "FOLDER",
  children,
});

const page = (course_count?: number): PublicFolderNode => ({
  id: "page",
  node_type: "PRODUCT_PAGE",
  course_count,
  children: [],
});

describe("folderCourseCount", () => {
  it("adds up the product pages directly inside", () => {
    expect(folderCourseCount(folder([page(10), page(2)]))).toBe(12);
  });

  it("adds up every level below, alongside the folder's own pages", () => {
    const year = folder([folder([page(8)]), folder([page(2)])]);
    expect(folderCourseCount(folder([year, page(1)]))).toBe(11);
  });

  it("is 0 when nothing carries a count", () => {
    expect(folderCourseCount(folder([]))).toBe(0);
    expect(folderCourseCount(folder([folder([page()])]))).toBe(0);
  });
});
