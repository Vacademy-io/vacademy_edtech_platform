/**
 * "Who should get it, and how?" for a payment report: every team member with an Email and a
 * WhatsApp tick of their own. A member with no email on file cannot be ticked for Email, one with
 * no mobile number cannot be ticked for WhatsApp, and each row says why.
 */
import { Checkbox } from '@/components/ui/checkbox';
import { Label } from '@/components/ui/label';

export interface TeamMember {
    id: string;
    name: string;
    email: string | null;
    mobile: string | null;
    roles: string[];
}

export type Channel = 'email' | 'whatsapp';

interface Props {
    team: TeamMember[];
    loading: boolean;
    emailIds: Set<string>;
    whatsappIds: Set<string>;
    onToggle: (channel: Channel, id: string) => void;
    /** Tick or clear everyone who can be reached on that channel. */
    onToggleAll: (channel: Channel, on: boolean) => void;
}

const canReach = (m: TeamMember, channel: Channel) =>
    channel === 'email' ? !!m.email : !!m.mobile;

export function PaymentReportRecipients({
    team,
    loading,
    emailIds,
    whatsappIds,
    onToggle,
    onToggleAll,
}: Props) {
    const eligible = (channel: Channel) => team.filter((m) => canReach(m, channel));
    const allOn = (channel: Channel) => {
        const list = eligible(channel);
        const picked = channel === 'email' ? emailIds : whatsappIds;
        return list.length > 0 && list.every((m) => picked.has(m.id));
    };

    return (
        <div className="flex flex-col gap-1.5">
            <Label className="text-xs font-medium text-neutral-700">
                Who should get it, and how?
            </Label>
            <div className="rounded-lg border border-neutral-200">
                <div className="flex items-center gap-2 border-b border-neutral-200 bg-neutral-50 px-3 py-2">
                    <span className="flex-1 text-2xs font-semibold text-neutral-600">Team member</span>
                    {(['email', 'whatsapp'] as Channel[]).map((channel) => (
                        <label
                            key={channel}
                            className="flex w-24 cursor-pointer items-center justify-center gap-1.5 text-2xs font-semibold text-neutral-600"
                        >
                            <Checkbox
                                checked={allOn(channel)}
                                disabled={eligible(channel).length === 0}
                                onCheckedChange={(v) => onToggleAll(channel, v === true)}
                                aria-label={`${channel === 'email' ? 'Email' : 'WhatsApp'} everyone`}
                            />
                            {channel === 'email' ? 'Email' : 'WhatsApp'}
                        </label>
                    ))}
                </div>
                <div className="max-h-52 overflow-y-auto">
                    {loading ? (
                        <p className="p-3 text-caption text-neutral-500">Loading team…</p>
                    ) : team.length === 0 ? (
                        <p className="p-3 text-caption text-neutral-500">No team members found.</p>
                    ) : (
                        team.map((m) => (
                            <div
                                key={m.id}
                                className="flex items-center gap-2 border-b border-neutral-100 px-3 py-2 last:border-b-0"
                            >
                                <span className="flex min-w-0 flex-1 flex-col">
                                    <span className="truncate text-caption text-neutral-800">
                                        {m.name}
                                        {m.roles.length > 0 && (
                                            <span className="ml-1.5 text-2xs text-neutral-400">
                                                {m.roles.join(', ')}
                                            </span>
                                        )}
                                    </span>
                                    <span className="truncate text-2xs text-neutral-500">
                                        {m.email ?? 'No email on file'}
                                        {' · '}
                                        {m.mobile ?? 'No mobile number'}
                                    </span>
                                </span>
                                {(['email', 'whatsapp'] as Channel[]).map((channel) => {
                                    const reachable = canReach(m, channel);
                                    const picked = channel === 'email' ? emailIds : whatsappIds;
                                    return (
                                        <span key={channel} className="flex w-24 justify-center">
                                            <Checkbox
                                                disabled={!reachable}
                                                checked={reachable && picked.has(m.id)}
                                                onCheckedChange={() => onToggle(channel, m.id)}
                                                aria-label={`${m.name} ${channel}`}
                                            />
                                        </span>
                                    );
                                })}
                            </div>
                        ))
                    )}
                </div>
            </div>
            <p className="text-2xs text-neutral-400">
                {emailIds.size} by email, {whatsappIds.size} on WhatsApp. Admins are ticked for
                email by default.
            </p>
        </div>
    );
}
