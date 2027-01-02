import { describe, expect, it } from "vitest";
import { composeFromEntries } from "./name-split";

const ON = { enabled: true, first_name_field_id: "f1", last_name_field_id: "l1" };
const OFF = { enabled: false };

describe("composeFromEntries", () => {
    it("uses the configured First Name over an older name field, in either order", () => {
        const oldName = { id: "n0", key: "name", value: "test" };
        const first = { id: "f1", key: "full_name_inst_x", value: "jaiswar" };
        const last = { id: "l1", key: "last_name_inst_x", value: "manshu" };
        expect(composeFromEntries([oldName, first, last], ON)).toBe("jaiswar manshu");
        expect(composeFromEntries([first, oldName, last], ON)).toBe("jaiswar manshu");
    });

    it("prefers a full_name key over a bare name key without ids", () => {
        const entries = [
            { key: "name", value: "test" },
            { key: "full_name_inst_x", value: "Mary Anne" },
            { key: "last_name_inst_x", value: "Smith" },
        ];
        expect(composeFromEntries(entries, ON)).toBe("Mary Anne Smith");
    });

    it("treats a form with the system Last Name field as on when the setting is not loaded", () => {
        const entries = [
            { key: "full_name_inst_x", value: "Jane" },
            { key: "last_name_inst_x", value: "Smith" },
        ];
        expect(composeFromEntries(entries, OFF)).toBe("Jane Smith");
    });

    it("leaves forms without the system Last Name field alone when off", () => {
        const entries = [
            { key: "full_name", value: "Jane" },
            { key: "last_name", value: "Smith" },
        ];
        expect(composeFromEntries(entries, OFF)).toBeNull();
    });
});
