import { useEffect, useRef, useState } from 'react';
import { CalendarBlank, CaretDown, Check } from '@phosphor-icons/react';
import { parseISO } from 'date-fns';
import { useTranslation } from 'react-i18next';
import { MyButton } from '@/components/design-system/button';
import { MyInput } from '@/components/design-system/input';
import { Calendar } from '@/components/ui/calendar';
import {
    DropdownMenu,
    DropdownMenuContent,
    DropdownMenuItem,
    DropdownMenuTrigger,
} from '@/components/ui/dropdown-menu';
import { Popover, PopoverAnchor, PopoverContent } from '@/components/ui/popover';
import {
    BASE_DATE_PRESETS,
    FUTURE_DATE_PRESETS,
    dayRangeLength,
    dayToTyped,
    formatDay,
    formatDayRange,
    maskTypedDay,
    matchDateRange,
    presetDays,
    presetForDays,
    resolveDateRange,
    toDay,
    typedToDay,
    type DateRangePreset,
    type DayRange,
} from '@/lib/date-range-presets';
import { cn } from '@/lib/utils';

export interface DateRangeChange extends DayRange {
    preset: DateRangePreset;
}

interface DateRangeBarProps {
    /** Whole local days (yyyy-MM-dd). '' on both sides = all time, or nothing picked yet. */
    value: DayRange;
    /** Called once per choice, with the resolved dates. Custom fires only on Apply. */
    onChange: (next: DateRangeChange) => void;
    /**
     * The chosen preset, for pages that store it (or offer hours, which dates cannot tell
     * apart). Left out, the bar works it out from `value`.
     */
    preset?: DateRangePreset | null;
    /** Choices only this page has, e.g. ['last90']. More than two go into a "More" menu. */
    extraPresets?: readonly DateRangePreset[];
    /**
     * Set where the API takes an exact time: the first choice is then a true "Last 24 hours".
     * Without it the first choice is Today, because dates alone cannot say "24 hours".
     */
    exactHours?: boolean;
    /** 'future' for lists of what is coming up: next 7, 15 and 30 days. */
    direction?: 'past' | 'future';
    /** False where the API takes only a number of days. */
    allowCustom?: boolean;
    /** Longest custom range the API accepts, in days. */
    maxDays?: number;
    /** Set on pages about the past, so the calendar stops at today. */
    disableFuture?: boolean;
    /**
     * Set where one side may stay empty: a start alone means "from then on", an end alone "up to
     * then". Without it a single date is that one day.
     */
    openEnded?: boolean;
    /** One-click past years inside Custom, for records that go back a long way. */
    showYears?: boolean;
    /** Print the dates beside the bar too. They are always on hover, and on Custom itself. */
    showDates?: boolean;
    disabled?: boolean;
    className?: string;
}

const MAX_INLINE_EXTRAS = 2;
const YEARS_SHOWN = 10;

const choiceClass = (on: boolean) =>
    cn(
        'inline-flex h-full shrink-0 items-center gap-1 whitespace-nowrap rounded-md px-3 font-medium transition-colors focus-visible:outline-none focus-visible:ring-2 focus-visible:ring-inset focus-visible:ring-ring disabled:pointer-events-none disabled:opacity-60',
        on ? 'bg-primary-500 text-white' : 'text-neutral-600 hover:bg-neutral-100'
    );

type QuickChoice = Exclude<DateRangePreset, 'custom'>;
const isQuickChoice = (p: DateRangePreset): p is QuickChoice => p !== 'custom';

/**
 * The date filter for every page: last 24 hours (or Today), 7, 15 and 30 days, then Custom. Use
 * this instead of building another one. Single dates in forms are not its job.
 */
