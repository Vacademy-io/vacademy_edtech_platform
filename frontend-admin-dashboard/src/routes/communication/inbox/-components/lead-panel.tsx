import { lazy, Suspense, useMemo, useState, type ReactNode } from 'react';
import { useMutation, useQuery, useQueryClient } from '@tanstack/react-query';
import { useTranslation } from 'react-i18next';
import { toast } from 'sonner';
import {
    ArrowRight,
    ArrowSquareOut,
    ArrowsLeftRight,
    CircleNotch,
    UserCircle,
    UserPlus,
    X,
} from '@phosphor-icons/react';
import { MyButton } from '@/components/design-system/button';
import { AssignCounselorToLeadDialog } from '@/components/shared/assign-counselor-to-lead-dialog';
import { LeadStatusSelect } from '@/components/shared/lead-status-select';
import { MigrateLeadsDialog } from '@/components/shared/leads/migrate-leads-dialog';
import { updateLeadTier } from '@/components/shared/leads/services/update-lead-tier';
import { invalidateLeadCaches } from '@/hooks/use-invalidate-lead-caches';
import { useLeadStatuses } from '@/hooks/use-lead-statuses';
import { useLeadTerminology } from '@/hooks/use-lead-terminology';
import { tierChipStyle, useLeadTiers } from '@/hooks/use-lead-tiers';
import { isAdminForInstitute } from '@/lib/auth/roleUtils';
import { useLeadActionVisibility } from '@/lib/display-settings/lead-actions';
import { parseHtmlToString } from '@/lib/utils';
import { handleFetchCampaignsList } from '@/routes/audience-manager/list/-services/get-campaigns-list';
import { AddLeadDialog } from '@/routes/audience-manager/recent-leads/-components/add-lead-dialog';
import { refreshInboxLeads, showTier, useInboxLead } from '../-hooks/use-inbox-leads';
import { leadsNotOffered, type InboxLead, type InboxLeadEntry } from '../-services/inbox-leads-api';

const AddNoteForm = lazy(() =>
    import(
        '@/routes/manage-students/students-list/-components/students-list/student-side-view/student-lead-profile/student-lead-profile'
    ).then((m) => ({ default: m.AddNoteForm }))
);

interface LeadPanelProps {
    instituteId: string;
    phone: string;
    /** What the chat list already knows of this lead, shown while the rest loads. */
    known?: InboxLead;
    onOpenProfile: (entry: InboxLeadEntry) => void;
    onNext: () => void;
    findingNext: boolean;
    onClose: () => void;
}

/** The lead behind the open chat: marked, moved, assigned and noted without leaving the inbox. */
export function LeadPanel(props: LeadPanelProps) {
    const { t } = useTranslation('communicationLeadPanel');
    const { instituteId, phone, known, onNext, findingNext, onClose } = props;
    const { data, error, isPending, isFetching, isPlaceholderData, refetch } = useInboxLead(
        instituteId,
        phone,
        known
    );
    const lead = data?.[phone];

    if (error && !lead && leadsNotOffered(error)) return null;

    return (
        <aside
            aria-label={t('title')}
            className="absolute inset-y-0 end-0 z-10 flex w-full flex-col border-s bg-white shadow-lg sm:w-80 xl:static xl:z-auto xl:shrink-0 xl:shadow-none"
        >
            <div className="flex shrink-0 items-center justify-between border-b px-4 py-2.5">
                <h3 className="text-body font-semibold text-neutral-700">{t('title')}</h3>
                <div className="flex items-center gap-1">
                    <button
                        type="button"
                        onClick={onNext}
                        disabled={findingNext}
                        title={t('nextHint')}
                        className="inline-flex items-center gap-1 rounded-md bg-primary-50 px-2 py-1 text-caption font-medium text-primary-600 hover:bg-primary-100 disabled:opacity-60"
                    >
                        {t('next')}
                        {findingNext ? (
                            <CircleNotch size={12} className="animate-spin" />
                        ) : (
                            <ArrowRight size={12} className="rtl:rotate-180" />
                        )}
                    </button>
                    <button
                        type="button"
                        onClick={onClose}
                        aria-label={t('close')}
                        title={t('close')}
                        className="rounded p-1 text-neutral-500 hover:bg-neutral-100"
                    >
                        <X size={16} />
                    </button>
                </div>
            </div>

            <div className="flex-1 overflow-y-auto p-4">
                {lead ? (
                    <LeadBody {...props} lead={lead} detailLoading={isPlaceholderData} />
                ) : isPending ? (
                    <div className="space-y-3" role="status" aria-label={t('loading')}>
                        <div className="h-5 w-2/3 animate-pulse rounded bg-neutral-100" />
                        <div className="h-8 animate-pulse rounded bg-neutral-100" />
                        <div className="h-24 animate-pulse rounded bg-neutral-100" />
                    </div>
                ) : (
                    <div className="space-y-2 text-center">
                        <p className="text-body text-neutral-600">{t('loadFailed')}</p>
                        <MyButton
                            buttonType="secondary"
                            scale="small"
                            disable={isFetching}
                            onClick={() => void refetch()}
                        >
                            {t('tryAgain')}
                        </MyButton>
                    </div>
                )}
            </div>
        </aside>
    );
}

