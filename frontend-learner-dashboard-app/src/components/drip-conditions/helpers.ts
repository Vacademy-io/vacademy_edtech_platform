import type { DripConditionEvaluation } from "@/utils/drip-conditions";

/**
 * Helper to check if an item should be filtered out completely
 */
export function shouldFilterItem(
  evaluation: DripConditionEvaluation | undefined
): boolean {
  return evaluation?.isHidden === true;
}

/**
 * Helper to check if an item is locked
 */
export function isItemLocked(
  evaluation: DripConditionEvaluation | undefined
): boolean {
  return evaluation?.isLocked === true;
}

const BATCH_UNIT_MESSAGE = /^Opens when your batch completes (.+)$/;
const PREVIOUS_UNIT = "the previous unit";

/**
 * Translate the parts of an unlock message the learner app can localise.
 *
 * The evaluator returns English (it is kept in parity with the Python twin),
 * joined with "; ". `batch_unit_complete` messages are swapped for the
 * learner's locale here; every other part passes through untouched.
 */
export function localizeUnlockMessage(
  message: string | null | undefined,
  t: (key: string, options?: Record<string, unknown>) => string
): string | null {
  if (!message) return message ?? null;
  return message
    .split(";")
    .map((part) => {
      const trimmed = part.trim();
      const match = BATCH_UNIT_MESSAGE.exec(trimmed);
      if (!match) return part;
      const unit =
        match[1] === PREVIOUS_UNIT
          ? t("dripConditions.batchUnit.previousUnit")
          : match[1];
      const localized = t("dripConditions.batchUnit.opensWhen", { unit });
      return part.startsWith(" ") ? ` ${localized}` : localized;
    })
    .join(";");
}
