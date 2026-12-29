import { useTranslation } from 'react-i18next';
import { Switch } from '@/components/ui/switch';
import { cn } from '@/lib/utils';

/**
 * The engine's "Automations": things it does on its own besides messaging leads. Each is OFF until
 * switched on here, and each reaches only the people chosen here (the institute's admins and/or this
 * engine's Team contacts, and the lead's counsellor where offered). Saved as channels.automations.
 */
export interface Automations {
    dailyEmail?: { on?: boolean; hour?: number; admins?: boolean; contacts?: boolean };
    alerts?: {
        on?: boolean;
        kinds?: string[];
        admins?: boolean;
        contacts?: boolean;
        counsellor?: boolean;
    };
    demoReminders?: {
        on?: boolean;
        notify?: 'HOST' | 'COUNSELLOR';
        escalateDays?: number;
        escalateAdmins?: boolean;
        escalateContacts?: boolean;
    };
    reassign?: { on?: boolean };
    sweep?: { on?: boolean };
}

export const ALERT_KINDS = [
    'DECIDING',
    'SENDING',
    'AI_CALLS',
    'WHATSAPP_FAILING',
    'REPLY_WAITING',
] as const;

function Card({
    title,
    hint,
    on,
    onToggle,
    children,
}: {
    title: string;
    hint: string;
    on: boolean;
    onToggle: (on: boolean) => void;
    children?: React.ReactNode;
}) {
    return (
        <div
            className={cn(
                'flex flex-col gap-3 rounded-lg border p-3',
                on ? 'border-primary-200 bg-primary-50/40' : 'border-neutral-200'
            )}
        >
            <label className="flex items-start justify-between gap-3">
                <span className="flex flex-col">
                    <span className="text-body font-medium text-neutral-800">{title}</span>
                    <span className="text-caption text-neutral-500">{hint}</span>
                </span>
                <Switch aria-label={title} checked={on} onCheckedChange={onToggle} />
            </label>
            {on && children}
        </div>
    );
}

function Check({
    label,
    checked,
    onChange,
}: {
    label: string;
    checked: boolean;
    onChange: (v: boolean) => void;
}) {
    return (
        <label className="flex items-center gap-2">
            <input type="checkbox" checked={checked} onChange={(e) => onChange(e.target.checked)} />
            <span className="text-body text-neutral-700">{label}</span>
        </label>
    );
}

