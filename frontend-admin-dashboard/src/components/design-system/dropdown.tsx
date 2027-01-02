import { useState } from 'react';
import { CaretDown, CaretRight } from '@phosphor-icons/react';
import {
    DropdownMenu,
    DropdownMenuContent,
    DropdownMenuItem,
    DropdownMenuTrigger,
    DropdownMenuPortal,
    DropdownMenuSub,
    DropdownMenuSubTrigger,
    DropdownMenuSubContent,
} from '@radix-ui/react-dropdown-menu';
import { myDropDownProps } from './utils/types/dropdown-types';
import { DropdownItem } from './utils/types/dropdown-types';
import { cn } from '@/lib/utils';

// Same row look as ui/dropdown-menu. `data-highlighted` covers the keyboard as well as the mouse.
const itemClass =
    'flex cursor-pointer select-none items-center rounded-md px-2 py-1.5 text-body text-neutral-800 outline-none data-[disabled]:pointer-events-none data-[highlighted]:bg-neutral-100 data-[state=open]:bg-neutral-100 data-[disabled]:opacity-50';

const isDropdownItem = (item: string | DropdownItem): item is DropdownItem => {
    return typeof item !== 'string' && 'label' in item;
};

export const MyDropdown = ({
    currentValue,
    handleChange,
    dropdownList,
    children,
    label,
    onSelect,
    placeholder = 'Select an option',
    error,
    disable,
    className,
    contentClassName,
}: myDropDownProps) => {
    const [isOpen, setIsOpen] = useState<boolean>(false);

    const handleValueChange = (value: string) => {
        if (handleChange) {
            handleChange(value);
        }
        if (onSelect) {
            onSelect(value);
        }
        setIsOpen(false);
    };

    const renderMenuItem = (item: string | DropdownItem) => {
        if (isDropdownItem(item)) {
            if (item.subItems) {
                return (
                    <DropdownMenuSub key={item.value}>
                        <DropdownMenuSubTrigger
                            className={cn(itemClass, 'w-full justify-between gap-2')}
                        >
                            <div className="flex items-center gap-2">
                                {item.icon}
                                <span>{item.label}</span>
                            </div>
                            <CaretRight className="size-4 text-neutral-500 rtl:rotate-180" />
                        </DropdownMenuSubTrigger>
                        <DropdownMenuPortal>
                            <DropdownMenuSubContent
                                className="z-[9999] min-w-32 overflow-y-auto rounded-lg border bg-popover p-1 shadow-lg"
                                collisionPadding={8}
                                // Same reasoning as the parent menu — a long submenu near an edge
                                // must scroll rather than overflow off-screen.
                                style={{
                                    maxHeight:
                                        'var(--radix-dropdown-menu-content-available-height)',
                                }}
                            >
                                {item.subItems.map((subItem) => renderMenuItem(subItem))}
                            </DropdownMenuSubContent>
                        </DropdownMenuPortal>
                    </DropdownMenuSub>
                );
            }
            return (
                <DropdownMenuItem
                    key={item.value}
                    className={cn(
                        itemClass,
                        'truncate',
                        currentValue === item.value && 'font-semibold text-primary-600'
                    )}
                    onClick={() => handleValueChange(item.value)}
                    disabled={disable}
                >
                    <div className="flex items-center gap-2">
                        {item.icon}
                        {item.label}
                    </div>
                </DropdownMenuItem>
            );
        }

        return (
            <DropdownMenuItem
                key={item}
                className={cn(
                    itemClass,
                    'truncate',
                    currentValue === item && 'font-semibold text-primary-600'
                )}
                onClick={() => handleValueChange(item)}
                disabled={disable}
            >
                {item}
            </DropdownMenuItem>
        );
    };

    return (
        <div className="flex flex-col gap-1">
            <DropdownMenu open={isOpen} onOpenChange={setIsOpen}>
                {children ? (
                    <DropdownMenuTrigger
                        aria-label={label}
                        className="w-full rounded-md focus:outline-none focus-visible:ring-2 focus-visible:ring-ring"
                        disabled={disable}
                    >
                        {children}
                    </DropdownMenuTrigger>
                ) : (
                    <DropdownMenuTrigger
                        className={cn(
                            'inline-flex h-9 items-center justify-between gap-2 rounded-md border border-input bg-background px-3 py-2 text-body text-neutral-900 transition-colors hover:border-neutral-400 focus:outline-none focus-visible:border-primary-500 focus-visible:ring-2 focus-visible:ring-ring/20 disabled:cursor-not-allowed disabled:bg-neutral-50 disabled:opacity-70',
                            isOpen && 'border-primary-500',
                            error && 'border-danger-500',
                            className
                        )}
                        disabled={disable}
                    >
                        <div className={cn('truncate', !currentValue && 'text-neutral-500')}>
                            {currentValue || placeholder}
                        </div>
                        <CaretDown className="size-3.5 shrink-0 text-neutral-500" weight="bold" />
                    </DropdownMenuTrigger>
                )}
                <DropdownMenuPortal container={document.getElementById('portal-root')}>
                    <DropdownMenuContent
                        className={cn(
                            'z-[9999] mt-1 min-w-60 overflow-y-auto rounded-lg border bg-popover p-1 shadow-lg focus:outline-none',
                            contentClassName
                        )}
                        sideOffset={5}
                        align="start"
                        collisionPadding={8}
                        // Radix measures the space actually left between the trigger and the
                        // viewport edge and publishes it as this variable. Capping the menu to it
                        // (plus overflow-y-auto above) means a menu that opens upward from a bar at
                        // the top of the page scrolls instead of having its first items cut off
                        // above the fold. Genuinely dynamic — it can only be known at open time.
                        style={{
                            maxHeight: 'var(--radix-dropdown-menu-content-available-height)',
                        }}
                    >
                        {dropdownList.map((item) => renderMenuItem(item))}
                    </DropdownMenuContent>
                </DropdownMenuPortal>
            </DropdownMenu>
            {error && <p className="text-caption text-danger-600">This field is required</p>}
        </div>
    );
};
