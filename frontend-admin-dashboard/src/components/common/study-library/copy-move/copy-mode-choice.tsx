import { useTranslation } from 'react-i18next';
import { RadioGroup, RadioGroupItem } from '@/components/ui/radio-group';
import { Label } from '@/components/ui/label';

/**
 * How a chapter copy behaves:
 *  - separate: new chapter and slide rows, edited on their own;
 *  - linked: the SAME chapter (and its slides) in both places, so a change shows in both.
 */
export type ChapterCopyMode = 'separate' | 'linked';

export const DEFAULT_CHAPTER_COPY_MODE: ChapterCopyMode = 'separate';

interface Props {
    value: ChapterCopyMode;
    onChange: (mode: ChapterCopyMode) => void;
    disabled?: boolean;
}

export const CopyModeChoice = ({ value, onChange, disabled }: Props) => {
    const { t } = useTranslation('courseStructure');
    return (
        <div className="mb-4 flex flex-col gap-2">
            <span className="text-sm font-medium text-neutral-700">{t('copyDialog.modeLabel')}</span>
            <RadioGroup
                value={value}
                onValueChange={(next) => onChange(next as ChapterCopyMode)}
                className="gap-2"
                disabled={disabled}
            >
                {(['separate', 'linked'] as const).map((mode) => (
                    <div key={mode} className="flex items-start gap-2">
                        <RadioGroupItem value={mode} id={`copy-mode-${mode}`} className="mt-1" />
                        <Label htmlFor={`copy-mode-${mode}`} className="flex flex-col gap-1 font-normal">
                            <span className="text-sm text-neutral-700">
                                {t(mode === 'separate' ? 'copyDialog.modeSeparate' : 'copyDialog.modeLinked')}
                            </span>
                            <span className="text-xs text-neutral-500">
                                {t(mode === 'separate' ? 'copyDialog.modeSeparateHint' : 'copyDialog.linkedHint')}
                            </span>
                        </Label>
                    </div>
                ))}
            </RadioGroup>
        </div>
    );
};
