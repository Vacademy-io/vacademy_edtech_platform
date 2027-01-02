/**
 * Settings → Journey status → Reasons to choose from: a list of reasons per status (At Risk:
 * "Medical Issue", "Relocation / Travel", ...). Staff pick one in the Change journey status dialog
 * (required when the status says so) and the student list filters by it. A status without a list
 * keeps the free-text reason only, so nothing changes until a list is added. Below the lists, the
 * reason each automatic change stores (At Risk check, Absence follow-up, Long break), chosen from
 * the list of the status that change sets.
 */
import { useState, type ClipboardEvent, type KeyboardEvent } from 'react';
import { useMutation } from '@tanstack/react-query';
import { useTranslation } from 'react-i18next';
import { toast } from 'sonner';
import { Plus, X } from '@phosphor-icons/react';
import { Switch } from '@/components/ui/switch';
import { Label } from '@/components/ui/label';
import {
    Select,
    SelectContent,
    SelectItem,
    SelectTrigger,
    SelectValue,
} from '@/components/ui/select';
import { MyButton } from '@/components/design-system/button';
import { MyInput } from '@/components/design-system/input';
import { ChipsWrapper } from '@/components/design-system/chips';
import { JourneyStatusBadge } from '@/components/shared/journey-status-badge';
import {
    fillJourneyReasons,
    type FillJourneyReasonsResult,
    type JourneyAutoReasonTrigger,
    type JourneyStatusDef,
    type JourneyStatusReasons,
} from '@/services/journey-status';

const MAX_REASONS = 40;
const MAX_LENGTH = 120;
const NONE = '__none__';
const TRIGGERS: JourneyAutoReasonTrigger[] = [
    'missed_classes',
    'fee_overdue',
    'absence',
    'long_break',
];

type ReasonMap = Record<string, JourneyStatusReasons>;
type AutoMap = Partial<Record<JourneyAutoReasonTrigger, string>>;

const clean = (s: string) => s.trim().replace(/\s+/g, ' ').slice(0, MAX_LENGTH);

/** Adds reasons not already on the list (case ignored), up to MAX_REASONS. */
const addTo = (list: string[], incoming: string[]): string[] => {
    const next = [...list];
    const seen = new Set(list.map((o) => o.toLowerCase()));
    incoming.map(clean).forEach((o) => {
        if (o && !seen.has(o.toLowerCase()) && next.length < MAX_REASONS) {
            seen.add(o.toLowerCase());
            next.push(o);
        }
    });
    return next;
};

