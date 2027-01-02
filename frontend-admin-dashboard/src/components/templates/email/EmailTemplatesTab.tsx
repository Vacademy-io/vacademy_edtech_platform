import React, { useState, useEffect, useRef } from 'react';
import { Alert, AlertDescription } from '@/components/ui/alert';
import { CircleNotch, Eye, PencilSimple, Plus, Trash } from '@phosphor-icons/react';
import { MyButton } from '@/components/design-system/button';
import { Button } from '@/components/ui/button';
import { Dialog, DialogContent, DialogDescription, DialogFooter, DialogHeader, DialogTitle } from '@/components/ui/dialog';
import { Table, TableBody, TableCell, TableHead, TableHeader, TableRow } from '@/components/ui/table';
import { Select, SelectContent, SelectItem, SelectTrigger, SelectValue } from '@/components/ui/select';
import { MessageTemplate, CreateTemplateRequest } from '@/types/message-template-types';
import {
    createMessageTemplate,
    getMessageTemplates,
    getMessageTemplate,
    updateMessageTemplate,
    deleteMessageTemplate,
} from '@/services/message-template-service';
import { templateCacheService } from '@/services/template-cache-service';
import { TemplatePreview } from '../shared/TemplatePreview';
import { TEMPLATE_TYPE_CONFIG, STATUS_CONFIG, TEMPLATE_TYPE_KEYWORDS, DATE_FORMAT_OPTIONS } from '../shared/constants';
import { toast } from 'sonner';
import { useNavigate } from '@tanstack/react-router';
import { EmptyState } from '@/components/design-system/empty-state';
import { MyPagination } from '@/components/design-system/pagination';
import { StatusPill } from '@/components/design-system/status-chips';
import { SearchField } from '@/components/design-system/search-field';
import { formatDate as formatDateLocale } from '@/lib/formatters';

