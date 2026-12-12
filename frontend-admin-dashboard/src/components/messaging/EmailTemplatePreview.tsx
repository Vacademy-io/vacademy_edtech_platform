import { useQuery } from '@tanstack/react-query';
import { Label } from '@/components/ui/label';
import { getInstituteId } from '@/constants/helper';
import { getMessageTemplatesByType } from '@/services/message-template-service';

interface EmailTemplatePreviewProps {
    subject?: string;
    /** The template's HTML. Nothing is shown without it. */
    content?: string;
    /** Start closed, for settings pages that show several at once. */
    collapsed?: boolean;
}

/** The chosen email template as it will look. Placeholders stay visible: each recipient's differ. */
export const EmailTemplatePreview = ({ subject, content, collapsed }: EmailTemplatePreviewProps) => {
    if (!content?.trim()) return null;
    const hasPlaceholders = /\{\{[^}]+\}\}/.test(`${subject ?? ''}${content}`);
    const body = (
        <div className="flex flex-col gap-2">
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
    if (collapsed) {
        return (
            <details>
                <summary className="w-fit cursor-pointer text-caption font-semibold text-primary-500">
                    Preview this email
                </summary>
                <div className="mt-2">{body}</div>
            </details>
        );
    }
    return (
        <div className="flex flex-col gap-2">
            <Label>Preview</Label>
            {body}
        </div>
    );
};

/** The same preview for screens that only keep the template's id or name. */
export const SavedEmailTemplatePreview = ({
    id,
    name,
    collapsed,
}: {
    id?: string | null;
    name?: string | null;
    collapsed?: boolean;
}) => {
    const { data } = useQuery({
        queryKey: ['EMAIL_TEMPLATES_WITH_CONTENT', getInstituteId()],
        queryFn: () => getMessageTemplatesByType('EMAIL'),
        enabled: !!(id || name),
        staleTime: 60 * 1000,
    });
    const template = data?.find((t) => (id ? t.id === id : !!name && t.name === name));
    return (
        <EmailTemplatePreview
            subject={template?.subject}
            content={template?.content}
            collapsed={collapsed}
        />
    );
};

export default EmailTemplatePreview;
