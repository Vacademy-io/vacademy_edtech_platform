import { create } from "zustand";

/**
 * Lesson content the server would not serve because the learner has no live place in that
 * course (403 from a signed-in learner-study-library route). The course page switches to its
 * "not joined" view for the refused batch, and NotEnrolledDialog explains it everywhere else.
 */
export interface ContentRefusal {
  packageSessionId: string | null;
  chapterId: string | null;
  at: number;
}

interface ContentRefusalStore {
  refusal: ContentRefusal | null;
  /** Batches refused in this session, so the course page stays in its "not joined" view. */
  refusedPackageSessionIds: string[];
  report: (refusal: Omit<ContentRefusal, "at">) => void;
  dismiss: () => void;
}

export const useContentRefusalStore = create<ContentRefusalStore>((set) => ({
  refusal: null,
  refusedPackageSessionIds: [],
  report: ({ packageSessionId, chapterId }) =>
    set((state) => ({
      refusal: { packageSessionId, chapterId, at: Date.now() },
      refusedPackageSessionIds:
        packageSessionId && !state.refusedPackageSessionIds.includes(packageSessionId)
          ? [...state.refusedPackageSessionIds, packageSessionId]
          : state.refusedPackageSessionIds,
    })),
  dismiss: () => set({ refusal: null }),
}));

const SIGNED_IN_CONTENT_PATH = "/admin-core-service/v1/learner-study-library/";

/**
 * Records a refusal when {@code url} is a signed-in lesson route. Returns whether it was one.
 * Any 403 there means "not enrolled": an access token the server no longer accepts is
 * answered as TOKEN_INVALID and handled before this is called.
 */
export const reportContentRefusal = (url: string | undefined): boolean => {
  if (!url) return false;
  let parsed: URL;
  try {
    parsed = new URL(url, "https://placeholder.invalid");
  } catch {
    return false;
  }
  if (!parsed.pathname.includes(SIGNED_IN_CONTENT_PATH)) return false;
  useContentRefusalStore.getState().report({
    packageSessionId: parsed.searchParams.get("packageSessionId"),
    chapterId:
      parsed.searchParams.get("chapterId") ??
      parsed.pathname.match(/\/get-slides\/([^/?]+)/)?.[1] ??
      null,
  });
  return true;
};
