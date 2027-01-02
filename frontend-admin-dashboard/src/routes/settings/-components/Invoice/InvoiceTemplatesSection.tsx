import React, { useEffect, useState } from 'react';
import { useNavigate } from '@tanstack/react-router';
import { useMutation, useQuery, useQueryClient } from '@tanstack/react-query';
import { useTranslation } from 'react-i18next';
import type { TFunction } from 'i18next';
import {
    CircleNotch,
    Plus,
    Trash,
    PencilSimple,
    Eye,
    FileText,
    EnvelopeSimple,
    CaretLeft,
    CaretRight,
    Star,
    Receipt,
} from '@phosphor-icons/react';
import { AiMark } from '@/components/design-system/ai-mark';
import { MyButton } from '@/components/design-system/button';
import { Button } from '@/components/ui/button';
import { Badge } from '@/components/ui/badge';
import { Card, CardContent, CardDescription, CardHeader, CardTitle } from '@/components/ui/card';
import { Table, TableBody, TableCell, TableHead, TableHeader, TableRow } from '@/components/ui/table';
import {
    Dialog,
    DialogContent,
    DialogDescription,
    DialogFooter,
    DialogHeader,
    DialogTitle,
} from '@/components/ui/dialog';
import { MessageTemplate } from '@/types/message-template-types';
import {
    getMessageTemplatesByType,
    getMessageTemplate,
    deleteMessageTemplate,
    createMessageTemplate,
} from '@/services/message-template-service';
import { TemplatePreview } from '@/components/templates/shared/TemplatePreview';
import { toast } from 'sonner';
import { extractVariables, toPreviewHtml } from '@/components/templates/html/html-template-utils';
import {
    fetchBuiltInInvoiceTemplate,
    fetchDefaultInvoiceTemplateIds,
    setDefaultInvoiceTemplate,
} from './invoice-settings-service';
import { actionName } from '@/lib/action-names';
import { formatDate as formatDateLocale } from '@/lib/formatters';

/** Separate from the settings form's ['invoice-settings'] query so refreshing it never resets unsaved form edits. */
const DEFAULT_TEMPLATES_QUERY_KEY = ['invoice-default-template-ids'];

interface InvoiceTemplatesSectionProps {
    /** DB template type: INVOICE = PDF layout, INVOICE_EMAIL = email body. */
    type: 'INVOICE' | 'INVOICE_EMAIL';
}

const buildTypeMeta = (
    t: TFunction
): Record<InvoiceTemplatesSectionProps['type'], { title: string; description: string; icon: typeof FileText }> => ({
    INVOICE: {
        title: t('types.invoice.title'),
        description: t('types.invoice.description'),
        icon: FileText,
    },
    INVOICE_EMAIL: {
        title: t('types.invoiceEmail.title'),
        description: t('types.invoiceEmail.description'),
        icon: EnvelopeSimple,
    },
});

const PAGE_SIZE = 5;

