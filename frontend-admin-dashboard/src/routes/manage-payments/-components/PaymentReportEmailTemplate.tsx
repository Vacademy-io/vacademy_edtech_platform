/**
 * The email half of a payment report: which template the mail uses, and what it looks like.
 * The first option is the ready-made default for this report (added to the institute's templates
 * the first time it is used, and editable there); any template the institute already has can be
 * chosen instead.
 */
import { useQuery } from '@tanstack/react-query';
import { CheckCircle } from '@phosphor-icons/react';
import { Label } from '@/components/ui/label';
import { MyButton } from '@/components/design-system/button';
import { SavedEmailTemplatePreview } from '@/components/messaging/EmailTemplatePreview';
import { getMessageTemplates } from '@/services/message-template-service';
import type { SampleEmailTemplate } from '@/routes/workflow/create/-components/sample-email-templates';
import { renderSamplePreview, type PreviewDownloads } from '@/routes/settings/-components/Automations/payment-report-preview';
import { useInstituteDetailsStore } from '@/stores/students/students-list/useInstituteDetailsStore';
import { getPublicUrl } from '@/services/upload_file';

/** Same query key and shape as the Settings recipe form, so the list is shared between them. */
export function useEmailTemplateNames(enabled: boolean) {
    return useQuery({
        queryKey: ['wizard-email-templates'],
        queryFn: async () => {
            const result = await getMessageTemplates('EMAIL', 0, 100);
            return (result.templates ?? []).map((t: { name?: string; id?: string }) => ({
                value: t.name ?? t.id ?? '',
                label: t.name ?? 'Untitled',
            }));
        },
        enabled,
        staleTime: 5 * 60 * 1000,
    });
}

interface Props {
    /** The ready-made default for the chosen report. */
    sample: SampleEmailTemplate | undefined;
    /** Names of the institute's existing email templates. */
    existing: Array<{ value: string; label: string }>;
    loading: boolean;
    /** '' = the ready-made default, otherwise an existing template's name. */
    value: string;
    onChange: (value: string) => void;
    reportTitle: string;
    /** Which download buttons this report's mail carries, for the preview. */
    downloads: PreviewDownloads;
    /** Adds the ready-made template to the institute's templates right now. */
    onGenerate: () => void;
    generating: boolean;
}

const SELECT_CLASS =
    'w-full rounded-md border border-neutral-300 bg-white px-2 py-1.5 text-sm shadow-sm';

export function PaymentReportEmailTemplate({
    sample,
    existing,
    loading,
    value,
    onChange,
    reportTitle,
    downloads,
    onGenerate,
    generating,
}: Props) {
    // The institute's own name, logo and contact lines, so the preview is the mail it will really be.
    const institute = useInstituteDetailsStore((s) => s.instituteDetails);
    const { data: logoUrl } = useQuery({
        queryKey: ['payment-report-preview-logo', institute?.institute_logo_file_id],
        queryFn: () => getPublicUrl(institute?.institute_logo_file_id),
        enabled: !!institute?.institute_logo_file_id,
        staleTime: 10 * 60 * 1000,
    });
    const brand = {
        name: institute?.institute_name,
        logoUrl: logoUrl || undefined,
        address: institute?.address,
        contact: institute?.phone,
        email: institute?.email,
        website: institute?.website_url,
    };
    const others = existing.filter((t) => t.value && t.value !== sample?.name);
    const alreadyAdded = !!sample && existing.some((t) => t.value === sample.name);

    return (
        <div className="flex flex-col gap-2">
            <div className="flex flex-wrap items-center justify-between gap-2">
                <Label className="text-xs font-medium text-neutral-700">Email template</Label>
                {sample &&
                    (alreadyAdded ? (
                        <span className="flex items-center gap-1 text-2xs font-semibold text-success-700">
                            <CheckCircle size={14} weight="fill" /> Default is in your templates
                        </span>
                    ) : (
                        <MyButton
                            buttonType="secondary"
                            scale="small"
                            onClick={onGenerate}
                            disable={generating || loading}
                        >
                            {generating ? 'Adding…' : 'Generate default template'}
                        </MyButton>
                    ))}
            </div>
            <select
                className={SELECT_CLASS}
                value={value}
                onChange={(e) => onChange(e.target.value)}
                disabled={loading}
            >
                {sample && (
                    <option value="">
                        Ready-made: {sample.name}
                        {alreadyAdded ? '' : ' (we will add it)'}
                    </option>
                )}
                {others.map((t) => (
                    <option key={t.value} value={t.value}>
                        {t.label}
                    </option>
                ))}
            </select>
            {value === '' && sample ? (
                <details className="text-2xs text-neutral-500" open>
                    <summary className="cursor-pointer font-medium text-neutral-600">
                        Preview (example numbers)
                    </summary>
                    <p className="mt-1 font-medium text-neutral-700">
                        Subject: {renderSamplePreview(sample.subject, reportTitle, brand)}
                    </p>
                    <iframe
                        title="Email preview"
                        sandbox=""
                        srcDoc={renderSamplePreview(sample.html, reportTitle, brand, downloads)}
                        className="mt-1 h-72 w-full rounded-md border border-neutral-200 bg-white"
                    />
                </details>
            ) : (
                <>
                    <p className="text-2xs text-neutral-500">
                        Uses your template “{value}”. Make sure it reads the report’s fields, or
                        pick the ready-made one.
                    </p>
                    <SavedEmailTemplatePreview name={value} />
                </>
            )}
        </div>
    );
}
