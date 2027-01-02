import { sanitizeContentHtml } from '@/lib/sanitize-content-html';
import React, { useState, useEffect } from 'react';
import { useTranslation } from 'react-i18next';
import { MyDialog } from '@/components/design-system/dialog';
import { MyButton } from '@/components/design-system/button';
import { MessageTemplate } from '@/types/message-template-types';
import { getMessageTemplates, getMessageTemplate } from '@/services/message-template-service';
import { toast } from 'sonner';
import { v4 as uuidv4 } from 'uuid';
import { getInstituteId } from '@/constants/helper';
import {
    Plus,
    FileText,
    Eye,
    CircleNotch,
    Spinner,
    MagnifyingGlass,
    CaretLeft,
    CaretRight,
} from '@phosphor-icons/react';
import { useNavigate } from '@tanstack/react-router';
import { Select, SelectContent, SelectItem, SelectTrigger, SelectValue } from '@/components/ui/select';
import { EmptyState } from '@/components/design-system/empty-state';
import { Table, TableBody, TableCell, TableHead, TableHeader, TableRow } from '@/components/ui/table';
import { actionName } from '@/lib/action-names';
import { SearchField } from '@/components/design-system/search-field';

interface StudentEmailStatus {
    userId: string;
    name: string;
    email: string;
    status: 'pending' | 'sending' | 'sent' | 'failed';
    error?: string;
}

interface TemplateSelectionDialogProps {
    isOpen: boolean;
    onClose: () => void;
    onSelectTemplate: (template: MessageTemplate) => void;
    onCreateNew: () => void;
    studentEmailStatuses: StudentEmailStatus[];
    isBulkEmailSending: boolean;
    onSendEmail: (template: MessageTemplate) => Promise<void>;
}

