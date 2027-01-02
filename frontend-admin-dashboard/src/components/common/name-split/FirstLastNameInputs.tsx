import { MyInput } from '@/components/design-system/input';

interface FirstLastNameInputsProps {
    first: string;
    last: string;
    onChange: (first: string, last: string) => void;
    firstLabel?: string;
    lastLabel?: string;
    required?: boolean;
    firstError?: string;
    lastError?: string;
    disabled?: boolean;
    size?: 'large' | 'medium' | 'small';
}

/**
 * First Name + Last Name inputs used wherever an institute with split names enters a
 * person's name. The caller saves "First Last" as the full name.
 */
export const FirstLastNameInputs = ({
    first,
    last,
    onChange,
    firstLabel = 'First Name',
    lastLabel = 'Last Name',
    required = true,
    firstError,
    lastError,
    disabled = false,
    size = 'large',
}: FirstLastNameInputsProps) => (
    <div className="grid grid-cols-1 gap-4 sm:grid-cols-2">
        <MyInput
            inputType="text"
            label={firstLabel}
            inputPlaceholder={`Enter ${firstLabel}`}
            input={first}
            onChangeFunction={(e) => onChange(e.target.value, last)}
            required={required}
            error={firstError}
            size={size}
            className="w-full"
            disabled={disabled}
        />
        <MyInput
            inputType="text"
            label={lastLabel}
            inputPlaceholder={`Enter ${lastLabel}`}
            input={last}
            onChangeFunction={(e) => onChange(first, e.target.value)}
            required={required}
            error={lastError}
            size={size}
            className="w-full"
            disabled={disabled}
        />
    </div>
);
