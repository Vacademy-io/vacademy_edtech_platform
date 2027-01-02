/**
 * What a SIMULATION slide says about itself: the manifest its teacher published
 * (`document_slide.published_data`, never the draft in `data`).
 *
 * The simulation itself is one HTML page in media storage. The manifest holds no address:
 * `getPublicUrl(packageFileId)` gives one when the page is opened.
 *
 * Only the words come from here (name, summary, the parts, who reviewed it). The mode, the
 * limit, the attempts left and which file to open come from the server's status route,
 * which is always fresh; the slide list can be minutes old.
 */

export const SIMULATION_DOC_TYPE = "SIMULATION";

/** The frame's name: how a page knows it is inside the player. */
export const SIMULATION_FRAME_NAME = "vacademy-simulation";

export type SimulationMode = "PRACTICE" | "ASSESSMENT";

/** One story, case or level inside the page. */
export interface SimulationPart {
  id: string;
  label: string;
}

export interface SimulationManifest {
  /** Null when missing or not a file id. */
  packageFileId: string | null;
  packageVersion: string;
  name: string;
  summary: string;
  /** Roughly how long one go takes; null when the teacher did not say. */
  minutes: number | null;
  parts: SimulationPart[];
  mode: SimulationMode;
  /** 0 = no limit. Counts in assessment mode only. */
  maxAttempts: number;
  review: {
    name: string;
    role: string;
    showToLearners: boolean;
    /** The file the sign-off was recorded against (written by the server). */
    fileId: string;
  };
}

const LIMITS = {
  nameMax: 120,
  summaryMax: 600,
  minutesMax: 600,
  parts: 50,
  partIdMax: 80,
  partLabelMax: 200,
  maxAttempts: 20,
  versionMax: 40,
  reviewNameMax: 120,
  reviewRoleMax: 160,
} as const;

/**
 * A media-service file id. Checked before it is resolved: `getPublicUrl` hands back anything
 * that starts with "http" unchanged, so an address put in place of an id would be opened.
 */
const FILE_ID = /^[A-Za-z0-9-]{8,80}$/;
// eslint-disable-next-line no-control-regex
const CONTROL_CHARS = /[\u0000-\u001f\u007f]/;

export function isSimulationFileId(value: unknown): value is string {
  return typeof value === "string" && FILE_ID.test(value);
}

type Raw = Record<string, unknown>;

const asObject = (v: unknown): Raw => (v && typeof v === "object" && !Array.isArray(v) ? (v as Raw) : {});

/** One line of text: line breaks and runs of spaces become one space. */
const asLine = (v: unknown, max: number): string =>
  typeof v === "string" ? v.replace(/\s+/g, " ").trim().slice(0, max).trim() : "";

function asParts(v: unknown): SimulationPart[] {
  const out: SimulationPart[] = [];
  const seen = new Set<string>();
  for (const item of Array.isArray(v) ? v : []) {
    const raw = asObject(item);
    const id = typeof raw.id === "string" ? raw.id.trim() : "";
    // An id is matched against what the page reports, so it is taken whole or not at all.
    if (!id || id.length > LIMITS.partIdMax || CONTROL_CHARS.test(id) || seen.has(id)) continue;
    seen.add(id);
    out.push({ id, label: asLine(raw.label, LIMITS.partLabelMax) });
    if (out.length === LIMITS.parts) break;
  }
  return out;
}

/**
 * Reads a manifest without ever throwing. Null when the text is not a JSON object at all
 * (an old slide, a half-saved one): the slide then shows as not ready.
 */
export function parseSimulationManifest(json: string | null | undefined): SimulationManifest | null {
  if (!json || typeof json !== "string") return null;
  let parsed: unknown;
  try {
    parsed = JSON.parse(json);
  } catch {
    return null;
  }
  if (!parsed || typeof parsed !== "object" || Array.isArray(parsed)) return null;
  const raw = parsed as Raw;
  const pkg = asObject(raw.package);
  const review = asObject(raw.review);
  const minutes = typeof raw.minutes === "number" ? Math.round(raw.minutes) : NaN;
  const attempts = typeof raw.max_attempts === "number" ? Math.round(raw.max_attempts) : NaN;
  const version =
    typeof pkg.version === "number" ? String(pkg.version) : typeof pkg.version === "string" ? pkg.version.trim() : "";
  return {
    packageFileId: isSimulationFileId(pkg.file_id) ? pkg.file_id : null,
    packageVersion: version.slice(0, LIMITS.versionMax),
    name: asLine(raw.name, LIMITS.nameMax),
    summary: asLine(raw.summary, LIMITS.summaryMax),
    minutes: minutes >= 1 && minutes <= LIMITS.minutesMax ? minutes : null,
    parts: asParts(raw.parts),
    mode: raw.mode === "ASSESSMENT" ? "ASSESSMENT" : "PRACTICE",
    maxAttempts: attempts >= 0 ? Math.min(LIMITS.maxAttempts, attempts) : 0,
    review: {
      name: asLine(review.name, LIMITS.reviewNameMax),
      role: asLine(review.role, LIMITS.reviewRoleMax),
      showToLearners: review.show_to_learners === true,
      fileId: typeof review.file_id === "string" ? review.file_id : "",
    },
  };
}

export type SimulationSignOff =
  | { kind: "named"; name: string; role: string }
  /** Reviewed, and the teacher chose not to show by whom. */
  | { kind: "anonymous" }
  | { kind: "none" };

/**
 * What the learner is told about expert review. A sign-off holds only for the exact file
 * it was recorded against, so it is checked against the file that will be opened.
 */
export function simulationSignOff(
  manifest: SimulationManifest | null,
  openedFileId: string | null | undefined
): SimulationSignOff {
  if (!manifest || !openedFileId || !manifest.review.name) return { kind: "none" };
  if (manifest.review.fileId !== openedFileId) return { kind: "none" };
  if (!manifest.review.showToLearners) return { kind: "anonymous" };
  return { kind: "named", name: manifest.review.name, role: manifest.review.role };
}

/**
 * What the AI tutor is told about the slide: its name and summary. The page, its rules
 * and its marking guide are never handed over (the tutor could give the answers away).
 */
export function simulationTutorText(json: string | null | undefined): string {
  const manifest = parseSimulationManifest(json);
  if (!manifest) return "";
  return [manifest.name ? `Simulation: ${manifest.name}` : "Simulation", manifest.summary]
    .filter(Boolean)
    .join("\n");
}