export const EmailTemplatesTab: React.FC = () => {
    const navigate = useNavigate();
    const [templates, setTemplates] = useState<MessageTemplate[]>([]);
    const [isLoading, setIsLoading] = useState(false);
    const [searchQuery, setSearchQuery] = useState('');
    const [debouncedSearchQuery, setDebouncedSearchQuery] = useState('');
    const [showPreview, setShowPreview] = useState(false);
    const [previewTemplate, setPreviewTemplate] = useState<MessageTemplate | null>(null);
    const [isDeleting, setIsDeleting] = useState(false);
    const [deleteTemplateId, setDeleteTemplateId] = useState<string | null>(null);
    const [showDeleteDialog, setShowDeleteDialog] = useState(false);
    
    // Pagination state
    const [currentPage, setCurrentPage] = useState(0);
    const [pageSize, setPageSize] = useState(10);
    const [totalElements, setTotalElements] = useState(0);
    const [totalPages, setTotalPages] = useState(1);

    // Load templates with pagination + server-side search
    const loadTemplates = async (page: number = currentPage, size: number = pageSize, search: string = debouncedSearchQuery) => {
        setIsLoading(true);
        try {
            const response = await getMessageTemplates('EMAIL', page, size, search);
            setTemplates(response.templates);
            setTotalElements(response.total);
            setTotalPages(response.totalPages || 1);
            setCurrentPage(response.page);
        } catch (error) {
            console.error('Error loading templates:', error);
            toast.error('Failed to load templates. Please try again.');
        } finally {
            setIsLoading(false);
        }
    };

    // Debounce the search input before hitting the server
    useEffect(() => {
        const timer = setTimeout(() => setDebouncedSearchQuery(searchQuery.trim()), 300);
        return () => clearTimeout(timer);
    }, [searchQuery]);

    // Reload when page or page size changes (skips the initial mount, handled by the search-query effect below)
    const didMountRef = useRef(false);
    useEffect(() => {
        if (!didMountRef.current) {
            didMountRef.current = true;
            return;
        }
        loadTemplates(currentPage, pageSize, debouncedSearchQuery);
        // eslint-disable-next-line react-hooks/exhaustive-deps
    }, [currentPage, pageSize]);

    // Reset to first page and reload whenever the search query changes (also covers the initial load)
    useEffect(() => {
        if (currentPage === 0) {
            loadTemplates(0, pageSize, debouncedSearchQuery);
        } else {
            setCurrentPage(0);
        }
        // eslint-disable-next-line react-hooks/exhaustive-deps
    }, [debouncedSearchQuery]);

    const handleCreateTemplate = () => {
        navigate({ to: '/templates/create' });
    };

    const handleEditTemplate = (template: MessageTemplate) => {
        navigate({ to: '/templates/edit/$templateId', params: { templateId: template.id } });
    };

    const handlePreviewTemplate = async (template: MessageTemplate) => {
        try {
            // Fetch full template content from API
            const fullTemplate = await getMessageTemplate(template.id);
            setPreviewTemplate(fullTemplate);
            setShowPreview(true);
        } catch (error) {
            console.error('Error loading template:', error);
            toast.error('Failed to load template content. Showing cached version.');
            // Fallback to cached template if API fails
            setPreviewTemplate(template);
            setShowPreview(true);
        }
    };


    const handleDeleteTemplate = async (templateId: string) => {
        setIsDeleting(true);
        try {
            await deleteMessageTemplate(templateId);
            templateCacheService.clearCache('EMAIL');
            await loadTemplates(currentPage, pageSize);
            setShowDeleteDialog(false);
            setDeleteTemplateId(null);
            toast.success('Template deleted');
        } catch (error) {
            console.error('Error deleting template:', error);
            toast.error('Failed to delete template. Please try again.');
        } finally {
            setIsDeleting(false);
        }
    };

    const handlePageChange = (newPage: number) => {
        if (newPage >= 0 && newPage < totalPages) {
            setCurrentPage(newPage);
        }
    };

    const handlePageSizeChange = (newSize: number) => {
        setPageSize(newSize);
        setCurrentPage(0); // Reset to first page when changing page size
    };

    const confirmDelete = (templateId: string) => {
        setDeleteTemplateId(templateId);
        setShowDeleteDialog(true);
    };

    const getTemplateType = (template: MessageTemplate): keyof typeof TEMPLATE_TYPE_CONFIG => {
        // Use the templateType field if available, otherwise fall back to name-based detection
        if (template.templateType && template.templateType in TEMPLATE_TYPE_CONFIG) {
            return template.templateType as keyof typeof TEMPLATE_TYPE_CONFIG;
        }

        // Fallback to name-based detection for backward compatibility
        const name = template.name.toLowerCase();
        for (const [type, keywords] of Object.entries(TEMPLATE_TYPE_KEYWORDS)) {
            if (keywords.some(keyword => name.includes(keyword))) {
                return type as keyof typeof TEMPLATE_TYPE_CONFIG;
            }
        }
        return 'utility';
    };

    const getStatusColor = (status: string) => {
        return STATUS_CONFIG[status as keyof typeof STATUS_CONFIG]?.color || 'bg-gray-100 text-gray-800';
    };

    const formatDate = (dateString: string) => {
        return formatDateLocale(dateString, DATE_FORMAT_OPTIONS);
    };

    return (
        <div className="flex flex-col gap-4">
            <div className="flex flex-wrap items-center justify-between gap-3">
                <SearchField
                    value={searchQuery}
                    onChange={(e) => setSearchQuery(e.target.value)}
                    placeholder="Search email templates"
                    aria-label="Search email templates"
                />
                <MyButton buttonType="primary" onClick={handleCreateTemplate}>
                    <Plus className="size-4" />
                    New template
                </MyButton>
            </div>

            {/* Templates List */}
            {isLoading ? (
                <div className="flex items-center justify-center py-8">
                    <CircleNotch className="size-6 animate-spin" />
                    <span className="ml-2 text-sm">Loading templates...</span>
                </div>
            ) : templates.length === 0 ? (
                <EmptyState
                    title={searchQuery ? 'No template matches your search' : 'No email template yet'}
                    description={
                        searchQuery
                            ? 'Try fewer words, or a word from the subject.'
                            : 'Write one once and send it to as many people as you like.'
                    }
                />
            ) : (
                <div className="overflow-x-auto rounded-xl border border-neutral-200">
                    <Table className="w-full min-w-[600px]">
                        <TableHeader>
                            <TableRow>
                                <TableHead>Template Name</TableHead>
                                <TableHead className="hidden sm:table-cell">Subject</TableHead>
                                <TableHead>Type</TableHead>
                                <TableHead className="hidden md:table-cell">Status</TableHead>
                                <TableHead className="hidden lg:table-cell">Created</TableHead>
                                <TableHead className="text-end">
                                    <span className="sr-only">Actions</span>
                                </TableHead>
                            </TableRow>
                        </TableHeader>
                        <TableBody>
                            {templates.map((template) => {
                                const templateType = getTemplateType(template);
                                const typeConfig = TEMPLATE_TYPE_CONFIG[templateType];

                                return (
                                    <TableRow key={template.id}>
                                        <TableCell className="font-medium">
                                            <span className="break-words">{template.name}</span>
                                        </TableCell>
                                        <TableCell className="hidden sm:table-cell">
                                            <div className="max-w-xs truncate">
                                                {template.subject || 'No subject'}
                                            </div>
                                        </TableCell>
                                        <TableCell>
                                            {typeConfig.label}
                                        </TableCell>
                                        <TableCell className="hidden md:table-cell">
                                            <StatusPill tone="success">Active</StatusPill>
                                        </TableCell>
                                        <TableCell className="hidden lg:table-cell">
                                            {formatDate(template.createdAt)}
                                        </TableCell>
                                        <TableCell className="text-right">
                                            <div className="flex items-center justify-end gap-1 sm:gap-2">
                                                <Button
                                                    variant="ghost"
                                                    size="sm"
                                                    aria-label="Preview"
                                                    title="Preview"
                                                    onClick={() => handlePreviewTemplate(template)}
                                                    className="p-2"
                                                >
                                                    <Eye className="size-4" />
                                                </Button>
                                                <Button
                                                    variant="ghost"
                                                    size="sm"
                                                    aria-label="Edit"
                                                    title="Edit"
                                                    onClick={() => handleEditTemplate(template)}
                                                    className="p-2"
                                                >
                                                    <PencilSimple className="size-4" />
                                                </Button>
                                                <Button
                                                    variant="ghost"
                                                    size="sm"
                                                    aria-label="Delete"
                                                    title="Delete"
                                                    onClick={() => confirmDelete(template.id)}
                                                    className="text-destructive hover:text-destructive p-2"
                                                >
                                                    <Trash className="size-4" />
                                                </Button>
                                            </div>
                                        </TableCell>
                                    </TableRow>
                                );
                            })}
                        </TableBody>
                    </Table>
                </div>
            )}

            {!isLoading && templates.length > 0 && (
                <div className="flex flex-wrap items-center justify-between gap-3">
                    <label className="flex items-center gap-2 text-caption text-neutral-600">
                        Rows per page
                        <Select
                            value={pageSize.toString()}
                            onValueChange={(value) => handlePageSizeChange(Number(value))}
                        >
                            <SelectTrigger className="h-8 w-16">
                                <SelectValue />
                            </SelectTrigger>
                            <SelectContent>
                                {[10, 20, 50, 100].map((size) => (
                                    <SelectItem key={size} value={String(size)}>
                                        {size}
                                    </SelectItem>
                                ))}
                            </SelectContent>
                        </Select>
                    </label>
                    <MyPagination
                        currentPage={currentPage}
                        totalPages={totalPages}
                        totalElements={totalElements}
                        pageSize={pageSize}
                        onPageChange={handlePageChange}
                    />
                </div>
            )}

            {/* Template Preview Dialog */}
            {showPreview && previewTemplate && (
                <>
                    <TemplatePreview
                        template={previewTemplate}
                        isOpen={showPreview}
                        onClose={() => {
                            setShowPreview(false);
                            setPreviewTemplate(null);
                        }}
                    />
                </>
            )}

            {/* Delete Confirmation Dialog */}
            <Dialog open={showDeleteDialog} onOpenChange={setShowDeleteDialog}>
                <DialogContent className="max-w-md">
                    <DialogHeader>
                        <DialogTitle>Delete this template?</DialogTitle>
                        <DialogDescription>
                            You can&apos;t undo this.
                        </DialogDescription>
                    </DialogHeader>
                    <DialogFooter>
                        <Button
                            variant="outline"
                            onClick={() => setShowDeleteDialog(false)}
                            disabled={isDeleting}
                        >
                            Cancel
                        </Button>
                        <Button
                            variant="destructive"
                            onClick={() => deleteTemplateId && handleDeleteTemplate(deleteTemplateId)}
                            disabled={isDeleting}
                        >
                            {isDeleting ? (
                                <>
                                    <CircleNotch className="me-2 size-4 animate-spin" />
                                    Deleting...
                                </>
                            ) : (
                                'Delete'
                            )}
                        </Button>
                    </DialogFooter>
                </DialogContent>
            </Dialog>
        </div>
    );
};
