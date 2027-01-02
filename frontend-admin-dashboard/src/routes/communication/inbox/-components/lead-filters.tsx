import { useMemo, useState } from 'react';
import { useQuery } from '@tanstack/react-query';
import { useTranslation } from 'react-i18next';
import { CaretDown, FunnelSimple } from '@phosphor-icons/react';
import {
    MultiSelectFilter,
    type MultiSelectOption,
} from '@/components/shared/leads/multi-select-filter';
import { useLeadCounsellorOptions } from '@/hooks/use-lead-counsellor-options';
import { useLeadStatuses } from '@/hooks/use-lead-statuses';
import { useLeadTerminology } from '@/hooks/use-lead-terminology';
import { tierChipStyle, useLeadTiers } from '@/hooks/use-lead-tiers';
import { handleFetchCampaignsList } from '@/routes/audience-manager/list/-services/get-campaigns-list';
import { countLeadFilters, NO_LEAD_FILTERS, useInboxStore } from '../-stores/inbox-store';

const UNASSIGNED = '__unassigned__';

const chip =
    'inline-flex items-center gap-1 rounded-full border px-2.5 py-0.5 text-caption font-medium transition-colors';

/** Narrows the chat list by the lead behind each chat: the tier in one click, the rest folded away. */
export function LeadFilters({ instituteId }: { instituteId: string }) {
    const { t } = useTranslation('communicationLeadPanel');
    const filters = useInboxStore((s) => s.leadFilters);
    const setLeadFilters = useInboxStore((s) => s.setLeadFilters);
    const { tiers } = useLeadTiers();

    const foldedCount =
        filters.audienceIds.length +
        filters.statusKeys.length +
        filters.counsellorIds.length +
        Number(filters.unassigned);
    const [open, setOpen] = useState(foldedCount > 0);

    const toggleTier = (key: string) =>
        setLeadFilters({
            tiers: filters.tiers.includes(key)
                ? filters.tiers.filter((k) => k !== key)
                : [...filters.tiers, key],
        });

    return (
        <div className="mt-2 space-y-2">
            <div className="flex flex-wrap items-center gap-1">
                {tiers.map((tier) => {
                    const on = filters.tiers.includes(tier.tier_key);
                    return (
                        <button
                            key={tier.tier_key}
                            type="button"
                            aria-pressed={on}
                            onClick={() => toggleTier(tier.tier_key)}
                            // Tier colour is admin-picked hex: no design token for it.
                            style={on ? tierChipStyle(tier.color) : undefined}
                            className={`${chip} ${on ? '' : 'border-neutral-200 text-neutral-700 hover:border-neutral-300 hover:bg-neutral-50'}`}
                        >
                            <span
                                className="size-1.5 rounded-full"
                                style={{ backgroundColor: tier.color }}
                            />
                            {tier.label}
                        </button>
                    );
                })}
                <button
                    type="button"
                    aria-pressed={filters.notMarked}
                    title={t('filters.notMarkedHint')}
                    onClick={() => setLeadFilters({ notMarked: !filters.notMarked })}
                    className={`${chip} ${
                        filters.notMarked
                            ? 'border-primary-300 bg-primary-50 text-primary-700'
                            : 'border-neutral-200 text-neutral-700 hover:border-neutral-300 hover:bg-neutral-50'
                    }`}
                >
                    {t('filters.notMarked')}
                </button>
            </div>

            <div className="flex items-center justify-between">
                <button
                    type="button"
                    aria-expanded={open}
                    onClick={() => setOpen(!open)}
                    className="inline-flex items-center gap-1 text-caption font-medium text-neutral-600 hover:text-neutral-900"
                >
                    <FunnelSimple size={12} />
                    {t('filters.more')}
                    {foldedCount > 0 && (
                        <span className="rounded-full bg-primary-100 px-1.5 text-primary-600">
                            {foldedCount}
                        </span>
                    )}
                    <CaretDown size={10} className={open ? 'rotate-180' : ''} />
                </button>
                {countLeadFilters(filters) > 0 && (
                    <button
                        type="button"
                        onClick={() => setLeadFilters(NO_LEAD_FILTERS)}
                        className="text-caption font-medium text-primary-600 hover:underline"
                    >
                        {t('filters.clear')}
                    </button>
                )}
            </div>

            {open && <MoreFilters instituteId={instituteId} />}
        </div>
    );
}

/** List, status and counsellor. Mounted when opened, so nobody else waits for these lists. */
function MoreFilters({ instituteId }: { instituteId: string }) {
    const { t } = useTranslation('communicationLeadPanel');
    const terms = useLeadTerminology();
    const filters = useInboxStore((s) => s.leadFilters);
    const setLeadFilters = useInboxStore((s) => s.setLeadFilters);
    const { filterStatuses } = useLeadStatuses();
    const { options: counsellors } = useLeadCounsellorOptions();
    const { data: campaigns } = useQuery({
        ...handleFetchCampaignsList({ institute_id: instituteId, page: 0, size: 200 }),
        enabled: !!instituteId,
    });

    const lists = useMemo<MultiSelectOption[]>(
        () =>
            (campaigns?.content ?? [])
                .map((c) => ({
                    value: c.id || c.campaign_id || c.audience_id || '',
                    label: c.campaign_name,
                }))
                .filter((o) => o.value),
        [campaigns]
    );
    const statusOptions = useMemo<MultiSelectOption[]>(() => {
        const keyOf = new Map(filterStatuses.map((s) => [s.id, s.status_key]));
        return filterStatuses.map((s) => ({
            value: s.status_key,
            label: s.label,
            parent: s.parent_id ? keyOf.get(s.parent_id) : undefined,
        }));
    }, [filterStatuses]);
    const counsellorOptions = useMemo<MultiSelectOption[]>(
        () => [
            { value: UNASSIGNED, label: t('notAssigned') },
            ...counsellors.map((c) => ({ value: c.id, label: c.full_name })),
        ],
        [counsellors, t]
    );

    return (
        <div className="flex flex-col gap-1.5">
            <MultiSelectFilter
                label={terms.leadSource}
                options={lists}
                selected={filters.audienceIds}
                onChange={(audienceIds) => setLeadFilters({ audienceIds })}
                placeholder={t('filters.search')}
                widthClass="w-full"
            />
            <MultiSelectFilter
                label={terms.leadStatus}
                options={statusOptions}
                selected={filters.statusKeys}
                onChange={(statusKeys) => setLeadFilters({ statusKeys })}
                placeholder={t('filters.search')}
                widthClass="w-full"
            />
            <MultiSelectFilter
                label={t('counsellor')}
                options={counsellorOptions}
                selected={[...(filters.unassigned ? [UNASSIGNED] : []), ...filters.counsellorIds]}
                onChange={(values) =>
                    setLeadFilters({
                        unassigned: values.includes(UNASSIGNED),
                        counsellorIds: values.filter((v) => v !== UNASSIGNED),
                    })
                }
                placeholder={t('filters.search')}
                widthClass="w-full"
            />
        </div>
    );
}
