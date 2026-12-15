import { useState } from 'react';
import { CaretDown, Check, Layout } from '@phosphor-icons/react';
import { useTranslation } from 'react-i18next';
import { Card, CardContent, CardDescription, CardHeader, CardTitle } from '@/components/ui/card';
import { Collapsible, CollapsibleContent, CollapsibleTrigger } from '@/components/ui/collapsible';
import { Label } from '@/components/ui/label';
import { RadioGroup, RadioGroupItem } from '@/components/ui/radio-group';
import { Textarea } from '@/components/ui/textarea';
import { MyInput } from '@/components/design-system/input';
import { cn } from '@/lib/utils';
import {
    PUBLIC_PAGE_CSS_MAX,
    PUBLIC_PAGE_HTML_MAX,
    PUBLIC_PAGE_LABEL_KEYS,
    PUBLIC_PAGE_MODES,
    PUBLIC_PAGE_TEMPLATE_IDS,
    type PublicPageMode,
    type PublicPageSettings,
} from '@/services/live-session-settings';

interface Props {
    value: PublicPageSettings;
    onChange: (next: PublicPageSettings) => void;
}

/** What a pasted page can use; shown as a reference, never edited. */
const PLACEHOLDERS = [
    '{{session.title}}',
    '{{session.subject}}',
    '{{session.description_html}}',
    '{{session.date}}',
    '{{session.time}}',
    '{{session.timezone}}',
    '{{session.location}}',
    '{{session.entry}}',
    '{{session.cover}}',
    '{{session.thumbnail}}',
    '{{session.background}}',
    '{{institute.name}}',
    '{{institute.logo}}',
    '{{label.*}}',
];
const SLOTS = [
    '<div data-vacademy="registration-form"></div>',
    '<div data-vacademy="countdown"></div>',
];

/** Thumbnails ship with the admin app (public/live-page-templates/<id>.jpg). */
const thumbnailOf = (id: string) => `/live-page-templates/${id}.jpg`;

