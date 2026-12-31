import { MultiSelect } from '@/components/design-system/multi-select';
import { Label } from '@/components/ui/label';
import { RadioGroup, RadioGroupItem } from '@/components/ui/radio-group';
import { Switch } from '@/components/ui/switch';
import { useAbsenceStaffOptions } from '@/routes/settings/-components/absence-followup/staff-options';
import { useAiClassText } from '../../-components/ai-class/useAiClassText';

const LEADERS = ['ai', 'person'] as const;

/** The staff who run the class from their own login, who leads it, and whether it waits for them. */
export function AiClassAssistants({
    assistants,
    waitForAssistant,
    lead,
    max,
    onChange,
}: {
    assistants: string[];
    waitForAssistant: boolean;
    lead: 'ai' | 'person';
    max: number;
    onChange: (next: {
        assistants?: string[];
        waitForAssistant?: boolean;
        lead?: 'ai' | 'person';
    }) => void;
}) {
    const { t } = useAiClassText();
    const { staff } = useAbsenceStaffOptions();
    const personLeads = lead === 'person' && assistants.length > 0;
    const options = [
        ...staff.map((member) => ({
            value: member.id,
            label:
                member.email && member.email !== member.name
                    ? `${member.name} (${member.email})`
                    : member.name,
        })),
        // Someone already chosen who is not in the list (left, or the list is still loading).
        ...assistants
            .filter((id) => !staff.some((member) => member.id === id))
            .map((id) => ({ value: id, label: t('assistants.unknown') })),
    ];
    return (
        <div className="flex flex-col gap-3 border-t border-neutral-100 pt-4">
            <p className="text-body font-semibold text-neutral-700">{t('assistants.title')}</p>
            <div className="flex flex-col gap-2">
                <Label>{t('assistants.label')}</Label>
                <MultiSelect
                    options={options}
                    selected={assistants}
                    placeholder={t('assistants.placeholder')}
                    checkboxes
                    className="sm:max-w-md"
                    onChange={(next) => {
                        if (next.length > max && next.length > assistants.length) return;
                        onChange({
                            assistants: next,
                            ...(next.length === 0
                                ? { waitForAssistant: false, lead: 'ai' as const }
                                : {}),
                        });
                    }}
                />
                <p className="text-caption text-neutral-500">{t('assistants.hint')}</p>
                {assistants.length >= max ? (
                    <p role="status" className="text-caption text-neutral-500">
                        {t('assistants.max', { max })}
                    </p>
                ) : null}
            </div>
            <RadioGroup
                value={personLeads ? 'person' : 'ai'}
                onValueChange={(next) => onChange({ lead: next === 'person' ? 'person' : 'ai' })}
                aria-label={t('assistants.lead.label')}
                className="flex flex-col gap-3"
            >
                {LEADERS.map((who) => (
                    <div key={who} className="flex items-start gap-3">
                        <RadioGroupItem
                            id={`ai-class-lead-${who}`}
                            value={who}
                            disabled={who === 'person' && assistants.length === 0}
                            className="mt-0.5"
                        />
                        <div>
                            <Label htmlFor={`ai-class-lead-${who}`}>
                                {t(`assistants.lead.${who}`)}
                            </Label>
                            <p className="text-caption text-neutral-500">
                                {t(`assistants.lead.${who}Hint`)}
                            </p>
                        </div>
                    </div>
                ))}
            </RadioGroup>
            {personLeads ? null : ( // a class a person leads always waits for them
                <div className="flex items-start justify-between gap-4">
                    <div>
                        <Label htmlFor="ai-class-wait">{t('assistants.wait')}</Label>
                        <p className="text-caption text-neutral-500">{t('assistants.waitHint')}</p>
                    </div>
                    <Switch
                        id="ai-class-wait"
                        checked={waitForAssistant && assistants.length > 0}
                        disabled={assistants.length === 0}
                        onCheckedChange={(next) => onChange({ waitForAssistant: next })}
                    />
                </div>
            )}
        </div>
    );
}
