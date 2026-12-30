// @vitest-environment jsdom
import i18n from "i18next";
import { act } from "react";
import { createRoot, type Root } from "react-dom/client";
import { initReactI18next } from "react-i18next";
import { afterEach, beforeAll, beforeEach, expect, it, vi } from "vitest";
import english from "@/locales/en/study.json";
import type { PastSessionDetails } from "../-types/types";
import { PastSessionCard } from "./PastSessionCard";

const navigate = vi.hoisted(() => vi.fn());
vi.mock("@tanstack/react-router", () => ({ useNavigate: () => navigate }));
vi.mock("@/services/upload_file", () => ({ getPublicUrl: vi.fn() }));
vi.mock("./RecordingPlayerDialog", () => ({ RecordingPlayerDialog: () => null }));

const words = english.liveClass.pastSession.recording;
let root: Root;
let box: HTMLDivElement;

beforeAll(async () => {
  (globalThis as { IS_REACT_ACT_ENVIRONMENT?: boolean }).IS_REACT_ACT_ENVIRONMENT = true;
  await i18n.use(initReactI18next).init({ lng: "en", resources: { en: { study: english } } });
});
beforeEach(() => {
  box = document.body.appendChild(document.createElement("div"));
  root = createRoot(box);
});
afterEach(() => {
  act(() => root.unmount());
  box.remove();
  vi.clearAllMocks();
});

const buttons = (more: Partial<PastSessionDetails>) => {
  act(() =>
    root.render(
      <PastSessionCard
        session={{
          session_id: "ses",
          schedule_id: "sch",
          title: "Speed",
          subject: "Physics",
          meeting_date: "2026-12-29",
          start_time: "10:00:00",
          last_entry_time: "11:00:00",
          timezone: "Asia/Kolkata",
          ...more,
        }}
      />,
    ),
  );
  return [...box.querySelectorAll("button")];
};

it("the AI teacher's class is watched again on its own page, beside the meeting's recording", () => {
  const shown = buttons({
    ai_recording: true,
    recordings: [{ recording_id: "r1", playback_type: "BBB", url: "https://x" }],
  });
  expect(shown.map((one) => one.textContent)).toEqual([words.aiClass, words.watch]);
  act(() => shown[0].click());
  expect(navigate).toHaveBeenCalledWith({
    to: "/study-library/live-class/ai-class",
    search: { scheduleId: "sch", sessionId: "ses" },
  });
});

it("nothing is offered for a class that was not kept", () => {
  expect(buttons({ recordings: [] })).toEqual([]);
});
