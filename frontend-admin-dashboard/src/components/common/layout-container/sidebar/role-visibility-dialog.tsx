/**
 * "Who sees this?" — an admin turns one left-menu group or tab on or off for each
 * role, in plain terms. Locks, order and sub-tabs stay in Settings → Display
 * Settings. Roles are written one at a time (custom roles share one settings blob;
 * see lib/display-settings/copy-to-roles.ts) and each keeps its own constraints.
 */
import { useEffect, useMemo, useRef, useState } from 'react';
import { useTranslation } from 'react-i18next';
import { useNavigate } from '@tanstack/react-router';
import { toast } from 'sonner';
import { CircleNotch } from '@phosphor-icons/react';
import {
    Dialog,
    DialogContent,
    DialogDescription,
    DialogFooter,
    DialogHeader,
    DialogTitle,
} from '@/components/ui/dialog';
import { Switch } from '@/components/ui/switch';
import { MyButton } from '@/components/design-system/button';
import { getDisplaySettings, saveDisplaySettings } from '@/services/display-settings';
import {
    getAllRoles,
    type CustomRole,
} from '@/routes/manage-custom-teams/-services/custom-team-services';
import {
    ADMIN_DISPLAY_SETTINGS_KEY,
    CUSTOM_ROLE_DISPLAY_SETTINGS_KEY,
    TEACHER_DISPLAY_SETTINGS_KEY,
} from '@/types/display-settings';
import { applyRoleConstraints, type RoleKind } from '@/lib/display-settings/role-constraints';
import { isShownForRole, withShown, type MenuTarget } from '@/lib/display-settings/menu-visibility';

// Same filter as Display Settings: system roles have their own rows or no menu.
const SYSTEM_ROLE_NAMES = new Set([
    'ADMIN',
    'TEACHER',
    'STUDENT',
    'LEARNER',
    'EVALUATOR',
    'CONTENT CREATOR',
    'ASSESSMENT CREATOR',
]);

interface RoleRow {
    key: string;
    kind: RoleKind;
    label: string;
    /** Shown now (saved). */
    shown: boolean;
    /** The role's rules allow showing it at all (e.g. admin-only tabs). */
    canShow: boolean;
}

