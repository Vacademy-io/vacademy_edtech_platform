import { useEffect, useRef, useState } from 'react';
import { CircleNotch, UploadSimple } from '@phosphor-icons/react';
import { toast } from 'sonner';
import { useTranslation } from 'react-i18next';
import { Button } from '@/components/ui/button';
import { Input } from '@/components/ui/input';
import { Label } from '@/components/ui/label';
import { getInstituteId } from '@/constants/helper';
import { getPublicUrl, UploadFileInS3 } from '@/services/upload_file';
import { getUserId } from '@/utils/userDetails';
import { reportApiError } from '@/lib/report-api-error';
import { safeSampleFileName } from '@/routes/communication/whatsapp-templates/-utils/template-validation';

export type WhatsAppHeaderKind = 'image' | 'video' | 'document';

/**
 * What Meta accepts as header media, per header type. Checked before the upload so a wrong file
 * is refused here instead of surfacing as a provider rejection after the whole send.
 */
const MEDIA_RULES: Record<
    WhatsAppHeaderKind,
    { accept: string; mimes: string[]; extensions: string[]; maxBytes: number }
> = {
    image: {
        accept: 'image/jpeg,image/png',
        mimes: ['image/jpeg', 'image/png'],
        extensions: ['.jpg', '.jpeg', '.png'],
        maxBytes: 5 * 1024 * 1024,
    },
    video: {
        accept: 'video/mp4,video/3gpp',
        mimes: ['video/mp4', 'video/3gpp'],
        extensions: ['.mp4', '.3gp'],
        maxBytes: 16 * 1024 * 1024,
    },
    document: {
        accept: 'application/pdf',
        mimes: ['application/pdf'],
        extensions: ['.pdf'],
        maxBytes: 100 * 1024 * 1024,
    },
};

/** Browsers leave `file.type` empty for unregistered extensions, so fall back to the name. */
function isAllowedFile(file: File, rule: (typeof MEDIA_RULES)[WhatsAppHeaderKind]): boolean {
    if (file.type) return rule.mimes.includes(file.type.toLowerCase());
    const name = file.name.toLowerCase();
    return rule.extensions.some((ext) => name.endsWith(ext));
}

interface Props {
    kind: WhatsAppHeaderKind;
    /** The header media URL that will be sent. */
    value: string;
    onChange: (url: string) => void;
    disabled?: boolean;
    /** Tells the parent an upload is in flight, so it can hold back Next / Send. */
    onUploadingChange?: (uploading: boolean) => void;
}

/**
 * Header media for a WhatsApp template whose header is an image, video or document. Meta rejects
 * a send that omits it, so it is required. The admin either uploads a file here or pastes a URL;
 * the field arrives pre-filled with the media approved alongside the template.
 *
 * An upload goes to the public bucket (`publicUrl`), so the link never expires — a bulk send is
 * queued server-side and Meta fetches the media when each message goes out.
 */
export const WhatsAppHeaderMediaField = ({
    kind,
    value,
    onChange,
    disabled,
    onUploadingChange,
}: Props) => {
    const { t } = useTranslation('whatsappHeaderMediaField');
    const fileInputRef = useRef<HTMLInputElement>(null);
    const [uploading, setUploading] = useState(false);
    // The field unmounts when the admin goes Back or closes the dialog. A late upload result must
    // not then land in the parent's state — it could attach to a different template picked next.
    const mountedRef = useRef(true);
    useEffect(() => {
        mountedRef.current = true;
        return () => {
            mountedRef.current = false;
        };
    }, []);
    const rule = MEDIA_RULES[kind];
    const kindLabel = t(`mediaKind.${kind}`);
    const formats = t(`formats.${kind}`);
    const url = value.trim();

    const setBusy = (busy: boolean) => {
        if (mountedRef.current) setUploading(busy);
        // Always tell the parent, even once unmounted, so it never stays stuck on "uploading".
        onUploadingChange?.(busy);
    };

    const handleFile = async (e: React.ChangeEvent<HTMLInputElement>) => {
        const file = e.target.files?.[0];
        // Clear the input so choosing the same file again after a rejection still fires onChange.
        e.target.value = '';
        if (!file) return;

        if (!isAllowedFile(file, rule)) {
            toast.error(t('toast.wrongType', { kind: kindLabel, formats }));
            return;
        }
        if (file.size > rule.maxBytes) {
            toast.error(t('toast.tooLarge', { formats }));
            return;
        }

        setBusy(true);
        try {
            const instituteId = getInstituteId() || 'ADMIN';
            const fileId = await UploadFileInS3(
                // A URL-safe name keeps "%28"-style escapes out of the public link Meta fetches.
                new File([file], safeSampleFileName(file.name), { type: file.type }),
                () => undefined,
                getUserId(),
                'WHATSAPP_TEMPLATE_MEDIA',
                instituteId,
                true
            );
            const publicUrl = fileId ? await getPublicUrl(fileId) : '';
            if (!publicUrl) throw new Error('Upload finished but no public URL came back');
            if (!mountedRef.current) return;
            onChange(publicUrl);
            toast.success(t('toast.uploaded', { kind: kindLabel }));
        } catch (err) {
            reportApiError(err, {
                feature: 'whatsapp-header-media-upload',
                fallbackMessage: t('toast.uploadFailed', { kind: kindLabel }),
            });
        } finally {
            setBusy(false);
        }
    };

    return (
        <div className="mb-4 space-y-2 rounded-md border bg-muted/30 p-4">
            <Label>
                {t('label', { kind: kindLabel })}
                <span className="ms-0.5 text-danger-600">*</span>
            </Label>
            <div className="flex items-center gap-2">
                <Input
                    value={value}
                    onChange={(e) => onChange(e.target.value)}
                    placeholder="https://..."
                    disabled={disabled || uploading}
                    className="min-w-0 flex-1"
                />
                <input
                    ref={fileInputRef}
                    type="file"
                    className="hidden"
                    accept={rule.accept}
                    onChange={handleFile}
                    data-testid="whatsapp-header-media-file"
                />
                <Button
                    type="button"
                    variant="outline"
                    size="sm"
                    className="shrink-0"
                    onClick={() => fileInputRef.current?.click()}
                    disabled={disabled || uploading}
                >
                    {uploading ? (
                        <CircleNotch className="size-4 animate-spin" />
                    ) : (
                        <UploadSimple className="size-4" />
                    )}
                    {uploading ? t('uploading') : t('upload')}
                </Button>
            </div>
            <p className="text-xs text-muted-foreground">
                {t('helpText', { kind: kindLabel, formats })}
            </p>
            {kind === 'image' && url && (
                <img
                    src={url}
                    alt={t('previewAlt')}
                    className="max-h-40 rounded-md border object-contain"
                />
            )}
        </div>
    );
};
