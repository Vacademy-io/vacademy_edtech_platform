import { Label } from '@/components/ui/label';
import { RadioGroup, RadioGroupItem } from '@/components/ui/radio-group';
import { Switch } from '@/components/ui/switch';
import type { EnrollFormSettings, EnrollVerification } from '../../-types/editor-types';

/**
 * Global Settings → Enrollment form (globalSettings.enrollForm).
 *
 * The popup a course page opens when a signed-out visitor taps Enroll / Buy
 * now. The institute picks how the visitor is verified before payment, and
 * whether the institute's default custom fields (Settings → Custom Fields,
 * e.g. Roll Number) are asked there too. Absent keys keep the old popup:
 * email OTP, name + email + phone only.
 */

interface EnrollFormSettingsCardProps {
    value: EnrollFormSettings | undefined;
    onChange: (next: EnrollFormSettings) => void;
}

const OPTIONS: Array<{ value: EnrollVerification; label: string; hint: string }> = [
    { value: 'email', label: 'Email OTP', hint: 'A code is emailed to the visitor.' },
    {
        value: 'phone',
        label: 'Phone OTP',
        hint: 'A code is sent on WhatsApp. Needs your WhatsApp OTP template set up.',
    },
    {
        value: 'either',
        label: 'Email or phone',
        hint: 'The visitor picks which one to verify.',
    },
];

export const EnrollFormSettingsCard = ({ value, onChange }: EnrollFormSettingsCardProps) => {
    const verification: EnrollVerification = value?.verification ?? 'email';
    const askDefaultFields = value?.askDefaultFields === true;

    return (
        <div className="space-y-3 rounded-lg border border-neutral-200 bg-neutral-50 p-4">
            <h4 className="font-medium text-neutral-700">Enrollment form</h4>
            <p className="text-caption text-neutral-500">
                The form a visitor fills when they tap Enroll or Buy now on a course page.
            </p>

            <div className="space-y-2">
                <Label className="text-caption text-neutral-600">Verify the visitor with</Label>
                <RadioGroup
                    value={verification}
                    onValueChange={(v) =>
                        onChange({ ...value, verification: v as EnrollVerification })
                    }
                    className="space-y-1"
                >
                    {OPTIONS.map((o) => (
                        <label
                            key={o.value}
                            htmlFor={`enroll-verify-${o.value}`}
                            className="flex cursor-pointer items-start gap-2 rounded-md p-1.5 hover:bg-white"
                        >
                            <RadioGroupItem
                                id={`enroll-verify-${o.value}`}
                                value={o.value}
                                className="mt-0.5"
                            />
                            <span>
                                <span className="block text-xs font-medium text-neutral-700">
                                    {o.label}
                                </span>
                                <span className="block text-caption text-neutral-500">
                                    {o.hint}
                                </span>
                            </span>
                        </label>
                    ))}
                </RadioGroup>
            </div>

            <div className="flex items-start justify-between gap-3 border-t border-neutral-200 pt-3">
                <div>
                    <Label htmlFor="enroll-default-fields" className="text-xs">
                        Ask default custom fields
                    </Label>
                    <p className="text-caption text-neutral-500">
                        Adds your institute&apos;s default fields (Settings → Custom Fields, e.g.
                        Roll Number) to the form. Hidden fields are never shown.
                    </p>
                </div>
                <Switch
                    id="enroll-default-fields"
                    checked={askDefaultFields}
                    onCheckedChange={(c) => onChange({ ...value, askDefaultFields: c })}
                />
            </div>
        </div>
    );
};
