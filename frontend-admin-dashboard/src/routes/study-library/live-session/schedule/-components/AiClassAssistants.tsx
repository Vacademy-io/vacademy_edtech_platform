import { MultiSelect } from '@/components/design-system/multi-select';
import { Label } from '@/components/ui/label';
import { Switch } from '@/components/ui/switch';
import { useAbsenceStaffOptions } from '@/routes/settings/-components/absence-followup/staff-options';
import { useAiClassText } from '../../-components/ai-class/useAiClassText';

/** The staff who run the class from their own login, and whether it waits for them. */
export function AiClassAssistants({
    assistants,
    waitForAssistant,
    max,
    onChange,
}: {
    assistants: string[];
    waitForAssistant: boolean;
    max: number;
    onChange: (next: { assistants?: string[]; waitForAssistant?: boolean }) => void;
}) {
    const { t } = useAiClassText();
    const { staff } = useAbsenceStaffOptions();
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
                            ...(next.length === 0 ? { waitForAssistant: false } : {}),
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
            <div className="flex items-start gap-3">
                <Switch
                    id="ai-class-wait"
                    checked={waitForAssistant && assistants.length > 0}
                    disabled={assistants.length === 0}
                    onCheckedChange={(next) => onChange({ waitForAssistant: next })}
                />
                <div>
                    <Label htmlFor="ai-class-wait">{t('assistants.wait')}</Label>
                    <p className="text-caption text-neutral-500">{t('assistants.waitHint')}</p>
                </div>
            </div>
        </div>
    );
}
