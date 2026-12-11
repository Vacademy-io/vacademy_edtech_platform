/**
 * Who a flow is for and what starts it: the option lists an admin picks from (all of them
 * the institute's own data) and the plain sentences every screen shows for a saved rule.
 */
import { useMemo } from 'react';
import { useQuery } from '@tanstack/react-query';
import type { TFunction } from 'i18next';
import {
    getTerminology,
    getTerminologyPlural,
} from '@/components/common/layout-container/sidebar/utils';
import type { MultiSelectOption } from '@/components/shared/leads/multi-select-filter';
import { useLeadStatuses } from '@/hooks/use-lead-statuses';
import {
    ALL_CAMPAIGNS_PAGE_SIZE,
    handleFetchCampaignsList,
} from '@/routes/audience-manager/list/-services/get-campaigns-list';
import { getSubOrgs } from '@/routes/manage-custom-teams/-services/custom-team-services';
import {
    ContentTerms,
    OtherTerms,
    SystemTerms,
} from '@/routes/settings/-components/NamingSettings';
import { useInstituteDetailsStore } from '@/stores/students/students-list/useInstituteDetailsStore';

export type OnboardingStartEvent =
    | 'ENROLLED'
    | 'PAYMENT_RECEIVED'
    | 'LEAD_RECEIVED'
    | 'LEAD_STATUS_CHANGED';

export const ONBOARDING_START_EVENTS: OnboardingStartEvent[] = [
    'ENROLLED',
    'PAYMENT_RECEIVED',
    'LEAD_RECEIVED',
    'LEAD_STATUS_CHANGED',
];

/** Any value inside a list is enough; every filled list must hold. Nothing filled = everyone. */
export interface OnboardingAudienceRule {
    course_ids?: string[];
    level_ids?: string[];
    session_ids?: string[];
    package_session_ids?: string[];
    sub_org_ids?: string[];
    audience_ids?: string[];
    learner_type?: 'NEW' | 'RETURNING';
}

/** No `on` = staff start the flow by hand only. */
export interface OnboardingStartRule {
    on?: OnboardingStartEvent;
    lead_status_keys?: string[];
}

export type AudienceListKey = Exclude<keyof OnboardingAudienceRule, 'learner_type'>;

export const AUDIENCE_LIST_KEYS: AudienceListKey[] = [
    'course_ids',
    'level_ids',
    'session_ids',
    'package_session_ids',
    'sub_org_ids',
    'audience_ids',
];

export interface FlowRuleOptions {
    lists: Record<AudienceListKey, MultiSelectOption[]>;
    statuses: MultiSelectOption[];
    isLoading: boolean;
}

/** The institute's own word for each list (Settings → Naming); lead lists have none, so null. */
export function audienceListTerm(key: AudienceListKey, plural = false): string | null {
    const name = plural ? getTerminologyPlural : getTerminology;
    switch (key) {
        case 'course_ids':
            return name(ContentTerms.Course, SystemTerms.Course);
        case 'level_ids':
            return name(ContentTerms.Level, SystemTerms.Level);
        case 'session_ids':
            return name(ContentTerms.Session, SystemTerms.Session);
        case 'package_session_ids':
            return name(ContentTerms.Batch, SystemTerms.Batch);
        case 'sub_org_ids':
            return name(OtherTerms.SubOrg, SystemTerms.SubOrg);
        default:
            return null;
    }
}

/** Unique, named and sorted the way people read them ("Class 9" before "Class 10"). */
export function toOptions(
    rows: Array<{ value?: string | null; label?: string | null }>
): MultiSelectOption[] {
    const byValue = new Map<string, string>();
    for (const row of rows) {
        const label = row.label?.trim();
        if (row.value && label && !byValue.has(row.value)) byValue.set(row.value, label);
    }
    return [...byValue]
        .map(([value, label]) => ({ value, label }))
        .sort((a, b) => a.label.localeCompare(b.label, undefined, { numeric: true }));
}

