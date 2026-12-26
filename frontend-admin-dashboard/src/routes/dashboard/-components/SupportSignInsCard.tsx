/**
 * Support sign-ins, for platform staff: who from the support team signed in to which account and
 * why, and the passes that are still open. Shown once a support sign-in has been recorded.
 */
import { useMemo, useState } from 'react';
import { useMutation, useQuery, useQueryClient } from '@tanstack/react-query';
import type { ColumnDef } from '@tanstack/react-table';
import { toast } from 'sonner';
import { MyButton } from '@/components/design-system/button';
import { MyTable, type TableData } from '@/components/design-system/table';
import { Checkbox } from '@/components/ui/checkbox';
import {
    Dialog,
    DialogContent,
    DialogDescription,
    DialogFooter,
    DialogHeader,
    DialogTitle,
} from '@/components/ui/dialog';
import { Skeleton } from '@/components/ui/skeleton';
import { Switch } from '@/components/ui/switch';
import {
    endSupportPass,
    getSupportPasses,
    getSupportSignIns,
    reasonIsValid,
    type SupportPass,
    type SupportSignIn,
} from '@/lib/auth/second-step-settings';
import { deviceLabel } from '@/lib/auth/sign-in-step';
import { ReasonField, usePlatformStaff } from './SecondStepStaffTools';

export const SIGN_INS_SHOWN = 50;
const SIGN_INS_KEY = ['support-sign-ins'];
const PASSES_KEY = ['support-passes'];

const when = (instant: string | null): string =>
    instant
        ? new Intl.DateTimeFormat(undefined, { dateStyle: 'medium', timeStyle: 'short' }).format(
              new Date(instant)
          )
        : '-';

const OUTCOME_TEXT: Record<string, string> = {
    STARTED: 'Started',
    NOT_FINISHED: 'Not finished',
};

const asTableData = (rows: SupportSignIn[]): TableData<SupportSignIn> => ({
    content: rows,
    total_pages: 1,
    page_no: 0,
    page_size: rows.length,
    total_elements: rows.length,
    last: true,
});

const columnsFor = (allInstitutes: boolean): ColumnDef<SupportSignIn>[] => [
    {
        id: 'when',
        header: 'When',
        cell: ({ row }) => (
            <div>
                <p>{when(row.original.created_at)}</p>
                {row.original.outcome && OUTCOME_TEXT[row.original.outcome] && (
                    <p className="text-caption text-neutral-500">
                        {OUTCOME_TEXT[row.original.outcome]}
                    </p>
                )}
            </div>
        ),
    },
    {
        id: 'who',
        header: 'Who',
        cell: ({ row }) => <p className="break-words">{row.original.dev_email ?? '-'}</p>,
    },
    {
        id: 'account',
        header: 'Account',
        cell: ({ row }) => (
            <div className="break-words">
                <p>
                    {row.original.full_name ?? row.original.username ?? row.original.user_id ?? '-'}
                </p>
                {row.original.full_name && row.original.username && (
                    <p className="text-caption text-neutral-500">{row.original.username}</p>
                )}
                {allInstitutes && row.original.institute_id && (
                    <p className="text-caption text-neutral-500">
                        Institute {row.original.institute_id}
                    </p>
                )}
            </div>
        ),
    },
    {
        id: 'why',
        header: 'Why',
        size: 220,
        cell: ({ row }) => (
            <p className="whitespace-normal break-words">{row.original.reason ?? '-'}</p>
        ),
    },
    {
        id: 'from',
        header: 'From',
        cell: ({ row }) => (
            <div className="break-words">
                <p>{row.original.ip ?? '-'}</p>
                {row.original.user_agent && (
                    <p className="text-caption text-neutral-500">
                        {deviceLabel(row.original.user_agent)}
                    </p>
                )}
            </div>
        ),
    },
];

function LoadFailed({ message, onRetry }: { message: string; onRetry: () => void }) {
    return (
        <div role="alert" className="flex items-center gap-3 text-body text-danger-600">
            {message}
            <MyButton buttonType="secondary" scale="small" onClick={onRetry}>
                Try again
            </MyButton>
        </div>
    );
}

function EndPassDialog({ pass, onClose }: { pass: SupportPass; onClose: () => void }) {
    const queryClient = useQueryClient();
    const [reason, setReason] = useState('');
    const [endLogins, setEndLogins] = useState(false);
    const end = useMutation({
        mutationFn: () => endSupportPass(pass.id, reason.trim(), endLogins),
        onSuccess: (loginsEnded) => {
            toast.success(
                endLogins ? `Pass ended. Logins signed out: ${loginsEnded}` : 'Pass ended'
            );
            void queryClient.invalidateQueries({ queryKey: PASSES_KEY });
            onClose();
        },
        onError: () => toast.error('Could not end the pass. Please try again.'),
    });
    return (
        <Dialog open onOpenChange={(open) => !open && onClose()}>
            <DialogContent>
                <DialogHeader>
                    <DialogTitle>End pass</DialogTitle>
                    <DialogDescription>
                        {pass.dev_email ?? 'This person'} needs a new code for the next support
                        sign-in.
                    </DialogDescription>
                </DialogHeader>
                <ReasonField value={reason} onChange={setReason} />
                <label className="flex items-center gap-2 text-body text-neutral-700">
                    <Checkbox
                        checked={endLogins}
                        onCheckedChange={(checked) => setEndLogins(checked === true)}
                    />
                    Also sign out the logins it opened
                </label>
                <DialogFooter>
                    <MyButton buttonType="secondary" onClick={onClose}>
                        Cancel
                    </MyButton>
                    <MyButton
                        buttonType="primary"
                        disable={!reasonIsValid(reason) || end.isPending}
                        onClick={() => end.mutate()}
                    >
                        End pass
                    </MyButton>
                </DialogFooter>
            </DialogContent>
        </Dialog>
    );
}

