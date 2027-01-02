import React, { useState, useEffect, useCallback } from 'react';
import { useTranslation } from 'react-i18next';
import {
    Dialog,
    DialogContent,
    DialogFooter,
    DialogHeader,
    DialogTitle,
} from '@/components/ui/dialog';
import { Button } from '@/components/ui/button';
import { Alert, AlertDescription } from '@/components/ui/alert';
import {
    Select,
    SelectContent,
    SelectItem,
    SelectTrigger,
    SelectValue,
} from '@/components/ui/select';
import { Label } from '@/components/ui/label';
import { CheckCircle, CircleNotch, Warning } from '@phosphor-icons/react';
import {
    MetaWhatsAppTemplate,
    WhatsAppTemplateMapping,
    CreateMappingRequest,
    VacademyDataField,
    PlaceholderMapping,
} from '@/types/message-template-types';
import { whatsappTemplateService } from '@/services/whatsapp-template-service';
import { codeWords } from '@/lib/code-words';

interface WhatsAppTemplateMappingModalProps {
    isOpen: boolean;
    onClose: () => void;
    template: MetaWhatsAppTemplate | null;
    onMappingSaved: (mapping: WhatsAppTemplateMapping) => void;
}

export const WhatsAppTemplateMappingModal: React.FC<WhatsAppTemplateMappingModalProps> = ({
    isOpen,
    onClose,
    template,
    onMappingSaved,
}) => {
    const { t } = useTranslation('settingsWhatsAppTemplateMapping');
    const [mappings, setMappings] = useState<PlaceholderMapping[]>([]);
    const [vacademyFields, setVacademyFields] = useState<VacademyDataField[]>([]);
    const [saving, setSaving] = useState(false);
    const [error, setError] = useState<string | null>(null);
    const [existingMapping, setExistingMapping] = useState<WhatsAppTemplateMapping | null>(null);
    const [selectedCategories, setSelectedCategories] = useState<Record<string, string>>({});

    const loadVacademyFields = useCallback(async () => {
        try {
            const fields = whatsappTemplateService.getVacademyDataFields();
            setVacademyFields(fields);
        } catch (err) {
            console.error('Error loading Vacademy fields:', err);
            setError(t('errors.loadFields'));
        }
    }, [t]);

    const loadExistingMapping = useCallback(async () => {
        if (!template) return;

        try {
            const mapping = await whatsappTemplateService.getTemplateMappings(template.id);
            setExistingMapping(mapping);
        } catch (err) {
            console.error('Error loading existing mapping:', err);
            // Don't show error for missing mapping - it's expected for new templates
        }
    }, [template]);

    const initializeMappings = useCallback(() => {
        if (!template) return;

        // Extract placeholders from template components
        const placeholders: string[] = [];
        template.components.forEach((component) => {
            if (component.type === 'BODY' && component.text) {
                // Find placeholders like {{1}}, {{name}}, {{student_name}}, {{custom_field}}, etc.
                // This regex matches any content inside {{}} brackets, not just numbers
                const matches = component.text.match(/\{\{([^}]+)\}\}/g);
                if (matches) {
                    matches.forEach((match) => {
                        const placeholder = match.replace(/[{}]/g, '');
                        if (!placeholders.includes(placeholder)) {
                            placeholders.push(placeholder);
                        }
                    });
                }
            }
        });

        // Initialize mappings
        const initialMappings: PlaceholderMapping[] = placeholders.map((placeholder) => {
            const existing = existingMapping?.mappings.find(
                (m) => m.metaPlaceholder === placeholder
            );
            return {
                metaPlaceholder: placeholder,
                vacademyField: existing?.vacademyField || '',
                fieldLabel: existing?.fieldLabel || '',
                dataType: existing?.dataType || 'text',
            };
        });

        setMappings(initialMappings);

        // Initialize selected categories for existing mappings
        const initialCategories: Record<string, string> = {};
        initialMappings.forEach((mapping) => {
            if (mapping.vacademyField) {
                const field = vacademyFields.find((f) => f.value === mapping.vacademyField);
                if (field) {
                    initialCategories[mapping.metaPlaceholder] = field.category;
                }
            }
        });
        setSelectedCategories(initialCategories);
    }, [template, existingMapping, vacademyFields]);

    useEffect(() => {
        if (isOpen && template) {
            loadVacademyFields();
            loadExistingMapping();
            initializeMappings();
        }
    }, [isOpen, template, loadVacademyFields, loadExistingMapping, initializeMappings]);

    const handleMappingChange = (placeholder: string, vacademyField: string) => {
        const field = vacademyFields.find((f) => f.value === vacademyField);
        setMappings((prev) =>
            prev.map((mapping) =>
                mapping.metaPlaceholder === placeholder
                    ? {
                          ...mapping,
                          vacademyField,
                          fieldLabel: field?.label || '',
                          dataType: field?.dataType || 'text',
                      }
                    : mapping
            )
        );
    };

    const handleCategoryChange = (placeholder: string, category: string) => {
        // Update selected category
        setSelectedCategories((prev) => ({
            ...prev,
            [placeholder]: category,
        }));

        // Reset the field when category changes
        setMappings((prev) =>
            prev.map((mapping) =>
                mapping.metaPlaceholder === placeholder
                    ? {
                          ...mapping,
                          vacademyField: '',
                          fieldLabel: '',
                          dataType: 'text',
                      }
                    : mapping
            )
        );
    };

    const handleSaveMapping = async () => {
        if (!template) return;

        setSaving(true);
        setError(null);

        try {
            const mappingData: CreateMappingRequest = {
                templateName: template.name,
                templateId: template.id,
                language: template.language,
                mappings: mappings.map((m) => ({
                    metaPlaceholder: m.metaPlaceholder,
                    vacademyField: m.vacademyField,
                })),
            };

            let savedMapping: WhatsAppTemplateMapping;
            if (existingMapping) {
                savedMapping = await whatsappTemplateService.updateTemplateMapping(
                    existingMapping.id,
                    mappingData
                );
            } else {
                savedMapping = await whatsappTemplateService.saveTemplateMapping(mappingData);
            }

            onMappingSaved(savedMapping);
            onClose();
        } catch (err) {
            console.error('Error saving mapping:', err);
            setError(t('errors.saveMapping'));
        } finally {
            setSaving(false);
        }
    };

    const getTemplatePreview = () => {
        if (!template) return '';

        const bodyComponent = template.components.find((c) => c.type === 'BODY');
        if (!bodyComponent?.text) return '';

        let preview = bodyComponent.text;
        mappings.forEach((mapping) => {
            if (mapping.vacademyField) {
                const field = vacademyFields.find((f) => f.value === mapping.vacademyField);
                const exampleValue = field ? `[${field.label}]` : `[${mapping.vacademyField}]`;
                preview = preview.replace(
                    new RegExp(`\\{\\{${mapping.metaPlaceholder}\\}\\}`, 'g'),
                    exampleValue
                );
            }
        });

        return preview;
    };

    const getFieldsByCategory = (category: string) => {
        return vacademyFields.filter((field) => field.category === category);
    };

    const getAvailableCategories = () => {
        const categories = new Set(vacademyFields.map((field) => field.category));
        return Array.from(categories);
    };

    const isMappingComplete = () => {
        return mappings.every((mapping) => mapping.vacademyField.trim() !== '');
    };

    if (!template) return null;

    const body = template.components.find((c) => c.type === 'BODY')?.text;
    const mappedCount = mappings.filter((mapping) => mapping.vacademyField).length;

    return (
        <Dialog open={isOpen} onOpenChange={onClose}>
            <DialogContent className="flex max-h-[90vh] w-[95vw] max-w-4xl flex-col gap-0 overflow-hidden p-0">
                <DialogHeader className="shrink-0 border-b border-neutral-200 px-5 py-4">
                    <DialogTitle>{t('header.title')}</DialogTitle>
                    <p className="truncate pe-6 text-caption text-neutral-600">{template.name}</p>
                </DialogHeader>

                <div className="min-h-0 flex-1 overflow-y-auto md:grid md:grid-cols-3 md:overflow-hidden">
                    <div className="space-y-6 p-5 md:col-span-2 md:overflow-y-auto">
                        {error && (
                            <Alert variant="destructive">
                                <Warning className="size-4" />
                                <AlertDescription>{error}</AlertDescription>
                            </Alert>
                        )}

                        <section>
                            <h3 className="text-body font-semibold text-neutral-900">
                                {t('header.templateBody')}
                            </h3>
                            <p className="mt-1 whitespace-pre-wrap text-body text-neutral-700">
                                {body || t('header.noBodyContent')}
                            </p>
                        </section>

                        <section>
                            <h3 className="text-body font-semibold text-neutral-900">
                                {t('mappings.sectionTitle')}
                            </h3>
                            <ul className="mt-2 divide-y divide-neutral-100 border-y border-neutral-100">
                                {mappings.map((mapping) => {
                                    const key = mapping.metaPlaceholder;
                                    const category = selectedCategories[key] || '';
                                    return (
                                        <li
                                            key={key}
                                            className="flex flex-col gap-3 py-3 sm:flex-row sm:items-end"
                                        >
                                            <span className="w-14 shrink-0 text-body font-semibold text-neutral-900 sm:pb-2">
                                                {`{{${key}}}`}
                                            </span>
                                            <div className="min-w-0 flex-1 space-y-1">
                                                <Label htmlFor={`category-${key}`}>
                                                    {t('mappings.dataCategory')}
                                                </Label>
                                                <Select
                                                    value={category}
                                                    onValueChange={(next) =>
                                                        handleCategoryChange(key, next)
                                                    }
                                                >
                                                    <SelectTrigger aria-label={t('mappings.dataCategory')} id={`category-${key}`}>
                                                        <SelectValue
                                                            placeholder={t(
                                                                'mappings.selectCategoryPlaceholder'
                                                            )}
                                                        />
                                                    </SelectTrigger>
                                                    <SelectContent>
                                                        {getAvailableCategories().map((option) => (
                                                            <SelectItem key={option} value={option}>
                                                                {codeWords(option)}
                                                            </SelectItem>
                                                        ))}
                                                    </SelectContent>
                                                </Select>
                                            </div>
                                            <div className="min-w-0 flex-1 space-y-1">
                                                <Label htmlFor={`field-${key}`}>
                                                    {t('mappings.field')}
                                                </Label>
                                                <Select
                                                    value={mapping.vacademyField}
                                                    onValueChange={(value) =>
                                                        handleMappingChange(key, value)
                                                    }
                                                    disabled={!category}
                                                >
                                                    <SelectTrigger aria-label={t('mappings.field')} id={`field-${key}`}>
                                                        <SelectValue
                                                            placeholder={t(
                                                                'mappings.selectFieldPlaceholder'
                                                            )}
                                                        />
                                                    </SelectTrigger>
                                                    <SelectContent>
                                                        {getFieldsByCategory(category).map((field) => (
                                                            <SelectItem
                                                                key={field.value}
                                                                value={field.value}
                                                            >
                                                                {field.label}
                                                                {field.description && (
                                                                    <span className="block text-caption text-neutral-600">
                                                                        {field.description}
                                                                    </span>
                                                                )}
                                                            </SelectItem>
                                                        ))}
                                                    </SelectContent>
                                                </Select>
                                            </div>
                                        </li>
                                    );
                                })}
                            </ul>
                        </section>
                    </div>

                    <aside className="space-y-6 border-t border-neutral-200 bg-neutral-50 p-5 md:overflow-y-auto md:border-s md:border-t-0">
                        <section>
                            <h3 className="text-body font-semibold text-neutral-900">
                                {t('preview.title')}
                            </h3>
                            <p className="mt-2 whitespace-pre-wrap rounded-lg rounded-ss-none border border-neutral-200 bg-white p-3 text-body text-neutral-800">
                                {isMappingComplete()
                                    ? getTemplatePreview()
                                    : body || t('preview.completeAllToSeePreview')}
                            </p>
                        </section>

                        <section>
                            <h3 className="flex items-baseline justify-between gap-3 text-body font-semibold text-neutral-900">
                                {t('completionStatus.title')}
                                <span className="font-normal tabular-nums text-neutral-600">
                                    {mappedCount} / {mappings.length}
                                </span>
                            </h3>
                            <ul className="mt-2 divide-y divide-neutral-200 text-caption">
                                {mappings.map((mapping) => (
                                    <li
                                        key={mapping.metaPlaceholder}
                                        className="flex items-center justify-between py-1.5 text-neutral-700"
                                    >
                                        {`{{${mapping.metaPlaceholder}}}`}
                                        <span
                                            className={
                                                mapping.vacademyField
                                                    ? 'text-success-700'
                                                    : 'text-neutral-600'
                                            }
                                        >
                                            {mapping.vacademyField
                                                ? t('completionStatus.mapped')
                                                : t('completionStatus.pending')}
                                        </span>
                                    </li>
                                ))}
                            </ul>
                            {isMappingComplete() && (
                                <p className="mt-3 flex items-center gap-1.5 text-caption font-medium text-success-700">
                                    <CheckCircle size={16} weight="fill" aria-hidden />
                                    {t('completionStatus.allComplete')}
                                </p>
                            )}
                        </section>
                    </aside>
                </div>

                <DialogFooter className="shrink-0 border-t border-neutral-200 px-5 py-3">
                    <Button type="button" variant="outline" onClick={onClose} disabled={saving}>
                        {t('footer.cancel')}
                    </Button>
                    <Button onClick={handleSaveMapping} disabled={saving || !isMappingComplete()}>
                        {saving && <CircleNotch size={16} className="animate-spin" aria-hidden />}
                        {saving ? t('footer.saving') : t('footer.saveMapping')}
                    </Button>
                </DialogFooter>
            </DialogContent>
        </Dialog>
    );
};
