import { beforeEach, describe, expect, it, vi } from "vitest";

function memoryStorage(): Storage {
  const m = new Map<string, string>();
  return {
    get length() {
      return m.size;
    },
    clear: () => m.clear(),
    getItem: (k) => m.get(k) ?? null,
    key: (i) => [...m.keys()][i] ?? null,
    removeItem: (k) => void m.delete(k),
    setItem: (k, v) => void m.set(k, String(v)),
  };
}
vi.stubGlobal("localStorage", memoryStorage());
vi.stubGlobal("sessionStorage", memoryStorage());

// What the authenticated settings read gets back from the server.
let serverBody: unknown = "";
const get = vi.fn(async () => ({ data: serverBody }));
vi.mock("@/lib/auth/axiosInstance", () => ({
  default: { get: (...args: unknown[]) => get(...(args as [])), post: async () => ({}) },
}));
vi.mock("@/constants/urls", () => ({
  BASE_URL: "https://backend.example.invalid",
  OPEN_STUDENT_DISPLAY_SETTINGS: "https://backend.example.invalid/open-student-display",
}));
vi.mock("@/constants/helper", () => ({ getInstituteId: async () => "inst-1" }));

const { getStudentDisplaySettings, getPublicStudentDisplaySettings } = await import(
  "./student-display-settings"
);

async function readAuthenticated(body: unknown) {
  serverBody = { data: body };
  localStorage.clear();
  sessionStorage.clear();
  return getStudentDisplaySettings(true, "inst-1");
}

describe("courseDetails.catalogueTemplateTag", () => {
  beforeEach(() => get.mockClear());

  it("is carried through as stored", async () => {
    const s = await readAuthenticated({
      courseDetails: { catalogueTemplateTag: "new" },
    });
    expect(s.courseDetails.catalogueTemplateTag).toBe("new");
  });

  it("stays unset when the institute never set it (the enrolled page adds nothing)", async () => {
    const s = await readAuthenticated({ courseDetails: { enrolledLayout: "contentOnly" } });
    expect(s.courseDetails.catalogueTemplateTag).toBeUndefined();
    expect(s.courseDetails.enrolledLayout).toBe("contentOnly");
  });

  it("does not change any other course details value", async () => {
    const base = await readAuthenticated({ courseDetails: { enrolledLayout: "contentOnly" } });
    const withTag = await readAuthenticated({
      courseDetails: { enrolledLayout: "contentOnly", catalogueTemplateTag: "new" },
    });
    expect({ ...withTag.courseDetails, catalogueTemplateTag: undefined }).toEqual({
      ...base.courseDetails,
      catalogueTemplateTag: undefined,
    });
  });
});
