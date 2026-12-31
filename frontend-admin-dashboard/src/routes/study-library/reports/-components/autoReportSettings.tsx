import { useQuery } from '@tanstack/react-query';
import { useTranslation } from 'react-i18next';
import { Switch } from '@/components/ui/switch';
import {
    TemplateSearchableSelect,
    toTemplateOptions,
} from '@/components/templates/TemplateSearchableSelect';
import { getEmailConfigurations } from '@/services/email-configuration-service';
import { listTemplates } from '@/routes/communication/whatsapp-templates/-services/template-api';
import { getInstituteId } from '@/constants/helper';
import type { AutoReportSchedule } from '../-types/types';

export const DEFAULT_AUTO_REPORT_SCHEDULE: AutoReportSchedule = {
    enabled: false,
    hour: 8,
    timezone: 'Asia/Kolkata',
    email_type: 'UTILITY_EMAIL',
    whatsapp_template: null,
    whatsapp_language: 'en',
};

const hourLabel = (h: number) =>
    `${h % 12 === 0 ? 12 : h % 12}:00 ${h < 12 ? 'AM' : 'PM'}`;

/** Report settings: whether the reports below go out on their own, when, and from where. */
export function AutoReportSettings({
    value,
    onChange,
}: {
    value: AutoReportSchedule;
    onChange: (next: AutoReportSchedule) => void;
}) {
    const { t } = useTranslation('studyLibraryReportsHeaderTabs');
    const instituteId = getInstituteId();
    const senders = useQuery({
        queryKey: ['EMAIL_CONFIGURATIONS', instituteId],
        queryFn: getEmailConfigurations,
        enabled: value.enabled,
        staleTime: 5 * 60_000,
    });
    const templates = useQuery({
        queryKey: ['WHATSAPP_TEMPLATES', instituteId],
        queryFn: () => listTemplates(instituteId ?? '', 'WHATSAPP'),
        enabled: value.enabled && !!instituteId,
        staleTime: 5 * 60_000,
    });
    // The report goes in the document header, so only approved templates with one can carry it.
    const usable = (templates.data ?? []).filter(
        (tpl) =>
            (tpl.status ?? '').toUpperCase() === 'APPROVED' &&
            (tpl.headerType ?? '').toUpperCase() === 'DOCUMENT'
    );
    const set = (patch: Partial<AutoReportSchedule>) => onChange({ ...value, ...patch });

    return (
        <div className="flex flex-col gap-4 rounded-lg border border-neutral-200 bg-card p-4">
            <label className="flex cursor-pointer items-center justify-between gap-4">
                <span className="flex flex-col">
                    <span className="text-body font-semibold text-neutral-900">{t('auto.title')}</span>
                    <span className="text-caption text-neutral-500">{t('auto.what')}</span>
                </span>
                <Switch checked={value.enabled} onCheckedChange={(on) => set({ enabled: on })} />
            </label>
            {value.enabled && (
                <div className="flex flex-col gap-3 text-body">
                    <div className="flex flex-wrap items-center gap-2">
                        <span className="font-medium">{t('auto.sendAt')}</span>
                        <select
                            value={value.hour}
                            onChange={(e) => set({ hour: Number(e.target.value) })}
                            className="h-8 rounded-md border border-neutral-200 bg-white px-2 text-sm"
                        >
                            {Array.from({ length: 24 }, (_, h) => (
                                <option key={h} value={h}>
                                    {hourLabel(h)}
                                </option>
                            ))}
                        </select>
                        <span className="text-caption text-neutral-500">
                            {t('auto.timezone', { tz: value.timezone })}
                        </span>
                    </div>
                    <p className="text-caption text-neutral-500">{t('auto.when')}</p>
                    <div className="flex flex-wrap items-center gap-2">
                        <span className="font-medium">{t('auto.emailFrom')}</span>
                        <select
                            value={value.email_type}
                            onChange={(e) => set({ email_type: e.target.value })}
                            className="h-8 rounded-md border border-neutral-200 bg-white px-2 text-sm"
                        >
                            {!(senders.data ?? []).some((s) => s.type === value.email_type) && (
                                <option value={value.email_type}>{t('auto.defaultSender')}</option>
                            )}
                            {(senders.data ?? []).map((s) => (
                                <option key={s.type} value={s.type}>
                                    {s.name ? `${s.name} (${s.email})` : s.email}
                                </option>
                            ))}
                        </select>
                    </div>
                    <div className="flex flex-col gap-1">
                        <span className="font-medium">{t('auto.whatsappTemplate')}</span>
                        <TemplateSearchableSelect
                            options={toTemplateOptions(usable)}
                            value={value.whatsapp_template ?? undefined}
                            onChange={(name) =>
                                set({
                                    whatsapp_template: name,
                                    whatsapp_language:
                                        usable.find((tpl) => tpl.name === name)?.language || 'en',
                                })
                            }
                            loading={templates.isLoading}
                            portal={false}
                            placeholder={t('auto.whatsappPick')}
                            emptyText={t('auto.whatsappNone')}
                        />
                        {!value.whatsapp_template && (
                            <span className="text-caption text-warning-600">
                                {t('auto.whatsappSkipped')}
                            </span>
                        )}
                    </div>
                </div>
            )}
        </div>
    );
}
