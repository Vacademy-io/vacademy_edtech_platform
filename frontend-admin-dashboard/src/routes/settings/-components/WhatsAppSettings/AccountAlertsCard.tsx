import { useEffect, useMemo, useState } from 'react';
import { useQuery, useQueryClient } from '@tanstack/react-query';
import { useTranslation } from 'react-i18next';
import { toast } from 'sonner';
import { X } from '@phosphor-icons/react';
import authenticatedAxiosInstance from '@/lib/auth/axiosInstance';
import { BASE_URL } from '@/constants/urls';
import { getInstituteId } from '@/constants/helper';
import { Card, CardContent, CardDescription, CardHeader, CardTitle } from '@/components/ui/card';
import { Alert, AlertDescription } from '@/components/ui/alert';
import { Skeleton } from '@/components/ui/skeleton';
import { Switch } from '@/components/ui/switch';
import { MyButton } from '@/components/design-system/button';
import { MyInput } from '@/components/design-system/input';
import { MultiSelect } from '@/components/design-system/multi-select';
import { getAllRoles } from '@/routes/manage-custom-teams/-services/custom-team-services';
import { fetchInstituteDashboardUsers } from '@/routes/dashboard/-services/dashboard-services';
import { roleDisplayName } from '@/utils/roleUtils';

/**
 * Who is told (bell + email) when Meta rejects every WhatsApp message of the institute: a
 * payment problem, a restricted account or a broken number registration. Read by admin-core's
 * WhatsAppAccountAlertService; never saved means "on, every ADMIN". The wording of the alert
 * lives in the "WhatsApp Account Problem" email templates, not here.
 */
export const WHATSAPP_ACCOUNT_ALERT_SETTING_KEY = 'WHATSAPP_ACCOUNT_ALERT_SETTING';
const SETTING_BASE = `${BASE_URL}/admin-core-service/institute/setting/v1`;
const MAX_EXTRA_EMAILS = 20;
const EMAIL_PATTERN = /^[^\s@]+@[^\s@]+\.[^\s@]+$/;
const LEARNER_ROLE = 'STUDENT';

export interface AccountAlertSetting {
    enabled: boolean;
    recipient_roles: string[];
    recipient_user_ids: string[];
    recipient_emails: string[];
}

export function defaultAccountAlertSetting(): AccountAlertSetting {
    return {
        enabled: true,
        recipient_roles: ['ADMIN'],
        recipient_user_ids: [],
        recipient_emails: [],
    };
}

const stringList = (value: unknown): string[] =>
    Array.isArray(value)
        ? value.filter((v): v is string => typeof v === 'string' && v.trim() !== '')
        : [];

/** Never saved, or an odd shape: the same defaults the server uses. */
export function parseAccountAlertSetting(raw: unknown): AccountAlertSetting {
    const data = raw && typeof raw === 'object' ? (raw as { data?: unknown }).data : undefined;
    if (!data || typeof data !== 'object' || Array.isArray(data))
        return defaultAccountAlertSetting();
    const stored = data as Record<string, unknown>;
    return {
        enabled: stored.enabled !== false,
        recipient_roles:
            'recipient_roles' in stored ? stringList(stored.recipient_roles) : ['ADMIN'],
        recipient_user_ids: stringList(stored.recipient_user_ids),
        recipient_emails: stringList(stored.recipient_emails),
    };
}

interface RoleRow {
    id: string;
    name: string;
}

interface MemberRow {
    id: string;
    full_name?: string | null;
    email?: string | null;
}

