import { cn } from '@/lib/utils';
import { Button } from '@/components/ui/button';
import { MyButtonProps } from './utils/types/button-types';
import React, { useState } from 'react';
import { CircleNotch } from '@phosphor-icons/react';

// The three kinds of button. Primary is the one thing the screen is for; secondary is
// everything else; text is for quiet actions inside content. Colours follow the institute
// (--primary-solid, theme-provider.tsx). `large` is as high as `medium`, so it lines up with
// the fields beside it; sign-in pages, with taller fields, ask for `h-10` themselves.
const myButtonVariants = {
    types: {
        primary: 'default',
        secondary: 'outline',
        text: 'link',
    },
    scales: {
        default: {
            large: 'h-9 px-4 text-body sm:min-w-24',
            medium: 'h-9 px-3.5 text-body sm:min-w-20',
            small: 'h-7 px-2.5 text-caption',
        },
        icon: {
            large: 'size-10 p-0',
            medium: 'size-9 p-0',
            small: 'size-7 p-0',
        },
        floating: {
            large: 'size-24 rounded-full',
            medium: 'size-14 rounded-full',
            small: 'size-10 rounded-full',
        },
        extendedFloating: {
            large: 'size-24 rounded-full',
            medium: 'h-14 w-24 rounded-full px-4',
            small: 'h-10 w-20 rounded-full px-3',
        },
    },
} as const;

// Button Component
export const MyButton = React.forwardRef<HTMLButtonElement, MyButtonProps>(
    (
        {
            className,
            buttonType = 'primary',
            scale = 'medium',
            layoutVariant = 'default',
            children,
            disable,
            onClick,
            onAsyncClick,
            loadingText,
            ...props
        },
        ref
    ) => {
        // Internal state for async operations
        const [isSubmitting, setIsSubmitting] = useState(false);

        // Handle click - supports both sync and async handlers
        const handleClick = async (event: React.MouseEvent<HTMLButtonElement>) => {
            // If onAsyncClick is provided, use it with double-submit prevention
            if (onAsyncClick) {
                // Prevent double-clicking if already submitting
                if (isSubmitting) return;

                // Immediately disable the button
                setIsSubmitting(true);

                try {
                    await onAsyncClick(event);
                } catch (error) {
                    console.error('MyButton: Error during async operation:', error);
                } finally {
                    // Re-enable the button when done
                    setIsSubmitting(false);
                }
            } else if (onClick) {
                // Use regular sync click handler
                onClick(event);
            }
        };

        // Render content with loading state if async
        const renderContent = () => {
            if (onAsyncClick && isSubmitting) {
                return (
                    <span className="flex items-center justify-center gap-2">
                        <CircleNotch className="size-4 animate-spin" />
                        {loadingText || children}
                    </span>
                );
            }
            return children;
        };

        // Determine if button should be disabled
        const isDisabled = disable ?? (props as any)?.disabled ?? (onAsyncClick && isSubmitting);

        return (
            <Button
                ref={ref}
                variant={myButtonVariants.types[buttonType]}
                className={cn(myButtonVariants.scales[layoutVariant][scale], className)}
                disabled={isDisabled}
                onClick={handleClick}
                {...props}
            >
                {renderContent()}
            </Button>
        );
    }
);

MyButton.displayName = 'MyButton';

// Usage Examples:
/*
// Primary button (sync click)
<MyButton
    buttonType="primary"
    scale="large"
    layoutVariant="default"
    onClick={() => console.log('clicked')}
>
    Click Me
</MyButton>

// Async button with double-submit prevention
<MyButton
    buttonType="primary"
    scale="large"
    layoutVariant="default"
    onAsyncClick={async () => {
        await api.enrollStudent(formData);
    }}
    loadingText="Enrolling..."
>
    Enroll Student
</MyButton>

// Text variant
<MyButton
    buttonType="text"
    scale="medium"
>
    Text Button
</MyButton>

// Icon button
<MyButton
    layoutVariant="icon"
    scale="small"
>
    <IconComponent />
</MyButton>
*/

