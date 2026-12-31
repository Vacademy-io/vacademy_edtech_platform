import { forwardRef } from 'react';
import type { Icon, IconWeight } from '@phosphor-icons/react';

/** Line width on the 256 grid the Phosphor icons use, so the mark sits level with them. */
const LINE: Record<IconWeight, number> = {
    thin: 10,
    light: 14,
    regular: 19,
    bold: 27,
    fill: 32,
    duotone: 19,
};

/**
 * The house mark for work the AI does: the menu's slanted stroke, three times.
 * Use it where a sparkle or a magic wand would go. It takes the same props as a
 * Phosphor icon, so it can be passed anywhere an `Icon` is expected.
 */
export const AiMark: Icon = forwardRef(
    (
        { alt, color = 'currentColor', size = '1em', weight = 'regular', mirrored, ...props },
        ref
    ) => {
        const { children, ...rest } = props;
        return (
            <svg
                ref={ref}
                xmlns="http://www.w3.org/2000/svg"
                width={size}
                height={size}
                viewBox="0 0 256 256"
                fill="none"
                stroke={color}
                strokeWidth={LINE[weight]}
                strokeLinecap="round"
                transform={mirrored ? 'scale(-1, 1)' : undefined}
                {...rest}
            >
                {alt && <title>{alt}</title>}
                {children}
                <path d="M55 188 69 122M109 212 143 52M173 188 193 94" />
            </svg>
        );
    }
);
AiMark.displayName = 'AiMark';
