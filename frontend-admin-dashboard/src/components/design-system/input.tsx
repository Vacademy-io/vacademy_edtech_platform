import React, { useState } from 'react';
import { Input } from '@/components/ui/input';
import { cn } from '@/lib/utils';
import { FormInputProps } from './utils/types/input-types';
import { InputErrorProps } from './utils/types/input-types';
import { Label } from '../ui/label';
import { EyeSlash, WarningCircle, Eye } from '@phosphor-icons/react';
import { isAutofillSuppressed, passwordManagerIgnoreAttrs } from '@/lib/no-autofill';
import { actionName } from '@/lib/action-names';

/* 36 px, as high as a select box, a search field and a normal button, so fields side by side
   line up. `large` is the same; sign-in and public pages ask for `h-10` themselves. */
const inputSizeVariants = {
    large: 'h-9 py-2 px-3 text-body',
    medium: 'h-9 py-2 px-3 text-body',
    small: 'h-7 py-1 px-2 text-caption',
} as const;

/* 240 px from a tablet up, unless the caller names a width. */
const DEFAULT_WIDTH = 'w-full sm:w-60';
const namesWidth = (className?: string) => /(^|\s)!?w-/.test(className ?? '');
const isFullWidth = (className?: string) => /(^|\s)!?w-full(\s|$)/.test(className ?? '');

const InputError = ({ errorMessage }: InputErrorProps) => {
    return (
        <div className="flex items-start gap-1 text-caption text-danger-600">
            <WarningCircle className="mt-0.5 size-3.5 shrink-0" weight="fill" />
            <span>{errorMessage}</span>
        </div>
    );
};

export const MyInput = React.forwardRef<HTMLInputElement, FormInputProps>(
    (
        {
            inputType,
            inputPlaceholder,
            input,
            onChangeFunction,
            error,
            required,
            className,
            size = 'medium',
            disabled,
            label,
            labelStyle,
            autoComplete,
            ...props
        },
        ref
    ) => {
        const [showPassword, setShowPassword] = useState(false);

        // Default to "never autofill this". Nearly every MyInput in the admin app
        // is a data-entry field (learner credentials, provider API keys, config)
        // where the browser dropping the admin's own saved login is wrong — and
        // for password fields Chrome only honours `new-password`, not `off`.
        // Screens that genuinely want autofill (the login form) pass an explicit
        // token, which wins here and also drops the password-manager opt-outs.
        const resolvedAutoComplete =
            autoComplete ?? (inputType === 'password' ? 'new-password' : 'off');

        const togglePasswordVisibility = () => {
            setShowPassword((prev) => !prev);
        };

        return (
            <div className={cn('flex flex-col gap-1', isFullWidth(className) && 'w-full min-w-0')}>
                <div className="flex flex-col gap-2">
                    {label && (
                        <Label className={labelStyle}>
                            {label}
                            {required && <span className="ms-0.5 text-danger-600">*</span>}
                        </Label>
                    )}
                    <div className="relative">
                        <Input
                            ref={ref}
                            disabled={disabled}
                            type={
                                inputType === 'password'
                                    ? showPassword
                                        ? 'text'
                                        : 'password'
                                    : inputType
                            }
                            placeholder={inputPlaceholder}
                            className={cn(
                                !namesWidth(className) && DEFAULT_WIDTH,
                                inputSizeVariants[size],
                                error && 'border-danger-500 focus-visible:border-danger-500',
                                inputType === 'password' ? 'pe-10' : '',
                                className
                            )}
                            value={input}
                            onChange={onChangeFunction}
                            required={required}
                            autoComplete={resolvedAutoComplete}
                            {...(isAutofillSuppressed(resolvedAutoComplete)
                                ? passwordManagerIgnoreAttrs
                                : {})}
                            {...props}
                        />
                        {inputType === 'password' && (
                            <button
                                title={actionName('showHide')}
                                type="button"
                                onClick={togglePasswordVisibility}
                                className="absolute end-3 top-1/2 -translate-y-1/2 text-neutral-500 hover:text-neutral-800 focus:outline-none"
                            >
                                {showPassword ? (
                                    <Eye className="size-4" />
                                ) : (
                                    <EyeSlash className="size-4" />
                                )}
                            </button>
                        )}
                    </div>
                </div>
                {error && <InputError errorMessage={error} />}
            </div>
        );
    }
);

MyInput.displayName = 'MyInput';
