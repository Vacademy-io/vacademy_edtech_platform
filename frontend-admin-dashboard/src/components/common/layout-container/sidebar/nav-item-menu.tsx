/**
 * Right-click (or long-press on touch) on a left-menu group or tab:
 *   - admins: "Choose who sees …" (per role, RoleVisibilityDialog)
 *   - everyone: "Hide for me", and "Show everything I hid" once they hid something.
 * Built on the app's dropdown menu, opened at the pointer.
 */
import React, { useRef, useState } from 'react';
import { useTranslation } from 'react-i18next';
import { toast } from 'sonner';
import { ArrowCounterClockwise, EyeSlash, UsersThree } from '@phosphor-icons/react';
import {
    DropdownMenu,
    DropdownMenuContent,
    DropdownMenuItem,
    DropdownMenuLabel,
    DropdownMenuSeparator,
    DropdownMenuTrigger,
} from '@/components/ui/dropdown-menu';
import { getActiveRoleDisplaySettingsKey } from '@/lib/auth/instituteUtils';
import { ADMIN_DISPLAY_SETTINGS_KEY } from '@/types/display-settings';
import type { MenuTarget } from '@/lib/display-settings/menu-visibility';
import { useNavPreference } from '@/services/nav-preference';
import { RoleVisibilityDialog } from './role-visibility-dialog';

const LONG_PRESS_MS = 550;

export function NavItemMenu({
    target,
    label,
    children,
}: {
    target: MenuTarget;
    label: string;
    children: React.ReactNode;
}) {
    const { t } = useTranslation('categoryRail');
    const [menu, setMenu] = useState<{ x: number; y: number } | null>(null);
    const [dialogOpen, setDialogOpen] = useState(false);
    const press = useRef<ReturnType<typeof setTimeout> | null>(null);
    const nav = useNavPreference();
    const isAdmin = getActiveRoleDisplaySettingsKey() === ADMIN_DISPLAY_SETTINGS_KEY;

    const openAt = (x: number, y: number) => setMenu({ x, y });
    const cancelPress = () => {
        if (press.current) clearTimeout(press.current);
        press.current = null;
    };

    return (
        <>
            <div
                className="w-full"
                onContextMenu={(e) => {
                    e.preventDefault();
                    openAt(e.clientX, e.clientY);
                }}
                onTouchStart={(e) => {
                    const touch = e.touches[0];
                    if (!touch) return;
                    const { clientX, clientY } = touch;
                    press.current = setTimeout(() => openAt(clientX, clientY), LONG_PRESS_MS);
                }}
                onTouchEnd={cancelPress}
                onTouchMove={cancelPress}
            >
                {children}
            </div>

            <DropdownMenu open={!!menu} onOpenChange={(o) => !o && setMenu(null)}>
                <DropdownMenuTrigger asChild>
                    <span
                        aria-hidden
                        className="pointer-events-none fixed size-0"
                        // design-lint-ignore: pointer position, not spacing
                        style={{ left: menu?.x ?? 0, top: menu?.y ?? 0 }}
                    />
                </DropdownMenuTrigger>
                <DropdownMenuContent align="start" className="w-64">
                    <DropdownMenuLabel className="truncate text-xs text-neutral-500">
                        {label}
                    </DropdownMenuLabel>
                    <DropdownMenuSeparator />
                    {isAdmin && (
                        <DropdownMenuItem
                            onSelect={() => {
                                setMenu(null);
                                setDialogOpen(true);
                            }}
                        >
                            <UsersThree className="mr-2 size-4" />
                            {t('customize.menuChooseRoles')}
                        </DropdownMenuItem>
                    )}
                    <DropdownMenuItem
                        onSelect={() => {
                            if (target.kind === 'group') nav.hideGroup(target.id);
                            else nav.hideTab(target.id);
                            toast.success(t('customize.hiddenToast', { name: label }));
                        }}
                    >
                        <EyeSlash className="mr-2 size-4" />
                        {t('customize.menuHideForMe')}
                    </DropdownMenuItem>
                    {nav.hasHidden && (
                        <>
                            <DropdownMenuSeparator />
                            <DropdownMenuItem onSelect={() => nav.reset()}>
                                <ArrowCounterClockwise className="mr-2 size-4" />
                                {t('customize.menuReset')}
                            </DropdownMenuItem>
                        </>
                    )}
                </DropdownMenuContent>
            </DropdownMenu>

            {isAdmin && dialogOpen && (
                <RoleVisibilityDialog
                    open={dialogOpen}
                    onOpenChange={setDialogOpen}
                    target={target}
                    label={label}
                />
            )}
        </>
    );
}
