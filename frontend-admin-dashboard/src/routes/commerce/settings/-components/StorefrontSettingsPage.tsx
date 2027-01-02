import { useEffect, useState } from 'react';
import { Link } from '@tanstack/react-router';
import { useQuery, useQueryClient } from '@tanstack/react-query';
import { useTranslation } from 'react-i18next';
import { toast } from 'sonner';
import { Plus, Trash } from '@phosphor-icons/react';
import { MyButton } from '@/components/design-system/button';
import { RadioGroup, RadioGroupItem } from '@/components/ui/radio-group';
import { Skeleton } from '@/components/ui/skeleton';
import { getInstituteId } from '@/constants/helper';
import { COMMERCE_FEATURE } from '@/lib/commerce/commerce-access';
import { useCommerceAccess } from '@/lib/commerce/use-commerce-access';
import { SectionCard } from '@/routes/commerce/-components/CatalogueBits';
import { CommercePage } from '@/routes/commerce/-components/CommercePage';
import { CommerceErrorState } from '@/routes/commerce/-components/CommerceStates';
import { Field, OrderErrorAlert, OrderNotice, inputClass, useOrderErrorText } from '@/routes/commerce/orders/-components/order-ui';
import { type OrderError, readOrderError } from '@/routes/commerce/orders/-shared/order-errors';
import { mediaTagLabel } from '@/routes/commerce/products/-components/media-tags';
import { RedirectsPanel } from './RedirectsPanel';
import { settingsBackLink } from './settings-shared';
import {
    MAX_BLOCK_TITLE_LENGTH,
    MAX_CONTENT_BLOCKS,
    MAX_MEDIA_TAGS,
    type StorefrontForm,
    type StorefrontSettings,
    type StorefrontSite,
    TITLE_LOCALES,
    type TitleLocale,
    fetchStorefrontSettings,
    formOfStorefrontSettings,
    newTagProblem,
    presetProblems,
    storefrontChanges,
    storefrontSettingsKeys,
    storefrontUpdateBody,
    toMediaTag,
    toPresetCode,
    updateStorefrontSettings,
} from './storefront-settings-api';

const NS = 'commerceSettingsStorefront';

/**
 * Settings → Storefront: the site the store lives on (languages shown, edited
 * in Manage Pages), the photo tags with the lead tag, the content block
 * presets the product editor offers, and the old-site redirects.
 */
export function StorefrontSettingsPage() {
    const { t } = useTranslation('commerce');
    const { t: tsf } = useTranslation(NS);
    return (
        <CommercePage
            navId="commerce-settings"
            anyFeature={[COMMERCE_FEATURE.CATALOGUE]}
            title={t('settings.cards.storefront.title')}
            description={tsf('description')}
            backTo={settingsBackLink(t)}
        >
            <StorefrontSettingsContent />
        </CommercePage>
    );
}

/** The page body; mounted only once the gate lets the person in. */
export function StorefrontSettingsContent() {
    const access = useCommerceAccess();
    const errorText = useOrderErrorText();
    const enabled = access.isResolved && !!getInstituteId();
    const query = useQuery({
        queryKey: storefrontSettingsKeys.all(),
        queryFn: fetchStorefrontSettings,
        enabled,
        staleTime: 30 * 1000,
    });

    if (!enabled) return null;
    return (
        <div className="flex flex-col gap-4">
            {query.isLoading ? (
                <div className="flex flex-col gap-4" aria-busy="true">
                    <Skeleton className="h-24 w-full" />
                    <Skeleton className="h-64 w-full" />
                </div>
            ) : query.isError || !query.data ? (
                <CommerceErrorState message={errorText(readOrderError(query.error))} onRetry={() => void query.refetch()} />
            ) : (
                <>
                    <SitePanel site={query.data.site} />
                    <TagsAndBlocksForm
                        settings={query.data}
                        editable={access.isManager}
                        onReload={async () => (await query.refetch()).data}
                    />
                </>
            )}
            <RedirectsPanel editable={access.isManager} />
        </div>
    );
}

function SitePanel({ site }: { site: StorefrontSite | null }) {
    const { t: tsf } = useTranslation(NS);
    return (
        <SectionCard title={tsf('site.title')} description={tsf('site.description')}>
            {site ? (
                <div className="flex flex-col gap-3" data-testid="storefront-site">
                    <div className="grid gap-3 sm:grid-cols-2">
                        <Field label={tsf('site.baseLanguage')}>
                            <p className="text-body text-foreground">{site.base_locale ?? tsf('site.notSet')}</p>
                        </Field>
                        <Field label={tsf('site.languages')}>
                            <p className="text-body text-foreground">
                                {site.locales.length > 0 ? site.locales.join(', ') : tsf('site.notSet')}
                            </p>
                        </Field>
                    </div>
                    <div>
                        <Link
                            to={site.editor_path as never}
                            className="text-body font-medium text-primary-500 hover:underline"
                        >
                            {tsf('site.edit')}
                        </Link>
                    </div>
                </div>
            ) : (
                <p className="text-body text-muted-foreground" data-testid="storefront-no-site">
                    {tsf('site.none')}
                </p>
            )}
        </SectionCard>
    );
}

