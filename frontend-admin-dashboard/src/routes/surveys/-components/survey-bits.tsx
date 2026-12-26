import type { ComponentProps } from 'react';
import { cn } from '@/lib/utils';
import { MyInput } from '@/components/design-system/input';
import { Switch } from '@/components/ui/switch';

/** A titled card that groups related settings. */
export function SettingsCard({
    title,
    description,
    children,
    className,
}: {
    title: string;
    description?: string;
    children: React.ReactNode;
    className?: string;
}) {
    return (
        <section
            className={cn('flex flex-col gap-4 rounded-lg border border-neutral-200 bg-white p-5', className)}
        >
            <div>
                <h3 className="text-subtitle font-semibold text-neutral-900">{title}</h3>
                {description ? (
                    <p className="mt-1 text-body text-neutral-500">{description}</p>
                ) : null}
            </div>
            {children}
        </section>
    );
}

/** A switch with its label and a line of help, on one row. */
export function SwitchRow({
    id,
    label,
    help,
    checked,
    onChange,
    disabled,
}: {
    id: string;
    label: string;
    help?: string;
    checked: boolean;
    onChange: (checked: boolean) => void;
    disabled?: boolean;
}) {
    return (
        <div className="flex items-start justify-between gap-4">
            <label htmlFor={id} className="min-w-0 flex-1 cursor-pointer">
                <span className="block text-body font-medium text-neutral-900">{label}</span>
                {help ? <span className="mt-0.5 block text-caption text-neutral-500">{help}</span> : null}
            </label>
            <Switch id={id} checked={checked} onCheckedChange={onChange} disabled={disabled} />
        </div>
    );
}

/**
 * MyInput draws its label as a plain text node that is not tied to the field, so a
 * screen reader would announce an unnamed box. This gives the field its name.
 */
export function SurveyInput(props: ComponentProps<typeof MyInput>) {
    return <MyInput aria-label={props.label ?? props.inputPlaceholder} {...props} />;
}