/** `detailLoading`: the follow-up and the note are not known yet, which is not "none". */
function LeadBody(props: LeadPanelProps & { lead: InboxLead; detailLoading: boolean }) {
    const { t } = useTranslation('communicationLeadPanel');
    const { lead, instituteId, phone } = props;
    const [responseId, setResponseId] = useState<string | null>(null);

    if (lead.state === 'ASSIGNED_ELSEWHERE') {
        return (
            <div className="flex flex-col items-center gap-1 py-6 text-center">
                <UserCircle size={32} className="text-neutral-300" />
                <p className="text-body font-medium text-neutral-700">
                    {lead.counsellor_name
                        ? t('assignedTo', { name: lead.counsellor_name })
                        : t('notYours')}
                </p>
            </div>
        );
    }
    const entries = lead.entries ?? [];
    const entry = entries.find((e) => e.response_id === responseId) ?? entries[0];
    if (!entry) return <NotALead instituteId={instituteId} phone={phone} />;

    return (
        <div className="space-y-4">
            <div>
                <p className="flex items-center gap-2">
                    <span className="truncate text-subtitle font-semibold text-neutral-800">
                        {entry.lead_name || t('unnamed')}
                    </span>
                    {entry.opted_out && (
                        <span className="shrink-0 rounded-full bg-danger-50 px-2 py-0.5 text-caption font-medium text-danger-600">
                            {t('optedOut')}
                        </span>
                    )}
                </p>
                <p className="text-caption text-neutral-500">{phone}</p>
            </div>

            {entries.length > 1 && (
                <label className="block">
                    <span className="text-caption text-neutral-500">{t('severalLists')}</span>
                    <select
                        value={entry.response_id}
                        onChange={(e) => setResponseId(e.target.value)}
                        className="mt-1 w-full rounded-md border border-neutral-300 bg-white px-2 py-1.5 text-caption text-neutral-700"
                    >
                        {entries.map((e) => (
                            <option key={e.response_id} value={e.response_id}>
                                {[e.list_name, e.lead_name !== entries[0]?.lead_name && e.lead_name]
                                    .filter(Boolean)
                                    .join(' · ')}
                            </option>
                        ))}
                    </select>
                </label>
            )}

            <LeadDetails key={entry.response_id} {...props} entry={entry} />
        </div>
    );
}

