import { Label } from '@/components/ui/label';
import { RadioGroup, RadioGroupItem } from '@/components/ui/radio-group';
import { Switch } from '@/components/ui/switch';
import { useAiClassText } from '../../-components/ai-class/useAiClassText';
import { AI_CLASS_CAMERAS, type AiClassCamera } from '../../-services/ai-class';

/** The learners' own cameras (and who sees them), and whether they see the names of who is in the class. */
export function AiClassLearnerFields({
    camera,
    showNames,
    onChange,
}: {
    camera: AiClassCamera;
    showNames: boolean;
    onChange: (next: { camera?: AiClassCamera; showNames?: boolean }) => void;
}) {
    const { t } = useAiClassText();
    return (
        <div className="flex flex-col gap-3 border-t border-neutral-100 pt-4">
            <p className="text-body font-semibold text-neutral-700">{t('learners.title')}</p>
            <RadioGroup
                value={camera}
                onValueChange={(next) => onChange({ camera: next as AiClassCamera })}
                aria-label={t('learners.camera.label')}
                className="flex flex-col gap-3"
            >
                {AI_CLASS_CAMERAS.map((choice) => (
                    <div key={choice} className="flex items-start gap-3">
                        <RadioGroupItem
                            id={`ai-class-camera-${choice}`}
                            value={choice}
                            className="mt-0.5"
                        />
                        <div>
                            <Label htmlFor={`ai-class-camera-${choice}`}>
                                {t(`learners.camera.${choice}`)}
                            </Label>
                            <p className="text-caption text-neutral-500">
                                {t(`learners.camera.${choice}Hint`)}
                            </p>
                        </div>
                    </div>
                ))}
            </RadioGroup>
            {camera !== 'off' && (
                <p className="text-caption text-neutral-600">{t('learners.camera.seen')}</p>
            )}
            <div className="flex items-start justify-between gap-4">
                <div>
                    <Label htmlFor="ai-class-names">{t('learners.names')}</Label>
                    <p className="text-caption text-neutral-500">{t('learners.namesHint')}</p>
                </div>
                <Switch
                    id="ai-class-names"
                    checked={showNames}
                    onCheckedChange={(next) => onChange({ showNames: next })}
                />
            </div>
        </div>
    );
}
