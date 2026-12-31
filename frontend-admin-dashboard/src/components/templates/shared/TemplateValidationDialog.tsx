import React from 'react';
import {
    Dialog,
    DialogContent,
    DialogDescription,
    DialogFooter,
    DialogHeader,
    DialogTitle,
} from '@/components/ui/dialog';
import { Button } from '@/components/ui/button';
import type { ValidationResult } from '@/utils/template-validation';
import { MyButton } from '@/components/design-system/button';

interface TemplateValidationDialogProps {
    isOpen: boolean;
    onClose: () => void;
    validationResult: ValidationResult | null;
    onRetry?: () => void;
    onProceedAnyway?: () => void;
    templateName?: string;
}

export const TemplateValidationDialog: React.FC<TemplateValidationDialogProps> = ({
    isOpen,
    onClose,
    validationResult,
    onRetry,
    onProceedAnyway,
    templateName = 'Template'
}) => {
    if (!validationResult) return null;

    const { isValid, canSend, missingVariables, warnings, availableVariables, errorMessage } = validationResult;

    const emptyVariables = Object.entries(availableVariables)
        .filter(
            ([, value]) =>
                value === null || value === undefined || value === '' || value === 'Not Available'
        )
        .map(([variable]) => variable);

    const getStatusMessage = () => {
        if (isValid && canSend) {
            return {
                title: 'Ready to send',
                description: 'Every value this template needs is there.',
                variant: 'default' as const
            };
        } else if (missingVariables.length > 0) {
            return {
                title: 'This email cannot be sent yet',
                description: `"${templateName}" uses ${missingVariables.length} ${missingVariables.length === 1 ? 'value' : 'values'} we do not have.`,
                variant: 'destructive' as const
            };
        } else if (warnings.length > 0) {
            return {
                title: 'Check before you send',
                description: 'You can send it, but look at these first.',
                variant: 'default' as const
            };
        }
        return {
            title: 'Template check',
            description: 'What we found in this template.',
            variant: 'default' as const
        };
    };

    const status = getStatusMessage();

    return (
        <Dialog open={isOpen} onOpenChange={onClose}>
            <DialogContent className="flex max-h-dialog-tall w-dialog-md flex-col">
                <DialogHeader>
                    <DialogTitle>{status.title}</DialogTitle>
                    <DialogDescription>{status.description}</DialogDescription>
                </DialogHeader>

                <div className="flex flex-1 flex-col gap-5 overflow-y-auto">
                    {errorMessage && (
                        <p
                            role="alert"
                            className="break-words rounded-lg bg-danger-50 px-3 py-2 text-body text-danger-700"
                        >
                            {errorMessage}
                        </p>
                    )}

                    {missingVariables.length > 0 && (
                        <VariableList
                            title={`Not known to us (${missingVariables.length})`}
                            hint="Take them out of the template, or check the spelling."
                            names={missingVariables}
                        />
                    )}

                    {emptyVariables.length > 0 && (
                        <VariableList
                            title={`Empty for this email (${emptyVariables.length})`}
                            hint="These will show as blank."
                            names={emptyVariables}
                        />
                    )}

                    {warnings.length > 0 && (
                        <div className="space-y-1">
                            <h3 className="text-body font-semibold text-neutral-900">
                                Worth a look ({warnings.length})
                            </h3>
                            <ul className="list-disc space-y-0.5 ps-5 text-body text-neutral-700">
                                {warnings.map((warning, index) => (
                                    <li key={index} className="break-words">
                                        {warning}
                                    </li>
                                ))}
                            </ul>
                        </div>
                    )}
                </div>

                <DialogFooter>
                    <MyButton buttonType="secondary" onClick={onClose}>
                        {isValid && canSend ? 'Close' : 'Cancel'}
                    </MyButton>
                    {onRetry && !isValid && (
                        <MyButton buttonType="secondary" onClick={onRetry}>
                            Check again
                        </MyButton>
                    )}
                    {onProceedAnyway && !canSend && (
                        <Button
                            variant="destructive"
                            onClick={onProceedAnyway}
                            disabled={missingVariables.length > 0}
                        >
                            Send anyway
                        </Button>
                    )}
                    {isValid && canSend && <MyButton onClick={onClose}>Continue</MyButton>}
                </DialogFooter>
            </DialogContent>
        </Dialog>
    );
};

const VariableList = ({ title, hint, names }: { title: string; hint: string; names: string[] }) => (
    <div className="space-y-2">
        <div>
            <h3 className="text-body font-semibold text-neutral-900">{title}</h3>
            <p className="text-body text-neutral-600">{hint}</p>
        </div>
        <ul className="flex flex-wrap gap-1.5">
            {names.map((name) => (
                <li
                    key={name}
                    className="break-all rounded-md bg-neutral-100 px-2 py-0.5 font-mono text-caption text-neutral-800"
                >
                    {name}
                </li>
            ))}
        </ul>
    </div>
);
