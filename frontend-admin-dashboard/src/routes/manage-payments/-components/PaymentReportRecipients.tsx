/**
 * "Who should get it, and how?" for a payment report: every team member with an Email and a
 * WhatsApp tick of their own, a search box and a role filter (an institute can have hundreds of
 * members), and "all" toggles that act on whoever is currently shown.
 *
 * A member with no email on file cannot be ticked for Email, one with no mobile number cannot be
 * ticked for WhatsApp, and each row says why. While WhatsApp is not connected its column is
 * switched off.
 */
import { useMemo, useState } from 'react';
import { MagnifyingGlass } from '@phosphor-icons/react';
import { Checkbox } from '@/components/ui/checkbox';
import { Input } from '@/components/ui/input';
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
    /** False while WhatsApp is not connected: the column is shown but cannot be ticked. */
    whatsappAvailable: boolean;
    onToggle: (channel: Channel, id: string) => void;
    /** Tick or clear everyone in `ids` (the members currently shown) on that channel. */
    onToggleMany: (channel: Channel, on: boolean, ids: string[]) => void;
}

const SELECT_CLASS = 'rounded-md border border-neutral-300 bg-white px-2 py-1.5 text-sm shadow-sm';

export function PaymentReportRecipients({
    team,
    loading,
    emailIds,
    whatsappIds,
    whatsappAvailable,
    onToggle,
    onToggleMany,
}: Props) {
    const [query, setQuery] = useState('');
    const [role, setRole] = useState('');
    const [selectedOnly, setSelectedOnly] = useState(false);

    const roles = useMemo(
        () => Array.from(new Set(team.flatMap((m) => m.roles))).sort(),
        [team]
    );

    const canReach = (m: TeamMember, channel: Channel) =>
        channel === 'email' ? !!m.email : whatsappAvailable && !!m.mobile;

    const shown = useMemo(() => {
        const q = query.trim().toLowerCase();
        return team.filter((m) => {
            if (role && !m.roles.includes(role)) return false;
            if (selectedOnly && !emailIds.has(m.id) && !whatsappIds.has(m.id)) return false;
            if (!q) return true;
            return (
                m.name.toLowerCase().includes(q) ||
                (m.email ?? '').toLowerCase().includes(q) ||
                (m.mobile ?? '').toLowerCase().includes(q)
            );
        });
    }, [team, query, role, selectedOnly, emailIds, whatsappIds]);

    const eligibleShown = (channel: Channel) => shown.filter((m) => canReach(m, channel));
    const allShownOn = (channel: Channel) => {
        const list = eligibleShown(channel);
        const picked = channel === 'email' ? emailIds : whatsappIds;
        return list.length > 0 && list.every((m) => picked.has(m.id));
    };

    const channelCell = 'flex w-16 justify-center sm:w-24';

    return (
        <div className="flex flex-col gap-2">
            <div className="flex flex-col gap-2 sm:flex-row sm:items-center">
                <div className="relative flex-1">
                    <MagnifyingGlass
                        size={16}
                        className="pointer-events-none absolute left-2.5 top-1/2 -translate-y-1/2 text-neutral-400"
                    />
                    <Input
                        value={query}
                        onChange={(e) => setQuery(e.target.value)}
                        placeholder="Search name, email or phone"
                        className="pl-8"
                        aria-label="Search team members"
                    />
                </div>
                <select
                    className={SELECT_CLASS}
                    value={role}
                    onChange={(e) => setRole(e.target.value)}
                    aria-label="Filter by role"
                >
                    <option value="">All roles</option>
                    {roles.map((r) => (
                        <option key={r} value={r}>
                            {r}
                        </option>
                    ))}
                </select>
            </div>
            <label className="flex w-fit cursor-pointer items-center gap-2 text-2xs text-neutral-600">
                <Checkbox
                    checked={selectedOnly}
                    onCheckedChange={(v) => setSelectedOnly(v === true)}
                />
                Show only the people I have ticked
            </label>

            <div className="rounded-lg border border-neutral-200">
                <div className="flex items-center gap-2 border-b border-neutral-200 bg-neutral-50 px-3 py-2">
                    <Label className="flex-1 text-2xs font-semibold text-neutral-600">
                        {shown.length === team.length
                            ? `${team.length} team members`
                            : `${shown.length} of ${team.length} shown`}
                    </Label>
                    {(['email', 'whatsapp'] as Channel[]).map((channel) => (
                        <label
                            key={channel}
                            className={`${channelCell} cursor-pointer items-center gap-1 text-2xs font-semibold text-neutral-600`}
                        >
                            <Checkbox
                                checked={allShownOn(channel)}
                                disabled={eligibleShown(channel).length === 0}
                                onCheckedChange={(v) =>
                                    onToggleMany(
                                        channel,
                                        v === true,
                                        eligibleShown(channel).map((m) => m.id)
                                    )
                                }
                                aria-label={`${channel === 'email' ? 'Email' : 'WhatsApp'} everyone shown`}
                            />
                            {channel === 'email' ? 'Email' : 'WhatsApp'}
                        </label>
                    ))}
                </div>
                <div className="max-h-64 overflow-y-auto">
                    {loading ? (
                        <p className="p-3 text-caption text-neutral-500">Loading team…</p>
                    ) : shown.length === 0 ? (
                        <p className="p-3 text-caption text-neutral-500">
                            {team.length === 0
                                ? 'No team members found.'
                                : 'Nobody matches. Clear the search or the role filter.'}
                        </p>
                    ) : (
                        shown.map((m) => (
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
                                        <span key={channel} className={channelCell}>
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
