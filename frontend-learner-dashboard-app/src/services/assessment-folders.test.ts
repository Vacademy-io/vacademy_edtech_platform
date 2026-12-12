import { beforeEach, describe, expect, it, vi } from "vitest";

const postMock = vi.fn();
vi.mock("@/constants/urls", () => ({ BASE_URL: "https://api.test" }));
vi.mock("@/lib/auth/axiosInstance", () => ({ default: { get: vi.fn(), post: (...a: unknown[]) => postMock(...a) } }));
vi.mock("@/constants/helper", () => ({ getInstituteId: async () => "inst-1" }));
vi.mock("@/types/assessment-experience", () => ({ ASSESSMENT_SETTING_KEY: "ASSESSMENT_SETTING" }));

const { fetchLearnerAssessmentFolders, resolveFolderPage, OTHERS_FOLDER_ID } = await import(
  "./assessment-folders"
);
type Folder = import("./assessment-folders").LearnerAssessmentFolder;

const folder = (id: string, over: Partial<Folder> = {}): Folder => ({
  id,
  name: id.toUpperCase(),
  description: null,
  image_url: null,
  display_order: 0,
  assessment_count: 1,
  ...over,
});

const params = { instituteId: "inst-1", batchIds: ["b-1"], userIds: ["u-1"], assessmentTypes: ["ASSESSMENT"] };

describe("fetchLearnerAssessmentFolders", () => {
  beforeEach(() => postMock.mockReset());

  it("asks for the subfolder-aware list of the top level", async () => {
    postMock.mockResolvedValue({ data: { folders: [], unfiled_count: 0, nested: true, path: [] } });
    await fetchLearnerAssessmentFolders(params);
    const [, body, config] = postMock.mock.calls[0] as [string, Record<string, unknown>, { params: unknown }];
    expect(body).toMatchObject({ batch_ids: ["b-1"], user_ids: ["u-1"], assessment_types: ["ASSESSMENT"], nested: true, parent_id: null });
    expect(config.params).toEqual({ instituteId: "inst-1" });
  });

  it("asks for one folder's subfolders", async () => {
    postMock.mockResolvedValue({ data: { folders: [], unfiled_count: 0, nested: true } });
    await fetchLearnerAssessmentFolders({ ...params, parentId: "eng" });
    expect((postMock.mock.calls[0] as [string, Record<string, unknown>])[1].parent_id).toBe("eng");
  });

  it("reads an older server's flat answer as not nested", async () => {
    postMock.mockResolvedValue({ data: { folders: [folder("eng")], unfiled_count: 2 } });
    const list = await fetchLearnerAssessmentFolders({ ...params, parentId: "eng" });
    expect(list).toEqual({ folders: [folder("eng")], unfiled_count: 2, nested: false, parent: null, path: [] });
  });
});

describe("resolveFolderPage", () => {
  it("older server (flat list): the folder's own tests only, back to the top level — as before", () => {
    const page = resolveFolderPage(
      { folders: [folder("eng", { assessment_count: 3 }), folder("maths")], unfiled_count: 2 },
      "eng"
    );
    expect(page.folder?.id).toBe("eng");
    expect(page.subfolders).toEqual([]);
    expect(page.count).toBe(3);
    expect(page.backTo).toBeUndefined();
    expect(page.showList).toBe(true);
  });

  it("a folder without subfolders shows its tests, like before", () => {
    const page = resolveFolderPage(
      { folders: [], unfiled_count: 0, nested: true, parent: folder("eng", { assessment_count: 2, total_count: 2 }), path: [] },
      "eng"
    );
    expect(page.subfolders).toEqual([]);
    expect(page.count).toBe(2);
    expect(page.showList).toBe(true);
  });

  it("a folder holding tests and subfolders shows both, counting everything under it", () => {
    const page = resolveFolderPage(
      {
        folders: [folder("tenses", { total_count: 4 })],
        unfiled_count: 0,
        nested: true,
        parent: folder("gram", { assessment_count: 1, total_count: 5 }),
        path: [folder("eng")],
      },
      "gram"
    );
    expect(page.subfolders.map((f) => f.id)).toEqual(["tenses"]);
    expect(page.count).toBe(5);
    expect(page.backTo).toBe("eng");
    expect(page.showList).toBe(true);
  });

  it("a folder holding only subfolders hides the empty test tabs", () => {
    const page = resolveFolderPage(
      {
        folders: [folder("gram", { total_count: 3 })],
        unfiled_count: 0,
        nested: true,
        parent: folder("eng", { assessment_count: 0, total_count: 3 }),
        path: [],
      },
      "eng"
    );
    expect(page.showList).toBe(false);
    expect(page.backTo).toBeUndefined();
  });

  it("Others keeps the unfiled count and never nests", () => {
    const page = resolveFolderPage(
      { folders: [folder("eng")], unfiled_count: 6, nested: true, parent: null, path: [] },
      OTHERS_FOLDER_ID
    );
    expect(page.isOthers).toBe(true);
    expect(page.subfolders).toEqual([]);
    expect(page.count).toBe(6);
    expect(page.showList).toBe(true);
  });

  it("no answer (request failed): the folder's list still shows", () => {
    const page = resolveFolderPage(null, "eng");
    expect(page.folder).toBeUndefined();
    expect(page.showList).toBe(true);
  });
});
