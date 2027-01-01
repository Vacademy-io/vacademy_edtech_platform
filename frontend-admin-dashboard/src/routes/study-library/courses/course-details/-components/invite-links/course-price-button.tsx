import { useMemo, useState } from 'react';
import { useQuery } from '@tanstack/react-query';
import { useTranslation } from 'react-i18next';
import { CaretDown, Tag, WarningCircle } from '@phosphor-icons/react';
import { MyButton } from '@/components/design-system/button';
import { StatusPill } from '@/components/design-system/status-chips';
import { Popover, PopoverContent, PopoverTrigger } from '@/components/ui/popover';
import { useInstituteDetailsStore } from '@/stores/students/students-list/useInstituteDetailsStore';
import type {
    InviteLinkDataInterface,
    InviteLinkInterface,
    InvitePaymentSummary,
} from '@/schemas/study-library/invite-links-schema';
import { handleFetchInviteLinks } from '../../-services/get-invite-links';
import { ConfigurePaymentDialog } from './configure-payment-dialog';
import { findPaymentSummary, paymentPriceText, paymentTypeLabel } from './invite-payment-summary';

/** The invite dialog's own first page: same key, so the two share one request. */
const FIRST_PAGE = 10;
/** The list is newest first and the default link is often the oldest, so a longer list is read whole. */
const FULL_PAGE = 100;
const DAY_MS = 24 * 60 * 60 * 1000;

type WayToJoin = {
    invite: InviteLinkDataInterface;
    packageSessionId: string;
    summary: InvitePaymentSummary | null;
    isDefault: boolean;
    window: 'open' | 'ended' | 'notOpen';
};

/** Same rule as the server's EnrollInviteAvailabilityUtil: the end day still counts as open. */
const inviteWindow = (
    invite: Pick<InviteLinkDataInterface, 'start_date' | 'end_date'>
): WayToJoin['window'] => {
    const now = Date.now();
    if (invite.start_date && now < new Date(invite.start_date).getTime()) return 'notOpen';
    if (invite.end_date && now >= new Date(invite.end_date).getTime() + DAY_MS) return 'ended';
    return 'open';
};

/**
 * What a learner pays to join this course, on one button beside "Invite Links".
 * The button shows the default link's price; opening it lists every link with
 * its price and a way to change the plan.
 */
