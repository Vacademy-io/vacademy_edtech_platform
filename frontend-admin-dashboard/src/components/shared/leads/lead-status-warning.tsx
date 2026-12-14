/**
 * The confirmation shown before a lead is moved INTO or OUT OF a status that has the warning
 * switched on (Settings → Lead Settings → Lead Statuses, `warn_on_change`). Nothing is asked when
 * neither the status left nor the one entered has it. The warning only asks: the user can always
 * go ahead, and the server never blocks the change.
 */
import { useCallback, useRef, useState } from 'react';
import { SignIn, SignOut } from '@phosphor-icons/react';
import { MyDialog } from '@/components/design-system/dialog';
import { MyButton } from '@/components/design-system/button';

/** The status fields the warning needs; a full LeadStatus fits. */
export interface StatusWarningSource {
    id?: string;
    status_key?: string;
    label: string;
    color?: string;
    warn_on_change?: boolean;
}

export interface StatusWarningItem {
    kind: 'enter' | 'exit';
    label: string;
    color?: string;
}

const sameStatus = (a: StatusWarningSource, b: StatusWarningSource) =>
    (!!a.id && a.id === b.id) || (!!a.status_key && a.status_key === b.status_key);

/**
 * Warnings for moving leads from `from` (one or more current statuses, unknown ones as null) to
 * `to`. Leads already on `to` are not moving, so their status gives no exit warning. The enter
 * warning is skipped only when every known current status already is `to`.
 */
export function statusWarnings(
    from: (StatusWarningSource | null | undefined)[],
    to: StatusWarningSource | null | undefined
): StatusWarningItem[] {
    if (!to) return [];
    const known = from.filter((s): s is StatusWarningSource => !!s);
    const leaving: StatusWarningSource[] = [];
    for (const s of known) {
        if (sameStatus(s, to) || leaving.some((l) => sameStatus(l, s))) continue;
        leaving.push(s);
    }
    const items: StatusWarningItem[] = [];
    for (const s of leaving) {
        if (s.warn_on_change) items.push({ kind: 'exit', label: s.label, color: s.color });
    }
    const nobodyMoves = known.length > 0 && leaving.length === 0 && from.every((s) => !!s);
    if (to.warn_on_change && !nobodyMoves) {
        items.push({ kind: 'enter', label: to.label, color: to.color });
    }
    return items;
}

function headingFor(items: StatusWarningItem[]): string {
    const exits = items.filter((i) => i.kind === 'exit');
    const enter = items.find((i) => i.kind === 'enter');
    if (enter && exits.length === 1) return `Move from ${exits[0]!.label} to ${enter.label}?`;
    if (enter && exits.length === 0) return `Move to ${enter.label}?`;
    if (!enter && exits.length === 1) return `Move out of ${exits[0]!.label}?`;
    return 'Confirm this status change';
}

interface PendingPrompt {
    items: StatusWarningItem[];
    count: number;
}

/**
 * `confirmStatusWarning({ from, to, count })` resolves to true when the caller should go ahead
 * with the change; it resolves at once, without asking, when no warning applies. `from` takes
 * the current status of each lead being moved (null where unknown), `count` the number of leads
 * for the bulk wording. Render `statusWarningDialog` once in the calling component.
 */
export function useLeadStatusWarning() {
    const [prompt, setPrompt] = useState<PendingPrompt | null>(null);
    const resolver = useRef<((proceed: boolean) => void) | null>(null);

    const finish = useCallback((proceed: boolean) => {
        resolver.current?.(proceed);
        resolver.current = null;
        setPrompt(null);
    }, []);

    const confirmStatusWarning = useCallback(
        ({
            from,
            to,
            count = 1,
        }: {
            from: (StatusWarningSource | null | undefined)[];
            to: StatusWarningSource | null | undefined;
            count?: number;
        }): Promise<boolean> => {
            const items = statusWarnings(from, to);
            if (items.length === 0) return Promise.resolve(true);
            // A second request while one is open answers the first with "no".
            resolver.current?.(false);
            return new Promise<boolean>((resolve) => {
                resolver.current = resolve;
                setPrompt({ items, count });
            });
        },
        []
    );

    const statusWarningDialog = (
        <MyDialog
            heading={prompt ? headingFor(prompt.items) : ''}
            open={!!prompt}
            onOpenChange={(open) => {
                if (!open) finish(false);
            }}
            dialogWidth="max-w-md"
            footer={
                <div className="flex w-full items-center justify-end gap-2">
                    <MyButton buttonType="secondary" scale="medium" onClick={() => finish(false)}>
                        Cancel
                    </MyButton>
                    <MyButton buttonType="primary" scale="medium" onClick={() => finish(true)}>
                        {prompt && prompt.count > 1 ? `Move ${prompt.count} leads` : 'Continue'}
                    </MyButton>
                </div>
            }
        >
            {prompt && (
                <div className="flex flex-col gap-3 p-4">
                    {prompt.items.map((item) => (
                        <div
                            key={`${item.kind}-${item.label}`}
                            className="flex items-start gap-3 rounded-lg border border-warning-200 bg-warning-50 p-3"
                        >
                            {item.kind === 'enter' ? (
                                <SignIn className="mt-0.5 size-5 shrink-0 text-warning-600" />
                            ) : (
                                <SignOut className="mt-0.5 size-5 shrink-0 text-warning-600" />
                            )}
                            <p className="flex min-w-0 flex-wrap items-center gap-1.5 text-body text-neutral-700">
                                {prompt.count > 1
                                    ? item.kind === 'enter'
                                        ? 'You’re moving these leads into'
                                        : 'Some of these leads are being moved out of'
                                    : item.kind === 'enter'
                                      ? 'You’re moving this lead into'
                                      : 'You’re moving this lead out of'}
                                <span className="inline-flex items-center gap-1 font-medium">
                                    <span
                                        className="size-2 shrink-0 rounded-full"
                                        // Inline style: arbitrary user-picked status colour.
                                        style={{ backgroundColor: item.color }}
                                    />
                                    {item.label}
                                </span>
                            </p>
                        </div>
                    ))}
                    <p className="text-caption text-neutral-500">
                        {prompt.count > 1
                            ? `This applies to the ${prompt.count} selected leads. Are you sure?`
                            : 'Are you sure you want to change the status?'}
                    </p>
                </div>
            )}
        </MyDialog>
    );

    return { confirmStatusWarning, statusWarningDialog };
}
