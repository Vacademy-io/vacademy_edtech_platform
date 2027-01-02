import { describe, expect, it } from "vitest";

import type { SessionDetails } from "@/routes/study-library/live-class/-types/types";

import { isJoinOpen, joinOpensAt } from "./class-schedule";

const session = (over: Partial<SessionDetails>) =>
  ({ meeting_date: "2027-01-04", start_time: "10:00:00", waiting_room_time: 0, link_type: "zoom", ...over }) as SessionDetails;
const at = (time: string) => new Date(`2027-01-04T${time}`).getTime();

describe("when Join opens on the class-first home", () => {
  it("is the start less the waiting-room minutes", () => {
    expect(joinOpensAt(session({})).getTime()).toBe(at("10:00:00"));
    expect(joinOpensAt(session({ waiting_room_time: 15 })).getTime()).toBe(at("09:45:00"));
    expect(isJoinOpen(session({}), at("09:55:00"))).toBe(false);
  });

  it("is ten minutes before for an AI class, whatever the waiting room says", () => {
    expect(joinOpensAt(session({ link_type: "ai_class" })).getTime()).toBe(at("09:50:00"));
    expect(isJoinOpen(session({ link_type: "ai_class", waiting_room_time: 30 }), at("09:49:00"))).toBe(false);
    expect(isJoinOpen(session({ link_type: "ai_class" }), at("09:50:00"))).toBe(true);
  });
});
