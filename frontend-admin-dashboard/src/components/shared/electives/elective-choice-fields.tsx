import { useTranslation } from 'react-i18next';
import { Checkbox } from '@/components/ui/checkbox';
import { Label } from '@/components/ui/label';
import { toggleElective, type ElectiveGroup } from './electives';

/** Tick boxes for a student's electives, one block per group. Nothing is rendered without groups. */
export function ElectiveChoiceFields({
    groups,
    subjects,
    chosen,
    onChange,
    idPrefix,
}: {
    groups: ElectiveGroup[];
    subjects: Array<{ id: string; name: string }>;
    chosen: string[];
    onChange: (chosen: string[]) => void;
    idPrefix: string;
}) {
    const { t } = useTranslation('electives');
    const name = new Map(subjects.map((subject) => [subject.id, subject.name]));
    if (groups.length === 0) return null;
    return (
        <div className="flex flex-col gap-3">
            {groups.map((group) => (
                <div key={group.id} className="flex flex-col gap-1.5">
                    <p className="text-caption font-medium text-neutral-700">
                        {t('chooseOf', { name: group.name, count: group.choose_count })}
                    </p>
                    {group.subject_ids.map((subjectId) => {
                        const id = `${idPrefix}-${group.id}-${subjectId}`;
                        return (
                            <div key={subjectId} className="flex items-center gap-2">
                                <Checkbox
                                    id={id}
                                    checked={chosen.includes(subjectId)}
                                    onCheckedChange={() =>
                                        onChange(toggleElective(group, chosen, subjectId))
                                    }
                                />
                                <Label htmlFor={id} className="cursor-pointer text-body">
                                    {name.get(subjectId) ?? t('removedSubject')}
                                </Label>
                            </div>
                        );
                    })}
                </div>
            ))}
        </div>
    );
}
