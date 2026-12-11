import { useState } from 'react';
import { useTranslation } from 'react-i18next';
import { MyButton } from '@/components/design-system/button';
import { MyDialog } from '@/components/design-system/dialog';
import { MyInput } from '@/components/design-system/input';

interface Props {
    refusal: { message: string; retry: (reason: string) => void } | null;
    onClose: () => void;
}

/** Shown when the institute blocks a double booking: an admin may save again with a reason. */
export function ClashOverrideDialog({ refusal, onClose }: Props) {
    const { t } = useTranslation('classTimetable');
    const [reason, setReason] = useState('');
    return (
        <MyDialog
            open={!!refusal}
            onOpenChange={(open) => !open && onClose()}
            heading={t('clash.heading')}
            footer={
                <MyButton
                    type="button"
                    disable={!reason.trim()}
                    onClick={() => {
                        refusal?.retry(reason.trim());
                        onClose();
                    }}
                >
                    {t('clash.saveAnyway')}
                </MyButton>
            }
        >
            <div className="flex flex-col gap-4">
                <p className="text-body text-neutral-700">
                    {refusal?.message || t('clash.refused')}
                </p>
                <MyInput
                    inputType="text"
                    label={t('clash.reasonLabel')}
                    input={reason}
                    onChangeFunction={(e) => setReason(e.target.value)}
                />
            </div>
        </MyDialog>
    );
}
