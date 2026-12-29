/**
 * How this pool's counsellors hear about a lead assigned to them. The portal bell always rings;
 * email and WhatsApp are added here.
 */

import { useEffect, useMemo, useState } from 'react';
import { useQuery } from '@tanstack/react-query';
import { toast } from 'sonner';
import { Card, CardContent, CardDescription, CardHeader, CardTitle } from '@/components/ui/card';
import { Label } from '@/components/ui/label';
import { Switch } from '@/components/ui/switch';
import {
    Select,
    SelectContent,
    SelectItem,
    SelectTrigger,
    SelectValue,
} from '@/components/ui/select';
import { MyButton } from '@/components/design-system/button';
import { WhatsAppSenderLine } from '@/components/messaging/WhatsAppSenderLine';
import {
    TemplateSearchableSelect,
    toTemplateOptions,
} from '@/components/templates/TemplateSearchableSelect';
import { whatsappTemplateService } from '@/services/whatsapp-template-service';
import {
    useUpdatePool,
    type CounselorPoolDTO,
    type PoolNotificationSettings,
} from '@/services/counselor-pool';
import { MESSAGE_FIELDS, bodyTokens, guessField, isUsableTemplate } from './notification-template';

const OFF: PoolNotificationSettings = { email: false, whatsapp: false };

