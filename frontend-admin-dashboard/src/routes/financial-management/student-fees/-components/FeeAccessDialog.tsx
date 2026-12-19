/**
 * Who can open Student Fees, role by role, and whether centre staff are held to their own centre
 * on the older payment pages too. Admins only.
 *
 * On this page the server always limits centre staff to their centre. Manage Payments, Payment
 * Dashboard and Manage Finances do so only when the institute switches it on (CENTRE_SETTING),
 * so that switch is offered here, next to the roles it matters for.
 */
import { useEffect, useState } from 'react';
import { useTranslation } from 'react-i18next';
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
import { fetchCentreSettings, saveCentreSettings } from '@/services/centre-settings';
import { applyRoleConstraints, type RoleKind } from '@/lib/display-settings/role-constraints';
import { getAllRoles, type CustomRole } from '@/routes/manage-custom-teams/-services/custom-team-services';
import {
    CUSTOM_ROLE_DISPLAY_SETTINGS_KEY,
    TEACHER_DISPLAY_SETTINGS_KEY,
} from '@/types/display-settings';
import { getCurrentInstituteId } from '@/lib/auth/instituteUtils';
import { showsStudentFees, withStudentFees } from '../-utils/fees';

// Roles with their own row or no admin menu, as in the menu's own "who sees this".
const SYSTEM_ROLES = new Set([
    'ADMIN',
    'TEACHER',
    'STUDENT',
    'LEARNER',
    'PARENT',
    'EVALUATOR',
    'CONTENT CREATOR',
    'ASSESSMENT CREATOR',
]);

interface RoleRow {
    key: string;
    kind: RoleKind;
    label: string;
    on: boolean;
}

