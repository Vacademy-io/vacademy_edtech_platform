import { Suspense, lazy } from 'react';
import { CircleNotch } from '@phosphor-icons/react';
import { useTranslation } from 'react-i18next';
import { cn } from '@/lib/utils';
import { ChoiceCard } from '@/components/design-system/choice-card';
import { Segmented } from '@/components/design-system/segmented';
import { Input } from '@/components/ui/input';
import { Label } from '@/components/ui/label';
import { Textarea } from '@/components/ui/textarea';
import type { MediumType, ModeType } from '@/services/announcement';
import { buildAnnouncementPresets } from '../../-utils/constants';
import { FieldError, FieldHint, SectionCard } from '../primitives';
import type { FieldErrors } from '../../-types';

const TipTapEditor = lazy(() =>
    import('@/components/tiptap/TipTapEditor').then((module) => ({ default: module.TipTapEditor }))
);

const TITLE_LIMIT = 100;
const PREVIEW_LIMIT = 150;

interface BasicInfoStepProps {
    title: string;
    onTitleChange: (value: string) => void;
    previewText: string;
    onPreviewTextChange: (value: string) => void;
    htmlContent: string;
    onHtmlContentChange: (value: string) => void;
    contentView: 'editor' | 'source';
    onContentViewChange: (view: 'editor' | 'source') => void;
    modes: ModeType[];
    mediums: MediumType[];
    onApplyPreset: (presetId: 'GENERAL' | 'PINNED') => void;
    errors: FieldErrors;
    showErrors: boolean;
}

export function BasicInfoStep({
    title,
    onTitleChange,
    previewText,
    onPreviewTextChange,
    htmlContent,
    onHtmlContentChange,
    contentView,
    onContentViewChange,
    modes,
    mediums,
    onApplyPreset,
    errors,
    showErrors,
}: BasicInfoStepProps) {
    const { t } = useTranslation('announcementCreateBasicInfoStep');
    const announcementPresets = buildAnnouncementPresets(t);
    const err = (key: string) => (showErrors ? errors[key] : undefined);

    return (
        <div className="space-y-6">
            <SectionCard title={t('typeSection.title')} description={t('typeSection.description')}>
                <div className="grid gap-3 sm:grid-cols-2">
                    {announcementPresets.map((preset) => {
                        const active =
                            preset.modes.every((mode) => modes.includes(mode)) &&
                            preset.mediums.every((medium) => mediums.includes(medium));
                        return (
                            <ChoiceCard
                                key={preset.id}
                                title={preset.label}
                                description={preset.description}
                                icon={preset.Icon}
                                selected={active}
                                multiple
                                onSelect={() => onApplyPreset(preset.id)}
                            />
                        );
                    })}
                </div>
            </SectionCard>

            <SectionCard
                title={t('messageSection.title')}
                description={t('messageSection.description')}
                invalid={Boolean(err('title') || err('content'))}
            >
                <div className="space-y-1">
                    <div className="flex items-center justify-between gap-2">
                        <Label className="text-caption font-semibold">
                            {t('titleLabel')}
                            <span className="ms-0.5 text-danger-600">*</span>
                        </Label>
                        <span
                            className={cn(
                                'text-caption tabular-nums',
                                title.length > TITLE_LIMIT
                                    ? 'text-warning-600'
                                    : 'text-muted-foreground'
                            )}
                        >
                            {title.length}/{TITLE_LIMIT}
                        </span>
                    </div>
                    <Input
                        value={title}
                        onChange={(e) => onTitleChange(e.target.value)}
                        placeholder={t('titlePlaceholder')}
                        className={cn(err('title') && 'border-danger-400')}
                    />
                    <FieldError message={err('title')} />
                </div>

                <div className="space-y-1">
                    <div className="flex items-center justify-between gap-2">
                        <Label className="text-caption font-semibold">
                            {t('previewTextLabel')}
                        </Label>
                        <span
                            className={cn(
                                'text-caption tabular-nums',
                                previewText.length > PREVIEW_LIMIT
                                    ? 'text-warning-600'
                                    : 'text-muted-foreground'
                            )}
                        >
                            {previewText.length}/{PREVIEW_LIMIT}
                        </span>
                    </div>
                    <Input
                        value={previewText}
                        onChange={(e) => onPreviewTextChange(e.target.value)}
                        placeholder={t('previewTextPlaceholder')}
                    />
                    <FieldHint>{t('previewTextHint')}</FieldHint>
                </div>

                <div className="space-y-2">
                    <div className="flex flex-wrap items-center justify-between gap-2">
                        <Label className="text-caption font-semibold">
                            {t('contentLabel')}
                            <span className="ms-0.5 text-danger-600">*</span>
                        </Label>
                        <Segmented
                            label={t('contentLabel')}
                            value={contentView}
                            onChange={onContentViewChange}
                            options={[
                                { value: 'editor', label: t('richTextTab') },
                                { value: 'source', label: t('htmlTab') },
                            ]}
                        />
                    </div>

                    {contentView === 'editor' ? (
                        <div
                            className={cn(
                                'overflow-hidden rounded-md border bg-card',
                                err('content') ? 'border-danger-400' : 'border-border'
                            )}
                        >
                            <Suspense
                                fallback={
                                    <div className="flex h-40 items-center justify-center bg-card">
                                        <CircleNotch className="size-5 animate-spin text-primary-500" />
                                    </div>
                                }
                            >
                                <TipTapEditor
                                    value={htmlContent}
                                    onChange={onHtmlContentChange}
                                    onBlur={() => {}}
                                    placeholder={t('editorPlaceholder')}
                                    minHeight={200}
                                    borderless
                                />
                            </Suspense>
                        </div>
                    ) : (
                        <Textarea
                            value={htmlContent}
                            onChange={(e) => onHtmlContentChange(e.target.value)}
                            placeholder={t('sourcePlaceholder')}
                            className={cn(
                                'min-h-52 font-mono text-caption',
                                err('content') && 'border-danger-400'
                            )}
                        />
                    )}
                    <FieldError message={err('content')} />
                </div>
            </SectionCard>
        </div>
    );
}