export function AccountAlertsCard() {
    const { t } = useTranslation('settingsWhatsApp');
    const instituteId = getInstituteId() ?? '';
    const queryClient = useQueryClient();
    const settingQueryKey = ['whatsapp-account-alert-setting', instituteId];

    const settingQuery = useQuery({
        queryKey: settingQueryKey,
        enabled: !!instituteId,
        retry: false,
        queryFn: async () =>
            parseAccountAlertSetting(
                (
                    await authenticatedAxiosInstance.get<unknown>(`${SETTING_BASE}/get`, {
                        params: { instituteId, settingKey: WHATSAPP_ACCOUNT_ALERT_SETTING_KEY },
                    })
                ).data
            ),
    });

    const rolesQuery = useQuery({
        queryKey: ['institute-roles-for-whatsapp-account-alert', instituteId],
        enabled: !!instituteId,
        staleTime: 5 * 60 * 1000,
        queryFn: getAllRoles,
    });
    const staffRoles: RoleRow[] = useMemo(
        () =>
            Array.isArray(rolesQuery.data)
                ? (rolesQuery.data as RoleRow[]).filter((r) => r?.name && r.name !== LEARNER_ROLE)
                : [],
        [rolesQuery.data]
    );

    const membersQuery = useQuery({
        queryKey: ['institute-staff-for-whatsapp-account-alert', instituteId, staffRoles],
        enabled: !!instituteId && staffRoles.length > 0,
        staleTime: 5 * 60 * 1000,
        queryFn: () =>
            fetchInstituteDashboardUsers(
                instituteId,
                { roles: staffRoles, status: [{ id: '1', name: 'ACTIVE' }] },
                0,
                500
            ),
    });
    const members: MemberRow[] = useMemo(() => {
        const content = (membersQuery.data as { content?: MemberRow[] } | undefined)?.content;
        return Array.isArray(content) ? content : [];
    }, [membersQuery.data]);

    const [draft, setDraft] = useState<AccountAlertSetting>(defaultAccountAlertSetting());
    const [emailInput, setEmailInput] = useState('');
    const [emailError, setEmailError] = useState<string | null>(null);
    const [saving, setSaving] = useState(false);

    useEffect(() => {
        if (settingQuery.data) setDraft(settingQuery.data);
    }, [settingQuery.data]);

    const roleOptions = staffRoles.map((r) => ({ label: roleDisplayName(r.name), value: r.name }));
    const memberOptions = members.map((m) => ({
        label: m.full_name ? `${m.full_name}${m.email ? ` (${m.email})` : ''}` : m.email ?? m.id,
        value: m.id,
    }));

    const addEmail = () => {
        const email = emailInput.trim().toLowerCase();
        if (!EMAIL_PATTERN.test(email)) {
            setEmailError(t('accountAlerts.emails.invalid'));
            return;
        }
        if (draft.recipient_emails.includes(email)) {
            setEmailInput('');
            return;
        }
        if (draft.recipient_emails.length >= MAX_EXTRA_EMAILS) {
            setEmailError(t('accountAlerts.emails.limit', { count: MAX_EXTRA_EMAILS }));
            return;
        }
        setDraft((d) => ({ ...d, recipient_emails: [...d.recipient_emails, email] }));
        setEmailInput('');
        setEmailError(null);
    };

    const nobodySelected =
        draft.enabled &&
        draft.recipient_roles.length === 0 &&
        draft.recipient_user_ids.length === 0 &&
        draft.recipient_emails.length === 0;

    const save = async () => {
        setSaving(true);
        try {
            await authenticatedAxiosInstance.post(
                `${SETTING_BASE}/save-setting`,
                { setting_name: 'WhatsApp account alerts', setting_data: draft },
                { params: { instituteId, settingKey: WHATSAPP_ACCOUNT_ALERT_SETTING_KEY } }
            );
            await queryClient.invalidateQueries({ queryKey: settingQueryKey });
            toast.success(t('accountAlerts.saved'));
        } catch {
            toast.error(t('accountAlerts.saveError'));
        } finally {
            setSaving(false);
        }
    };

    return (
        <Card className="rounded-lg">
            <CardHeader>
                <div className="flex items-start justify-between gap-4">
                    <div>
                        <CardTitle className="text-base">{t('accountAlerts.title')}</CardTitle>
                        <CardDescription>{t('accountAlerts.description')}</CardDescription>
                    </div>
                    {settingQuery.isSuccess && (
                        <Switch
                            checked={draft.enabled}
                            onCheckedChange={(enabled) => setDraft((d) => ({ ...d, enabled }))}
                            aria-label={t('accountAlerts.enabledAria')}
                        />
                    )}
                </div>
            </CardHeader>
            <CardContent className="space-y-5">
                {settingQuery.isLoading && <Skeleton className="h-24 w-full" />}

                {settingQuery.isError && (
                    <Alert variant="destructive">
                        <AlertDescription className="flex items-center justify-between gap-3">
                            {t('accountAlerts.loadError')}
                            <MyButton
                                buttonType="secondary"
                                scale="small"
                                onClick={() => settingQuery.refetch()}
                            >
                                {t('accountAlerts.retry')}
                            </MyButton>
                        </AlertDescription>
                    </Alert>
                )}

                {settingQuery.isSuccess && !draft.enabled && (
                    <p className="text-sm text-muted-foreground">{t('accountAlerts.offHint')}</p>
                )}

                {settingQuery.isSuccess && draft.enabled && (
                    <>
                        <div className="space-y-1">
                            <p className="text-sm font-medium">{t('accountAlerts.roles.label')}</p>
                            <p className="text-xs text-muted-foreground">
                                {t('accountAlerts.roles.description')}
                            </p>
                            <MultiSelect
                                options={roleOptions}
                                selected={draft.recipient_roles}
                                onChange={(recipient_roles) =>
                                    setDraft((d) => ({ ...d, recipient_roles }))
                                }
                                placeholder={t('accountAlerts.roles.placeholder')}
                                disabled={rolesQuery.isLoading}
                                className="w-full sm:w-96"
                            />
                        </div>

                        <div className="space-y-1">
                            <p className="text-sm font-medium">
                                {t('accountAlerts.members.label')}
                            </p>
                            <p className="text-xs text-muted-foreground">
                                {t('accountAlerts.members.description')}
                            </p>
                            <MultiSelect
                                options={memberOptions}
                                selected={draft.recipient_user_ids}
                                onChange={(recipient_user_ids) =>
                                    setDraft((d) => ({ ...d, recipient_user_ids }))
                                }
                                placeholder={
                                    membersQuery.isLoading
                                        ? t('accountAlerts.members.loading')
                                        : t('accountAlerts.members.placeholder')
                                }
                                disabled={membersQuery.isLoading}
                                className="w-full sm:w-96"
                            />
                            {membersQuery.isError && (
                                <p className="text-xs text-danger-600">
                                    {t('accountAlerts.members.loadError')}
                                </p>
                            )}
                        </div>

                        <div className="space-y-1">
                            <p className="text-sm font-medium">{t('accountAlerts.emails.label')}</p>
                            <p className="text-xs text-muted-foreground">
                                {t('accountAlerts.emails.description')}
                            </p>
                            <div className="flex flex-col gap-2 sm:flex-row sm:items-start">
                                <MyInput
                                    inputType="email"
                                    input={emailInput}
                                    inputPlaceholder={t('accountAlerts.emails.placeholder')}
                                    onChangeFunction={(e) => {
                                        setEmailInput(e.target.value);
                                        setEmailError(null);
                                    }}
                                    onKeyDown={(e) => {
                                        if (e.key === 'Enter') {
                                            e.preventDefault();
                                            addEmail();
                                        }
                                    }}
                                    error={emailError}
                                    size="medium"
                                />
                                <MyButton buttonType="secondary" scale="medium" onClick={addEmail}>
                                    {t('accountAlerts.emails.add')}
                                </MyButton>
                            </div>
                            {draft.recipient_emails.length > 0 && (
                                <div className="flex flex-wrap gap-2 pt-1">
                                    {draft.recipient_emails.map((email) => (
                                        <span
                                            key={email}
                                            className="inline-flex items-center gap-1 rounded-full bg-primary-100 px-2.5 py-1 text-xs font-medium text-primary-600"
                                        >
                                            {email}
                                            <button
                                                type="button"
                                                aria-label={t('accountAlerts.emails.removeAria', {
                                                    email,
                                                })}
                                                onClick={() =>
                                                    setDraft((d) => ({
                                                        ...d,
                                                        recipient_emails: d.recipient_emails.filter(
                                                            (x) => x !== email
                                                        ),
                                                    }))
                                                }
                                                className="rounded-full p-0.5 hover:bg-primary-200"
                                            >
                                                <X className="size-3" />
                                            </button>
                                        </span>
                                    ))}
                                </div>
                            )}
                        </div>

                        {nobodySelected && (
                            <Alert>
                                <AlertDescription>
                                    {t('accountAlerts.nobodyWarning')}
                                </AlertDescription>
                            </Alert>
                        )}

                        <p className="text-xs text-muted-foreground">
                            {t('accountAlerts.templatesHint')}
                        </p>
                    </>
                )}

                {settingQuery.isSuccess && (
                    <div className="flex justify-end">
                        <MyButton
                            buttonType="primary"
                            scale="medium"
                            onClick={save}
                            disable={saving}
                        >
                            {saving ? t('accountAlerts.saving') : t('accountAlerts.save')}
                        </MyButton>
                    </div>
                )}
            </CardContent>
        </Card>
    );
}