export const InvoiceTemplatesSection: React.FC<InvoiceTemplatesSectionProps> = ({ type }) => {
    const { t } = useTranslation('settingsInvoiceTemplates');
    const navigate = useNavigate();
    const meta = buildTypeMeta(t)[type];
    const Icon = meta.icon;

    const [allTemplates, setAllTemplates] = useState<MessageTemplate[]>([]);
    const [isLoading, setIsLoading] = useState(false);
    const [page, setPage] = useState(0);

    const [showPreview, setShowPreview] = useState(false);
    const [previewTemplate, setPreviewTemplate] = useState<MessageTemplate | null>(null);
    const [deleteId, setDeleteId] = useState<string | null>(null);
    const [isDeleting, setIsDeleting] = useState(false);
    const [isGenerating, setIsGenerating] = useState(false);
    const [isGeneratingGst, setIsGeneratingGst] = useState(false);
    const [isBuiltInBusy, setIsBuiltInBusy] = useState(false);
    // Shown in a sandboxed iframe: the layout's own <style> (body, *, @page rules) would
    // otherwise apply to the whole admin page while the preview is open.
    const [builtInPreviewHtml, setBuiltInPreviewHtml] = useState<string | null>(null);

    const queryClient = useQueryClient();
    const { data: defaultIds } = useQuery({
        queryKey: DEFAULT_TEMPLATES_QUERY_KEY,
        queryFn: fetchDefaultInvoiceTemplateIds,
    });
    const { mutate: makeDefault, isPending: isSettingDefault } = useMutation({
        mutationFn: (templateId: string) => setDefaultInvoiceTemplate(type, templateId),
        onSuccess: () => {
            toast.success(t('toasts.defaultSet'));
            queryClient.invalidateQueries({ queryKey: DEFAULT_TEMPLATES_QUERY_KEY });
        },
        onError: () => toast.error(t('toasts.defaultSetFailed')),
    });

    const loadTemplates = async () => {
        setIsLoading(true);
        try {
            // Type-filtered endpoint so this list only ever shows `type` templates
            // (the paginated all-templates endpoint ignores the type filter).
            const list = await getMessageTemplatesByType(type);
            setAllTemplates(list);
            setPage(0);
        } catch (error) {
            console.error(`Error loading ${type} templates:`, error);
            toast.error(t('toasts.loadFailed'));
        } finally {
            setIsLoading(false);
        }
    };

    useEffect(() => {
        loadTemplates();
        // eslint-disable-next-line react-hooks/exhaustive-deps
    }, [type]);

    const totalElements = allTemplates.length;
    const totalPages = Math.max(1, Math.ceil(totalElements / PAGE_SIZE));
    const templates = allTemplates.slice(page * PAGE_SIZE, page * PAGE_SIZE + PAGE_SIZE);

    // Mirrors the backend (InvoiceDefaultTemplatePicker): the chosen default while it
    // still exists, otherwise the newest template — the list arrives newest first.
    const storedDefaultId = defaultIds?.[type] ?? null;
    const inUseId =
        storedDefaultId &&
        allTemplates.some((tpl) => tpl.id === storedDefaultId && !!tpl.content?.trim())
            ? storedDefaultId
            : allTemplates[0]?.id;

    const handleCreate = () => {
        navigate({ to: '/templates/create', search: { type } });
    };

    // Sparkle: generate a ready-made sample template (MJML + HTML, saved exactly like
    // the easy-email editor does) with all invoice variables pre-placed, then open it.
    const handleGenerateSample = async () => {
        setIsGenerating(true);
        try {
            const { buildSampleInvoiceTemplate } = await import('./sample-invoice-templates');
            const sample = buildSampleInvoiceTemplate(type);
            const created = await createMessageTemplate({
                name: sample.name,
                type,
                subject: sample.subject,
                content: sample.content,
                variables: sample.variables,
                templateType: type,
                mjml: sample.mjml,
                previewText: sample.previewText,
            });
            toast.success(t('toasts.sampleCreated'));
            navigate({ to: '/templates/edit/$templateId', params: { templateId: created.id } });
        } catch (error) {
            console.error(`Error generating sample ${type} template:`, error);
            toast.error(t('toasts.generateSampleFailed'));
        } finally {
            setIsGenerating(false);
        }
    };

    // With no INVOICE template of its own the institute prints the built-in layout. It lives in
    // the backend, not in the templates list, so it is shown here and can be saved as an
    // editable copy (identical, so invoices look the same until the copy is changed).
    const handlePreviewBuiltIn = async () => {
        setIsBuiltInBusy(true);
        try {
            const html = await fetchBuiltInInvoiceTemplate();
            if (!html.trim()) throw new Error('Built-in invoice layout is empty');
            setBuiltInPreviewHtml(toPreviewHtml(html));
        } catch (error) {
            console.error('Error loading built-in invoice layout:', error);
            toast.error(t('builtIn.loadFailed'));
        } finally {
            setIsBuiltInBusy(false);
        }
    };

    // A ready-made GST tax invoice: plain HTML (opens in the HTML template editor), every value
    // a placeholder filled from this institute's data and invoice settings.
    const handleCreateGstLayout = async () => {
        setIsGeneratingGst(true);
        try {
            const { GST_TAX_INVOICE_LAYOUT_HTML } = await import('./gst-tax-invoice-layout');
            const created = await createMessageTemplate({
                name: t('gstLayout.name'),
                type: 'INVOICE',
                subject: 'Invoice {{invoice_number}}',
                content: GST_TAX_INVOICE_LAYOUT_HTML,
                variables: extractVariables(GST_TAX_INVOICE_LAYOUT_HTML),
                templateType: 'INVOICE',
            });
            toast.success(t('toasts.gstInvoiceCreated'));
            navigate({ to: '/templates/edit/$templateId', params: { templateId: created.id } });
        } catch (error) {
            console.error('Error creating GST tax invoice layout:', error);
            toast.error(t('toasts.generateSampleFailed'));
        } finally {
            setIsGeneratingGst(false);
        }
    };

    const handleCustomizeBuiltIn = async () => {
        setIsBuiltInBusy(true);
        try {
            const html = await fetchBuiltInInvoiceTemplate();
            if (!html.trim()) throw new Error('Built-in invoice layout is empty');
            const created = await createMessageTemplate({
                name: t('builtIn.copyName'),
                type: 'INVOICE',
                subject: 'Invoice {{invoice_number}}',
                content: html,
                variables: extractVariables(html),
                templateType: 'INVOICE',
            });
            toast.success(t('builtIn.customized'));
            navigate({ to: '/templates/edit/$templateId', params: { templateId: created.id } });
        } catch (error) {
            console.error('Error copying built-in invoice layout:', error);
            toast.error(t('builtIn.loadFailed'));
        } finally {
            setIsBuiltInBusy(false);
        }
    };

    const handleEdit = (template: MessageTemplate) => {
        navigate({ to: '/templates/edit/$templateId', params: { templateId: template.id } });
    };

    const handlePreview = async (template: MessageTemplate) => {
        try {
            const full = await getMessageTemplate(template.id);
            setPreviewTemplate(full);
        } catch (error) {
            console.error('Error loading template:', error);
            setPreviewTemplate(template);
        }
        setShowPreview(true);
    };

    const handleDelete = async (templateId: string) => {
        setIsDeleting(true);
        try {
            await deleteMessageTemplate(templateId);
            toast.success(t('toasts.deleteSuccess'));
            setDeleteId(null);
            await loadTemplates();
        } catch (error) {
            console.error('Error deleting template:', error);
            toast.error(t('toasts.deleteFailed'));
        } finally {
            setIsDeleting(false);
        }
    };

    const goToPage = (next: number) => {
        if (next >= 0 && next < totalPages) {
            setPage(next);
        }
    };

    const formatDate = (dateString: string) =>
        formatDateLocale(dateString, {
            year: 'numeric',
            month: 'short',
            day: 'numeric',
        });

    return (
        <Card>
            <CardHeader>
                <div className="flex flex-col gap-3 sm:flex-row sm:items-center sm:justify-between">
                    <div className="space-y-1">
                        <CardTitle className="flex items-center gap-2 text-base">
                            {meta.title}
                        </CardTitle>
                        <CardDescription>{meta.description}</CardDescription>
                    </div>
                    <div className="flex items-center gap-2">
                        <Button
                            variant="outline"
                            size="sm"
                            onClick={handleGenerateSample}
                            disabled={isGenerating}
                            title={t('actions.generateSampleTitle')}
                        >
                            {isGenerating ? (
                                <CircleNotch className="size-4 animate-spin" />
                            ) : (
                                <AiMark className="size-4 text-neutral-500" />
                            )}
                            {isGenerating ? t('actions.generating') : t('actions.generateSample')}
                        </Button>
                        {type === 'INVOICE' && (
                            <Button
                                variant="outline"
                                size="sm"
                                onClick={handleCreateGstLayout}
                                disabled={isGeneratingGst}
                                title={t('actions.generateGstInvoiceTitle')}
                            >
                                {isGeneratingGst ? (
                                    <CircleNotch className="size-4 animate-spin" />
                                ) : (
                                    <Receipt className="size-4" />
                                )}
                                {isGeneratingGst ? t('actions.generating') : t('actions.generateGstInvoice')}
                            </Button>
                        )}
                        <MyButton buttonType="primary" scale="medium" onClick={handleCreate}>
                            <Plus className="size-4" />
                            {t('actions.createTemplate')}
                        </MyButton>
                    </div>
                </div>
            </CardHeader>
            <CardContent>
                {isLoading ? (
                    <div className="flex items-center justify-center py-8">
                        <CircleNotch className="size-5 animate-spin" />
                        <span className="ms-2 text-sm">{t('loading')}</span>
                    </div>
                ) : templates.length === 0 && type === 'INVOICE' ? (
                    <div className="flex flex-col gap-3 rounded-lg border p-4 sm:flex-row sm:items-center sm:justify-between">
                        <div className="space-y-1">
                            <div className="flex flex-wrap items-center gap-2">
                                <span className="text-subtitle font-semibold">{t('builtIn.name')}</span>
                                <Badge variant="secondary" title={t('table.defaultBadgeTitle')}>
                                    {t('table.defaultBadge')}
                                </Badge>
                            </div>
                            <p className="text-caption text-muted-foreground">{t('builtIn.description')}</p>
                        </div>
                        <div className="flex shrink-0 items-center gap-2">
                            <Button
                                variant="outline"
                                size="sm"
                                onClick={handlePreviewBuiltIn}
                                disabled={isBuiltInBusy}
                            >
                                <Eye className="size-4" />
                                {t('table.actions.preview')}
                            </Button>
                            <MyButton
                                buttonType="primary"
                                scale="medium"
                                onClick={handleCustomizeBuiltIn}
                                disable={isBuiltInBusy}
                            >
                                {isBuiltInBusy ? (
                                    <CircleNotch className="size-4 animate-spin" />
                                ) : (
                                    <PencilSimple className="size-4" />
                                )}
                                {t('builtIn.customize')}
                            </MyButton>
                        </div>
                    </div>
                ) : templates.length === 0 ? (
                    <div className="text-center px-4 py-8 text-body text-neutral-600">
                        <Icon className="mx-auto mb-3 size-8 text-muted-foreground" />
                        <p className="mb-3 text-sm text-muted-foreground">
                            {type === 'INVOICE'
                                ? t('emptyState.messagePdf')
                                : t('emptyState.messageEmail')}
                        </p>
                        <MyButton buttonType="secondary" scale="medium" onClick={handleCreate}>
                            <Plus className="size-4" />
                            {t('emptyState.createFirst')}
                        </MyButton>
                    </div>
                ) : (
                    <div className="overflow-x-auto rounded-xl border border-neutral-200">
                        <Table className="min-w-96">
                            <TableHeader>
                                <TableRow>
                                    <TableHead className="text-xs sm:text-sm">{t('table.columns.name')}</TableHead>
                                    <TableHead className="hidden text-xs sm:table-cell sm:text-sm">
                                        {t('table.columns.subject')}
                                    </TableHead>
                                    <TableHead className="hidden text-xs md:table-cell sm:text-sm">
                                        {t('table.columns.created')}
                                    </TableHead>
                                    <TableHead className="text-end text-xs sm:text-sm">
                                        {t('table.columns.actions')}
                                    </TableHead>
                                </TableRow>
                            </TableHeader>
                            <TableBody>
                                {templates.map((template) => (
                                    <TableRow key={template.id}>
                                        <TableCell className="font-medium text-xs sm:text-sm">
                                            <div className="flex flex-wrap items-center gap-2">
                                                <span>{template.name}</span>
                                                {template.id === inUseId && (
                                                    <Badge
                                                        variant="secondary"
                                                        title={t('table.defaultBadgeTitle')}
                                                    >
                                                        {t('table.defaultBadge')}
                                                    </Badge>
                                                )}
                                            </div>
                                        </TableCell>
                                        <TableCell className="hidden sm:table-cell">
                                            <div className="max-w-xs truncate text-xs sm:text-sm text-muted-foreground">
                                                {template.subject || (
                                                    <span className="italic">{t('table.noSubject')}</span>
                                                )}
                                            </div>
                                        </TableCell>
                                        <TableCell className="hidden text-xs md:table-cell sm:text-sm">
                                            {formatDate(template.createdAt)}
                                        </TableCell>
                                        <TableCell className="text-right">
                                            <div className="flex items-center justify-end gap-1">
                                                {template.id !== inUseId && (
                                                    <Button
                                                        variant="ghost"
                                                        size="sm"
                                                        onClick={() => makeDefault(template.id)}
                                                        disabled={isSettingDefault}
                                                        className="p-1 sm:p-2"
                                                        title={t('table.actions.setDefault')}
                                                    >
                                                        <Star className="size-4" />
                                                    </Button>
                                                )}
                                                <Button
                                                    variant="ghost"
                                                    size="sm"
                                                    onClick={() => handlePreview(template)}
                                                    className="p-1 sm:p-2"
                                                    title={t('table.actions.preview')}
                                                >
                                                    <Eye className="size-4" />
                                                </Button>
                                                <Button
                                                    variant="ghost"
                                                    size="sm"
                                                    onClick={() => handleEdit(template)}
                                                    className="p-1 sm:p-2"
                                                    title={t('table.actions.edit')}
                                                >
                                                    <PencilSimple className="size-4" />
                                                </Button>
                                                <Button
                                                    variant="ghost"
                                                    size="sm"
                                                    onClick={() => setDeleteId(template.id)}
                                                    className="p-1 text-destructive hover:text-destructive sm:p-2"
                                                    title={t('table.actions.delete')}
                                                >
                                                    <Trash className="size-4" />
                                                </Button>
                                            </div>
                                        </TableCell>
                                    </TableRow>
                                ))}
                            </TableBody>
                        </Table>
                    </div>
                )}

                {!isLoading && totalPages > 1 && (
                    <div className="mt-4 flex items-center justify-between">
                        <span className="text-xs text-muted-foreground">
                            {t('pagination.templateCount', { count: totalElements })}
                        </span>
                        <div className="flex items-center gap-2">
                            <Button title={actionName('previous')}
                                variant="outline"
                                size="sm"
                                className="h-8 w-8 p-0"
                                disabled={page === 0}
                                onClick={() => goToPage(page - 1)}
                            >
                                <CaretLeft className="size-4" />
                            </Button>
                            <span className="text-xs">
                                {t('pagination.pageOf', { page: page + 1, total: totalPages })}
                            </span>
                            <Button title={actionName('next')}
                                variant="outline"
                                size="sm"
                                className="h-8 w-8 p-0"
                                disabled={page >= totalPages - 1}
                                onClick={() => goToPage(page + 1)}
                            >
                                <CaretRight className="size-4" />
                            </Button>
                        </div>
                    </div>
                )}
            </CardContent>

            {showPreview && previewTemplate && (
                <TemplatePreview
                    template={previewTemplate}
                    isOpen={showPreview}
                    onClose={() => {
                        setShowPreview(false);
                        setPreviewTemplate(null);
                    }}
                />
            )}

            <Dialog
                open={builtInPreviewHtml !== null}
                onOpenChange={(open) => !open && setBuiltInPreviewHtml(null)}
            >
                <DialogContent className="flex h-dialog-tall w-dialog-xl flex-col">
                    <DialogHeader>
                        <DialogTitle>{t('builtIn.name')}</DialogTitle>
                        <DialogDescription>{t('builtIn.description')}</DialogDescription>
                    </DialogHeader>
                    <iframe
                        title={t('builtIn.name')}
                        srcDoc={builtInPreviewHtml ?? ''}
                        sandbox=""
                        className="w-full flex-1 rounded-md border bg-white"
                    />
                </DialogContent>
            </Dialog>

            <Dialog open={!!deleteId} onOpenChange={(open) => !open && setDeleteId(null)}>
                <DialogContent className="max-w-md">
                    <DialogHeader>
                        <DialogTitle>{t('deleteDialog.title')}</DialogTitle>
                        <DialogDescription>{t('deleteDialog.description')}</DialogDescription>
                    </DialogHeader>
                    <DialogFooter>
                        <Button
                            variant="outline"
                            onClick={() => setDeleteId(null)}
                            disabled={isDeleting}
                        >
                            {t('deleteDialog.cancel')}
                        </Button>
                        <Button
                            variant="destructive"
                            onClick={() => deleteId && handleDelete(deleteId)}
                            disabled={isDeleting}
                        >
                            {isDeleting ? (
                                <>
                                    <CircleNotch className="me-2 size-4 animate-spin" />
                                    {t('deleteDialog.deleting')}
                                </>
                            ) : (
                                t('deleteDialog.delete')
                            )}
                        </Button>
                    </DialogFooter>
                </DialogContent>
            </Dialog>
        </Card>
    );
};

export default InvoiceTemplatesSection;