function LivePasses() {
    const passes = useQuery({ queryKey: PASSES_KEY, queryFn: getSupportPasses, retry: false });
    const [ending, setEnding] = useState<SupportPass | null>(null);
    return (
        <div className="flex flex-col gap-2">
            <h4 className="text-body font-semibold text-neutral-700">Live passes</h4>
            {passes.isPending ? (
                <Skeleton className="h-8 w-full" />
            ) : passes.isError ? (
                <LoadFailed
                    message="Could not load the live passes."
                    onRetry={() => void passes.refetch()}
                />
            ) : passes.data.length === 0 ? (
                <p className="text-body text-neutral-500">No live passes.</p>
            ) : (
                <ul className="flex flex-col gap-2">
                    {passes.data.map((pass) => (
                        <li
                            key={pass.id}
                            className="flex items-center justify-between gap-3 rounded-md border border-neutral-200 p-3"
                        >
                            <div className="min-w-0 break-words">
                                <p className="text-body text-neutral-700">
                                    {pass.dev_email ?? '-'}
                                </p>
                                <p className="text-caption text-neutral-500">
                                    Ends {when(pass.expires_at)} · {pass.accounts_used ?? '-'} of{' '}
                                    {pass.accounts ?? '-'} accounts used
                                </p>
                                {!pass.listed && (
                                    <p className="text-caption text-neutral-500">
                                        No longer on the support list: this pass opens nothing.
                                    </p>
                                )}
                            </div>
                            <MyButton
                                buttonType="secondary"
                                scale="small"
                                onClick={() => setEnding(pass)}
                            >
                                End pass
                            </MyButton>
                        </li>
                    ))}
                </ul>
            )}
            {ending && <EndPassDialog pass={ending} onClose={() => setEnding(null)} />}
        </div>
    );
}

export function SupportSignInsCard({ instituteId }: { instituteId?: string | null }) {
    const isStaff = usePlatformStaff();
    const [allInstitutes, setAllInstitutes] = useState(false);
    // Null: every institute.
    const institute = allInstitutes ? null : instituteId || null;
    const everywhere = institute === null;

    // Until support sign-in has been used at least once there is nothing to show.
    const anyUse = useQuery({
        queryKey: [...SIGN_INS_KEY, 'any'],
        queryFn: () => getSupportSignIns({ limit: 1 }),
        retry: false,
        enabled: isStaff,
    });
    const used = isStaff && !anyUse.isPending && anyUse.data?.length !== 0;

    const signIns = useQuery({
        queryKey: [...SIGN_INS_KEY, 'list', institute],
        queryFn: () => getSupportSignIns({ instituteId: institute, limit: SIGN_INS_SHOWN }),
        retry: false,
        enabled: used,
    });
    const columns = useMemo(() => columnsFor(everywhere), [everywhere]);

    if (!used) return null;

    return (
        <section className="flex flex-col gap-4 rounded-lg border border-neutral-200 bg-white p-4">
            <div>
                <h3 className="text-subtitle font-semibold text-neutral-700">
                    Support sign-ins (platform staff)
                </h3>
                <p className="text-caption text-neutral-500">
                    Who from the support team signed in, to which account, and why.
                </p>
            </div>
            <LivePasses />
            {instituteId && (
                <label className="flex items-center gap-2 text-body text-neutral-700">
                    <Switch checked={allInstitutes} onCheckedChange={setAllInstitutes} />
                    Show all institutes
                </label>
            )}
            {signIns.isPending ? (
                <div className="flex flex-col gap-2" data-testid="support-sign-ins-loading">
                    <Skeleton className="h-8 w-full" />
                    <Skeleton className="h-8 w-full" />
                </div>
            ) : signIns.isError ? (
                <LoadFailed
                    message="Could not load the support sign-ins."
                    onRetry={() => void signIns.refetch()}
                />
            ) : signIns.data.length === 0 ? (
                <p className="text-body text-neutral-500">
                    {everywhere
                        ? 'No support sign-ins yet.'
                        : 'No support sign-ins for this institute.'}
                </p>
            ) : (
                <>
                    <MyTable<SupportSignIn>
                        fillContainer
                        data={asTableData(signIns.data)}
                        columns={columns}
                        isLoading={false}
                        error={null}
                        currentPage={0}
                        scrollable
                    />
                    {signIns.data.length >= SIGN_INS_SHOWN && (
                        <p className="text-caption text-neutral-500">
                            Showing the latest {SIGN_INS_SHOWN}.
                        </p>
                    )}
                </>
            )}
        </section>
    );
}
