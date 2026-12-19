import { describe, expect, it } from "vitest";
import { hasClassRoom, isInPersonOnly, mapUrl, placeText } from "./class-place";

const floor = (f: string) => `Floor ${f}`;

describe("class place", () => {
  it("treats a class without a mode, or with an unknown one, as online", () => {
    for (const c of [{}, { delivery_mode: null }, { delivery_mode: "ONLINE" }, { delivery_mode: "SOMETHING" }]) {
      expect(isInPersonOnly(c)).toBe(false);
      expect(hasClassRoom(c)).toBe(false);
    }
  });

  it("keeps joining for a class that is both, and reads either API's spelling", () => {
    expect(isInPersonOnly({ delivery_mode: "BOTH" })).toBe(false);
    expect(hasClassRoom({ delivery_mode: "BOTH" })).toBe(true);
    expect(isInPersonOnly({ deliveryMode: "IN_PERSON" })).toBe(true);
  });

  it("names the room with what is known", () => {
    expect(placeText({ name: "Room 4", building: "Main Block", floor: "2" }, floor)).toBe("Room 4, Main Block, Floor 2");
    expect(placeText({ name: "Lab", floor: "Ground" }, floor)).toBe("Lab, Ground");
    expect(placeText(undefined, floor)).toBe("");
  });

  it("links to a map only when both coordinates are set, zero included", () => {
    expect(mapUrl({ name: "Lab", latitude: 18.5 })).toBeNull();
    expect(mapUrl({ name: "Lab", latitude: 0, longitude: 73.8 })).toContain("query=0,73.8");
  });
});
