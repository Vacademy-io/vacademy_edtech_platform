import { useId } from 'react';
import { Label } from '@/components/ui/label';
import { Switch } from '@/components/ui/switch';
import { Segmented } from '@/components/design-system/segmented';

/**
 * Small controls shared by the header editor's settings (same look as the
 * Folder Browser section's panel).
 */

export const HeaderToggle = ({
    label,
    hint,
    checked,
    onChange,
}: {
    label: string;
    hint?: string;
    checked: boolean;
    onChange: (value: boolean) => void;
}) => {
    const id = useId();
    return (
        <div className="flex items-start justify-between gap-3">
            <div>
                <Label htmlFor={id} className="text-xs">
                    {label}
                </Label>
                {hint && <p className="text-caption text-neutral-500">{hint}</p>}
            </div>
            <Switch id={id} checked={checked} onCheckedChange={onChange} />
        </div>
    );
};

export const HeaderChoice = <T extends string>({
    label,
    value,
    options,
    onChange,
    hint,
}: {
    label: string;
    value: T;
    options: { value: T; label: string }[];
    onChange: (value: T) => void;
    hint?: string;
}) => (
    <div role="group" aria-label={label}>
        <Label className="text-caption text-neutral-600">{label}</Label>
        <Segmented
            size="small"
            className="mt-1"
            value={value}
            onChange={onChange}
            options={options.map((o) => ({ value: o.value, label: o.label }))}
        />
        {hint && <p className="mt-1 text-caption text-neutral-500">{hint}</p>}
    </div>
);
