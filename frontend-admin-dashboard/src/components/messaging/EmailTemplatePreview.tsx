import { Label } from '@/components/ui/label';

interface EmailTemplatePreviewProps {
    subject?: string;
    /** The template's HTML. Nothing is shown without it. */
    content?: string;
}

/** The chosen email template as it will look. Placeholders stay visible: each recipient's differ. */
export const EmailTemplatePreview = ({ subject, content }: EmailTemplatePreviewProps) => {
    if (!content?.trim()) return null;
    const hasPlaceholders = /\{\{[^}]+\}\}/.test(`${subject ?? ''}${content}`);
    return (
        <div className="flex flex-col gap-2">
            <Label>Preview</Label>
            <div className="overflow-hidden rounded-lg border border-neutral-200">
                {subject && (
                    <p className="break-words border-b border-neutral-200 bg-neutral-50 px-3 py-2 text-caption text-neutral-600">
                        <span className="font-semibold text-neutral-700">Subject:</span> {subject}
                    </p>
                )}
                <iframe
                    title="Email preview"
                    srcDoc={content}
                    sandbox=""
                    className="h-72 w-full bg-white"
                />
            </div>
            {hasPlaceholders && (
                <p className="text-caption text-neutral-500">
                    Words in {'{{ }}'} are filled in for each person when the email is sent.
                </p>
            )}
        </div>
    );
};

export default EmailTemplatePreview;
