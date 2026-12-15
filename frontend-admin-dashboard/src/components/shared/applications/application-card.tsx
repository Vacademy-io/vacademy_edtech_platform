/** Somebody's applications, above their onboarding. Shows nothing where no intake takes applications. */
import { useState } from 'react';
import { useTranslation } from 'react-i18next';
import { ChatCircleText, LinkSimple, PencilSimple, Plus } from '@phosphor-icons/react';
import { MyButton } from '@/components/design-system/button';
import { formatDate } from '@/lib/formatters';
import { ApplicationStateBadge, ChoiceList } from './application-badges';
import { ApplicationDialog } from './application-dialog';
import { ApplyLinkDialog } from './apply-link-dialog';
import { PersonMessagesDialog } from './person-messages-dialog';
import {
    applicationNumber,
    canChangeCourses,
    useApplicationIntakes,
    usePersonApplications,
    type Application,
} from './applications';

export function ApplicationCard({ instituteId, userId }: { instituteId: string; userId: string }) {
    const { t } = useTranslation('applications');
    const { data: intakes = [] } = useApplicationIntakes(instituteId);
    const { data: applications = [] } = usePersonApplications(instituteId, userId);
    const [dialog, setDialog] = useState<{ application?: Application } | null>(null);
    const [linkOpen, setLinkOpen] = useState(false);
    const [messagesOpen, setMessagesOpen] = useState(false);

    const open = intakes.filter((i) => i.status === 'ACTIVE' && i.flow_id);
    if (applications.length === 0 && open.length === 0) return null;
    // The processes that may write to this person: those they applied through, or could still.
    const applied = new Set(applications.map((a) => a.intake_id));
    const flowIds = [
        ...new Set(
            intakes
                .filter((i) => applied.has(i.id) || open.includes(i))
                .flatMap((i) => i.flow_id ?? [])
        ),
    ];

    return (
        <section className="flex flex-col gap-3 rounded-xl border border-neutral-200 bg-white p-4">
            <div className="flex items-center justify-between gap-2">
                <h3 className="text-body font-semibold text-neutral-900">{t('card.title')}</h3>
                <div className="flex flex-wrap items-center justify-end gap-1">
                    {flowIds.length > 0 && (
                        <MyButton
                            buttonType="text"
                            scale="small"
                            onClick={() => setMessagesOpen(true)}
                        >
                            <ChatCircleText size={14} /> {t('messages.open')}
                        </MyButton>
                    )}
                    {open.length > 0 && (
                        <>
                            <MyButton
                                buttonType="text"
                                scale="small"
                                onClick={() => setLinkOpen(true)}
                            >
                                <LinkSimple size={14} /> {t('link.open')}
                            </MyButton>
                            <MyButton buttonType="text" scale="small" onClick={() => setDialog({})}>
                                <Plus size={14} /> {t('card.add')}
                            </MyButton>
                        </>
                    )}
                </div>
            </div>
            {applications.length === 0 ? (
                <p className="text-body text-neutral-500">{t('card.none')}</p>
            ) : (
                applications.map((a) => (
                    <div
                        key={a.id}
                        className="flex flex-col gap-2 border-t border-neutral-100 pt-3 first-of-type:border-t-0 first-of-type:pt-0"
                    >
                        <div className="flex items-start justify-between gap-2">
                            <p className="min-w-0 text-caption text-neutral-500">
                                <span className="font-medium text-neutral-700">
                                    {applicationNumber(a)} · {a.intake_name}
                                </span>
                                <br />
                                {t('appliedOn', { date: formatDate(a.created_at) })}
                            </p>
                            <div className="flex shrink-0 items-center gap-1">
                                <ApplicationStateBadge state={a.state} />
                                {canChangeCourses(a) &&
                                    intakes.some((i) => i.id === a.intake_id) && (
                                        <MyButton
                                            buttonType="text"
                                            scale="small"
                                            layoutVariant="icon"
                                            aria-label={t('dialog.change')}
                                            onClick={() => setDialog({ application: a })}
                                        >
                                            <PencilSimple size={16} />
                                        </MyButton>
                                    )}
                            </div>
                        </div>
                        <ChoiceList choices={a.choices} />
                    </div>
                ))
            )}
            {messagesOpen && (
                <PersonMessagesDialog
                    flowIds={flowIds}
                    userId={userId}
                    onClose={() => setMessagesOpen(false)}
                />
            )}
            {linkOpen && (
                <ApplyLinkDialog
                    instituteId={instituteId}
                    userId={userId}
                    onClose={() => setLinkOpen(false)}
                />
            )}
            {dialog && (
                <ApplicationDialog
                    instituteId={instituteId}
                    intakes={dialog.application ? intakes : open}
                    person={{ id: userId }}
                    application={dialog.application}
                    onClose={() => setDialog(null)}
                />
            )}
        </section>
    );
}
