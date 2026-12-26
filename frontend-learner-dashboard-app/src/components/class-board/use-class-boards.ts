import { useSyncExternalStore } from "react";
import { useQuery } from "@tanstack/react-query";
import authenticatedAxiosInstance from "@/lib/auth/axiosInstance";
import {
  CLASS_BOARD_LEARNER_BOARD,
  CLASS_BOARD_LEARNER_BOARDS,
  CLASS_BOARD_LEARNER_SLIDE_BOARDS,
} from "@/constants/urls";

/** GET /admin-core-service/class-board/v1/learner/boards?packageSessionId= */
export interface LearnerBoardListItem {
  id: string;
  name: string;
  updated_at?: string | number | null;
}

/** GET /admin-core-service/class-board/v1/learner/boards/{id} */
export interface LearnerBoardResponse {
  available: boolean;
  id?: string;
  name?: string;
  updated_at?: string | number | null;
  scene_json?: string | null;
}

export async function fetchLearnerBoards(packageSessionId: string): Promise<LearnerBoardListItem[]> {
  const { data } = await authenticatedAxiosInstance.get<unknown>(CLASS_BOARD_LEARNER_BOARDS, {
    params: { packageSessionId },
  });
  if (!Array.isArray(data)) return [];
  return data.filter(
    (item): item is LearnerBoardListItem =>
      !!item && typeof item === "object" && typeof (item as LearnerBoardListItem).id === "string"
  );
}

export async function fetchLearnerBoard(boardId: string): Promise<LearnerBoardResponse> {
  const { data } = await authenticatedAxiosInstance.get<LearnerBoardResponse>(
    CLASS_BOARD_LEARNER_BOARD(boardId)
  );
  return data && typeof data === "object" ? data : { available: false };
}

const subscribeOnline = (onChange: () => void) => {
  window.addEventListener("online", onChange);
  window.addEventListener("offline", onChange);
  return () => {
    window.removeEventListener("online", onChange);
    window.removeEventListener("offline", onChange);
  };
};
const isOnlineNow = () => (typeof navigator !== "undefined" ? navigator.onLine !== false : true);

export const useIsOnline = () => useSyncExternalStore(subscribeOnline, isOnlineNow, () => true);

/**
 * The batch's shared boards, or an empty list. Empty covers every "nothing to
 * show" case alike — none shared, not enrolled, still loading, request failed,
 * offline, no batch known — so the course page only ever has two states:
 * exactly as it was, or with a "Class boards" entry.
 */
export function useSharedClassBoards(packageSessionId: string | undefined | null): LearnerBoardListItem[] {
  const online = useIsOnline();
  const query = useQuery({
    queryKey: ["class-board-learner-boards", packageSessionId ?? ""],
    queryFn: () => fetchLearnerBoards(packageSessionId as string),
    enabled: online && !!packageSessionId,
    retry: false,
    refetchOnWindowFocus: false,
  });
  if (!online || !query.isSuccess) return EMPTY;
  return query.data.length ? query.data : EMPTY;
}
const EMPTY: LearnerBoardListItem[] = [];

export async function fetchLearnerSlideBoards(
  packageSessionId: string,
  slideId: string
): Promise<LearnerBoardListItem[]> {
  const { data } = await authenticatedAxiosInstance.get<unknown>(CLASS_BOARD_LEARNER_SLIDE_BOARDS, {
    params: { packageSessionId, slideId },
  });
  if (!Array.isArray(data)) return [];
  return data.filter(
    (item): item is LearnerBoardListItem =>
      !!item && typeof item === "object" && typeof (item as LearnerBoardListItem).id === "string"
  );
}

/**
 * The batch's shared boards that hold this slide, most recently used first, or
 * an empty list in every "nothing to show" case (as useSharedClassBoards).
 */
export function useSlideClassBoards(
  packageSessionId: string | undefined | null,
  slideId: string | undefined | null
): LearnerBoardListItem[] {
  const online = useIsOnline();
  const query = useQuery({
    queryKey: ["class-board-learner-slide-boards", packageSessionId ?? "", slideId ?? ""],
    queryFn: () => fetchLearnerSlideBoards(packageSessionId as string, slideId as string),
    enabled: online && !!packageSessionId && !!slideId,
    retry: false,
    refetchOnWindowFocus: false,
    staleTime: 60 * 1000,
  });
  if (!online || !query.isSuccess) return EMPTY;
  return query.data.length ? query.data : EMPTY;
}

export function useLearnerBoard(boardId: string | undefined) {
  return useQuery({
    queryKey: ["class-board-learner-board", boardId ?? ""],
    queryFn: () => fetchLearnerBoard(boardId as string),
    enabled: !!boardId,
    retry: 1,
    refetchOnWindowFocus: false,
    // A board is read for a while; do not swap it under the learner.
    staleTime: 5 * 60 * 1000,
  });
}