export function FeeAccessDialog({
    open,
    onOpenChange,
    hasCentres,
    centreTerm,
}: {
    open: boolean;
    onOpenChange: (open: boolean) => void;
    hasCentres: boolean;
    centreTerm: string;
}) {
    const { t } = useTranslation('studentFees');
    const [rows, setRows] = useState<RoleRow[] | null>(null);
    const [wanted, setWanted] = useState<Record<string, boolean>>({});
    const [scoped, setScoped] = useState<{ saved: boolean; wanted: boolean } | null>(null);
    const [failed, setFailed] = useState(false);
    const [saving, setSaving] = useState(false);
    const centre = centreTerm.toLowerCase();

    useEffect(() => {
        if (!open) return;
        let cancelled = false;
        setRows(null);
        setFailed(false);
        (async () => {
            try {
                const custom = ((await getAllRoles()) as CustomRole[]).filter(
                    (r) => r?.name && !SYSTEM_ROLES.has(r.name.toUpperCase())
                );
                const loaded: RoleRow[] = [];
                for (const role of [
                    {
                        key: TEACHER_DISPLAY_SETTINGS_KEY,
                        kind: 'teacher' as const,
                        label: t('access.teacher'),
                    },
                    ...custom.map((r) => ({
                        key: `${CUSTOM_ROLE_DISPLAY_SETTINGS_KEY}_${r.id}`,
                        kind: 'custom' as const,
                        label: r.name,
                    })),
                ]) {
                    const settings = await getDisplaySettings(role.key, true);
                    loaded.push({ ...role, on: showsStudentFees(settings) });
                }
                const instituteId = getCurrentInstituteId();
                const centreSettings =
                    hasCentres && instituteId ? await fetchCentreSettings(instituteId) : null;
                if (cancelled) return;
                setRows(loaded);
                setWanted(Object.fromEntries(loaded.map((r) => [r.key, r.on])));
                setScoped(
                    centreSettings && {
                        saved: centreSettings.scopeFinanceToCentre,
                        wanted: centreSettings.scopeFinanceToCentre,
                    }
                );
            } catch {
                if (!cancelled) setFailed(true);
            }
        })();
        return () => {
            cancelled = true;
        };
        // `t` is stable for a language; reloading every role on its identity would loop.
        // eslint-disable-next-line react-hooks/exhaustive-deps
    }, [open, hasCentres]);

    const changed = (rows ?? []).filter((r) => wanted[r.key] !== r.on);
    const scopeChanged = !!scoped && scoped.saved !== scoped.wanted;

    const save = async () => {
        setSaving(true);
        const problems: string[] = [];
        // One role at a time: custom roles share one stored value.
        for (const row of changed) {
            try {
                const fresh = await getDisplaySettings(row.key, true);
                await saveDisplaySettings(
                    row.key,
                    applyRoleConstraints(withStudentFees(fresh, !!wanted[row.key]), row.kind)
                );
            } catch {
                problems.push(row.label);
            }
        }
        const instituteId = getCurrentInstituteId();
        if (scopeChanged && scoped && instituteId) {
            try {
                const current = await fetchCentreSettings(instituteId);
                await saveCentreSettings(instituteId, {
                    ...current,
                    scopeFinanceToCentre: scoped.wanted,
                });
            } catch {
                problems.push(t('access.scopeTitle', { centre }));
            }
        }
        setSaving(false);
        if (problems.length) {
            toast.error(t('access.saveFailed', { names: problems.join(', ') }));
            return;
        }
        toast.success(t('access.saved'));
        onOpenChange(false);
    };

    return (
        <Dialog open={open} onOpenChange={(next) => !saving && onOpenChange(next)}>
            <DialogContent className="max-w-lg">
                <DialogHeader>
                    <DialogTitle>{t('access.title')}</DialogTitle>
                    <DialogDescription>
                        {hasCentres ? t('access.textCentres', { centre }) : t('access.text')}
                    </DialogDescription>
                </DialogHeader>
                {failed ? (
                    <p className="text-body text-danger-600">{t('access.loadFailed')}</p>
                ) : !rows ? (
                    <div className="flex items-center gap-2 py-6 text-body text-neutral-500">
                        <CircleNotch className="size-4 animate-spin" />
                        {t('access.loading')}
                    </div>
                ) : (
                    <div className="space-y-4">
                        <ul className="max-h-72 divide-y divide-neutral-100 overflow-y-auto rounded-lg border border-neutral-200">
                            {rows.map((row) => (
                                <li
                                    key={row.key}
                                    className="flex items-center justify-between gap-3 px-3 py-2"
                                >
                                    <span className="min-w-0 truncate text-body text-neutral-700">
                                        {row.label}
                                    </span>
                                    <Switch
                                        checked={!!wanted[row.key]}
                                        disabled={saving}
                                        onCheckedChange={(on) =>
                                            setWanted((old) => ({ ...old, [row.key]: on }))
                                        }
                                        aria-label={row.label}
                                    />
                                </li>
                            ))}
                        </ul>
                        {scoped && (
                            <div className="flex items-start justify-between gap-3 rounded-lg border border-neutral-200 p-3">
                                <div className="min-w-0">
                                    <p className="text-body font-medium text-neutral-700">
                                        {t('access.scopeTitle', { centre })}
                                    </p>
                                    <p className="text-caption text-neutral-500">
                                        {t('access.scopeText', { centre })}
                                    </p>
                                </div>
                                <Switch
                                    checked={scoped.wanted}
                                    disabled={saving}
                                    onCheckedChange={(on) =>
                                        setScoped((old) => old && { ...old, wanted: on })
                                    }
                                    aria-label={t('access.scopeTitle', { centre })}
                                />
                            </div>
                        )}
                    </div>
                )}
                <DialogFooter className="gap-2">
                    <MyButton
                        buttonType="secondary"
                        scale="medium"
                        onClick={() => onOpenChange(false)}
                        disable={saving}
                    >
                        {t('access.cancel')}
                    </MyButton>
                    <MyButton
                        scale="medium"
                        onClick={() => void save()}
                        disable={saving || !rows || (changed.length === 0 && !scopeChanged)}
                    >
                        {saving ? t('access.saving') : t('access.save')}
                    </MyButton>
                </DialogFooter>
            </DialogContent>
        </Dialog>
    );
}