function LeadDetails({
    entry,
    instituteId,
    onOpenProfile,
    detailLoading,
}: LeadPanelProps & { entry: InboxLeadEntry; detailLoading: boolean }) {
    const { t, i18n } = useTranslation('communicationLeadPanel');
    const terms = useLeadTerminology();
    const queryClient = useQueryClient();
    const { statuses } = useLeadStatuses();
    const [dialog, setDialog] = useState<'move' | 'assign' | null>(null);
    const userId = entry.user_id;

    const refresh = () => {
        if (userId) invalidateLeadCaches(queryClient, userId);
        else void refreshInboxLeads(queryClient);
    };
    const when = (at: string | number) =>
        new Date(at).toLocaleString(i18n.language, { dateStyle: 'medium', timeStyle: 'short' });
    const note = entry.last_note ? parseHtmlToString(entry.last_note).trim() : '';
    const overdue =
        entry.next_follow_up_at !== undefined && new Date(entry.next_follow_up_at) < new Date();

    return (
        <>
            <TierButtons entry={entry} instituteId={instituteId} />

            <dl className="divide-y divide-neutral-100 border-y border-neutral-100">
                <Row label={terms.leadSource}>
                    <span className="min-w-0 truncate" title={entry.list_name}>
                        {entry.list_name}
                    </span>
                    {isAdminForInstitute(instituteId) && (
                        <SmallAction onClick={() => setDialog('move')}>
                            <ArrowsLeftRight size={12} /> {t('move')}
                        </SmallAction>
                    )}
                </Row>
                <Row label={terms.leadStatus}>
                    <LeadStatusSelect
                        responseId={entry.response_id}
                        currentStatus={entry.status_label ?? entry.status_key}
                        currentStatusKey={entry.status_key}
                        statuses={statuses}
                        onUpdated={refresh}
                        caret
                    />
                </Row>
                <Row label={t('counsellor')}>
                    <span className="min-w-0 truncate">
                        {entry.counsellor_name ||
                            (entry.counsellor_id ? t('assigned') : t('notAssigned'))}
                    </span>
                    {userId && (
                        <SmallAction onClick={() => setDialog('assign')}>
                            {entry.counsellor_id ? t('change') : t('assign')}
                        </SmallAction>
                    )}
                </Row>
                <Row label={t('nextFollowUp')}>
                    <span className={overdue ? 'font-medium text-danger-600' : ''}>
                        {entry.next_follow_up_at !== undefined
                            ? when(entry.next_follow_up_at)
                            : detailLoading
                              ? '…'
                              : t('noFollowUp')}
                    </span>
                </Row>
            </dl>

            <div>
                <p className="text-caption text-neutral-500">{t('lastNote')}</p>
                {note ? (
                    <>
                        <p className="mt-0.5 line-clamp-4 whitespace-pre-line text-body text-neutral-700">
                            {note}
                        </p>
                        <p className="mt-0.5 text-caption text-neutral-400">
                            {[entry.last_note_by, entry.last_note_at && when(entry.last_note_at)]
                                .filter(Boolean)
                                .join(' · ')}
                        </p>
                    </>
                ) : (
                    <p className="mt-0.5 text-body text-neutral-400">
                        {detailLoading ? '…' : t('noNote')}
                    </p>
                )}
            </div>

            {userId && (
                <Suspense fallback={<div className="h-10 animate-pulse rounded bg-neutral-100" />}>
                    <AddNoteForm userId={userId} audienceResponseId={entry.response_id} />
                </Suspense>
            )}

            <MyButton
                buttonType="secondary"
                scale="medium"
                className="w-full"
                onClick={() => onOpenProfile(entry)}
            >
                <ArrowSquareOut size={16} /> {t('openProfile')}
            </MyButton>

            {dialog === 'move' && (
                <MigrateLeadsDialog
                    open
                    onOpenChange={(open) => !open && setDialog(null)}
                    instituteId={instituteId}
                    responseIds={[entry.response_id]}
                    currentAudienceId={entry.audience_id}
                    onSuccess={refresh}
                />
            )}
            {dialog === 'assign' && userId && (
                <AssignCounselorToLeadDialog
                    open
                    onOpenChange={(open) => !open && setDialog(null)}
                    userId={userId}
                    userName={entry.lead_name}
                    invalidateKeys={[
                        ['inbox-leads'],
                        ['recent-leads'],
                        ['user-lead-profile', userId],
                    ]}
                />
            )}
        </>
    );
}