export const CoursePriceButton = ({ packageSessionIds }: { packageSessionIds: string[] }) => {
    const { t } = useTranslation('studyLibraryCourseDetailsInviteDetailsComponent');
    const { getDetailsFromPackageSessionId } = useInstituteDetailsStore();
    const [isOpen, setIsOpen] = useState(false);
    const [editing, setEditing] = useState<WayToJoin | null>(null);

    const hasBatches = packageSessionIds.length > 0;
    const firstPage = useQuery<InviteLinkInterface>({
        ...handleFetchInviteLinks(packageSessionIds, 0, FIRST_PAGE),
        enabled: hasBatches,
    });
    const total = firstPage.data?.totalElements ?? 0;
    const needsFullList = total > FIRST_PAGE;
    const fullList = useQuery<InviteLinkInterface>({
        ...handleFetchInviteLinks(packageSessionIds, 0, FULL_PAGE),
        enabled: hasBatches && needsFullList,
    });
    const source = needsFullList ? fullList : firstPage;
    const links = source.data?.content;

    const batches = useMemo(() => {
        const inScope = new Set(packageSessionIds);
        const grouped = new Map<string, WayToJoin[]>();
        (links ?? []).forEach((invite) =>
            (invite.package_session_ids ?? [])
                .filter((id) => inScope.has(id))
                .forEach((packageSessionId) => {
                    const ways = grouped.get(packageSessionId) ?? [];
                    ways.push({
                        invite,
                        packageSessionId,
                        summary: findPaymentSummary(invite, packageSessionId),
                        isDefault: invite.tag === 'DEFAULT',
                        window: inviteWindow(invite),
                    });
                    grouped.set(packageSessionId, ways);
                })
        );
        return [...grouped.entries()].map(([packageSessionId, ways]) => ({
            packageSessionId,
            ways: ways.sort((a, b) => Number(b.isDefault) - Number(a.isDefault)),
        }));
    }, [links, packageSessionIds]);

    if (!hasBatches) return null;

    if (source.isPending) {
        return (
            <div aria-busy="true" className="h-7 w-32 animate-pulse rounded-md bg-neutral-100" />
        );
    }

    if (source.isError) {
        return (
            <MyButton
                type="button"
                scale="small"
                buttonType="secondary"
                className="flex items-center gap-1"
                onClick={() => source.refetch()}
            >
                <WarningCircle className="size-4 text-danger-600" />
                {t('price.loadError')} · {t('retry')}
            </MyButton>
        );
    }

    const shortPrice = ({ summary }: WayToJoin) => {
        if (!summary) return t('price.noPlan');
        const type = paymentTypeLabel(t, summary.type);
        const price = paymentPriceText(summary);
        return price ? `${price} · ${type}` : type;
    };

    const ways = batches.flatMap((batch) => batch.ways);
    // Links nobody can use right now only speak for the course when there are no others.
    const open = ways.filter((way) => way.window === 'open');
    const usable = open.length > 0 ? open : ways;
    const headline = usable.find((way) => way.isDefault) ?? usable[0];
    const headlineText = headline ? shortPrice(headline) : t('price.none');
    const otherPrices = new Set(usable.map(shortPrice)).size - 1;

    const defaultIsFree = batches.some(({ ways: batchWays }) => {
        const live = batchWays.filter((way) => way.window === 'open');
        return (
            live.some((way) => way.isDefault && way.summary?.type === 'FREE') &&
            live.some((way) => way.summary && way.summary.type !== 'FREE')
        );
    });

    const batchName = (packageSessionId: string) => {
        const details = getDetailsFromPackageSessionId({ packageSessionId });
        return [details?.session.session_name, details?.level.level_name]
            .filter(Boolean)
            .join(' · ');
    };

    return (
        <>
            <Popover open={isOpen} onOpenChange={setIsOpen}>
                <PopoverTrigger asChild>
                    <MyButton
                        type="button"
                        scale="small"
                        buttonType="secondary"
                        className="flex min-w-0 items-center gap-1.5"
                    >
                        {defaultIsFree || !headline ? (
                            <WarningCircle className="size-4 shrink-0 text-warning-600" />
                        ) : (
                            <Tag className="size-4 shrink-0" />
                        )}
                        <span className="font-normal text-neutral-600">{t('price.label')}</span>
                        <span className="truncate">{headlineText}</span>
                        {otherPrices > 0 && (
                            <span className="shrink-0 font-normal text-neutral-600">
                                {t('price.more', { count: otherPrices })}
                            </span>
                        )}
                        <CaretDown className="size-3 shrink-0" />
                    </MyButton>
                </PopoverTrigger>
                <PopoverContent align="end" collisionPadding={8} className="w-80 p-0 sm:w-96">
                    <p className="border-b border-neutral-200 px-3 py-2 text-caption font-medium text-neutral-700">
                        {t('price.title')}
                    </p>
                    {defaultIsFree && (
                        <p className="border-b border-neutral-200 bg-warning-50 px-3 py-2 text-caption text-warning-700">
                            {t('price.defaultIsFree')}
                        </p>
                    )}
                    <div className="max-h-72 overflow-y-auto">
                        {batches.length === 0 && (
                            <p className="px-3 py-4 text-caption text-neutral-600">
                                {t('price.noLinks')}
                            </p>
                        )}
                        {batches.map(({ packageSessionId, ways: batchWays }) => (
                            <section key={packageSessionId}>
                                {packageSessionIds.length > 1 && batchName(packageSessionId) && (
                                    <h3 className="bg-neutral-50 px-3 py-1.5 text-caption font-medium text-neutral-600">
                                        {batchName(packageSessionId)}
                                    </h3>
                                )}
                                <ul className="divide-y divide-neutral-100">
                                    {batchWays.map((way) => (
                                        <li
                                            key={way.invite.id}
                                            className="flex items-center gap-3 px-3 py-2"
                                        >
                                            <div className="min-w-0 flex-1">
                                                <div className="flex items-center gap-1.5">
                                                    <span
                                                        className="truncate text-body text-neutral-800"
                                                        title={way.invite.name}
                                                    >
                                                        {way.invite.name}
                                                    </span>
                                                    {way.isDefault && (
                                                        <StatusPill
                                                            dot={false}
                                                            className="shrink-0"
                                                        >
                                                            {t('defaultTag')}
                                                        </StatusPill>
                                                    )}
                                                    {way.window !== 'open' && (
                                                        <StatusPill
                                                            dot={false}
                                                            tone="warning"
                                                            className="shrink-0"
                                                        >
                                                            {t(`price.${way.window}`)}
                                                        </StatusPill>
                                                    )}
                                                </div>
                                                <p className="text-caption text-neutral-600">
                                                    {shortPrice(way)}
                                                    {way.summary?.require_approval &&
                                                        ` · ${t('payment.needsApproval')}`}
                                                </p>
                                            </div>
                                            {way.summary && (
                                                <MyButton
                                                    type="button"
                                                    scale="small"
                                                    buttonType="text"
                                                    className="shrink-0"
                                                    aria-label={t('price.changeFor', {
                                                        name: way.invite.name,
                                                    })}
                                                    onClick={() => {
                                                        setIsOpen(false);
                                                        setEditing(way);
                                                    }}
                                                >
                                                    {t('price.change')}
                                                </MyButton>
                                            )}
                                        </li>
                                    ))}
                                </ul>
                            </section>
                        ))}
                    </div>
                    {links && total > links.length && (
                        <p className="border-t border-neutral-200 px-3 py-2 text-caption text-neutral-600">
                            {t('price.partial', { shown: links.length, total })}
                        </p>
                    )}
                </PopoverContent>
            </Popover>

            {editing && (
                <ConfigurePaymentDialog
                    open
                    onOpenChange={(next) => {
                        if (!next) setEditing(null);
                    }}
                    invite={editing.invite}
                    packageSessionId={editing.packageSessionId}
                />
            )}
        </>
    );
};
