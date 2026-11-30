import { MyInput } from '@/components/design-system/input';
import { cn } from '@/lib/utils';
import type { SubOrgLocationValues } from '../../-utils/sub-org-location';

interface SubOrgLocationFieldsProps {
    values: SubOrgLocationValues;
    onChange: (field: keyof SubOrgLocationValues, value: string) => void;
    labels: Record<keyof SubOrgLocationValues, string>;
    disabled?: boolean;
    /** Keeps input ids unique when two dialogs are mounted at once. */
    idPrefix: string;
    className?: string;
}

const FIELDS: Array<{ key: keyof SubOrgLocationValues; maxLength: number }> = [
    { key: 'city', maxLength: 100 },
    { key: 'state', maxLength: 100 },
    { key: 'pincode', maxLength: 12 },
];

/** City, State and Pincode inputs for a sub-org. All optional. */
export function SubOrgLocationFields({
    values,
    onChange,
    labels,
    disabled,
    idPrefix,
    className,
}: SubOrgLocationFieldsProps) {
    return (
        <div className={cn('grid grid-cols-1 gap-3 sm:grid-cols-3', className)}>
            {FIELDS.map(({ key, maxLength }) => (
                <MyInput
                    key={key}
                    id={`${idPrefix}-${key}`}
                    inputType="text"
                    label={labels[key]}
                    input={values[key]}
                    onChangeFunction={(e) => onChange(key, e.target.value)}
                    maxLength={maxLength}
                    disabled={disabled}
                    className="sm:w-full"
                />
            ))}
        </div>
    );
}