/** Hot / Warm / Cold, or the institute's own tiers. Only what a person marked shows as chosen. */
function TierButtons({ entry, instituteId }: { entry: InboxLeadEntry; instituteId: string }) {
    const { t } = useTranslation('communicationLeadPanel');
    const terms = useLeadTerminology();
    const { tiers, byKey, resolve, labelFor } = useLeadTiers();
    const queryClient = useQueryClient();
    const userId = entry.user_id;

    const { mutate, isPending } = useMutation({
        mutationFn: (tier: string) => updateLeadTier(userId ?? '', instituteId, tier),
        onMutate: (tier) => {
            if (userId) showTier(queryClient, userId, tier);
        },
        onError: () => toast.error(t('markFailed')),
        // Also after a failure: it puts the real tier back.
        onSettled: () => userId && invalidateLeadCaches(queryClient, userId),
    });

    const marked = byKey(entry.lead_tier)?.tier_key ?? entry.lead_tier;
    const suggested =
        !marked && (entry.best_score ?? 0) > 0 ? resolve(null, entry.best_score) : null;

    return (
        <div>
            <div
                role="group"
                aria-label={t('mark', { tier: terms.tier })}
                className="flex flex-wrap gap-1.5"
            >
                {tiers.map((tier) => {
                    const on = marked === tier.tier_key;
                    return (
                        <button
                            key={tier.tier_key}
                            type="button"
                            aria-pressed={on}
                            disabled={!userId || isPending}
                            onClick={() => !on && mutate(tier.tier_key)}
                            // Tier colour is admin-picked hex: no design token for it.
                            style={on ? tierChipStyle(tier.color) : undefined}
                            className={`inline-flex flex-1 items-center justify-center gap-1.5 whitespace-nowrap rounded-lg border px-3 py-2 text-body font-medium transition disabled:cursor-not-allowed ${
                                on
                                    ? ''
                                    : 'border-neutral-200 text-neutral-600 hover:bg-neutral-50 disabled:opacity-60'
                            }`}
                        >
                            <span
                                className="size-2 rounded-full"
                                style={{ backgroundColor: tier.color }}
                            />
                            {tier.label}
                        </button>
                    );
                })}
            </div>
            {!userId ? (
                <p className="mt-1.5 text-caption text-neutral-500">{t('cannotMark')}</p>
            ) : suggested ? (
                <p className="mt-1.5 text-caption text-neutral-500">
                    {t('scoreSuggests', { tier: labelFor(suggested) })}
                </p>
            ) : null}
        </div>
    );
}

function NotALead({ instituteId, phone }: { instituteId: string; phone: string }) {
    const { t } = useTranslation('communicationLeadPanel');
    const terms = useLeadTerminology();
    const { canAddLead } = useLeadActionVisibility();
    const [open, setOpen] = useState(false);
    const { data, isLoading } = useQuery({
        ...handleFetchCampaignsList({ institute_id: instituteId, page: 0, size: 200 }),
        enabled: open,
    });
    const audiences = useMemo(
        () =>
            (data?.content ?? [])
                .map((c) => ({
                    id: c.id || c.campaign_id || c.audience_id || '',
                    name: c.campaign_name,
                    campaignType: c.campaign_type,
                    status: c.status,
                }))
                .filter((a) => a.id),
        [data]
    );

    return (
        <div className="flex flex-col items-center gap-2 py-6 text-center">
            <UserPlus size={32} className="text-neutral-300" />
            <p className="text-body font-medium text-neutral-700">{t('notALead')}</p>
            <p className="text-caption text-neutral-500">{t('notALeadHint')}</p>
            {(canAddLead || isAdminForInstitute(instituteId)) && (
                <MyButton buttonType="primary" scale="medium" onClick={() => setOpen(true)}>
                    {t('addLead')}
                </MyButton>
            )}
            <AddLeadDialog
                open={open}
                onOpenChange={setOpen}
                audiences={audiences}
                isLoading={isLoading}
                campaignTypeTerm={terms.campaignType}
                audienceTerm={terms.leadSource}
                from="whatsapp-inbox"
                prefill={{ phone }}
            />
        </div>
    );
}

function Row({ label, children }: { label: string; children: ReactNode }) {
    return (
        <div className="flex items-center justify-between gap-3 py-2">
            <dt className="shrink-0 text-caption text-neutral-500">{label}</dt>
            <dd className="flex min-w-0 items-center justify-end gap-2 text-body text-neutral-700">
                {children}
            </dd>
        </div>
    );
}

function SmallAction({ onClick, children }: { onClick: () => void; children: ReactNode }) {
    return (
        <button
            type="button"
            onClick={onClick}
            className="inline-flex shrink-0 items-center gap-1 rounded-md px-1.5 py-0.5 text-caption font-medium text-primary-600 hover:bg-primary-50"
        >
            {children}
        </button>
    );
}
