import React, { useState, useEffect } from 'react';
import { Alert, AlertDescription } from '@/components/ui/alert';
import { Warning, CheckCircle, ArrowsClockwise } from '@phosphor-icons/react';
import { MyButton } from '@/components/design-system/button';
import { Table, TableBody, TableCell, TableHead, TableHeader, TableRow } from '@/components/ui/table';
import {
    MetaWhatsAppTemplate,
    WhatsAppTemplateMapping
} from '@/types/message-template-types';
import { whatsappTemplateService } from '@/services/whatsapp-template-service';
import { WhatsAppTemplateMappingModal } from './WhatsAppTemplateMappingModal';
import { EmptyState } from '@/components/design-system/empty-state';
import { StatusPill, type StatusTone } from '@/components/design-system/status-chips';
import { codeToWords, formatDate as writeDate } from '@/lib/formatters';
import { cn } from '@/lib/utils';
import { Skeleton } from '@/components/ui/skeleton';

const STATUS_TONE: Record<string, StatusTone> = {
    APPROVED: 'success',
    PENDING: 'warning',
    REJECTED: 'danger',
    DISABLED: 'neutral',
};
import { SearchField } from '@/components/design-system/search-field';

export const WhatsAppTemplatesTab: React.FC = () => {
    const [templates, setTemplates] = useState<MetaWhatsAppTemplate[]>([]);
    const [filteredTemplates, setFilteredTemplates] = useState<MetaWhatsAppTemplate[]>([]);
    const [mappings, setMappings] = useState<WhatsAppTemplateMapping[]>([]);
    const [loading, setLoading] = useState(false);
    const [syncing, setSyncing] = useState(false);
    const [error, setError] = useState<string | null>(null);
    const [success, setSuccess] = useState<string | null>(null);
    const [searchQuery, setSearchQuery] = useState('');
    const [selectedTemplate, setSelectedTemplate] = useState<MetaWhatsAppTemplate | null>(null);
    const [showMappingModal, setShowMappingModal] = useState(false);
    const [lastSyncTime, setLastSyncTime] = useState<Date | null>(null);

    useEffect(() => {
        loadTemplates();
        loadMappings();
    }, []);

    useEffect(() => {
        // Filter templates based on search query
        if (searchQuery.trim() === '') {
            setFilteredTemplates(templates);
        } else {
            const filtered = templates.filter(template =>
                template.name.toLowerCase().includes(searchQuery.toLowerCase()) ||
                template.language.toLowerCase().includes(searchQuery.toLowerCase()) ||
                template.category.toLowerCase().includes(searchQuery.toLowerCase())
            );
            setFilteredTemplates(filtered);
        }
    }, [templates, searchQuery]);

    const loadTemplates = async () => {
        setLoading(true);
        setError(null);
        try {
            const metaTemplates = await whatsappTemplateService.getMetaTemplates();
            setTemplates(metaTemplates);
            setLastSyncTime(whatsappTemplateService.getLastSyncTime());
        } catch (err) {
            console.error('Error loading WhatsApp templates:', err);
            // Quote the reason the service gives us — "the Meta access token is expired" tells the
            // admin what to fix; "please try again" sends them round the same loop.
            setError(err instanceof Error ? err.message : 'Failed to load WhatsApp templates.');
        } finally {
            setLoading(false);
        }
    };

    const loadMappings = async () => {
        try {
            const templateMappings = await whatsappTemplateService.getAllMappings();
            setMappings(templateMappings);
        } catch (err) {
            console.error('Error loading template mappings:', err);
            // Don't show error for mappings - it's not critical for the main view
        }
    };

    const handleSyncTemplates = async () => {
        setSyncing(true);
        setError(null);
        try {
            const metaTemplates = await whatsappTemplateService.syncMetaTemplates();
            setTemplates(metaTemplates);
            setLastSyncTime(whatsappTemplateService.getLastSyncTime());
            setSuccess('WhatsApp templates synced successfully!');
        } catch (err) {
            console.error('Error syncing templates:', err);
            setError(err instanceof Error ? err.message : 'Failed to sync templates.');
        } finally {
            setSyncing(false);
        }
    };

    const handleMapDynamicValues = (template: MetaWhatsAppTemplate) => {
        setSelectedTemplate(template);
        setShowMappingModal(true);
    };

    const handleMappingSaved = (mapping: WhatsAppTemplateMapping) => {
        setMappings(prev => {
            const existingIndex = prev.findIndex(m => m.templateId === mapping.templateId);
            if (existingIndex >= 0) {
                const updated = [...prev];
                updated[existingIndex] = mapping;
                return updated;
            } else {
                return [...prev, mapping];
            }
        });
        setSuccess('Template mapping saved successfully!');
    };

    const handleCloseMappingModal = () => {
        setShowMappingModal(false);
        setSelectedTemplate(null);
    };

    const getTemplateMapping = (templateId: string) => {
        return mappings.find(m => m.templateId === templateId);
    };

    const getStatusBadge = (status: string) => (
        <StatusPill tone={STATUS_TONE[status] ?? 'neutral'}>{codeToWords(status)}</StatusPill>
    );

    const formatDate = (dateString: string) =>
        writeDate(dateString);

    // Clear success/error messages after timeout
    useEffect(() => {
        if (success) {
            const timer = setTimeout(() => setSuccess(null), 3000);
            return () => clearTimeout(timer);
        }
        return undefined;
    }, [success]);

    useEffect(() => {
        if (error) {
            const timer = setTimeout(() => setError(null), 5000);
            return () => clearTimeout(timer);
        }
        return undefined;
    }, [error]);

    const approvedTemplates = filteredTemplates.filter(t => t.status === 'APPROVED');

    return (
        <div className="flex flex-col gap-4">
            {/* Error Alert */}
            {error && (
                <Alert variant="destructive">
                    <Warning className="size-4" />
                    <AlertDescription>{error}</AlertDescription>
                </Alert>
            )}

            {/* Success Alert */}
            {success && (
                <Alert variant="default" className="border-success-200 bg-success-50 text-success-700">
                    <CheckCircle className="size-4" />
                    <AlertDescription>{success}</AlertDescription>
                </Alert>
            )}

            <div className="flex flex-wrap items-center justify-between gap-3">
                <SearchField
                    value={searchQuery}
                    onChange={(e) => setSearchQuery(e.target.value)}
                    placeholder="Search WhatsApp templates"
                    aria-label="Search WhatsApp templates"
                />
                <MyButton
                    buttonType="secondary"
                    onClick={handleSyncTemplates}
                    disable={syncing || loading}
                >
                    <ArrowsClockwise className={cn('size-4', syncing && 'animate-spin')} />
                    {syncing ? 'Fetching…' : 'Fetch from Meta'}
                </MyButton>
            </div>

            {loading ? (
                <div className="flex flex-col gap-2">
                    {[0, 1, 2, 3].map((i) => (
                        <Skeleton key={i} className="h-11 w-full" />
                    ))}
                </div>
            ) : approvedTemplates.length === 0 ? (
                <EmptyState
                    title="No approved WhatsApp template"
                    description="Templates are written and approved in Meta Business Manager. Once one is approved, press Fetch from Meta and it shows here."
                />
            ) : (
                <>
                    <p className="text-caption text-neutral-600">
                        {approvedTemplates.length === 1
                            ? '1 approved template'
                            : `${approvedTemplates.length} approved templates`}
                        . Choose what fills the blanks in each one.
                    </p>
                    <div className="overflow-x-auto rounded-xl border border-neutral-200">
                        <Table>
                            <TableHeader>
                                <TableRow>
                                    <TableHead>Template</TableHead>
                                    <TableHead className="hidden sm:table-cell">Language</TableHead>
                                    <TableHead>Kind</TableHead>
                                    <TableHead className="hidden md:table-cell">Status</TableHead>
                                    <TableHead className="hidden lg:table-cell">Blanks</TableHead>
                                    <TableHead className="hidden xl:table-cell">
                                        Last fetched
                                    </TableHead>
                                    <TableHead className="text-end">
                                        <span className="sr-only">Actions</span>
                                    </TableHead>
                                </TableRow>
                            </TableHeader>
                            <TableBody>
                                {approvedTemplates.map((template) => {
                                    const mapping = getTemplateMapping(template.id);
                                    return (
                                        <TableRow key={template.id}>
                                            <TableCell className="break-all font-medium text-neutral-900">
                                                {template.name}
                                            </TableCell>
                                            <TableCell className="hidden sm:table-cell">
                                                {template.language}
                                            </TableCell>
                                            <TableCell>{codeToWords(template.category)}</TableCell>
                                            <TableCell className="hidden md:table-cell">
                                                {getStatusBadge(template.status)}
                                            </TableCell>
                                            <TableCell className="hidden lg:table-cell">
                                                {mapping && mapping.mappings.length > 0 ? (
                                                    'Filled in'
                                                ) : (
                                                    <span className="text-neutral-500">Not yet</span>
                                                )}
                                            </TableCell>
                                            <TableCell className="hidden xl:table-cell">
                                                {lastSyncTime
                                                    ? formatDate(lastSyncTime.toISOString())
                                                    : 'Never'}
                                            </TableCell>
                                            <TableCell className="text-end">
                                                <MyButton
                                                    buttonType="secondary"
                                                    scale="small"
                                                    onClick={() => handleMapDynamicValues(template)}
                                                >
                                                    {mapping ? 'Edit blanks' : 'Fill blanks'}
                                                </MyButton>
                                            </TableCell>
                                        </TableRow>
                                    );
                                })}
                            </TableBody>
                        </Table>
                    </div>
                </>
            )}

            {/* Mapping Modal */}
            {selectedTemplate && (
                <WhatsAppTemplateMappingModal
                    isOpen={showMappingModal}
                    onClose={handleCloseMappingModal}
                    template={selectedTemplate}
                    onMappingSaved={handleMappingSaved}
                />
            )}
        </div>
    );
};