export const TemplateSelectionDialog: React.FC<TemplateSelectionDialogProps> = ({
    isOpen,
    onClose,
    onSelectTemplate,
    onCreateNew,
    studentEmailStatuses,
    isBulkEmailSending,
    onSendEmail,
}) => {
    const { t } = useTranslation('manageStudentsTemplateSelectionDialog');
    const navigate = useNavigate();
    const [templates, setTemplates] = useState<MessageTemplate[]>([]);
    const [isLoadingTemplates, setIsLoadingTemplates] = useState(false);
    const [searchQuery, setSearchQuery] = useState('');
    const [filteredTemplates, setFilteredTemplates] = useState<MessageTemplate[]>([]);
    
    // Pagination state
    const [currentPage, setCurrentPage] = useState(0);
    const [pageSize, setPageSize] = useState(10);
    const [totalElements, setTotalElements] = useState(0);
    const [totalPages, setTotalPages] = useState(1);
    const [isLast, setIsLast] = useState(true);
    const [isFirst, setIsFirst] = useState(true);

    const loadTemplates = async (page: number = currentPage, size: number = pageSize) => {
        setIsLoadingTemplates(true);
        try {
            const response = await getMessageTemplates('EMAIL', page, size);
            setTemplates(response.templates);
            setFilteredTemplates(response.templates);
            setTotalElements(response.total);
            setTotalPages(response.totalPages || 1);
            setIsLast(response.isLast ?? true);
            setIsFirst(response.isFirst ?? true);
            setCurrentPage(response.page);
        } catch (error) {
            console.error('Error loading templates:', error);
            toast.error(t('errors.loadTemplatesFailed'));
        } finally {
            setIsLoadingTemplates(false);
        }
    };

    // Filter templates based on search query (client-side filtering on current page)
    useEffect(() => {
        if (!searchQuery.trim()) {
            setFilteredTemplates(templates);
        } else {
            const filtered = templates.filter((template) =>
                template.name.toLowerCase().includes(searchQuery.toLowerCase()) ||
                template.subject?.toLowerCase().includes(searchQuery.toLowerCase()) ||
                (template.content && template.content.toLowerCase().includes(searchQuery.toLowerCase()))
            );
            setFilteredTemplates(filtered);
        }
    }, [searchQuery, templates]);

    useEffect(() => {
        if (isOpen) {
            loadTemplates(0, pageSize);
        }
    }, [isOpen]);

    // Reload when page or page size changes
    useEffect(() => {
        if (isOpen) {
            loadTemplates(currentPage, pageSize);
        }
        // eslint-disable-next-line react-hooks/exhaustive-deps
    }, [currentPage, pageSize]);

    const handlePageChange = (newPage: number) => {
        if (newPage >= 0 && newPage < totalPages) {
            setCurrentPage(newPage);
        }
    };

    const handlePageSizeChange = (newSize: number) => {
        setPageSize(newSize);
        setCurrentPage(0); // Reset to first page when changing page size
    };

        const handleSelectTemplate = async (template: MessageTemplate) => {
            try {
                // Fetch full template content from API
                const fullTemplate = await getMessageTemplate(template.id);
                onSelectTemplate(fullTemplate);
                // Don't close immediately - let parent handle preview dialog
            } catch (error) {
                console.error('Error loading template:', error);
                toast.error(t('errors.loadTemplateContentFailed'));
                // Fallback to cached template if API fails
                onSelectTemplate(template);
            }
        };

    const handleSendEmail = async (template: MessageTemplate) => {
        try {
            await onSendEmail(template);
            onClose();
        } catch (error) {
            // Error is already handled by toast.error
        }
    };

    const handleCreateNew = () => {
        // Redirect to the create template route
        navigate({ to: '/templates/create' });
        onClose();
    };

    return (
        <MyDialog
            heading={t('dialog.heading')}
            open={isOpen}
            onOpenChange={onClose}
            dialogWidth="w-dialog-xl"
            footer={
                <div className="flex items-center justify-end">
                    <MyButton
                        buttonType="secondary"
                        scale="medium"
                        onClick={onClose}
                        disabled={isBulkEmailSending}
                    >
                        {t('dialog.cancel')}
                    </MyButton>
                </div>
            }
        >
            <div className="space-y-4">
                {/* Header with Search and Create New Button */}
                <div className="flex items-center justify-between gap-4">
                    <div className="flex-1 max-w-md">
                        <SearchField
                            value={searchQuery}
                            onChange={(e) => setSearchQuery(e.target.value)}
                            onClear={() => setSearchQuery('')}
                            placeholder={t('search.placeholder')}
                            fill
                        />
                    </div>
                    <MyButton
                        buttonType="primary"
                        scale="medium"
                        onClick={handleCreateNew}
                        disabled={isBulkEmailSending}
                    >
                        <Plus className="size-4" />
                        {t('actions.createNewTemplate')}
                    </MyButton>
                </div>

                {isLoadingTemplates ? (
                    <div className="flex items-center justify-center py-8">
                        <CircleNotch className="size-6 animate-spin text-primary-500" />
                        <span className="ms-2 text-sm text-neutral-600">{t('loading.templates')}</span>
                    </div>
                ) : filteredTemplates.length === 0 ? (
                    <EmptyState
                        compact
                        title={searchQuery ? t('empty.noSearchResults') : t('empty.noTemplates')}
                        description={t('empty.getStarted')}
                    />
                ) : (
                    <>
                        <div className="overflow-hidden rounded-xl border border-neutral-200">
                            <Table>
                                <TableHeader className="bg-neutral-50">
                                        <TableRow>
                                            <TableHead>{t('table.templateName')}</TableHead>
                                            <TableHead>{t('table.subject')}</TableHead>
                                            <TableHead>{t('table.contentPreview')}</TableHead>
                                        </TableRow>
                                </TableHeader>
                                <TableBody>
                                    {filteredTemplates.map((template) => (
                                        <TableRow
                                            key={template.id}
                                            className="cursor-pointer"
                                            onClick={() => handleSelectTemplate(template)}
                                        >
                                            <TableCell>
                                                <div className="flex items-center gap-2">
                                                    <FileText className="size-4 text-neutral-500" />
                                                    <span className="text-sm font-medium text-neutral-800">
                                                        {template.name}
                                                    </span>
                                                </div>
                                            </TableCell>
                                            <TableCell>
                                                <div className="text-sm text-neutral-700 max-w-xs truncate">
                                                    {template.subject || t('table.noSubject')}
                                                </div>
                                            </TableCell>
                                            <TableCell>
                                                <div
                                                    className="text-sm text-neutral-600 max-w-xs truncate"
                                                    dangerouslySetInnerHTML={{
                                                        __html: sanitizeContentHtml(template.content?.substring(0, 80) + (template.content?.length > 80 ? '...' : '') || t('table.noContent'))
                                                    }}
                                                />
                                            </TableCell>
                                        </TableRow>
                                    ))}
                                </TableBody>
                            </Table>
                        </div>

                        {/* Pagination Controls */}
                        {templates.length > 0 && (
                            <div className="flex flex-col sm:flex-row items-center justify-between gap-4 py-4 border-t border-neutral-200">
                                <div className="flex items-center gap-2 text-sm text-neutral-600">
                                    <span>
                                        {t('pagination.showingRange', {
                                            start: currentPage * pageSize + 1,
                                            end: Math.min((currentPage + 1) * pageSize, totalElements),
                                            total: totalElements,
                                        })}
                                    </span>
                                </div>
                                <div className="flex items-center gap-2">
                                    <div className="flex items-center gap-2">
                                        <span className="text-sm text-neutral-600">{t('pagination.rowsPerPage')}</span>
                                        <Select value={pageSize.toString()} onValueChange={(value) => handlePageSizeChange(Number(value))}>
                                            <SelectTrigger className="w-16 h-8">
                                                <SelectValue />
                                            </SelectTrigger>
                                            <SelectContent>
                                                <SelectItem value="10">10</SelectItem>
                                                <SelectItem value="20">20</SelectItem>
                                                <SelectItem value="50">50</SelectItem>
                                                <SelectItem value="100">100</SelectItem>
                                            </SelectContent>
                                        </Select>
                                    </div>
                                    <div className="flex items-center gap-1">
                                        <button title={actionName('previous')}
                                            onClick={() => handlePageChange(currentPage - 1)}
                                            disabled={isFirst || currentPage === 0}
                                            className="h-8 w-8 flex items-center justify-center rounded border border-neutral-300 disabled:opacity-50 disabled:cursor-not-allowed hover:bg-neutral-50"
                                        >
                                            <CaretLeft className="size-4" />
                                        </button>
                                        <div className="flex items-center gap-1 px-2">
                                            <span className="text-sm text-neutral-600">
                                                {t('pagination.pageOf', { current: currentPage + 1, total: totalPages })}
                                            </span>
                                        </div>
                                        <button title={actionName('next')}
                                            onClick={() => handlePageChange(currentPage + 1)}
                                            disabled={isLast || currentPage >= totalPages - 1}
                                            className="h-8 w-8 flex items-center justify-center rounded border border-neutral-300 disabled:opacity-50 disabled:cursor-not-allowed hover:bg-neutral-50"
                                        >
                                            <CaretRight className="size-4" />
                                        </button>
                                    </div>
                                </div>
                            </div>
                        )}
                    </>
                )}
            </div>
        </MyDialog>
    );
};
