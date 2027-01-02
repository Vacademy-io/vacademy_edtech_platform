import type { SecondStepChannel } from '@/lib/auth/sign-in-step';
import type { SecondStepStatus } from '@/lib/auth/second-step-settings';

/** What the sign-in notice says to this person, or null for nothing. */
export type SecondStepNoticeContent =
    | {
          kind: 'CHECK_ADDRESS';
          /** The way a code goes when the person has set up nothing else. */
          channel: SecondStepChannel;
          /** The masked address or number. */
          hint: string;
          /** The day the step starts, or null once it has started. */
          startsAt: Date | null;
      }
    | {
          /** Mail to the address on the account does not go out, so no code would arrive. */
          kind: 'ADDRESS_REFUSED';
          hint: string;
          startsAt: Date | null;
      }
    | { kind: 'NO_ADDRESS' };

/** Decides what to show. Pure: the status and the time are all it reads. */
export function secondStepNotice(
    status: SecondStepStatus | null | undefined,
    now: Date
): SecondStepNoticeContent | null {
    if (!status || !status.reports_confirmation) return null;
    if (status.mode === 'OFF' || !status.applies || status.totp_enabled) return null;
    if (status.mode === 'LOG' && !status.enforce_from) return null;

    const start = status.enforce_from ? new Date(status.enforce_from) : null;
    const startsAt = status.mode !== 'ENFORCE' && start && start > now ? start : null;

    if (status.email_hint) {
        if (status.email_confirmed) return null;
        if (!status.email_takes_mail) {
            return { kind: 'ADDRESS_REFUSED', hint: status.email_hint, startsAt };
        }
        return { kind: 'CHECK_ADDRESS', channel: 'EMAIL', hint: status.email_hint, startsAt };
    }
    if (status.phone_hint) {
        return status.phone_confirmed
            ? null
            : { kind: 'CHECK_ADDRESS', channel: 'WHATSAPP', hint: status.phone_hint, startsAt };
    }
    return { kind: 'NO_ADDRESS' };
}

// -------------------------------------------------------------------- remind me later ---

export const REMIND_LATER_MS = 24 * 60 * 60 * 1000;

/** Kept across a sign-out (sessionUtility.ts), so it lasts its full day. */
export const REMIND_LATER_PREFIX = 'second_step_notice_later:';

/** Hides the notice for a day for this person on this browser. Returns when it comes back. */
export function remindLater(userId: string, now: number): number {
    const until = now + REMIND_LATER_MS;
    try {
        if (userId) localStorage.setItem(`${REMIND_LATER_PREFIX}${userId}`, String(until));
    } catch {
        /* private mode: hidden only until the next load */
    }
    return until;
}

/** True during that day. A value further ahead than a day (a changed clock) does not count. */
export function isRemindLaterActive(userId: string, now: number): boolean {
    if (!userId) return false;
    try {
        const until = Number(localStorage.getItem(`${REMIND_LATER_PREFIX}${userId}`));
        return until > now && until - now <= REMIND_LATER_MS;
    } catch {
        return false;
    }
}