export function RoleVisibilityDialog({
    open,
    onOpenChange,
    target,
    label,
}: {
    open: boolean;
    onOpenChange: (open: boolean) => void;
    target: MenuTarget;
    label: string;
}) {
    const { t } = useTranslation('categoryRail');
    const navigate = useNavigate();
    // The caller passes a fresh `target` object on every render, and loading the
    // roles re-renders the menu (it refreshes the role caches). Depending on the
    // object made the load re-run forever; depend on its kind + id instead.
    const targetKind = target.kind;
    const targetId = target.id;
    const stableTarget = useMemo(
        () => ({ kind: targetKind, id: targetId }) as MenuTarget,
        [targetKind, targetId]
    );
    const tRef = useRef(t);
    tRef.current = t;
    const [rows, setRows] = useState<RoleRow[] | null>(null);
    const [wanted, setWanted] = useState<Record<string, boolean>>({});
    const [error, setError] = useState(false);
    const [saving, setSaving] = useState(false);

    useEffect(() => {
        if (!open) return;
        let cancelled = false;
        setRows(null);
        setError(false);
        (async () => {
            try {
                const custom = ((await getAllRoles().catch(() => [])) as CustomRole[]).filter(
                    (r) => r?.name && !SYSTEM_ROLE_NAMES.has(r.name.toUpperCase())
                );
                const roles: { key: string; kind: RoleKind; label: string }[] = [
                    {
                        key: ADMIN_DISPLAY_SETTINGS_KEY,
                        kind: 'admin',
                        label: tRef.current('customize.roleAdmin'),
                    },
                    {
                        key: TEACHER_DISPLAY_SETTINGS_KEY,
                        kind: 'teacher',
                        label: tRef.current('customize.roleTeacher'),
                    },
                    ...custom.map((r) => ({
                        key: `${CUSTOM_ROLE_DISPLAY_SETTINGS_KEY}_${r.id}`,
                        kind: 'custom' as const,
                        label: r.name,
                    })),
                ];
                const loaded: RoleRow[] = [];
                for (const role of roles) {
                    const settings = await getDisplaySettings(role.key, true);
                    loaded.push({
                        ...role,
                        shown: isShownForRole(settings, stableTarget),
                        canShow: isShownForRole(
                            applyRoleConstraints(
                                withShown(settings, stableTarget, true),
                                role.kind
                            ),
                            stableTarget
                        ),
                    });
                }
                if (cancelled) return;
                setRows(loaded);
                setWanted(Object.fromEntries(loaded.map((r) => [r.key, r.shown && r.canShow])));
            } catch {
                if (!cancelled) setError(true);
            }
        })();
        return () => {
            cancelled = true;
        };
    }, [open, stableTarget]);

    const changed = (rows ?? []).filter((r) => wanted[r.key] !== (r.shown && r.canShow));

    const save = async () => {
        setSaving(true);
        const failed: string[] = [];
        // One role at a time: custom roles share one stored blob.
        for (const row of changed) {
            try {
                const fresh = await getDisplaySettings(row.key, true);
                await saveDisplaySettings(
                    row.key,
                    applyRoleConstraints(
                        withShown(fresh, stableTarget, !!wanted[row.key]),
                        row.kind
                    )
                );
            } catch {
                failed.push(row.label);
            }
        }
        setSaving(false);
        if (failed.length) {
            toast.error(t('customize.saveFailed', { roles: failed.join(', ') }));
            return;
        }
        toast.success(t('customize.saved', { name: label }));
        onOpenChange(false);
    };

    return (
        <Dialog open={open} onOpenChange={(o) => !saving && onOpenChange(o)}>
            <DialogContent className="w-[440px] max-w-[92vw]">
                <DialogHeader>
                    <DialogTitle>{t('customize.title', { name: label })}</DialogTitle>
                    <DialogDescription>{t('customize.description')}</DialogDescription>
                </DialogHeader>

                {error ? (
                    <p className="text-sm text-danger-600">{t('customize.loadFailed')}</p>
                ) : !rows ? (
                    <div className="flex items-center gap-2 py-6 text-sm text-neutral-500">
                        <CircleNotch className="size-4 animate-spin" />
                        {t('customize.loading')}
                    </div>
                ) : (
                    <ul className="flex max-h-80 flex-col divide-y overflow-y-auto rounded-md border">
                        {rows.map((row) => (
                            <li
                                key={row.key}
                                className="flex items-center justify-between gap-3 px-3 py-2.5"
                            >
                                <div className="min-w-0">
                                    <p className="truncate text-sm font-medium text-neutral-800">
                                        {row.label}
                                    </p>
                                    <p className="text-xs text-neutral-500">
                                        {!row.canShow
                                            ? t('customize.notForRole')
                                            : wanted[row.key]
                                              ? t('customize.shown')
                                              : t('customize.hidden')}
                                    </p>
                                </div>
                                <Switch
                                    checked={!!wanted[row.key]}
                                    disabled={!row.canShow || saving}
                                    onCheckedChange={(v) =>
                                        setWanted((w) => ({ ...w, [row.key]: v }))
                                    }
                                    aria-label={row.label}
                                />
                            </li>
                        ))}
                    </ul>
                )}

                <DialogFooter className="flex-col gap-2 sm:flex-row sm:items-center sm:justify-between">
                    <button
                        type="button"
                        className="text-left text-xs text-primary-500 hover:underline"
                        onClick={() => {
                            onOpenChange(false);
                            navigate({
                                to: '/settings',
                                search: { selectedTab: 'roleDisplay' } as never,
                            });
                        }}
                    >
                        {t('customize.moreOptions')}
                    </button>
                    <div className="flex gap-2">
                        <MyButton
                            buttonType="secondary"
                            onClick={() => onOpenChange(false)}
                            disable={saving}
                        >
                            {t('customize.cancel')}
                        </MyButton>
                        <MyButton onClick={save} disable={saving || !rows || changed.length === 0}>
                            {saving ? t('customize.saving') : t('customize.save')}
                        </MyButton>
                    </div>
                </DialogFooter>
            </DialogContent>
        </Dialog>
    );
}