export default function NotificationsTab({ pool }: { pool: CounselorPoolDTO }) {
    const saved = pool.notifications ?? OFF;
    const [value, setValue] = useState<PoolNotificationSettings>(saved);
    useEffect(() => setValue(pool.notifications ?? OFF), [pool.notifications]);

    const { mutate: updatePool, isPending: saving } = useUpdatePool(pool.id);
    const {
        data: templates = [],
        isLoading,
        isError,
    } = useQuery({
        queryKey: ['pool-whatsapp-templates', pool.institute_id],
        queryFn: () => whatsappTemplateService.getMetaTemplates(),
        enabled: value.whatsapp,
        staleTime: 5 * 60 * 1000,
    });

    const usable = useMemo(() => templates.filter(isUsableTemplate), [templates]);
    const selected = usable.find((t) => t.name === value.whatsapp_template_name);
    const tokens = useMemo(() => bodyTokens(selected), [selected]);
    const variables = value.whatsapp_template_variables ?? {};
    const wording = selected?.components?.find((c) => c.type === 'BODY')?.text;

    // A saved template that is missing from the list (no longer approved, or the list failed to
    // load) can stay as it is, but WhatsApp cannot be switched on with it.
    const templateMissing =
        value.whatsapp && !!value.whatsapp_template_name && !isLoading && !selected;
    const whatsappReady =
        !value.whatsapp || (!!selected && tokens.every((token) => !!variables[token]));
    const whatsappUnchanged =
        value.whatsapp === saved.whatsapp &&
        value.whatsapp_template_name === saved.whatsapp_template_name &&
        value.whatsapp_template_variables === saved.whatsapp_template_variables &&
        (value.whatsapp_sender ?? '') === (saved.whatsapp_sender ?? '');
    const canSave = value !== saved && (whatsappReady || whatsappUnchanged);

    const patch = (change: Partial<PoolNotificationSettings>) =>
        setValue((current) => ({ ...current, ...change }));

    const chooseTemplate = (name: string) => {
        const template = usable.find((t) => t.name === name);
        const guessed: Record<string, string> = {};
        bodyTokens(template).forEach((token) => {
            const field = guessField(token);
            if (field) guessed[token] = field;
        });
        patch({
            whatsapp_template_name: name,
            whatsapp_template_language: template?.language,
            whatsapp_template_variables: guessed,
        });
    };

    const save = () =>
        updatePool(
            { notifications: value },
            {
                onSuccess: () => toast.success('Notification settings saved'),
                onError: () => toast.error('Could not save the notification settings'),
            }
        );

    return (
        <div className="space-y-6">
            <Card>
                <CardHeader>
                    <CardTitle>Tell counsellors about new leads</CardTitle>
                    <CardDescription>
                        Counsellors always get an alert in the portal. Choose what else they get
                        when a lead from this pool’s campaigns is assigned to them. Leads assigned
                        together are sent as one message.
                    </CardDescription>
                </CardHeader>
                <CardContent className="space-y-4">
                    <div className="flex items-start justify-between gap-4 rounded border border-neutral-200 p-3">
                        <div className="space-y-0.5">
                            <Label htmlFor="pool-notify-email">Email</Label>
                            <p className="text-xs text-muted-foreground">
                                The lead’s name, phone, email and campaign, sent to the counsellor’s
                                email address.
                            </p>
                        </div>
                        <Switch
                            id="pool-notify-email"
                            checked={value.email}
                            onCheckedChange={(email) => patch({ email })}
                        />
                    </div>

                    <div className="space-y-4 rounded border border-neutral-200 p-3">
                        <div className="flex items-start justify-between gap-4">
                            <div className="space-y-0.5">
                                <Label htmlFor="pool-notify-whatsapp">WhatsApp</Label>
                                <p className="text-xs text-muted-foreground">
                                    Sent to the counsellor’s mobile number, using one of your
                                    approved templates.
                                </p>
                            </div>
                            <Switch
                                id="pool-notify-whatsapp"
                                checked={value.whatsapp}
                                onCheckedChange={(whatsapp) => patch({ whatsapp })}
                            />
                        </div>

                        {value.whatsapp && (
                            <>
                                <WhatsAppSenderLine
                                    value={value.whatsapp_sender ?? ''}
                                    onChange={(sender) => patch({ whatsapp_sender: sender || null })}
                                />
                                <div className="space-y-2">
                                    <Label htmlFor="pool-whatsapp-template">Template</Label>
                                    <TemplateSearchableSelect
                                        id="pool-whatsapp-template"
                                        options={toTemplateOptions(usable)}
                                        value={value.whatsapp_template_name || undefined}
                                        onChange={chooseTemplate}
                                        loading={isLoading}
                                        placeholder="Select an approved template"
                                        emptyText={
                                            usable.length === 0
                                                ? 'No approved template can be used here.'
                                                : 'No templates match your search.'
                                        }
                                    />
                                    {isError && (
                                        <p className="text-xs text-danger-600">
                                            Your templates could not be loaded. Reload the page to
                                            try again.
                                        </p>
                                    )}
                                    {templateMissing && !isError && (
                                        <p className="text-xs text-warning-700">
                                            “{value.whatsapp_template_name}” is not among your
                                            approved templates. Choose another one.
                                        </p>
                                    )}
                                    <p className="text-xs text-muted-foreground">
                                        Templates with an image, video or document header, or a link
                                        that changes per message, are not listed.
                                    </p>
                                </div>

                                {wording && (
                                    <p className="whitespace-pre-wrap rounded bg-neutral-50 px-3 py-2 text-caption text-neutral-700">
                                        {wording}
                                    </p>
                                )}

                                {tokens.length > 0 && (
                                    <div className="space-y-2">
                                        <p className="text-sm font-medium">
                                            Fill in the template’s blanks
                                        </p>
                                        {tokens.map((token) => (
                                            <div key={token} className="flex items-center gap-3">
                                                <code className="w-40 shrink-0 truncate rounded bg-neutral-100 px-2 py-1 text-xs">
                                                    {`{{${token}}}`}
                                                </code>
                                                <Select
                                                    value={variables[token] ?? ''}
                                                    onValueChange={(field) =>
                                                        patch({
                                                            whatsapp_template_variables: {
                                                                ...variables,
                                                                [token]: field,
                                                            },
                                                        })
                                                    }
                                                >
                                                    <SelectTrigger
                                                        className="flex-1"
                                                        aria-label={`Value for ${token}`}
                                                    >
                                                        <SelectValue placeholder="Choose a value" />
                                                    </SelectTrigger>
                                                    <SelectContent>
                                                        {MESSAGE_FIELDS.map((f) => (
                                                            <SelectItem key={f.key} value={f.key}>
                                                                {f.label}
                                                            </SelectItem>
                                                        ))}
                                                    </SelectContent>
                                                </Select>
                                            </div>
                                        ))}
                                        <p className="text-xs text-muted-foreground">
                                            When several leads are assigned together, the lead’s
                                            name reads “12 leads” and the phone and email read “see
                                            the CRM”.
                                        </p>
                                    </div>
                                )}
                            </>
                        )}
                    </div>
                </CardContent>
            </Card>

            <div className="flex justify-end">
                <MyButton
                    buttonType="primary"
                    scale="medium"
                    onClick={save}
                    disable={saving || !canSave}
                >
                    {saving ? 'Saving…' : 'Save Changes'}
                </MyButton>
            </div>
        </div>
    );
}