export function DateRangeBar({
    value,
    onChange,
    preset,
    extraPresets = [],
    exactHours = false,
    direction = 'past',
    allowCustom = true,
    maxDays,
    disableFuture = false,
    openEnded = false,
    showYears = false,
    showDates = false,
    disabled = false,
    className,
}: DateRangeBarProps) {
    const { t, i18n } = useTranslation('dateRangeBar');
    const [open, setOpen] = useState(false);
    // The two boxes as typed (dd/mm/yyyy). The calendar below them reads and writes the same text.
    const [typed, setTyped] = useState<DayRange>({ start: '', end: '' });
    const [month, setMonth] = useState<Date>(() => new Date());

    const days: readonly QuickChoice[] =
        direction === 'future' ? FUTURE_DATE_PRESETS : BASE_DATE_PRESETS;
    const base = exactHours
        ? days.map((p): QuickChoice => (p === 'today' ? 'hour24' : p))
        : days;
    const extras = extraPresets.filter(isQuickChoice).filter((p) => !base.includes(p));
    const inMenu = extras.length > MAX_INLINE_EXTRAS;
    const inline = inMenu ? base : [...base, ...extras];

    const hasDates = Boolean(value.start || value.end);
    const active =
        preset ?? matchDateRange(value, [...base, ...extras]) ?? (hasDates ? 'custom' : '');
    const activeInMenu = inMenu ? extras.find((p) => p === active) : undefined;

    const today = toDay(new Date());
    const draft = { start: typedToDay(typed.start), end: typedToDay(typed.end) };
    const halfTyped = (['start', 'end'] as const).some((side) => typed[side] && !draft[side]);
    // Dates typed the wrong way round are swapped. One date alone is that day, or an open range.
    const [first = '', last = ''] = [draft.start ?? draft.end, draft.end ?? draft.start].sort();
    const picked: DayRange =
        openEnded && !(draft.start && draft.end)
            ? { start: draft.start ?? '', end: draft.end ?? '' }
            : { start: first, end: last };
    const tooLong = maxDays !== undefined && dayRangeLength(picked) > maxDays;
    const ready = Boolean(first) && !halfTyped && !tooLong && !(disableFuture && last > today);

    // On a phone the bar scrolls sideways: keep the choice that is on in sight.
    const barRef = useRef<HTMLDivElement>(null);
    useEffect(() => {
        const bar = barRef.current;
        const on = bar?.querySelector<HTMLElement>('[aria-pressed="true"]');
        if (bar && on) bar.scrollLeft = on.offsetLeft - (bar.clientWidth - on.clientWidth) / 2;
    }, [active, i18n.language]);

    const openCustom = () => {
        const shown = { start: dayToTyped(value.start), end: dayToTyped(value.end) };
        const day = typedToDay(shown.end) ?? typedToDay(shown.start);
        setTyped(shown);
        setMonth(day ? parseISO(day) : new Date());
        setOpen(true);
    };

    const typeDate = (side: keyof DayRange, text: string) => {
        const next = maskTypedDay(text, typed[side]);
        setTyped({ ...typed, [side]: next });
        const day = typedToDay(next);
        if (day) setMonth(parseISO(day));
    };

    // First click starts a new range, second one ends it. The dates already there never linger.
    const pickDay = (day: string) => {
        const { start } = draft;
        if (!start || draft.end) setTyped({ start: dayToTyped(day), end: '' });
        else if (day < start) setTyped({ start: dayToTyped(day), end: dayToTyped(start) });
        else setTyped({ ...typed, end: dayToTyped(day) });
    };

    const applyCustom = (range: DayRange) => {
        setOpen(false);
        onChange({ ...range, preset: 'custom' });
    };

    const choose = (next: QuickChoice) => {
        setOpen(false);
        onChange({ ...resolveDateRange(next), preset: next });
    };

    const describe = (range: DayRange): string => {
        if (range.start && range.end) return formatDayRange(range, i18n.language);
        if (range.start) return t('from', { date: formatDay(range.start, i18n.language) });
        return range.end ? t('until', { date: formatDay(range.end, i18n.language) }) : '';
    };
    const datesText = describe(value);

    // The bar is compact ("7d"); the full name and its dates are there on hover and for
    // screen readers.
    const shortLabel = (p: QuickChoice) =>
        t(`short.${p}`, { defaultValue: t(`presets.${p}`) });
    const hint = (p: QuickChoice) => {
        const dates = describe(p === active ? value : resolveDateRange(p));
        return dates ? `${t(`presets.${p}`)}: ${dates}` : t(`presets.${p}`);
    };
    const customOn = active === 'custom';

    const thisYear = new Date().getFullYear();

    return (
        <div
            className={cn(
                'flex min-w-0 max-w-full flex-wrap items-center gap-x-3 gap-y-1',
                className
            )}
        >
            <Popover open={open} onOpenChange={setOpen}>
                {/* The grid lets the bar shrink and scroll inside any container, however narrow. */}
                <div className="grid min-w-0 max-w-full grid-cols-1">
                    {/* Buttons, not tabs: it filters the page, and many pages have real tabs too. */}
                    <div
                        ref={barRef}
                        role="group"
                        aria-label={t('label')}
                        className="relative flex h-10 min-w-0 max-w-full items-center overflow-x-auto rounded-lg border border-neutral-200 bg-white p-0.5 scrollbar-hide"
                    >
                        {inline.map((p) => (
                            <button
                                key={p}
                                type="button"
                                aria-pressed={p === active}
                                aria-label={t(`presets.${p}`)}
                                title={hint(p)}
                                disabled={disabled}
                                onClick={() => choose(p)}
                                className={choiceClass(p === active)}
                            >
                                <span className="text-caption">{shortLabel(p)}</span>
                            </button>
                        ))}
                        {inMenu && (
                            <DropdownMenu>
                                <DropdownMenuTrigger asChild>
                                    <button
                                        type="button"
                                        aria-pressed={Boolean(activeInMenu)}
                                        aria-label={
                                            activeInMenu ? t(`presets.${activeInMenu}`) : t('more')
                                        }
                                        title={activeInMenu && hint(activeInMenu)}
                                        disabled={disabled}
                                        className={choiceClass(Boolean(activeInMenu))}
                                    >
                                        <span className="text-caption">
                                            {activeInMenu ? shortLabel(activeInMenu) : t('more')}
                                        </span>
                                        <CaretDown size={14} />
                                    </button>
                                </DropdownMenuTrigger>
                                <DropdownMenuContent align="start">
                                    {extras.map((p) => (
                                        <DropdownMenuItem key={p} onSelect={() => choose(p)}>
                                            <Check
                                                size={14}
                                                className={cn(
                                                    'text-primary-500',
                                                    p !== active && 'invisible'
                                                )}
                                            />
                                            {t(`presets.${p}`)}
                                        </DropdownMenuItem>
                                    ))}
                                </DropdownMenuContent>
                            </DropdownMenu>
                        )}
                        {allowCustom && (
                            <PopoverAnchor asChild>
                                <button
                                    type="button"
                                    aria-pressed={customOn}
                                    aria-label={
                                        customOn && datesText
                                            ? `${t('presets.custom')}: ${datesText}`
                                            : t('presets.custom')
                                    }
                                    aria-haspopup="dialog"
                                    aria-expanded={open}
                                    disabled={disabled}
                                    onClick={openCustom}
                                    className={choiceClass(customOn)}
                                >
                                    <CalendarBlank size={14} />
                                    <span className="text-caption">
                                        {customOn && datesText ? datesText : t('presets.custom')}
                                    </span>
                                </button>
                            </PopoverAnchor>
                        )}
                    </div>
                </div>
                <PopoverContent
                    align="end"
                    collisionPadding={8}
                    // Focus the popup, not the first box, so a phone does not open its keyboard.
                    onOpenAutoFocus={(e) => {
                        e.preventDefault();
                        (e.currentTarget as HTMLElement | null)?.focus();
                    }}
                    className="flex w-72 flex-col gap-3 overflow-y-auto p-3"
                    // design-lint-ignore: the height left on screen is only known at runtime
                    style={{ maxHeight: 'var(--radix-popover-content-available-height)' }}
                >
                    <div className="grid grid-cols-2 gap-2">
                        {(['start', 'end'] as const).map((side) => (
                            // A text box, not type="date": that one brings the browser's own
                            // calendar, which opens on top of the one below.
                            <MyInput
                                key={side}
                                inputType="text"
                                inputMode="numeric"
                                autoComplete="off"
                                label={t(`${side}Date`)}
                                labelStyle="text-caption"
                                inputPlaceholder="DD/MM/YYYY"
                                input={typed[side]}
                                onChangeFunction={(e) => typeDate(side, e.target.value)}
                                size="small"
                                className="w-full sm:w-full"
                            />
                        ))}
                    </div>
                    {showYears && (
                        <div className="grid shrink-0 grid-cols-5 gap-1">
                            {Array.from({ length: YEARS_SHOWN }, (_, i) => thisYear - i).map(
                                (year) => (
                                    <MyButton
                                        key={year}
                                        type="button"
                                        buttonType="secondary"
                                        scale="small"
                                        className="w-full min-w-0 px-0"
                                        onClick={() =>
                                            applyCustom({
                                                start: `${year}-01-01`,
                                                end: year === thisYear ? today : `${year}-12-31`,
                                            })
                                        }
                                    >
                                        {year}
                                    </MyButton>
                                )
                            )}
                        </div>
                    )}
                    <Calendar
                        mode="range"
                        month={month}
                        onMonthChange={setMonth}
                        selected={
                            draft.start
                                ? {
                                      from: parseISO(draft.start),
                                      to: draft.end ? parseISO(draft.end) : undefined,
                                  }
                                : undefined
                        }
                        onSelect={(_, day) => pickDay(toDay(day))}
                        disabled={disableFuture ? { after: new Date() } : undefined}
                        className="self-center p-0"
                        classNames={{
                            day_selected:
                                'bg-primary-500 text-white hover:bg-primary-500 hover:text-white focus:bg-primary-500 focus:text-white',
                            day_range_middle:
                                'aria-selected:bg-primary-50 aria-selected:text-neutral-800',
                        }}
                    />
                    <div className="flex items-center justify-between gap-3 border-t border-neutral-200 pt-3">
                        <span className={tooLong ? 'text-danger-600' : 'text-neutral-500'}>
                            <span className="text-caption">
                                {tooLong
                                    ? t('tooLong', { days: maxDays })
                                    : ready
                                      ? describe(picked)
                                      : t('pick')}
                            </span>
                        </span>
                        <MyButton
                            type="button"
                            buttonType="primary"
                            scale="small"
                            disable={!ready}
                            onClick={() => applyCustom(picked)}
                        >
                            {t('apply')}
                        </MyButton>
                    </div>
                </PopoverContent>
            </Popover>
            {showDates && datesText && (
                <span className="whitespace-nowrap text-caption text-neutral-500">{datesText}</span>
            )}
        </div>
    );
}

/** The same bar for APIs that take only a number of days, so there is no Custom. */
export function DaysRangeBar({
    days,
    onDaysChange,
    extraPresets = ['last90'],
    exactHours = false,
    className,
}: {
    days: number;
    onDaysChange: (days: number) => void;
    extraPresets?: readonly DateRangePreset[];
    /** Set where the API counts 1 day as the last 24 hours, not as today. */
    exactHours?: boolean;
    className?: string;
}) {
    const preset = days === 1 && exactHours ? 'hour24' : presetForDays(days);
    return (
        <DateRangeBar
            value={preset && isQuickChoice(preset) ? resolveDateRange(preset) : { start: '', end: '' }}
            preset={preset}
            extraPresets={extraPresets}
            exactHours={exactHours}
            allowCustom={false}
            onChange={({ preset: next }) => {
                const nextDays = next === 'hour24' ? 1 : presetDays(next);
                if (nextDays) onDaysChange(nextDays);
            }}
            className={className}
        />
    );
}