export function AutomationsSettings({
    value,
    onChange,
}: {
    value: Automations;
    onChange: (next: Automations) => void;
}) {
    const { t } = useTranslation('engagementEnginesCreateIndex');
    const set = <K extends keyof Automations>(
        key: K,
        patch: Partial<NonNullable<Automations[K]>>
    ) => onChange({ ...value, [key]: { ...(value[key] ?? {}), ...patch } });
    const daily = value.dailyEmail ?? {};
    const alerts = value.alerts ?? {};
    const demo = value.demoReminders ?? {};
    const kinds = alerts.kinds ?? [...ALERT_KINDS];
    const noOne = (a?: boolean, b?: boolean, c?: boolean) => !a && !b && !c;

    return (
        <div className="flex flex-col gap-3">
            <p className="text-caption text-neutral-500">{t('automations.lead')}</p>

            <Card
                title={t('automations.dailyEmail.title')}
                hint={t('automations.dailyEmail.hint')}
                on={!!daily.on}
                onToggle={(on) => set('dailyEmail', { on })}
            >
                <label className="flex items-center gap-2">
                    <span className="text-body text-neutral-700">
                        {t('automations.dailyEmail.at')}
                    </span>
                    <select
                        value={daily.hour ?? 9}
                        onChange={(e) => set('dailyEmail', { hour: Number(e.target.value) })}
                        className="h-8 rounded-md border border-neutral-300 bg-white px-2 text-body"
                    >
                        {Array.from({ length: 24 }, (_, h) => (
                            <option key={h} value={h}>
                                {String(h).padStart(2, '0')}:00
                            </option>
                        ))}
                    </select>
                </label>
                <span className="text-caption font-medium text-neutral-600">
                    {t('automations.sendTo')}
                </span>
                <Check
                    label={t('automations.contacts')}
                    checked={!!daily.contacts}
                    onChange={(v) => set('dailyEmail', { contacts: v })}
                />
                <Check
                    label={t('automations.admins')}
                    checked={!!daily.admins}
                    onChange={(v) => set('dailyEmail', { admins: v })}
                />
                {noOne(daily.contacts, daily.admins) && (
                    <span className="text-caption text-warning-700">{t('automations.nobody')}</span>
                )}
            </Card>

            <Card
                title={t('automations.alerts.title')}
                hint={t('automations.alerts.hint')}
                on={!!alerts.on}
                onToggle={(on) => set('alerts', { on })}
            >
                <span className="text-caption font-medium text-neutral-600">
                    {t('automations.alerts.which')}
                </span>
                {ALERT_KINDS.map((k) => (
                    <Check
                        key={k}
                        label={t(`automations.alerts.kind.${k}`)}
                        checked={kinds.includes(k)}
                        onChange={(v) =>
                            set('alerts', {
                                kinds: v
                                    ? [...kinds.filter((x) => x !== k), k]
                                    : kinds.filter((x) => x !== k),
                            })
                        }
                    />
                ))}
                <span className="text-caption font-medium text-neutral-600">
                    {t('automations.sendTo')}
                </span>
                <Check
                    label={t('automations.contacts')}
                    checked={!!alerts.contacts}
                    onChange={(v) => set('alerts', { contacts: v })}
                />
                <Check
                    label={t('automations.admins')}
                    checked={!!alerts.admins}
                    onChange={(v) => set('alerts', { admins: v })}
                />
                <Check
                    label={t('automations.alerts.counsellor')}
                    checked={!!alerts.counsellor}
                    onChange={(v) => set('alerts', { counsellor: v })}
                />
                {noOne(alerts.contacts, alerts.admins, alerts.counsellor) && (
                    <span className="text-caption text-warning-700">{t('automations.nobody')}</span>
                )}
            </Card>

            <Card
                title={t('automations.demo.title')}
                hint={t('automations.demo.hint')}
                on={!!demo.on}
                onToggle={(on) => set('demoReminders', { on })}
            >
                <span className="text-caption font-medium text-neutral-600">
                    {t('automations.demo.remind')}
                </span>
                <label className="flex items-center gap-2">
                    <input
                        type="radio"
                        name="demo-notify"
                        checked={(demo.notify ?? 'HOST') === 'HOST'}
                        onChange={() => set('demoReminders', { notify: 'HOST' })}
                    />
                    <span className="text-body text-neutral-700">{t('automations.demo.host')}</span>
                </label>
                <label className="flex items-center gap-2">
                    <input
                        type="radio"
                        name="demo-notify"
                        checked={demo.notify === 'COUNSELLOR'}
                        onChange={() => set('demoReminders', { notify: 'COUNSELLOR' })}
                    />
                    <span className="text-body text-neutral-700">
                        {t('automations.demo.counsellor')}
                    </span>
                </label>
                <label className="flex items-center gap-2">
                    <span className="text-body text-neutral-700">
                        {t('automations.demo.escalate')}
                    </span>
                    <select
                        value={demo.escalateDays ?? 3}
                        onChange={(e) =>
                            set('demoReminders', { escalateDays: Number(e.target.value) })
                        }
                        className="h-8 rounded-md border border-neutral-300 bg-white px-2 text-body"
                    >
                        <option value={0}>{t('automations.demo.never')}</option>
                        {[1, 2, 3, 5, 7].map((d) => (
                            <option key={d} value={d}>
                                {t('automations.demo.days', { count: d })}
                            </option>
                        ))}
                    </select>
                </label>
                {(demo.escalateDays ?? 3) > 0 && (
                    <>
                        <Check
                            label={t('automations.contacts')}
                            checked={!!demo.escalateContacts}
                            onChange={(v) => set('demoReminders', { escalateContacts: v })}
                        />
                        <Check
                            label={t('automations.admins')}
                            checked={!!demo.escalateAdmins}
                            onChange={(v) => set('demoReminders', { escalateAdmins: v })}
                        />
                    </>
                )}
            </Card>

            <Card
                title={t('automations.reassign.title')}
                hint={t('automations.reassign.hint')}
                on={!!value.reassign?.on}
                onToggle={(on) => set('reassign', { on })}
            />

            <Card
                title={t('automations.sweep.title')}
                hint={t('automations.sweep.hint')}
                on={!!value.sweep?.on}
                onToggle={(on) => set('sweep', { on })}
            />
        </div>
    );
}
