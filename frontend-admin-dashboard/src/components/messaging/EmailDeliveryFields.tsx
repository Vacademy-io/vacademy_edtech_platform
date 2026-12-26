import { useId, useState } from 'react';
import { Plus, WarningCircle } from '@phosphor-icons/react';
import { MyButton } from '@/components/design-system/button';
import { SearchableSelect } from '@/components/design-system/searchable-select';
import { Input } from '@/components/ui/input';
import { Label } from '@/components/ui/label';
import {
    Select,
    SelectContent,
    SelectItem,
    SelectTrigger,
    SelectValue,
} from '@/components/ui/select';
import { useEmailSenders } from '@/hooks/use-message-senders';
import {
    MAIN_SENDER,
    parseCopyAddresses,
    senderNotes,
    type CopyMode,
    type EmailDelivery,
} from '@/lib/messaging/email-delivery';

interface EmailDeliveryFieldsProps {
    value: EmailDelivery;
    onChange: (patch: Partial<EmailDelivery>) => void;
    /**
     * Offer CC / BCC. Leave off for bulk sends: every recipient's email is copied, so a blast to
     * 500 learners would put 500 emails in the copied inbox.
     */
    copies?: boolean;
    /** Says who the copies are of, e.g. "each email this step sends". */
    copiesHint?: string;
    disabled?: boolean;
}

/** "Send from" and, where it makes sense, CC / BCC. The same on every screen that sends email. */
export const EmailDeliveryFields = ({
    value,
    onChange,
    copies = false,
    copiesHint,
    disabled,
}: EmailDeliveryFieldsProps) => {
    const { data: senders = [], isLoading, isError } = useEmailSenders();
    const hasMain = senders.some((s) => s.type === MAIN_SENDER);
    const options = [
        ...(hasMain ? [] : [{ value: MAIN_SENDER, label: 'Main sender' }]),
        ...senders.map((s) => ({
            value: s.type,
            label: s.name ? `${s.name} (${s.email})` : s.email,
        })),
    ];
    const selected = senders.find((s) => s.type === value.emailType);
    // A sender that was deleted after it was saved: the server falls back to the main one.
    const missing =
        !isLoading && !isError && !selected && value.emailType !== MAIN_SENDER && !!value.emailType;

    return (
        <div className="flex flex-col gap-3">
            <div className="flex flex-col gap-2">
                <Label>Send from</Label>
                {options.length === 1 && !missing ? (
                    <div className="flex min-h-10 items-center break-all rounded-md border border-neutral-200 bg-neutral-50 px-3 py-2 text-body text-neutral-700">
                        {isLoading ? 'Loading your email addresses…' : options[0]?.label}
                    </div>
                ) : (
                    <SearchableSelect
                        options={options}
                        value={missing ? '' : value.emailType || MAIN_SENDER}
                        onChange={(emailType) => onChange({ emailType })}
                        placeholder="Choose an email address"
                        emptyText="No email addresses found"
                        disabled={disabled}
                        modal
                    />
                )}
                {missing && (
                    <Note>
                        The address picked earlier was removed, so emails go out from your main
                        sender. Pick another one to change that.
                    </Note>
                )}
                {isError && (
                    <Note>Couldn’t load your email addresses, so the main sender will be used.</Note>
                )}
                {senderNotes(selected).map((note) => (
                    <Note key={note}>{note}</Note>
                ))}
            </div>
            {copies && (
                <CopyField
                    value={value}
                    onChange={onChange}
                    hint={copiesHint}
                    disabled={disabled}
                />
            )}
        </div>
    );
};

const Note = ({ children }: { children: React.ReactNode }) => (
    <p className="flex items-start gap-1.5 text-caption text-warning-700">
        <WarningCircle size={14} className="mt-0.5 shrink-0" />
        <span>{children}</span>
    </p>
);

const CopyField = ({
    value,
    onChange,
    hint,
    disabled,
}: {
    value: EmailDelivery;
    onChange: (patch: Partial<EmailDelivery>) => void;
    hint?: string;
    disabled?: boolean;
}) => {
    const id = useId();
    const [open, setOpen] = useState(value.cc.length > 0);
    // What was typed, kept apart from the parsed list so a half-typed address is not lost.
    const [text, setText] = useState(value.cc.join(', '));
    const { invalid } = parseCopyAddresses(text);

    if (!open) {
        return (
            <MyButton
                type="button"
                buttonType="text"
                scale="small"
                className="w-fit"
                disable={disabled}
                onClick={() => setOpen(true)}
            >
                <Plus size={14} /> Add CC / BCC
            </MyButton>
        );
    }
    return (
        <div className="flex flex-col gap-2">
            <Label htmlFor={id}>Send a copy to</Label>
            <div className="flex gap-2">
                <Select
                    value={value.ccMode}
                    onValueChange={(mode) => onChange({ ccMode: mode as CopyMode })}
                    disabled={disabled}
                >
                    <SelectTrigger className="w-24 shrink-0" aria-label="CC or BCC">
                        <SelectValue />
                    </SelectTrigger>
                    <SelectContent>
                        <SelectItem value="BCC">BCC</SelectItem>
                        <SelectItem value="CC">CC</SelectItem>
                    </SelectContent>
                </Select>
                <Input
                    id={id}
                    value={text}
                    disabled={disabled}
                    onChange={(e) => {
                        setText(e.target.value);
                        onChange({ cc: parseCopyAddresses(e.target.value).emails });
                    }}
                    placeholder="name@example.com, another@example.com"
                />
            </div>
            {invalid.length > 0 && (
                <p className="text-caption text-danger-600">
                    Not an email address: {invalid.join(', ')}
                </p>
            )}
            <p className="text-caption text-neutral-500">
                {value.ccMode === 'CC'
                    ? 'The recipient can see these addresses.'
                    : 'The recipient can’t see these addresses.'}
                {hint ? ` ${hint}` : ''}
            </p>
        </div>
    );
};

export default EmailDeliveryFields;
