import { create } from "zustand";
import type { ActivityContextIds } from "./activity-api";
import type { CloseReason } from "./simulation-player-state";

/**
 * Which simulation is open in the full-screen player, if any.
 *
 * The player is not drawn inside the slide's own card: the slide viewer rebuilds and swaps
 * what it shows whenever the slide list changes (a chapter that just reached 100% opens its
 * feedback slide), and that must never close a simulation in the middle of an attempt. The
 * card asks for the player here; the slide viewer draws it once, above everything.
 */
export interface SimulationSession {
  /** New on every open, so opening again is a fresh player. */
  key: number;
  slideId: string;
  name: string;
  /** The page to open: a media file id, already checked. */
  fileId: string;
  /** Where the slide sits, as it was when the learner pressed Start. */
  ids: ActivityContextIds;
}

interface SimulationPlayerStore {
  session: SimulationSession | null;
  /** Why the last player closed itself, for the slide's card to say. */
  lastClose: { slideId: string; reason: CloseReason } | null;
  open: (session: Omit<SimulationSession, "key">) => void;
  close: (reason: CloseReason) => void;
  /**
   * An attempt sent on the learner's way out was refused by the server: the slide's card
   * says why, as it does when the player closes itself. Not while a player is open again.
   */
  refusedAfterClose: (slideId: string, reason: CloseReason) => void;
  clearLastClose: () => void;
}

let opened = 0;

export const useSimulationPlayerStore = create<SimulationPlayerStore>((set) => ({
  session: null,
  lastClose: null,
  open: (session) => {
    opened += 1;
    set({ session: { ...session, key: opened }, lastClose: null });
  },
  close: (reason) =>
    set((state) => ({
      session: null,
      lastClose: state.session ? { slideId: state.session.slideId, reason } : state.lastClose,
    })),
  refusedAfterClose: (slideId, reason) => set((state) => (state.session ? state : { lastClose: { slideId, reason } })),
  clearLastClose: () => set({ lastClose: null }),
}));