export function useFlowRuleOptions(instituteId: string): FlowRuleOptions {
    const { instituteDetails } = useInstituteDetailsStore();
    const { statuses, isLoading: statusesLoading } = useLeadStatuses({ skip: !instituteId });
    const campaignsQuery = useQuery({
        ...handleFetchCampaignsList({
            institute_id: instituteId,
            page: 0,
            size: ALL_CAMPAIGNS_PAGE_SIZE,
        }),
        enabled: !!instituteId,
    });
    const subOrgsQuery = useQuery({
        queryKey: ['sub-orgs', instituteId],
        queryFn: () => getSubOrgs(instituteId),
        enabled: !!instituteId,
        staleTime: 5 * 60 * 1000,
    });

    const lists = useMemo<FlowRuleOptions['lists']>(() => {
        const batches = instituteDetails?.batches_for_sessions ?? [];
        const subOrgs: Array<{ suborg_id?: string; name?: string }> = Array.isArray(
            subOrgsQuery.data
        )
            ? subOrgsQuery.data
            : [];
        return {
            course_ids: toOptions(
                batches.map((b) => ({ value: b.package_dto.id, label: b.package_dto.package_name }))
            ),
            level_ids: toOptions(
                batches.map((b) => ({ value: b.level.id, label: b.level.level_name }))
            ),
            session_ids: toOptions(
                batches.map((b) => ({ value: b.session.id, label: b.session.session_name }))
            ),
            package_session_ids: toOptions(
                batches.map((b) => ({
                    value: b.id,
                    label: [
                        b.package_dto.package_name,
                        b.level.level_name,
                        b.session.session_name,
                        b.name,
                    ]
                        .filter(Boolean)
                        .join(' · '),
                }))
            ),
            sub_org_ids: toOptions(subOrgs.map((s) => ({ value: s.suborg_id, label: s.name }))),
            audience_ids: toOptions(
                (campaignsQuery.data?.content ?? []).map((c) => ({
                    value: c.id ?? c.audience_id ?? c.campaign_id,
                    label: c.campaign_name,
                }))
            ),
        };
    }, [instituteDetails, subOrgsQuery.data, campaignsQuery.data]);

    const statusOptions = useMemo(
        () =>
            statuses.map((s) => {
                const parent = s.parent_id && statuses.find((p) => p.id === s.parent_id);
                return {
                    value: s.status_key,
                    label: parent ? `${parent.label} › ${s.label}` : s.label,
                };
            }),
        [statuses]
    );

    return {
        lists,
        statuses: statusOptions,
        isLoading: statusesLoading || campaignsQuery.isLoading || subOrgsQuery.isLoading,
    };
}

/** "Class 9, Class 10 +3". A value that no longer exists is counted, never hidden. */
function namesOf(values: string[], options: MultiSelectOption[], t: TFunction): string {
    const labels = values
        .map((v) => options.find((o) => o.value === v)?.label)
        .filter((l): l is string => !!l);
    const shown = labels.slice(0, 2).join(', ');
    const more = values.length - Math.min(labels.length, 2);
    if (!shown) return t('who.selectedCount', { count: values.length });
    return more > 0 ? `${shown} +${more}` : shown;
}

/** One phrase per condition; every phrase must hold. Empty = everyone. */
export function describeAudience(
    rule: OnboardingAudienceRule | null | undefined,
    options: FlowRuleOptions,
    t: TFunction
): string[] {
    const parts: string[] = [];
    if (rule?.learner_type === 'NEW') parts.push(t('who.newOnly'));
    if (rule?.learner_type === 'RETURNING') parts.push(t('who.returningOnly'));
    for (const key of AUDIENCE_LIST_KEYS) {
        const values = rule?.[key] ?? [];
        if (values.length === 0) continue;
        const term = audienceListTerm(key) ?? t('who.leadList');
        parts.push(`${term}: ${namesOf(values, options.lists[key], t)}`);
    }
    return parts;
}

export function describeStart(
    rule: OnboardingStartRule | null | undefined,
    options: FlowRuleOptions,
    t: TFunction
): string {
    if (!rule?.on) return t('when.manual');
    if (rule.on === 'LEAD_STATUS_CHANGED') {
        return t('when.leadStatusIs', {
            status: namesOf(rule.lead_status_keys ?? [], options.statuses, t),
        });
    }
    return t(`when.events.${rule.on}`, {
        batch: getTerminology(ContentTerms.Batch, SystemTerms.Batch).toLowerCase(),
    });
}
