import React, { useState } from 'react';
import { toast } from 'sonner';
import { Switch } from '@/components/ui/switch';
import { Button } from '@/components/ui/button';
import {
    Dialog,
    DialogContent,
    DialogDescription,
    DialogFooter,
    DialogHeader,
    DialogTitle,
} from '@/components/ui/dialog';
import {
    saveNameSplitSetting,
    useInvalidateNameSplitSetting,
    useNameSplitSetting,
} from '@/hooks/use-name-split-setting';
import { clearCustomFieldSettingsCache } from '@/services/custom-field-settings';

interface NameSplitToggleProps {
    /** Reloads the custom field settings after the switch changes the fields. */
    onChanged: () => void | Promise<void>;
}

/**
 * "Separate first and last name" — Custom Fields settings, Institute Fields card.
 * On: the name field becomes "First Name" and a required "Last Name" field is added; the
 * learner's full name is always saved as "First Last".
 */
export const NameSplitToggle: React.FC<NameSplitToggleProps> = ({ onChanged }) => {
    const { enabled, isLoading } = useNameSplitSetting();
    const invalidate = useInvalidateNameSplitSetting();
    const [pending, setPending] = useState<boolean | null>(null);
    const [saving, setSaving] = useState(false);

    const confirm = async () => {
        if (pending === null) return;
        setSaving(true);
        try {
            await saveNameSplitSetting(pending);
            clearCustomFieldSettingsCache();
            await invalidate();
            await onChanged();
            toast.success(
                pending
                    ? 'First Name and Last Name are now collected separately'
                    : 'Name is collected as a single Full Name again'
            );
            setPending(null);
        } catch (err) {
            console.error('Failed to update the name setting:', err);
            toast.error('Could not update the name setting. Please try again.');
        } finally {
            setSaving(false);
        }
    };

    return (
        <div className="mt-4 flex items-start justify-between gap-4 rounded-lg border border-gray-200 bg-gray-50 p-3">
            <div className="space-y-1">
                <p className="text-sm font-medium text-gray-900">Separate first and last name</p>
                <p className="text-xs text-gray-600">
                    Ask for First Name and Last Name instead of one Full Name. The learner&apos;s
                    full name is saved as &quot;First Last&quot;, and payments and emails receive
                    the two parts separately.
                </p>
            </div>
            <Switch
                checked={enabled}
                disabled={isLoading || saving}
                onCheckedChange={(checked) => setPending(checked)}
                aria-label="Separate first and last name"
            />

            <Dialog open={pending !== null} onOpenChange={(open) => !open && !saving && setPending(null)}>
                <DialogContent>
                    <DialogHeader>
                        <DialogTitle>
                            {pending ? 'Separate first and last name?' : 'Use a single Full Name?'}
                        </DialogTitle>
                        <DialogDescription asChild>
                            <div className="space-y-2 text-sm text-gray-600">
                                {pending ? (
                                    <>
                                        <p>
                                            Your name field will be renamed to{' '}
                                            <strong>First Name</strong> and a required{' '}
                                            <strong>Last Name</strong> field will be added.
                                        </p>
                                        <p>
                                            Forms that already use the name field show it as First
                                            Name. Add Last Name to existing invite and audience
                                            forms from their edit screens. Existing learners keep
                                            their current full name.
                                        </p>
                                    </>
                                ) : (
                                    <>
                                        <p>
                                            First Name will be renamed back to{' '}
                                            <strong>Full Name</strong> and Last Name becomes
                                            optional.
                                        </p>
                                        <p>No field, form or answer is removed.</p>
                                    </>
                                )}
                            </div>
                        </DialogDescription>
                    </DialogHeader>
                    <DialogFooter>
                        <Button variant="outline" onClick={() => setPending(null)} disabled={saving}>
                            Cancel
                        </Button>
                        <Button onClick={confirm} disabled={saving}>
                            {saving ? 'Saving…' : pending ? 'Turn on' : 'Turn off'}
                        </Button>
                    </DialogFooter>
                </DialogContent>
            </Dialog>
        </div>
    );
};
