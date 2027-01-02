import { useNavigate } from '@tanstack/react-router';
import { useTranslation } from 'react-i18next';
import { quickActionsForRoles, type QuickAction } from '../-config/dashboard-quick-actions';
import { useEntitlement } from '@/lib/capabilities/use-entitlement';

interface QuickActionsStripProps {
    roles: string[];
}

export default function QuickActionsStrip({ roles }: QuickActionsStripProps) {
    const navigate = useNavigate();
    const { t } = useTranslation('dashboardQuickActions');
    const { t: dashboardT } = useTranslation('dashboardIndex');
    const entitlement = useEntitlement();
    // Plan filter (MANAGED only; every action is entitled otherwise).
    const actions = quickActionsForRoles(roles, t).filter((a) =>
        entitlement.isQuickActionEntitled(a.id)
    );
    if (actions.length === 0) return null;

    return (
        <div
            role="group"
            aria-label={dashboardT('quickActions.title')}
            className="flex flex-wrap gap-2"
        >
            {actions.map((a: QuickAction) => {
                const Icon = a.icon;
                return (
                    <button
                        key={a.id}
                        type="button"
                        onClick={() =>
                            navigate(
                                a.search
                                    ? // eslint-disable-next-line @typescript-eslint/no-explicit-any
                                      ({ to: a.to, search: a.search } as any)
                                    : { to: a.to }
                            )
                        }
                        className="inline-flex h-9 items-center gap-2 rounded-lg border border-neutral-200 bg-card px-3 text-body font-medium text-neutral-800 transition-colors hover:border-neutral-300 hover:bg-neutral-50 focus-visible:outline-none focus-visible:ring-2 focus-visible:ring-ring"
                    >
                        <Icon size={16} className="shrink-0 text-neutral-500" />
                        {a.label}
                    </button>
                );
            })}
        </div>
    );
}
