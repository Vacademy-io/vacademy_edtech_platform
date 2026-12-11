/** Pick an intake, then its courses in order of preference. */
import { useTranslation } from 'react-i18next';
import { X } from '@phosphor-icons/react';
import { SearchableSelect } from '@/components/design-system/searchable-select';
import { MultiSelectFilter } from '@/components/shared/leads/multi-select-filter';
import { instituteTerms } from '@/components/shared/crm-enhance/institute-terms';
import { Label } from '@/components/ui/label';
import { programmeName, type Intake, type IntakeProgramme, type InterestChoice } from './intakes';

const NONE = '__none__';

export function IntakeChoiceFields({
    intakes,
    value,
    onChange,
    disabled,
    noneLabel,
    coursesLabel,
    hint,
    fixedIntake = false,
    inDialog = false,
}: {
    intakes: Array<
        Pick<Intake, 'id' | 'name'> & {
            programmes: Array<Pick<IntakeProgramme, 'id' | 'package_name' | 'level_name'>>;
        }
    >;
    value: InterestChoice;
    onChange: (next: InterestChoice) => void;
    disabled?: boolean;
    /** What "no intake" means where this is shown. */
    noneLabel: string;
    coursesLabel?: string;
    /** Shown until a course is picked. */
    hint?: string;
    /** Only the courses can change. */
    fixedIntake?: boolean;
    inDialog?: boolean;
}) {
    const { t } = useTranslation('intakes');
    const terms = instituteTerms();
    const intake = intakes.find((i) => i.id === value.intakeId);
    const options = (intake?.programmes ?? []).map((p) => ({
        value: p.id,
        label: programmeName(p),
    }));
    const nameOf = (id: string) => options.find((o) => o.value === id)?.label ?? '';

    return (
        <>
            {!fixedIntake && (
                <div className="flex min-w-0 flex-col gap-2">
                    <Label className="text-body font-medium text-neutral-700">{t('intake')}</Label>
                    <SearchableSelect
                        options={[
                            { value: NONE, label: noneLabel },
                            ...intakes.map((i) => ({ value: i.id, label: i.name })),
                        ]}
                        value={value.intakeId || NONE}
                        onChange={(id) =>
                            onChange({ intakeId: id === NONE ? '' : id, programmeIds: [] })
                        }
                        disabled={disabled}
                        modal={inDialog}
                    />
                </div>
            )}
            {intake && options.length > 0 && (
                <div className="flex min-w-0 flex-col gap-2">
                    <Label className="text-body font-medium text-neutral-700">
                        {coursesLabel ?? t('choice.interestedIn', { courses: terms.courses })}
                    </Label>
                    <MultiSelectFilter
                        label={t('choice.pick', { courses: terms.courses.toLowerCase() })}
                        options={options}
                        selected={value.programmeIds}
                        onChange={(programmeIds) => onChange({ ...value, programmeIds })}
                        widthClass="w-full"
                    />
                    {value.programmeIds.length > 0 ? (
                        <ol className="flex flex-col gap-1">
                            {value.programmeIds.map((id, i) => (
                                <li
                                    key={id}
                                    className="flex items-center gap-2 rounded-md bg-neutral-50 px-2 py-1 text-body text-neutral-700"
                                >
                                    <span className="text-caption text-neutral-500">{i + 1}.</span>
                                    <span className="min-w-0 flex-1 truncate">{nameOf(id)}</span>
                                    <button
                                        type="button"
                                        disabled={disabled}
                                        aria-label={t('choice.remove', { name: nameOf(id) })}
                                        onClick={() =>
                                            onChange({
                                                ...value,
                                                programmeIds: value.programmeIds.filter(
                                                    (p) => p !== id
                                                ),
                                            })
                                        }
                                        className="text-neutral-400 hover:text-neutral-700"
                                    >
                                        <X size={14} />
                                    </button>
                                </li>
                            ))}
                        </ol>
                    ) : (
                        <p className="text-caption text-neutral-500">
                            {hint ?? t('choice.undecidedHint')}
                        </p>
                    )}
                </div>
            )}
        </>
    );
}
