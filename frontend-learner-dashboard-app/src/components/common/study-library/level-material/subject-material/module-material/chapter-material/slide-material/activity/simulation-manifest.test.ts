import { describe, expect, it } from "vitest";
import {
  isSimulationFileId,
  parseSimulationManifest,
  simulationSignOff,
  simulationTutorText,
} from "./simulation-manifest";

const FILE = "9184e617-e70a-4393-a859-b729b3e092ed";

const manifest = (over: Record<string, unknown> = {}) =>
  JSON.stringify({
    format: 1,
    package: { file_id: FILE, file_name: "pilot.html", bytes: 1481924, version: "0.2.0", reports_steps: true },
    name: "Night at bed 4",
    summary: "A night shift in the ICU.",
    minutes: 15,
    parts: [
      { id: "B00", label: "1. The handover" },
      { id: "C01", label: "2. The pressure looks fine" },
    ],
    blocks: ["look", "decide"],
    mode: "ASSESSMENT",
    max_attempts: 2,
    review: {
      name: "Dr A. Expert",
      role: "Intensivist",
      reviewed_on: "2026-12-20",
      show_to_learners: true,
      file_id: FILE,
      version: "0.2.0",
      recorded_by: "u1",
      recorded_by_name: "Riya",
      recorded_at: "2026-12-24T10:00:00Z",
    },
    ...over,
  });

describe("isSimulationFileId", () => {
  it("takes a media file id and nothing that could be an address", () => {
    expect(isSimulationFileId(FILE)).toBe(true);
    expect(isSimulationFileId("https://example.test/page.html")).toBe(false);
    expect(isSimulationFileId("//example.test/x")).toBe(false);
    expect(isSimulationFileId("short")).toBe(false);
    expect(isSimulationFileId("")).toBe(false);
    expect(isSimulationFileId(null)).toBe(false);
    expect(isSimulationFileId(12345678)).toBe(false);
  });
});

describe("parseSimulationManifest", () => {
  it("reads what the teacher published", () => {
    expect(parseSimulationManifest(manifest())).toEqual({
      packageFileId: FILE,
      packageVersion: "0.2.0",
      name: "Night at bed 4",
      summary: "A night shift in the ICU.",
      minutes: 15,
      parts: [
        { id: "B00", label: "1. The handover" },
        { id: "C01", label: "2. The pressure looks fine" },
      ],
      mode: "ASSESSMENT",
      maxAttempts: 2,
      review: { name: "Dr A. Expert", role: "Intensivist", showToLearners: true, fileId: FILE },
    });
  });

  it("gives null for anything that is not a manifest at all", () => {
    expect(parseSimulationManifest(null)).toBeNull();
    expect(parseSimulationManifest("")).toBeNull();
    expect(parseSimulationManifest("<html><body>old page</body></html>")).toBeNull();
    expect(parseSimulationManifest("[1,2]")).toBeNull();
    expect(parseSimulationManifest('"text"')).toBeNull();
  });

  it("never opens an address put in place of the file id", () => {
    const m = parseSimulationManifest(manifest({ package: { file_id: "https://evil.test/x.html", version: 3 } }));
    expect(m?.packageFileId).toBeNull();
    expect(m?.packageVersion).toBe("3");
  });

  it("fills in what is missing or wrong instead of failing", () => {
    const m = parseSimulationManifest(
      JSON.stringify({
        name: "  Drone   pre-flight\ncheck ",
        minutes: 0,
        parts: [{ id: "A" }, { id: "A", label: "again" }, { id: "" }, { label: "no id" }, "x", { id: " B ", label: 7 }],
        mode: "EXAM",
        max_attempts: 99,
        review: "nobody",
      })
    );
    expect(m).toEqual({
      packageFileId: null,
      packageVersion: "",
      name: "Drone pre-flight check",
      summary: "",
      minutes: null,
      parts: [
        { id: "A", label: "" },
        { id: "B", label: "" },
      ],
      mode: "PRACTICE",
      maxAttempts: 20,
      review: { name: "", role: "", showToLearners: false, fileId: "" },
    });
    expect(parseSimulationManifest(JSON.stringify({ max_attempts: -3 }))?.maxAttempts).toBe(0);
  });
});

describe("simulationSignOff", () => {
  it("names the reviewer only when the teacher chose to show the name", () => {
    expect(simulationSignOff(parseSimulationManifest(manifest()), FILE)).toEqual({
      kind: "named",
      name: "Dr A. Expert",
      role: "Intensivist",
    });
    const hidden = manifest({
      review: { name: "Dr A. Expert", role: "Intensivist", show_to_learners: false, file_id: FILE },
    });
    expect(simulationSignOff(parseSimulationManifest(hidden), FILE)).toEqual({ kind: "anonymous" });
  });

  it("holds only for the file that is opened", () => {
    const m = parseSimulationManifest(manifest());
    expect(simulationSignOff(m, "0d6f0000-0000-4000-8000-000000000000")).toEqual({ kind: "none" });
    expect(simulationSignOff(m, null)).toEqual({ kind: "none" });
    expect(simulationSignOff(null, FILE)).toEqual({ kind: "none" });
  });

  it("is none without a name, or when it was recorded against an earlier file", () => {
    const blank = manifest({ review: { name: "  ", show_to_learners: true, file_id: FILE } });
    expect(simulationSignOff(parseSimulationManifest(blank), FILE)).toEqual({ kind: "none" });
    const earlier = manifest({ review: { name: "Dr A", show_to_learners: true, file_id: "an-earlier-file-id" } });
    expect(simulationSignOff(parseSimulationManifest(earlier), FILE)).toEqual({ kind: "none" });
    const unstamped = manifest({ review: { name: "Dr A", show_to_learners: true } });
    expect(simulationSignOff(parseSimulationManifest(unstamped), FILE)).toEqual({ kind: "none" });
  });
});

describe("simulationTutorText", () => {
  it("hands the tutor the name and the summary, nothing else", () => {
    const text = simulationTutorText(manifest());
    expect(text).toBe("Simulation: Night at bed 4\nA night shift in the ICU.");
    expect(text).not.toContain(FILE);
    expect(text).not.toContain("handover");
    expect(simulationTutorText(JSON.stringify({ name: "", summary: "" }))).toBe("Simulation");
    expect(simulationTutorText("not json")).toBe("");
  });
});
