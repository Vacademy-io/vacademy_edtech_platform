import { WarningCircle } from '@phosphor-icons/react';
import { SearchableSelect } from '@/components/design-system/searchable-select';
import { Card, CardContent, CardHeader, CardTitle } from '@/components/ui/card';
import { Skeleton } from '@/components/ui/skeleton';
import { useEmailSenders } from '@/hooks/use-message-senders';
import { isLimitedSender, MAIN_SENDER, senderNotes } from '@/lib/messaging/email-delivery';
import { AUTOMATIC_EMAILS, type AutomaticEmail } from '@/lib/messaging/automatic-emails';

interface MessageSendersCardProps {
    /** Message key → sender key. A missing key means the main sender. */
    value: Record<string, string>;
    onChange: (next: Record<string, string>) => void;
}

/** "Which address sends which email" for everything the platform sends by itself. */
export const MessageSendersCard = ({ value, onChange }: MessageSendersCardProps) => {
    const { data: senders = [], isLoading, isError } = useEmailSenders();

    const pick = (email: AutomaticEmail, sender: string) => {
        const next = { ...value };
        for (const key of email.keys) {
            if (sender === MAIN_SENDER) delete next[key];
            else next[key] = sender;
        }
        onChange(next);
    };

    return (
        <Card className="rounded-lg border-neutral-200">
            <CardHeader className="py-3">
                <CardTitle className="text-subtitle">Which address sends which email</CardTitle>
                <p className="mt-1 text-caption text-neutral-500">
                    For emails sent automatically. Emails you send yourself, and workflows, have
                    their own “Send from”.
                </p>
            </CardHeader>
            <CardContent>
                {isLoading ? (
                    <Skeleton className="h-40 w-full" />
                ) : isError ? (
                    <p className="text-caption text-danger-600">
                        Couldn’t load your email addresses. Refresh the page to try again.
                    </p>
                ) : senders.length < 2 ? (
                    <p className="text-body text-neutral-600">
                        Everything goes from {senders[0]?.email ?? 'your main address'}. Add another
                        email address above to choose between them here.
                    </p>
                ) : (
                    <div className="flex flex-col divide-y divide-neutral-200">
                        {AUTOMATIC_EMAILS.map((email) => {
                            const picked = value[email.keys[0] ?? ''] ?? MAIN_SENDER;
                            const sender = senders.find((s) => s.type === picked);
                            // Receipts and login details must arrive at once and reach everyone.
                            const allowed = email.mustArrive
                                ? senders.filter(
                                      (s) => s.type === MAIN_SENDER || !isLimitedSender(s)
                                  )
                                : senders;
                            const options = [
                                ...(allowed.some((s) => s.type === MAIN_SENDER)
                                    ? []
                                    : [{ value: MAIN_SENDER, label: 'Main sender' }]),
                                ...allowed.map((s) => ({
                                    value: s.type,
                                    label: s.name ? `${s.name} (${s.email})` : s.email,
                                })),
                            ];
                            const unavailable =
                                picked !== MAIN_SENDER && !options.some((o) => o.value === picked);
                            return (
                                <div
                                    key={email.keys[0]}
                                    className="flex flex-col gap-2 py-3 md:flex-row md:items-start md:justify-between md:gap-6"
                                >
                                    <div className="min-w-0 flex-1">
                                        <p className="text-body font-semibold text-neutral-700">
                                            {email.label}
                                        </p>
                                        <p className="text-caption text-neutral-500">
                                            {email.description}
                                        </p>
                                        {(unavailable
                                            ? [
                                                  'The address picked earlier can’t be used for this, so it goes from your main sender.',
                                              ]
                                            : senderNotes(sender)
                                        ).map((note) => (
                                            <p
                                                key={note}
                                                className="mt-1 flex items-start gap-1.5 text-caption text-warning-700"
                                            >
                                                <WarningCircle
                                                    size={14}
                                                    className="mt-0.5 shrink-0"
                                                />
                                                <span>{note}</span>
                                            </p>
                                        ))}
                                    </div>
                                    <div className="w-full md:w-80">
                                        <SearchableSelect
                                            options={options}
                                            value={unavailable ? '' : picked}
                                            onChange={(next) => pick(email, next)}
                                            placeholder="Main sender"
                                        />
                                    </div>
                                </div>
                            );
                        })}
                    </div>
                )}
            </CardContent>
        </Card>
    );
};

export default MessageSendersCard;
