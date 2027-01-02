import { useTranslation } from 'react-i18next';
import { Label } from '@/components/ui/label';
import { RadioGroup, RadioGroupItem } from '@/components/ui/radio-group';
import {
    Select,
    SelectContent,
    SelectItem,
    SelectTrigger,
    SelectValue,
} from '@/components/ui/select';
import {
    CLASH_KINDS,
    CLASH_POLICIES,
    INSTITUTE_DELIVERY_MODES,
    clashPolicyOf,
    teachesInPerson,
    type ClashKind,
    type ClashPolicy,
    type InstituteDeliveryMode,
    type LiveSessionSettings,
} from '@/services/live-session-settings';
import { ClassRoomsManager } from './ClassRoomsManager';
import { SectionCard } from '@/components/design-system/section-card';

interface Props {
    settings: LiveSessionSettings;
    onChange: (change: Partial<LiveSessionSettings>) => void;
}

/** Online, in person or both, and what to do about double bookings. */
export function InPersonClassesCard({ settings, onChange }: Props) {
    const { t } = useTranslation('classTimetable');
    const inPerson = teachesInPerson(settings);

    const setPolicy = (kind: ClashKind, policy: ClashPolicy) =>
        onChange({ clashPolicy: { ...settings.clashPolicy, [kind]: policy } });

    return (
        <SectionCard
            title={t('settings.title')}
            description={t('settings.description')}
            bodyClassName="flex flex-col gap-6"
        >
            <RadioGroup
                value={settings.deliveryMode}
                onValueChange={(v) => onChange({ deliveryMode: v as InstituteDeliveryMode })}
                className="flex flex-col gap-3"
                aria-label={t('settings.title')}
            >
                {INSTITUTE_DELIVERY_MODES.map((mode) => (
                    <div key={mode} className="flex items-start gap-3">
                        <RadioGroupItem value={mode} id={`delivery-${mode}`} className="mt-1" />
                        <Label htmlFor={`delivery-${mode}`} className="cursor-pointer">
                            <span className="text-subtitle text-neutral-700">
                                {t(`settings.mode.${mode}.title`)}
                            </span>
                            <span className="mt-1 block text-caption font-normal text-neutral-500">
                                {t(`settings.mode.${mode}.description`)}
                            </span>
                        </Label>
                    </div>
                ))}
            </RadioGroup>

            {inPerson && (
                <>
                    <div className="flex flex-col gap-3">
                        <div>
                            <div className="text-subtitle text-neutral-700">
                                {t('settings.clash.title')}
                            </div>
                            <p className="text-caption text-neutral-500">
                                {t('settings.clash.description')}
                            </p>
                        </div>
                        <div className="grid gap-4 sm:grid-cols-3">
                            {CLASH_KINDS.map((kind) => (
                                <div key={kind} className="flex flex-col gap-1">
                                    <Label htmlFor={`clash-${kind}`}>
                                        {t(`settings.clash.${kind}`)}
                                    </Label>
                                    <Select
                                        value={clashPolicyOf(settings, kind)}
                                        onValueChange={(v) => setPolicy(kind, v as ClashPolicy)}
                                    >
                                        <SelectTrigger
                                            aria-label={t(`settings.clash.${kind}`)}
                                            id={`clash-${kind}`}
                                        >
                                            <SelectValue />
                                        </SelectTrigger>
                                        <SelectContent>
                                            {CLASH_POLICIES.map((policy) => (
                                                <SelectItem key={policy} value={policy}>
                                                    {t(`settings.clash.policy.${policy}`)}
                                                </SelectItem>
                                            ))}
                                        </SelectContent>
                                    </Select>
                                </div>
                            ))}
                        </div>
                    </div>
                    <ClassRoomsManager />
                    <p className="text-caption text-neutral-500">{t('settings.namingHint')}</p>
                </>
            )}
        </SectionCard>
    );
}
