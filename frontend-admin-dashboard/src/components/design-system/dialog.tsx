import {
    Dialog,
    DialogContent,
    DialogFooter,
    DialogTrigger,
    DialogClose,
} from '@/components/ui/dialog';
import { DialogDescription, DialogTitle } from '@radix-ui/react-dialog';
import React, { ReactNode } from 'react';
import { X } from '@phosphor-icons/react';
import { Tooltip, TooltipContent, TooltipTrigger } from '@/components/ui/tooltip';

interface DialogProps {
    trigger?: ReactNode;
    heading: string;
    content?: React.ReactNode;
    dialogWidth?: string;
    open?: boolean;
    onOpenChange?: (open: boolean) => void;
    children?: React.ReactNode;
    footer?: JSX.Element;
    isTour?: boolean;
    dialogId?: string;
    headerActions?: React.ReactNode;
    className?: string;
    /**
     * Hover hint for the trigger. Callers cannot add this themselves: the trigger is
     * rendered here inside `<DialogTrigger asChild>`, and a Radix Tooltip root emits no
     * DOM of its own, so wrapping the trigger outside this component breaks `asChild`.
     * Nesting has to happen here — DialogTrigger > TooltipTrigger > the element.
     */
    triggerTooltip?: string;
    /**
     * Start-aligned content in the footer row, opposite the `footer` actions: an error
     * summary, a "go to first error" link, a dirty-state note. Renders only alongside
     * `footer`; callers that don't pass it get the footer exactly as before.
     */
    footerLeft?: React.ReactNode;
}

export const MyDialog = ({
    trigger,
    heading,
    content,
    children,
    dialogWidth,
    open,
    onOpenChange,
    footer,
    isTour = false,
    dialogId,
    headerActions,
    className,
    triggerTooltip,
    footerLeft,
}: DialogProps) => {
    return (
        <Dialog open={open} onOpenChange={onOpenChange}>
            {triggerTooltip ? (
                <Tooltip>
                    <DialogTrigger asChild>
                        <TooltipTrigger asChild>{trigger}</TooltipTrigger>
                    </DialogTrigger>
                    <TooltipContent side="bottom">{triggerTooltip}</TooltipContent>
                </Tooltip>
            ) : (
                <DialogTrigger asChild>{trigger}</DialogTrigger>
            )}
            <DialogContent
                data-dialog-id={dialogId}
                className={`${dialogWidth || 'max-w-2xl'} dialog-no-close-icon flex max-h-[85vh] w-dialog-fit flex-col gap-0 overflow-hidden bg-white p-0 ${className || ''}`} // design-lint-ignore: pre-existing viewport cap shared by every MyDialog
                onInteractOutside={(e) => {
                    if (isTour) e.preventDefault();
                }}
            >
                {/* Header: title first, then any extra actions, then close. */}
                <div className="flex w-full shrink-0 items-center gap-3 border-b border-neutral-200 py-4 pe-4 ps-6">
                    {/* min-w-0 lets a long heading truncate instead of running under the close button. */}
                    <div className="min-w-0 flex-1">
                        <DialogTitle asChild>
                            <h2 className="truncate text-h3 text-neutral-900">{heading}</h2>
                        </DialogTitle>
                    </div>
                    {headerActions && (
                        <div className="flex shrink-0 items-center gap-2">{headerActions}</div>
                    )}
                    <DialogClose asChild>
                        <button
                            type="button"
                            className="flex size-8 shrink-0 items-center justify-center rounded-md text-neutral-500 transition-colors hover:bg-neutral-100 hover:text-neutral-800 focus:outline-none focus-visible:ring-2 focus-visible:ring-ring"
                            aria-label="Close dialog"
                        >
                            <X size={18} />
                        </button>
                    </DialogClose>
                </div>

                {/* Content */}
                <DialogDescription asChild>
                    <div className="relative flex-1 overflow-y-auto overflow-x-hidden">
                        <div className="p-6">{children || content}</div>
                    </div>
                </DialogDescription>

                {/* Footer */}
                {footer && (
                    <DialogFooter className="shrink-0 border-t border-neutral-200 px-6 py-4">
                        {footerLeft ? (
                            <div className="flex w-full flex-col gap-3 sm:flex-row sm:items-center sm:justify-between">
                                <div className="min-w-0 flex-1">{footerLeft}</div>
                                <div className="flex shrink-0 items-center justify-end gap-3">
                                    {footer}
                                </div>
                            </div>
                        ) : (
                            <div className="flex w-full items-center justify-end gap-3">
                                {footer}
                            </div>
                        )}
                    </DialogFooter>
                )}
            </DialogContent>
        </Dialog>
    );
};
