/**
 * One course sold in several delivery modes (globalSettings.courseModes): each
 * mode is a SESSION of the course ("Online", "Offline") with its own batch and
 * price. The catalogue shows one card per course and the course page shows the
 * modes side by side.
 *
 * Paying in full goes through the batch's default enrol invite. Instalments
 * need a second invite (an enrol invite carries one payment option per batch),
 * which the public site cannot look up, so the setting names it.
 */

export interface CourseModesSettings {
  enabled?: boolean;
  /**
   * The session names that are modes, in the order to show them. Any other
   * session (next year's batch, say) is an ordinary batch.
   */
  sessions?: string[];
  /** package_session_id -> enrol invite id that sells that batch in instalments. */
  installmentInvites?: Record<string, string>;
  /** Line under the options, e.g. "Prices include GST". */
  priceNote?: string;
}

export interface ModeVersionLike {
  packageSessionId: string;
  sessionName: string | null;
  levelName?: string | null;
  enrollInviteId?: string | null;
}

const key = (name: unknown) => (typeof name === "string" ? name.trim().toLowerCase() : "");

const sessionKeys = (settings: CourseModesSettings): string[] =>
  Array.isArray(settings.sessions) ? [...new Set(settings.sessions.map(key).filter(Boolean))] : [];

export const courseModesOf = (globalSettings: unknown): CourseModesSettings | null => {
  const modes = (globalSettings as { courseModes?: CourseModesSettings } | null | undefined)?.courseModes;
  return modes?.enabled === true && sessionKeys(modes).length >= 2 ? modes : null;
};

/** The session's place among the modes, or -1 when it is an ordinary batch. */
export const modeOrderOf = (sessionName: unknown, settings: CourseModesSettings): number =>
  sessionKeys(settings).indexOf(key(sessionName));

/**
 * The versions to offer as modes: one per named session that can be enrolled
 * in, at the level of the batch on screen (Class 11 Online / Offline, not Class
 * 12's). Fewer than two is not a choice, so the page keeps its usual price box.
 */
export const modeVersionsOf = <V extends ModeVersionLike>(
  versions: V[],
  settings: CourseModesSettings | null,
  currentPackageSessionId?: string,
): V[] => {
  if (!settings) return [];
  const current = versions.find((v) => v.packageSessionId === currentPackageSessionId);
  const sameLevel = current ? versions.filter((v) => key(v.levelName) === key(current.levelName)) : versions;
  const found = sessionKeys(settings).flatMap((name) => {
    const version = sameLevel.find((v) => key(v.sessionName) === name && !!v.enrollInviteId);
    return version ? [version] : [];
  });
  return found.length >= 2 ? found : [];
};

export interface InstallmentPart {
  amount: number;
  /** yyyy-mm-dd, or null when the plan gives no date. */
  dueDate: string | null;
}

export interface InstallmentPlan {
  /** In due order; the first is paid at checkout. */
  parts: InstallmentPart[];
  total: number;
}

interface ScheduleLike {
  fee_types?: Array<{
    assigned_fee_value?: {
      amount?: number | null;
      installments?: Array<{
        installment_number?: number | null;
        amount?: number | null;
        due_date?: string | null;
      }> | null;
    } | null;
  }> | null;
}

const money = (value: number) => Math.round(value * 100) / 100;

/**
 * A fee plan's template as the instalments a learner pays, fee heads with the
 * same instalment number added together. A fee with no instalments (an
 * admission fee) is billed on joining, so it goes into the first. Null unless there are at least two: a
 * flexible plan has no template (the institute sets each learner's dates and
 * the server refuses self-enrolment), and one instalment is just the price.
 */
export const installmentPlanOf = (schedule: ScheduleLike | null | undefined): InstallmentPlan | null => {
  const byNumber = new Map<number, InstallmentPart>();
  let onJoining = 0;
  for (const feeType of schedule?.fee_types ?? []) {
    const installments = feeType.assigned_fee_value?.installments ?? [];
    if (installments.length === 0) onJoining += Number(feeType.assigned_fee_value?.amount ?? 0);
    installments.forEach((inst, index) => {
      const number = inst.installment_number ?? index + 1;
      const dueDate = inst.due_date ? String(inst.due_date).slice(0, 10) : null;
      const part = byNumber.get(number) ?? { amount: 0, dueDate };
      part.amount = money(part.amount + Number(inst.amount ?? 0));
      if (dueDate && (!part.dueDate || dueDate < part.dueDate)) part.dueDate = dueDate;
      byNumber.set(number, part);
    });
  }
  const parts = [...byNumber.entries()]
    .sort(([a], [b]) => a - b)
    .map(([, part]) => part)
    .filter((part) => part.amount > 0);
  const [first] = parts;
  if (!first || parts.length < 2) return null;
  first.amount = money(first.amount + onJoining);
  return { parts, total: money(parts.reduce((sum, p) => sum + p.amount, 0)) };
};

/** "7 Jun 2027" in the visitor's locale; the date is a calendar day, not a moment. */
export const formatDueDate = (dueDate: string, locale?: string): string => {
  const [year, month, day] = dueDate.split("-").map(Number);
  if (!year || !month || !day) return dueDate;
  return new Intl.DateTimeFormat(locale || undefined, { day: "numeric", month: "short", year: "numeric" }).format(
    new Date(year, month - 1, day),
  );
};