/** Which look the public registration page of a live class has: today's, a ready-made one, or the institute's own. */
export function PublicPageTemplateCard({ value, onChange }: Props) {
    const { t, i18n } = useTranslation('settingsLiveSession');
    const [wordingOpen, setWordingOpen] = useState(false);

    const patch = (change: Partial<PublicPageSettings>) => onChange({ ...value, ...change });
    const setLabel = (key: string, text: string) => {
        const labels = { ...(value.labels ?? {}) };
        if (text.trim() === '') delete labels[key];
        else labels[key] = text;
        onChange({ ...value, labels });
    };

    return (
        <Card className="border-neutral-200 shadow-none">
            <CardHeader className="flex-row items-start gap-3 space-y-0 p-5 pb-4">
                <div className="flex size-9 items-center justify-center rounded-md bg-primary-50 text-primary-500">
                    <Layout size={18} />
                </div>
                <div className="flex-1">
                    <CardTitle className="text-base">{t('publicPage.title')}</CardTitle>
                    <CardDescription>{t('publicPage.description')}</CardDescription>
                </div>
            </CardHeader>
            <CardContent className="flex flex-col gap-6 border-t border-neutral-100 p-5">
                <RadioGroup
                    value={value.mode}
                    onValueChange={(mode) => patch({ mode: mode as PublicPageMode })}
                    className="flex flex-col gap-3"
                    aria-label={t('publicPage.title')}
                >
                    {PUBLIC_PAGE_MODES.map((mode) => (
                        <div key={mode} className="flex items-start gap-3">
                            <RadioGroupItem
                                value={mode}
                                id={`public-page-mode-${mode}`}
                                className="mt-1"
                            />
                            <Label htmlFor={`public-page-mode-${mode}`} className="cursor-pointer">
                                <span className="text-subtitle text-neutral-700">
                                    {t(`publicPage.mode.${mode}.title`)}
                                </span>
                                <span className="mt-1 block text-caption font-normal text-neutral-500">
                                    {t(`publicPage.mode.${mode}.description`)}
                                </span>
                            </Label>
                        </div>
                    ))}
                </RadioGroup>

                {value.mode === 'builtin' && (
                    <fieldset className="flex flex-col gap-3">
                        <legend className="text-subtitle text-neutral-700">
                            {t('publicPage.builtin.legend')}
                        </legend>
                        <div className="grid grid-cols-1 gap-4 sm:grid-cols-2 xl:grid-cols-3">
                            {PUBLIC_PAGE_TEMPLATE_IDS.map((id) => {
                                const selected = value.templateId === id;
                                return (
                                    <label
                                        key={id}
                                        className={cn(
                                            'group relative flex cursor-pointer flex-col overflow-hidden rounded-lg border bg-white transition-colors',
                                            'hover:border-primary-300 has-[:focus-visible]:ring-2 has-[:focus-visible]:ring-primary-300',
                                            selected
                                                ? 'border-primary-500 ring-1 ring-primary-500'
                                                : 'border-neutral-200'
                                        )}
                                    >
                                        <input
                                            type="radio"
                                            name="public-page-template"
                                            value={id}
                                            checked={selected}
                                            onChange={() => patch({ templateId: id })}
                                            className="sr-only"
                                        />
                                        <img
                                            src={thumbnailOf(id)}
                                            alt={t('publicPage.builtin.thumbnailAlt', {
                                                name: t(`publicPage.templates.${id}.name`),
                                            })}
                                            loading="lazy"
                                            className="aspect-[13/8] w-full border-b border-neutral-100 object-cover object-top"
                                        />
                                        <span className="flex flex-col gap-1 p-3">
                                            <span className="text-subtitle text-neutral-700">
                                                {t(`publicPage.templates.${id}.name`)}
                                            </span>
                                            <span className="text-caption text-neutral-500">
                                                {t(`publicPage.templates.${id}.description`)}
                                            </span>
                                        </span>
                                        {selected && (
                                            <span className="absolute end-2 top-2 flex size-6 items-center justify-center rounded-full bg-primary-500 text-white">
                                                <Check size={14} weight="bold" />
                                                <span className="sr-only">
                                                    {t('publicPage.builtin.selected')}
                                                </span>
                                            </span>
                                        )}
                                    </label>
                                );
                            })}
                        </div>
                        {!value.templateId && (
                            <p className="text-caption text-warning-600">
                                {t('publicPage.builtin.pickOne')}
                            </p>
                        )}
                    </fieldset>
                )}

                {value.mode === 'custom' && (
                    <div className="flex flex-col gap-4">
                        <div className="rounded-md bg-neutral-50 p-3 text-caption text-neutral-600">
                            <p className="font-medium text-neutral-700">
                                {t('publicPage.custom.placeholdersTitle')}
                            </p>
                            <p className="mt-1 break-words font-mono">{PLACEHOLDERS.join('  ')}</p>
                            <p className="mt-2">{t('publicPage.custom.slotsHint')}</p>
                            <p className="mt-1 break-words font-mono">{SLOTS.join('  ')}</p>
                        </div>
                        <div className="flex flex-col gap-1">
                            <Label htmlFor="public-page-html" className="text-subtitle text-neutral-700">
                                {t('publicPage.custom.htmlLabel')}
                            </Label>
                            <Textarea
                                id="public-page-html"
                                value={value.customHtml ?? ''}
                                maxLength={PUBLIC_PAGE_HTML_MAX}
                                rows={10}
                                spellCheck={false}
                                className="font-mono text-caption"
                                onChange={(e) => patch({ customHtml: e.target.value })}
                            />
                        </div>
                        <div className="flex flex-col gap-1">
                            <Label htmlFor="public-page-css" className="text-subtitle text-neutral-700">
                                {t('publicPage.custom.cssLabel')}
                            </Label>
                            <Textarea
                                id="public-page-css"
                                value={value.customCss ?? ''}
                                maxLength={PUBLIC_PAGE_CSS_MAX}
                                rows={8}
                                spellCheck={false}
                                className="font-mono text-caption"
                                onChange={(e) => patch({ customCss: e.target.value })}
                            />
                            <p className="text-caption text-neutral-500">
                                {t('publicPage.custom.limits', {
                                    html: PUBLIC_PAGE_HTML_MAX.toLocaleString(i18n?.language),
                                    css: PUBLIC_PAGE_CSS_MAX.toLocaleString(i18n?.language),
                                })}
                            </p>
                        </div>
                    </div>
                )}

                {value.mode === 'site' && (
                    <div className="flex flex-col gap-4">
                        <div className="flex flex-wrap gap-4">
                            <MyInput
                                inputType="text"
                                label={t('publicPage.site.siteLabel')}
                                input={value.siteTag ?? ''}
                                inputPlaceholder={t('publicPage.site.sitePlaceholder')}
                                onChangeFunction={(e) => patch({ siteTag: e.target.value.trim() })}
                                size="large"
                            />
                            <MyInput
                                inputType="text"
                                label={t('publicPage.site.routeLabel')}
                                input={value.pageRoute ?? ''}
                                inputPlaceholder={t('publicPage.site.routePlaceholder')}
                                onChangeFunction={(e) => patch({ pageRoute: e.target.value.trim() })}
                                size="large"
                            />
                        </div>
                        <p className="text-caption text-neutral-500">{t('publicPage.site.note')}</p>
                    </div>
                )}

                {value.mode !== 'default' && (
                    <Collapsible open={wordingOpen} onOpenChange={setWordingOpen}>
                        <CollapsibleTrigger className="flex items-center gap-2 text-subtitle text-neutral-700">
                            <CaretDown
                                size={14}
                                className={cn('transition-transform', wordingOpen && 'rotate-180')}
                            />
                            {t('publicPage.wording.title')}
                        </CollapsibleTrigger>
                        <CollapsibleContent className="mt-3 flex flex-col gap-4">
                            <p className="text-caption text-neutral-500">
                                {t('publicPage.wording.description')}
                            </p>
                            <div className="grid grid-cols-1 gap-4 sm:grid-cols-2">
                                {PUBLIC_PAGE_LABEL_KEYS.map((key) => (
                                    <MyInput
                                        key={key}
                                        inputType="text"
                                        label={t(`publicPage.wording.keys.${key}`)}
                                        input={value.labels?.[key] ?? ''}
                                        inputPlaceholder={t(`publicPage.wording.defaults.${key}`)}
                                        onChangeFunction={(e) => setLabel(key, e.target.value)}
                                        size="large"
                                        className="sm:w-full"
                                    />
                                ))}
                            </div>
                        </CollapsibleContent>
                    </Collapsible>
                )}
            </CardContent>
        </Card>
    );
}