const ReasonList = ({
    status,
    reasons,
    onChange,
    disabled,
}: {
    status: JourneyStatusDef;
    reasons: JourneyStatusReasons | undefined;
    onChange: (next: JourneyStatusReasons | null) => void;
    disabled?: boolean;
}) => {
    const { t } = useTranslation('settingsJourneyStatus');
    const options = reasons?.options ?? [];
    // A status with reasons always shows them (the saved settings arrive after the first render);
    // one without opens when staff click "Add reasons".
    const [adding, setAdding] = useState(false);
    const open = adding || options.length > 0;
    const [draft, setDraft] = useState('');
    const full = options.length >= MAX_REASONS;
    const inputId = `journey-reason-new-${status.key}`;

    const set = (next: string[], required = reasons?.required ?? false) =>
        onChange(next.length ? { options: next, required } : null);
    const add = (incoming: string[]) => {
        set(addTo(options, incoming));
        setDraft('');
    };
    const onKeyDown = (e: KeyboardEvent<HTMLInputElement>) => {
        if (e.key === 'Enter') {
            e.preventDefault();
            if (draft.trim()) add([draft]);
        }
    };
    // Pasting a list (one reason per line) adds every line at once.
    const onPaste = (e: ClipboardEvent<HTMLInputElement>) => {
        const text = e.clipboardData.getData('text');
        if (!/[\r\n]/.test(text)) return;
        e.preventDefault();
        add(text.split(/\r?\n/));
    };

    return (
        <li className="space-y-3 p-3">
            <div className="flex flex-col gap-2 sm:flex-row sm:items-center sm:justify-between">
                <div className="flex items-center gap-2">
                    <JourneyStatusBadge def={status} />
                    <span className="text-caption text-neutral-500">
                        {options.length
                            ? t('reasons.count', { count: options.length })
                            : t('reasons.none')}
                    </span>
                </div>
                {options.length > 0 ? (
                    <div className="flex items-center justify-between gap-4">
                        <Label
                            htmlFor={`journey-reason-required-${status.key}`}
                            className="cursor-pointer text-caption"
                        >
                            {t('reasons.required')}
                        </Label>
                        <Switch
                            aria-label={t('reasons.required')}
                            id={`journey-reason-required-${status.key}`}
                            checked={reasons?.required ?? false}
                            onCheckedChange={(v) => set(options, v)}
                            disabled={disabled}
                        />
                    </div>
                ) : (
                    !open && (
                        <MyButton
                            type="button"
                            buttonType="text"
                            scale="small"
                            disable={disabled}
                            onClick={() => setAdding(true)}
                        >
                            <Plus className="size-4" />
                            {t('reasons.addList')}
                        </MyButton>
                    )
                )}
            </div>

            {open && (
                <>
                    {options.length > 0 && (
                        <ul className="flex flex-wrap gap-2" aria-label={status.label}>
                            {options.map((o) => (
                                <li key={o}>
                                    <ChipsWrapper className="h-auto cursor-default gap-1 py-1 pr-1">
                                        <span className="break-words text-body">{o}</span>
                                        <MyButton
                                            type="button"
                                            buttonType="text"
                                            layoutVariant="icon"
                                            scale="small"
                                            disable={disabled}
                                            aria-label={t('reasons.remove', { reason: o })}
                                            onClick={() => set(options.filter((x) => x !== o))}
                                        >
                                            <X className="size-3.5" />
                                        </MyButton>
                                    </ChipsWrapper>
                                </li>
                            ))}
                        </ul>
                    )}
                    <div className="flex flex-col gap-2 sm:flex-row sm:items-center">
                        <label htmlFor={inputId} className="sr-only">
                            {t('reasons.placeholder')}
                        </label>
                        <MyInput
                            id={inputId}
                            inputType="text"
                            input={draft}
                            onChangeFunction={(e) => setDraft(e.target.value)}
                            onKeyDown={onKeyDown}
                            onPaste={onPaste}
                            inputPlaceholder={t('reasons.placeholder')}
                            maxLength={MAX_LENGTH}
                            disabled={disabled || full}
                            className="w-full sm:w-96"
                        />
                        <MyButton
                            type="button"
                            buttonType="secondary"
                            scale="small"
                            disable={disabled || full || !draft.trim()}
                            onClick={() => add([draft])}
                        >
                            {t('reasons.add')}
                        </MyButton>
                    </div>
                    {full && (
                        <p className="text-caption text-neutral-500">
                            {t('reasons.full', { max: MAX_REASONS })}
                        </p>
                    )}
                </>
            )}
        </li>
    );
};

/**
 * Learners already on a status whose written reason (an imported case, a change made before the
 * list) is exactly one of the list's reasons get it as their reason from the list. Check first
 * (counts only), then fill. Works on the saved lists; changes no status and sends nothing.
 */
const FillFromWritten = ({
    statuses,
    unsaved,
    disabled,
}: {
    statuses: JourneyStatusDef[];
    unsaved: boolean;
    disabled?: boolean;
}) => {
    const { t } = useTranslation('settingsJourneyStatus');
    const [checked, setChecked] = useState<FillJourneyReasonsResult | null>(null);
    const fill = useMutation({
        mutationFn: fillJourneyReasons,
        onSuccess: (r) => {
            if (r.dry_run) {
                setChecked(r);
            } else {
                setChecked(null);
                toast.success(t('reasons.fill.done', { count: r.filled }));
            }
        },
        onError: () => toast.error(t('reasons.fill.failed')),
    });
    const breakdown = checked
        ? Object.entries(checked.by_status)
              .map(([k, n]) => `${statuses.find((s) => s.key === k)?.label ?? k} ${n}`)
              .join(', ')
        : '';

    return (
        <div className="space-y-2 rounded-lg p-3 ring-1 ring-neutral-200">
            <div>
                <p className="text-body font-medium text-neutral-700">{t('reasons.fill.title')}</p>
                <p className="text-caption text-neutral-500">{t('reasons.fill.hint')}</p>
            </div>
            {unsaved ? (
                <p className="text-caption text-warning-700">{t('reasons.fill.saveFirst')}</p>
            ) : (
                <div className="flex flex-wrap items-center gap-3">
                    <MyButton
                        type="button"
                        buttonType="secondary"
                        scale="small"
                        disable={disabled}
                        onAsyncClick={async () => {
                            await fill.mutateAsync(true);
                        }}
                    >
                        {t('reasons.fill.check')}
                    </MyButton>
                    {checked && (
                        <>
                            <span className="text-caption text-neutral-600">
                                {checked.filled > 0
                                    ? t('reasons.fill.found', {
                                          count: checked.filled,
                                          breakdown,
                                      })
                                    : t('reasons.fill.noneFound')}
                            </span>
                            {checked.filled > 0 && (
                                <MyButton
                                    type="button"
                                    buttonType="primary"
                                    scale="small"
                                    disable={disabled}
                                    onAsyncClick={async () => {
                                        await fill.mutateAsync(false);
                                    }}
                                >
                                    {t('reasons.fill.apply', { count: checked.filled })}
                                </MyButton>
                            )}
                        </>
                    )}
                </div>
            )}
        </div>
    );
};