function TagsAndBlocksForm({
    settings,
    editable,
    onReload,
}: {
    settings: StorefrontSettings;
    editable: boolean;
    onReload: () => Promise<StorefrontSettings | undefined>;
}) {
    const { t } = useTranslation('commerce');
    const { t: tsf } = useTranslation(NS);
    const queryClient = useQueryClient();
    const [form, setForm] = useState<StorefrontForm>(() => formOfStorefrontSettings(settings));
    const [newTag, setNewTag] = useState('');
    const [tagProblem, setTagProblem] = useState<string | null>(null);
    const [tried, setTried] = useState(false);
    const [error, setError] = useState<OrderError | null>(null);
    const [conflict, setConflict] = useState<string | null>(null);

    useEffect(() => setForm(formOfStorefrontSettings(settings)), [settings]);

    const changes = storefrontChanges(settings, form);
    const changed = changes.tags || changes.blocks;
    const problems = presetProblems(form);
    const hasProblems = Object.keys(problems).length > 0;

    const addTag = () => {
        const tag = toMediaTag(newTag);
        const problem = newTagProblem(form, tag);
        if (problem) {
            setTagProblem(tsf(`errors.${problem}`, { max: MAX_MEDIA_TAGS }));
            return;
        }
        setTagProblem(null);
        setForm((current) => ({ ...current, media_tags: [...current.media_tags, tag] }));
        setNewTag('');
    };

    const removeTag = (tag: string) =>
        setForm((current) => ({
            ...current,
            media_tags: current.media_tags.filter((item) => item !== tag),
            lead_tag: current.lead_tag === tag ? null : current.lead_tag,
        }));

    const setBlock = (index: number, patch: { code?: string; lang?: TitleLocale; title?: string }) =>
        setForm((current) => ({
            ...current,
            content_blocks: current.content_blocks.map((block, i) =>
                i !== index
                    ? block
                    : {
                          code: patch.code ?? block.code,
                          title: patch.lang ? { ...block.title, [patch.lang]: patch.title ?? '' } : block.title,
                      }
            ),
        }));

    const save = async () => {
        setTried(true);
        setError(null);
        setConflict(null);
        if (hasProblems || !changed) return;
        try {
            const fresh = await updateStorefrontSettings(storefrontUpdateBody(settings, form));
            // The answer is the stored value: no refetch (it may read the replica).
            queryClient.setQueryData(storefrontSettingsKeys.all(), fresh);
            setTried(false);
            toast.success(tsf('saved'));
        } catch (failure) {
            const read = readOrderError(failure);
            if (read.status === 409) setConflict(read.message || tsf('conflict'));
            else setError(read);
        }
    };

    const reload = async () => {
        const fresh = await onReload();
        setConflict(null);
        setTried(false);
        if (fresh) setForm(formOfStorefrontSettings(fresh));
    };

    return (
        <SectionCard
            title={tsf('catalogue.title')}
            description={editable ? tsf('catalogue.description') : tsf('readOnly')}
            actions={
                editable ? (
                    <MyButton
                        type="button"
                        buttonType="primary"
                        scale="medium"
                        disable={!changed}
                        onAsyncClick={save}
                        loadingText={t('common.saving')}
                    >
                        {t('common.save')}
                    </MyButton>
                ) : undefined
            }
        >
            {conflict && (
                <OrderNotice
                    tone="warning"
                    action={
                        <MyButton type="button" buttonType="secondary" scale="small" onAsyncClick={reload}>
                            {tsf('reload')}
                        </MyButton>
                    }
                >
                    <p>{conflict}</p>
                </OrderNotice>
            )}
            <OrderErrorAlert error={error} />

            <div className="flex flex-col gap-3">
                <div className="flex flex-col gap-1">
                    <p className="text-body font-medium text-foreground">{tsf('tags.title')}</p>
                    <p className="text-caption text-muted-foreground">
                        {settings.media_tags_configured ? tsf('tags.hint') : tsf('tags.builtIn')}
                    </p>
                </div>
                <RadioGroup
                    value={form.lead_tag ?? ''}
                    disabled={!editable}
                    onValueChange={(value) => setForm((current) => ({ ...current, lead_tag: value || null }))}
                    className="flex flex-col gap-2"
                    aria-label={tsf('tags.lead')}
                >
                    {form.media_tags.map((tag) => (
                        <div
                            key={tag}
                            className="flex items-center justify-between gap-3 rounded-lg border border-border p-3"
                            data-testid={`tag-row-${tag}`}
                        >
                            <label htmlFor={`lead-${tag}`} className="flex cursor-pointer items-center gap-2">
                                <RadioGroupItem id={`lead-${tag}`} value={tag} />
                                <span className="font-mono text-caption text-foreground">{tag}</span>
                                <span className="text-caption text-muted-foreground">{mediaTagLabel(t, tag)}</span>
                                {form.lead_tag === tag && (
                                    <span className="rounded-md bg-neutral-100 px-2 text-caption text-neutral-700">
                                        {tsf('tags.leadBadge')}
                                    </span>
                                )}
                            </label>
                            {editable && (
                                <MyButton
                                    type="button"
                                    buttonType="text"
                                    scale="small"
                                    onClick={() => removeTag(tag)}
                                    aria-label={tsf('tags.remove', { tag })}
                                >
                                    <Trash size={14} />
                                </MyButton>
                            )}
                        </div>
                    ))}
                </RadioGroup>
                <p className="text-caption text-muted-foreground">{tsf('tags.leadHint')}</p>
                {editable && (
                    <div className="flex flex-wrap items-end gap-2">
                        <Field
                            label={tsf('tags.new')}
                            htmlFor="storefront-new-tag"
                            error={tagProblem}
                            className="flex-1 sm:max-w-xs"
                        >
                            <input
                                id="storefront-new-tag"
                                className={inputClass}
                                value={newTag}
                                placeholder={tsf('tags.newPlaceholder')}
                                onChange={(event) => setNewTag(toMediaTag(event.target.value))}
                            />
                        </Field>
                        <MyButton type="button" buttonType="secondary" scale="small" disable={!newTag} onClick={addTag}>
                            <Plus size={14} />
                            {tsf('tags.add')}
                        </MyButton>
                    </div>
                )}
                <p className="text-caption text-muted-foreground">{tsf('tags.inUseNote')}</p>
            </div>

            <div className="flex flex-col gap-3 border-t border-border pt-4">
                <div className="flex flex-col gap-1">
                    <p className="text-body font-medium text-foreground">{tsf('blocks.title')}</p>
                    <p className="text-caption text-muted-foreground">{tsf('blocks.hint')}</p>
                </div>
                {form.content_blocks.length === 0 && (
                    <p className="text-caption text-muted-foreground">{tsf('blocks.empty')}</p>
                )}
                {form.content_blocks.map((block, index) => {
                    const problem = tried ? problems[index] : undefined;
                    return (
                        <div
                            key={index}
                            className="flex flex-col gap-3 rounded-lg border border-border p-3 md:flex-row md:items-start"
                            data-testid={`preset-row-${index}`}
                        >
                            <Field
                                label={tsf('blocks.code')}
                                htmlFor={`preset-code-${index}`}
                                error={problem ? tsf(`errors.${problem}`, { max: MAX_BLOCK_TITLE_LENGTH }) : null}
                                className="md:flex-1"
                            >
                                <input
                                    id={`preset-code-${index}`}
                                    className={`${inputClass} font-mono`}
                                    value={block.code}
                                    disabled={!editable}
                                    onChange={(event) => setBlock(index, { code: toPresetCode(event.target.value) })}
                                />
                            </Field>
                            {TITLE_LOCALES.map((lang) => (
                                <Field
                                    key={lang}
                                    label={tsf(`blocks.titleIn.${lang}`)}
                                    htmlFor={`preset-${lang}-${index}`}
                                    className="md:flex-1"
                                >
                                    <input
                                        id={`preset-${lang}-${index}`}
                                        lang={lang}
                                        className={inputClass}
                                        value={block.title[lang]}
                                        maxLength={MAX_BLOCK_TITLE_LENGTH + 20}
                                        disabled={!editable}
                                        onChange={(event) => setBlock(index, { lang, title: event.target.value })}
                                    />
                                </Field>
                            ))}
                            {editable && (
                                <div className="flex items-end md:self-end">
                                    <MyButton
                                        type="button"
                                        buttonType="text"
                                        scale="small"
                                        aria-label={tsf('blocks.remove', { code: block.code })}
                                        onClick={() =>
                                            setForm((current) => ({
                                                ...current,
                                                content_blocks: current.content_blocks.filter((_, i) => i !== index),
                                            }))
                                        }
                                    >
                                        <Trash size={14} />
                                    </MyButton>
                                </div>
                            )}
                        </div>
                    );
                })}
                {editable && (
                    <div>
                        <MyButton
                            type="button"
                            buttonType="secondary"
                            scale="small"
                            disable={form.content_blocks.length >= MAX_CONTENT_BLOCKS}
                            onClick={() =>
                                setForm((current) => ({
                                    ...current,
                                    content_blocks: [...current.content_blocks, { code: '', title: { hi: '', en: '' } }],
                                }))
                            }
                        >
                            <Plus size={14} />
                            {tsf('blocks.add')}
                        </MyButton>
                    </div>
                )}
                <p className="text-caption text-muted-foreground">{tsf('blocks.removeNote')}</p>
            </div>
            {editable && <p className="text-caption text-muted-foreground">{tsf('appliesFromNow')}</p>}
        </SectionCard>
    );
}
