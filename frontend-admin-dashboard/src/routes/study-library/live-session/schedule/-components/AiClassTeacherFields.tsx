import { Label } from '@/components/ui/label';
import {
    Select,
    SelectContent,
    SelectItem,
    SelectTrigger,
    SelectValue,
} from '@/components/ui/select';
import { Switch } from '@/components/ui/switch';
import { AiTeacherPicture } from '../../-components/ai-class/AiClassBits';
import { useAiClassText } from '../../-components/ai-class/useAiClassText';
import type { AiClassTeacher } from '../../-services/ai-class';
import { pickLanguage } from '../../-utils/ai-class';

/** Who teaches, in which language, and whether their face is shown. */
export function AiClassTeacherFields({
    teacher,
    language: picked,
    face,
    onChange,
}: {
    teacher: AiClassTeacher;
    language?: string;
    face: boolean;
    onChange: (next: { language?: string; face?: boolean }) => void;
}) {
    const { t, language } = useAiClassText();
    return (
        <div className="flex flex-col gap-4 border-t border-neutral-100 pt-4">
            <div className="flex items-center gap-3">
                <AiTeacherPicture name={teacher.name} fileId={teacher.avatar_file_id} />
                <div className="min-w-0">
                    <p className="text-caption text-neutral-500">{t('form.teacher')}</p>
                    <p className="truncate text-body font-semibold text-neutral-700">
                        {teacher.name}
                    </p>
                </div>
            </div>
            <div className="flex flex-col gap-4 sm:flex-row sm:items-end sm:gap-8">
                <div className="flex w-full flex-col gap-2 sm:w-56">
                    <Label htmlFor="ai-class-language">{t('form.language')}</Label>
                    <Select
                        value={pickLanguage(teacher.languages, picked) ?? ''}
                        onValueChange={(next) => onChange({ language: next })}
                    >
                        <SelectTrigger id="ai-class-language">
                            <SelectValue />
                        </SelectTrigger>
                        <SelectContent>
                            {teacher.languages.map((code) => (
                                <SelectItem key={code} value={code}>
                                    {language(code)}
                                </SelectItem>
                            ))}
                        </SelectContent>
                    </Select>
                </div>
                {teacher.face_available ? (
                    <div className="flex items-start justify-between gap-4">
                        <div>
                            <Label htmlFor="ai-class-face">{t('form.face')}</Label>
                            <p className="text-caption text-neutral-500">{t('form.faceHint')}</p>
                        </div>
                        <Switch
                            id="ai-class-face"
                            checked={face}
                            onCheckedChange={(next) => onChange({ face: next })}
                        />
                    </div>
                ) : null}
            </div>
        </div>
    );
}
