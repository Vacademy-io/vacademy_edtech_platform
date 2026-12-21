/**
 * Shared pieces of the "message wording" settings screens (Payment reminders, Absence follow-up):
 * the {{placeholder}} list, one editable message with "Reset to default", and one WhatsApp
 * template card to copy into Meta. Each screen passes its own (translated) words.
 */
import { toast } from 'sonner';
import { ArrowCounterClockwise, Copy } from '@phosphor-icons/react';
import { Label } from '@/components/ui/label';
import { Textarea } from '@/components/ui/textarea';
import { MyButton } from '@/components/design-system/button';
import { cn } from '@/lib/utils';
import { sameWording } from '../payment-reminders/fee-reminder-wording';

export const braces = (name: string) => `{{${name}}}`;

export const copyText = async (text: string, done: string, failed: string) => {
    try {
        await navigator.clipboard.writeText(text);
        toast.success(done);
    } catch {
        toast.error(failed);
    }
};

/** The {{placeholders}} a message may use, each with what it is filled with. */
export function PlaceholderList({
    items,
    title,
    hint,
}: {
    items: Array<{ key: string; label: string }>;
    title: string;
    hint?: string;
}) {
    return (
        <div className="rounded-lg border border-neutral-200 bg-neutral-50 p-4">
            <p className="mb-2 text-body font-semibold text-neutral-700">{title}</p>
            <ul className="grid grid-cols-1 gap-x-6 gap-y-1 sm:grid-cols-2">
                {items.map((p) => (
                    <li
                        key={p.key}
                        className="flex flex-wrap items-baseline gap-2 text-caption text-neutral-600"
                    >
                        <code className="rounded-sm bg-card px-1 font-mono text-primary-600 ring-1 ring-neutral-200">
                            {braces(p.key)}
                        </code>
                        <span>{p.label}</span>
                    </li>
                ))}
            </ul>
            {hint && <p className="mt-2 text-caption text-neutral-500">{hint}</p>}
        </div>
    );
}

/** One message: label, "Reset to default", the text box, and a note when emptied. */
export function MessageField({
    id,
    label,
    text,
    defaultText,
    onChange,
    resetLabel,
    emptyHint,
    rows = 9,
}: {
    id: string;
    label: string;
    text: string;
    defaultText: string | undefined;
    onChange: (text: string) => void;
    resetLabel: string;
    emptyHint: string;
    rows?: number;
}) {
    return (
        <div className="space-y-2">
            <div className="flex items-center justify-between gap-2">
                <Label htmlFor={id}>{label}</Label>
                <MyButton
                    type="button"
                    buttonType="text"
                    scale="small"
                    disable={sameWording(text, defaultText)}
                    onClick={() => onChange(defaultText ?? '')}
                >
                    <ArrowCounterClockwise className="size-4" />
                    {resetLabel}
                </MyButton>
            </div>
            <Textarea
                id={id}
                rows={rows}
                value={text}
                onChange={(e) => onChange(e.target.value)}
                className="font-mono text-caption"
            />
            {text.trim() === '' && <p className="text-caption text-neutral-500">{emptyHint}</p>}
        </div>
    );
}

export interface TemplateCardWords {
    name: string;
    body: string;
    params: string;
    copyName: string;
    copyBody: string;
    copied: string;
    copyFailed: string;
}

/** A WhatsApp template to register with Meta: its exact name, body and what each {{n}} is. */
export function WhatsAppTemplateCard({
    title,
    tpl,
    words,
    paramLabel,
}: {
    title: string;
    tpl: { key: string; name: string; body: string; params: string[] };
    words: TemplateCardWords;
    paramLabel: (param: string) => string;
}) {
    return (
        <div className="flex flex-col gap-3 rounded-lg border border-neutral-200 bg-card p-4">
            <div className="flex flex-wrap items-center justify-between gap-2">
                <p className="text-subtitle font-semibold text-neutral-800">{title}</p>
            </div>
            <div className="flex flex-wrap items-center gap-2">
                <span className="text-caption text-neutral-500">{words.name}</span>
                <code className="rounded-sm bg-neutral-50 px-2 py-0.5 font-mono text-body text-neutral-800 ring-1 ring-neutral-200">
                    {tpl.name}
                </code>
                <MyButton
                    type="button"
                    buttonType="text"
                    scale="small"
                    onClick={() => copyText(tpl.name, words.copied, words.copyFailed)}
                >
                    <Copy className="size-4" />
                    {words.copyName}
                </MyButton>
            </div>
            <div className="space-y-1">
                <div className="flex items-center justify-between gap-2">
                    <span className="text-caption text-neutral-500">{words.body}</span>
                    <MyButton
                        type="button"
                        buttonType="text"
                        scale="small"
                        onClick={() => copyText(tpl.body, words.copied, words.copyFailed)}
                    >
                        <Copy className="size-4" />
                        {words.copyBody}
                    </MyButton>
                </div>
                <pre
                    className={cn(
                        'max-h-64 overflow-auto whitespace-pre-wrap break-words rounded-md bg-neutral-50 p-3',
                        'font-mono text-caption text-neutral-800 ring-1 ring-neutral-200'
                    )}
                >
                    {tpl.body}
                </pre>
            </div>
            {tpl.params.length > 0 && (
                <div className="space-y-1">
                    <span className="text-caption text-neutral-500">{words.params}</span>
                    <ul className="space-y-0.5">
                        {tpl.params.map((p, i) => (
                            <li
                                key={`${p}-${i}`}
                                className="flex flex-wrap items-baseline gap-2 text-caption text-neutral-700"
                            >
                                <code className="font-mono text-primary-600">
                                    {braces(String(i + 1))}
                                </code>
                                <span>{paramLabel(p)}</span>
                            </li>
                        ))}
                    </ul>
                </div>
            )}
        </div>
    );
}