export const StatusReasonsSection = ({
    statuses,
    value,
    autoReasons,
    autoTargets,
    onChange,
    onAutoChange,
    unsaved,
    disabled,
}: {
    statuses: JourneyStatusDef[];
    value: ReasonMap;
    autoReasons: AutoMap;
    /** The status each automatic change sets; null = that change is off. */
    autoTargets: Record<JourneyAutoReasonTrigger, string | null>;
    onChange: (next: ReasonMap) => void;
    onAutoChange: (next: AutoMap) => void;
    /** The page has changes not saved yet (filling uses the saved lists). */
    unsaved: boolean;
    disabled?: boolean;
}) => {
    const { t } = useTranslation('settingsJourneyStatus');
    const setList = (key: string, next: JourneyStatusReasons | null) => {
        const out = { ...value };
        if (next) out[key] = next;
        else delete out[key];
        onChange(out);
    };
    const shown = TRIGGERS.filter((tr) => autoTargets[tr]);

    return (
        <section className="space-y-3" aria-labelledby="journey-reasons-title">
            <div>
                <h3 id="journey-reasons-title" className="text-title text-neutral-900">
                    {t('reasons.title')}
                </h3>
                <p className="text-caption text-neutral-500">{t('reasons.hint')}</p>
            </div>
            <ul className="divide-y divide-neutral-100 rounded-lg border border-neutral-200">
                {statuses.map((s) => (
                    <ReasonList
                        key={s.key}
                        status={s}
                        reasons={value[s.key]}
                        onChange={(next) => setList(s.key, next)}
                        disabled={disabled}
                    />
                ))}
            </ul>

            {shown.length > 0 && (
                <div className="space-y-3 rounded-lg bg-neutral-50 p-3 ring-1 ring-neutral-200">
                    <div>
                        <p className="text-body font-medium text-neutral-700">
                            {t('reasons.autoTitle')}
                        </p>
                        <p className="text-caption text-neutral-500">{t('reasons.autoHint')}</p>
                    </div>
                    <div className="grid grid-cols-1 gap-4 md:grid-cols-2">
                        {shown.map((tr) => {
                            const target = statuses.find((s) => s.key === autoTargets[tr]);
                            const options = target ? value[target.key]?.options ?? [] : [];
                            const current = autoReasons[tr];
                            const selected = current && options.includes(current) ? current : NONE;
                            const id = `journey-auto-reason-${tr}`;
                            return (
                                <div key={tr} className="space-y-1">
                                    <Label htmlFor={id}>{t(`reasons.auto.${tr}`)}</Label>
                                    {options.length ? (
                                        <Select
                                            value={selected}
                                            onValueChange={(v) =>
                                                onAutoChange({
                                                    ...autoReasons,
                                                    [tr]: v === NONE ? undefined : v,
                                                })
                                            }
                                            disabled={disabled}
                                        >
                                            <SelectTrigger id={id} className="w-full">
                                                <SelectValue />
                                            </SelectTrigger>
                                            <SelectContent>
                                                <SelectItem value={NONE}>
                                                    {t('reasons.autoNone')}
                                                </SelectItem>
                                                {options.map((o) => (
                                                    <SelectItem key={o} value={o}>
                                                        {o}
                                                    </SelectItem>
                                                ))}
                                            </SelectContent>
                                        </Select>
                                    ) : (
                                        <p id={id} className="text-caption text-neutral-500">
                                            {t('reasons.autoNeedsList', {
                                                status: target?.label ?? autoTargets[tr],
                                            })}
                                        </p>
                                    )}
                                    <p className="text-caption text-neutral-500">
                                        {t('reasons.autoSets', {
                                            status: target?.label ?? autoTargets[tr],
                                        })}
                                    </p>
                                </div>
                            );
                        })}
                    </div>
                </div>
            )}

            {Object.keys(value).length > 0 && (
                <FillFromWritten statuses={statuses} unsaved={unsaved} disabled={disabled} />
            )}
        </section>
    );
};
