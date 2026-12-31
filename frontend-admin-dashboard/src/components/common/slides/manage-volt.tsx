/* eslint-disable */
// @ts-nocheck
'use client';
import { useNavHeadingStore } from '@/stores/layout-container/useNavHeadingStore';
import React, { useEffect, useState, FormEvent, useRef } from 'react';
import { Button as ShadButton } from '@/components/ui/button';
import {
    PencilSimple,
    CircleNotch,
    Plus,
    Trash,
    ShareNetwork,
    Television,
    CloudArrowUp,
    Question,
    Clock,
    Trophy,
    Users,
    CaretDown,
} from '@phosphor-icons/react';
import { Input } from '@/components/ui/input';
import { useRouter } from '@tanstack/react-router';
import { useGetPresntation } from './hooks/useGetPresntation';
import { getInstituteId } from '@/constants/helper';
import {
    Dialog,
    DialogContent,
    DialogDescription,
    DialogFooter,
    DialogHeader,
    DialogTitle,
    DialogTrigger,
} from '@/components/ui/dialog';
import { Label } from '@/components/ui/label';
import { Textarea } from '@/components/ui/textarea';
import { getTokenDecodedData, getTokenFromCookie } from '@/lib/auth/sessionUtility';
import { TokenKey } from '@/constants/auth/tokens';
import authenticatedAxiosInstance from '@/lib/auth/axiosInstance';
import { toast } from 'sonner';
import { AI_SERVICE_BASE_URL, BASE_URL, EDIT_PRESENTATION } from '@/constants/urls';
import { useQueryClient } from '@tanstack/react-query';
import { MyButton } from '@/components/design-system/button';
import {
    DropdownMenu,
    DropdownMenuContent,
    DropdownMenuItem,
    DropdownMenuTrigger,
} from '@/components/ui/dropdown-menu';
import { useSlideStore } from '@/stores/Slides/useSlideStore';
import { createNewSlide } from './utils/util';
import { slideFromAiQuestion } from './utils/questionPayload';
// Registers the X-Presenter-Token header for session results opened from history.
import './utils/presenterAuth';
import { SlideTypeEnum } from './utils/types';
import { AiGeneratingLoader, aiSteps, pptSteps } from './AiGeneratingLoader';
import { PRODUCT_NAME } from '@/config/branding';
import { VoltFeaturesGrid } from '@/components/landing/VoltFeaturesGrid';
import { useFileUpload } from "@/hooks/use-file-upload";
import {
    Select,
    SelectContent,
    SelectItem,
    SelectTrigger,
    SelectValue,
} from '@/components/ui/select';
import { GET_AVAILABLE_AI_MODELS } from '@/constants/urls';

import type { PresentationData } from './types';
import { SessionLeaderboardModal } from './components/SessionLeaderboardModal';
import { PageHeader } from '@/components/design-system/page-header';
import { SearchField } from '@/components/design-system/search-field';
import { EmptyState } from '@/components/design-system/empty-state';
import { StatusPill } from '@/components/design-system/status-chips';
import { codeToWords, formatDate, formatDateTime } from '@/lib/formatters';

const BACKEND_URL = BASE_URL;
const IMPORT_PPT_API_URL = `${BACKEND_URL}/media-service/convert-presentations/import-ppt`;
const VOLT_FIRST_VISIT_KEY = 'volt-has-visited';

/**
 * A session still marked LIVE more than 24 h after it started was never ended (closed
 * tab, server restart): it is not really running, so it gets no pulsing LIVE dot.
 */
const STALE_LIVE_SESSION_MS = 24 * 60 * 60 * 1000;
const isRecentSession = (session: { started_at?: string; created_at?: string }) => {
    const startedAt = new Date(session.started_at || session.created_at || 0).getTime();
    return Number.isFinite(startedAt) && Date.now() - startedAt < STALE_LIVE_SESSION_MS;
};

export default function ManageVolt() {
    const router = useRouter();
    const { setNavHeading } = useNavHeadingStore();
    const queryClient = useQueryClient();

    const { data: fetchedPresentations, isLoading, refetch } = useGetPresntation();
    const [presentations, setPresentations] = useState<PresentationData[]>([]);
    const [searchQuery, setSearchQuery] = useState('');
    const { uploadFile, getPublicUrl, isUploading: isUploadingFile } = useFileUpload();

    const [isCreateModalOpen, setIsCreateModalOpen] = useState(false);
    const [newTitle, setNewTitle] = useState('');
    const [newDescription, setNewDescription] = useState('');
    const [isAiModalOpen, setIsAiModalOpen] = useState(false);
    const [aiTopic, setAiTopic] = useState('');
    const [aiLanguage, setAiLanguage] = useState('English');
    const [aiModel, setAiModel] = useState('');
    const [availableModels, setAvailableModels] = useState<string[]>([]);
    const [defaultModel, setDefaultModel] = useState('');
    const [isGenerating, setIsGenerating] = useState(false);

    const [isPptModalOpen, setIsPptModalOpen] = useState(false);
    const [pptFile, setPptFile] = useState<File | null>(null);
    const [isImporting, setIsImporting] = useState(false);
    const fileInputRef = useRef<HTMLInputElement>(null);
    const [isUploading, setIsUploading] = useState(false);
    const [isEditModalOpen, setIsEditModalOpen] = useState(false);
    const [editingPresentation, setEditingPresentation] = useState<PresentationData | null>(null);

    const [isDeleteDialogOpen, setIsDeleteDialogOpen] = useState(false);
    const [presentationToDelete, setPresentationToDelete] = useState<PresentationData | null>(null);
    const [isProcessingDelete, setIsProcessingDelete] = useState(false);
    const [isHelpModalOpen, setIsHelpModalOpen] = useState(false);

    // Session history
    const [isSessionHistoryOpen, setIsSessionHistoryOpen] = useState(false);
    const [sessionHistorySessions, setSessionHistorySessions] = useState<any[]>([]);
    const [isLoadingSessionHistory, setIsLoadingSessionHistory] = useState(false);
    const [historyPresentationTitle, setHistoryPresentationTitle] = useState('');
    const [historyPresentationId, setHistoryPresentationId] = useState('');
    const [leaderboardSessionId, setLeaderboardSessionId] = useState<string | null>(null);

    useEffect(() => {
        const hasVisited = localStorage.getItem(VOLT_FIRST_VISIT_KEY);
        if (!hasVisited) {
            setIsHelpModalOpen(true);
        }
    }, []);

    useEffect(() => {
        if (isAiModalOpen && availableModels.length === 0) {
            authenticatedAxiosInstance
                .get(GET_AVAILABLE_AI_MODELS)
                .then((res) => {
                    const data = res.data;
                    setAvailableModels(data.availableModels || []);
                    setDefaultModel(data.defaultModel || '');
                    if (!aiModel) setAiModel(data.defaultModel || '');
                })
                .catch(() => {});
        }
    }, [isAiModalOpen]);

    const handleHelpModalClose = () => {
        localStorage.setItem(VOLT_FIRST_VISIT_KEY, 'true');
        setIsHelpModalOpen(false);
    };

    useEffect(() => {
        setNavHeading(`Manage ${PRODUCT_NAME}s`);
    }, [setNavHeading]);

    useEffect(() => {
        if (fetchedPresentations) {
            // Filter out deleted presentations
            const activePresentations = (fetchedPresentations as PresentationData[]).filter(
                (presentation) => presentation.status !== 'DELETED'
            );
            setPresentations(activePresentations);
        }
    }, [fetchedPresentations]);

    const handlePptImport = async (e: FormEvent) => {
        e.preventDefault();
        if (!pptFile) {
            toast.error('Please select a PPT/PPTX file to import.');
            return;
        }
        setIsImporting(true);

        try {
            const tokenData = getTokenDecodedData(getTokenFromCookie(TokenKey.accessToken));
            const userId = tokenData?.sub;
            if (!userId) {
                throw new Error("User not authenticated. Please log in.");
            }

            const fileId = await uploadFile({
                file: pptFile,
                setIsUploading,
                userId,
                source: "PPT",
                sourceId: pptFile.name,
            });

            if (!fileId) {
                throw new Error("File upload failed and did not return a file ID.");
            }

            const response = await authenticatedAxiosInstance.post(
                IMPORT_PPT_API_URL,
                { fileId: fileId },
                { headers: { 'Content-Type': 'application/json' } }
            );

            const importedSlides = response.data;

            if (!Array.isArray(importedSlides) || importedSlides.length === 0) {
                throw new Error('No slides were generated from the PPT file.');
            }

            const { setSlides, setCurrentSlideId, initializeNewPresentationState } =
                useSlideStore.getState();

            initializeNewPresentationState();

            const finalSlides = importedSlides.map((slide, index) => ({
                ...slide,
                slide_order: index,
            }));

            setSlides(finalSlides);
            setCurrentSlideId(finalSlides.length > 0 ? finalSlides[0].id : undefined);

            toast.success('PPT imported. Opening editor...');
            setIsPptModalOpen(false);

            const fileNameWithoutExt =
                pptFile.name.split('.').slice(0, -1).join('.') || `Imported ${PRODUCT_NAME}s`;

            router.navigate({
                to: '/study-library/volt/add',
                search: {
                    title: fileNameWithoutExt,
                    description: `Imported from ${pptFile.name}`,
                    id: '',
                    isEdit: false,
                    source: 'ppt',
                },
            });
        } catch (error: any) {
            console.error('[PPT Import] Error:', error);
            toast.error(
                error.response?.data?.message || `Failed to import ${PRODUCT_NAME.toLowerCase()} from PPT.`
            );
        } finally {
            setIsImporting(false);
            setPptFile(null);
        }
    };

    const handleAiGenerate = async (e: FormEvent) => {
        e.preventDefault();
        if (!aiTopic.trim()) {
            toast.error('Topic is required for AI generation.');
            return;
        }
        setIsGenerating(true);

        try {
            const response = await authenticatedAxiosInstance.post(
                // Migrated to ai_service (was media-service/ai/presentation).
                `${AI_SERVICE_BASE_URL}/ai/presentation/generateFromData`,
                {
                    language: aiLanguage,
                    text: aiTopic,
                    institute_id: getInstituteId(),
                    model: aiModel || undefined,
                },
                { headers: { 'Content-Type': 'application/json' } }
            );

            const data = response.data;

            if (!data.slides || !data.assessment) {
                throw new Error('Invalid response structure from AI service.');
            }

            const { setSlides, setCurrentSlideId, initializeNewPresentationState } =
                useSlideStore.getState();

            initializeNewPresentationState(); // Clear out any old state

            const allNewSlides = [];

            // Process Excalidraw slides
            data.slides.forEach((slideData) => {
                const newSlide = createNewSlide(SlideTypeEnum.Excalidraw);
                const excalidrawSlide = {
                    ...newSlide,
                    elements: slideData.elements,
                    appState: {
                        ...newSlide.appState,
                        ...slideData.appState,
                    },
                };
                allNewSlides.push(excalidrawSlide);
            });

            // Process Questions (types MCQS / MCQM / ONE_WORD / LONG_ANSWER are kept)
            data.assessment.questions.forEach((questionData) => {
                const fields = slideFromAiQuestion(questionData, () => `option_${Math.random()}`);
                const newSlide = createNewSlide(fields.type);
                allNewSlides.push({ ...newSlide, ...fields });
            });

            const finalSlides = allNewSlides.map((slide, index) => ({
                ...slide,
                slide_order: index,
            }));

            setSlides(finalSlides);
            setCurrentSlideId(finalSlides.length > 0 ? finalSlides[0].id : undefined);

            toast.success('AI Presentation generated. Opening editor...');
            setIsAiModalOpen(false);

            router.navigate({
                to: '/study-library/volt/add',
                search: {
                    title: data.title || `AI Generated ${PRODUCT_NAME}`,
                    description: `Generated from topic: ${aiTopic}`,
                    id: '',
                    isEdit: false,
                    source: 'ai',
                },
            });
        } catch (error: any) {
            console.error('[AI Gen] Error:', error);
            toast.error(
                error.response?.data?.message || `Failed to generate ${PRODUCT_NAME.toLowerCase()} from topic.`
            );
        } finally {
            setIsGenerating(false);
        }
    };

    const handleCreatePresentation = (e: FormEvent) => {
        e.preventDefault();
        const title = newTitle.trim();
        if (!title) {
            toast.error(`Title is required to create a ${PRODUCT_NAME.toLowerCase()}.`);
            return;
        }

        const { setSlides, setCurrentSlideId, initializeNewPresentationState } =
            useSlideStore.getState();

        initializeNewPresentationState(); // Clear out any old state
        setSlides([]);

        router.navigate({
            to: '/study-library/volt/add',
            search: { isEdit: 'false', title: title, description: newDescription },
        });

        // Reset and close modal
        setNewTitle('');
        setNewDescription('');
        setIsCreateModalOpen(false);
    };

    const handleEditPresentationDetails = (presentation: PresentationData) => {
        router.navigate({
            to: '/study-library/volt/add',
            search: {
                id: presentation.id,
                title: presentation.title,
                description: presentation.description,
            },
        });
    };

    const confirmDeletePresentation = (presentation: PresentationData) => {
        setPresentationToDelete(presentation);
        setIsDeleteDialogOpen(true);
    };

    const executeDeletePresentation = async () => {
        if (!presentationToDelete) return;
        setIsProcessingDelete(true);
        try {

            const accessToken = getTokenFromCookie(TokenKey.accessToken);
            if (!accessToken) {
                toast.error('Authentication required. Please log in.');
                setIsProcessingDelete(false);
                return;
            }
            const INSTITUTE_ID = getInstituteId();
            if (!INSTITUTE_ID) {
                toast.error('Institute ID not found. Cannot delete volt.');
                setIsProcessingDelete(false);
                return;
            }

            const response = await authenticatedAxiosInstance.post(
                EDIT_PRESENTATION,
                {
                    ...presentationToDelete,
                    status: 'DELETED',
                    added_slides: [],
                    updated_slides: [],
                    deleted_slides: [],
                },
                {
                    params: { instituteId: INSTITUTE_ID },
                    headers: { 'Content-Type': 'application/json' },
                }
            );


            // Immediately remove from local state to provide instant feedback
            setPresentations(prev => prev.filter(p => p.id !== presentationToDelete.id));

            // Clear cache completely and force fresh fetch
            await queryClient.removeQueries({ queryKey: ['GET_PRESENTATIONS'] });
            await queryClient.invalidateQueries({ queryKey: ['GET_PRESENTATIONS'] });
            await queryClient.refetchQueries({ queryKey: ['GET_PRESENTATIONS'] });

            // Also manually refetch as a fallback
            await refetch();


            toast.success(`Volt "${presentationToDelete.title}" deleted.`);
        } catch (error: any) {
            console.error('[Delete] Error details:', error);
            console.error('[Delete] Response data:', error.response?.data);
            console.error('[Delete] Status:', error.response?.status);

            // If the API call failed, revert the local state change
            if (presentationToDelete) {
                setPresentations(prev => {
                    const exists = prev.find(p => p.id === presentationToDelete.id);
                    if (!exists) {
                        return [...prev, presentationToDelete];
                    }
                    return prev;
                });
            }

            toast.error(
                error.response?.data?.message || error.message || 'Failed to delete volt.'
            );
        } finally {
            setIsProcessingDelete(false);
            setIsDeleteDialogOpen(false);
            setPresentationToDelete(null);
        }
    };

    const handleDirectStartLive = (presentation: PresentationData) => {
        if (presentation.added_slides_count === 0 && (!presentation.added_slides || presentation.added_slides.length === 0)) {
            toast.error(`This ${PRODUCT_NAME.toLowerCase()} has no slides. Add slides before starting a live session.`);
            return;
        }
        // Navigate to the editor component with a query param to auto-start the session
        router.navigate({
            to: '/study-library/volt/add',
            search: {
                id: presentation.id,
                title: presentation.title,
                description: presentation.description,
                autoStartLive: 'true',
            },
        });
    };

    const BACKEND_URL_HIST = BASE_URL;

    const openSessionHistory = async (presentation: PresentationData) => {
        setHistoryPresentationTitle(presentation.title || 'Untitled');
        setHistoryPresentationId(presentation.id);
        setSessionHistorySessions([]);
        setIsSessionHistoryOpen(true);
        setIsLoadingSessionHistory(true);
        try {
            const res = await authenticatedAxiosInstance.get(
                `${BACKEND_URL_HIST}/community-service/engage/admin/presentation/${presentation.id}/sessions`
            );
            setSessionHistorySessions(res.data || []);
        } catch {
            toast.error('Failed to load session history');
        } finally {
            setIsLoadingSessionHistory(false);
        }
    };

    const filteredPresentations = presentations.filter((p) => {
        const query = searchQuery.toLowerCase();
        return (
            p.title?.toLowerCase().includes(query) || p.description?.toLowerCase().includes(query)
        );
    });

    if (isLoading) {
        return (
            <div className="flex h-screen items-center justify-center">
                <CircleNotch className="size-8 animate-spin text-neutral-400" />
            </div>
        );
    }

    return (
        <div>
            <PageHeader
                title={`My ${PRODUCT_NAME}s`}
                description={`Make a ${PRODUCT_NAME.toLowerCase()} from scratch, with AI or from a PowerPoint file.`}
                actions={<><MyButton buttonType="secondary" scale="medium" onClick={() => setIsHelpModalOpen(true)}>
                        <Question size={16} />
                        Help
                    </MyButton><DropdownMenu>
                        <DropdownMenuTrigger asChild>
                            <MyButton scale="medium">
                                <Plus size={16} /> New {PRODUCT_NAME}
                                <CaretDown size={14} />
                            </MyButton>
                        </DropdownMenuTrigger>
                        <DropdownMenuContent>
                            <DropdownMenuItem onSelect={() => setIsCreateModalOpen(true)}>
                                From scratch
                            </DropdownMenuItem>
                            <DropdownMenuItem onSelect={() => setIsAiModalOpen(true)}>
                                Generate with AI
                            </DropdownMenuItem>
                            <DropdownMenuItem onSelect={() => setIsPptModalOpen(true)}>
                                From PowerPoint
                            </DropdownMenuItem>
                        </DropdownMenuContent>
                    </DropdownMenu></>}
                className="mb-5"
            />

            <SearchField
                className="mb-5"
                placeholder={`Search ${PRODUCT_NAME.toLowerCase()}s`}
                aria-label={`Search ${PRODUCT_NAME.toLowerCase()}s`}
                value={searchQuery}
                onChange={(e) => setSearchQuery(e.target.value)}
                onClear={() => setSearchQuery('')}
            />

            {filteredPresentations.length > 0 ? (
                <div className="grid grid-cols-1 gap-3 sm:grid-cols-2 lg:grid-cols-3 xl:grid-cols-4">
                    {filteredPresentations.map((p) => {
                        const status = (p.status || 'draft').toLowerCase();
                        return (
                            <div
                                key={p.id}
                                className="flex cursor-pointer flex-col rounded-xl border border-neutral-200 bg-card transition-colors hover:border-neutral-300"
                                onClick={() => handleEditPresentationDetails(p)}
                            >
                                <div className="flex flex-1 flex-col gap-1 p-4">
                                    <h2 className="line-clamp-2 text-title text-neutral-900">
                                        {p.title || `Untitled ${PRODUCT_NAME.toLowerCase()}`}
                                    </h2>
                                    <p className="line-clamp-2 text-body text-neutral-600">
                                        {p.description || 'No description'}
                                    </p>
                                    <div className="mt-auto flex flex-wrap items-center gap-x-3 gap-y-1 pt-3 text-caption text-neutral-600">
                                        <StatusPill
                                            tone={status === 'published' ? 'success' : 'neutral'}
                                        >
                                            {codeToWords(status)}
                                        </StatusPill>
                                        {p.added_slides_count || p.added_slides?.length || 0} slides
                                    </div>
                                </div>
                                <div className="flex items-center justify-between gap-2 border-t border-neutral-200 px-4 py-2">
                                    <span className="text-caption text-neutral-600">
                                        {p.updated_at ? formatDate(p.updated_at) : ''}
                                    </span>
                                    <div className="flex">
                                    <MyButton
                                        buttonType="text"
                                        scale="small"
                                        layoutVariant="icon"
                                        title="Open the public link"
                                        aria-label="Open the public link"
                                        onClick={(e) => {
                                            e.stopPropagation();
                                            const shareUrl = `https://${import.meta.env.VITE_ENGAGE_DOMAIN || 'engage.vacademy.io'}/presentation/public/${p.id}`;
                                            window.open(shareUrl, '_blank');
                                            toast.info(`Public ${PRODUCT_NAME.toLowerCase()} link opened`);
                                        }}
                                    >
                                        <ShareNetwork size={16} />
                                    </MyButton>
                                    <MyButton
                                        buttonType="text"
                                        scale="small"
                                        layoutVariant="icon"
                                        title="Start a live session"
                                        aria-label="Start a live session"
                                        onClick={(e) => {
                                            e.stopPropagation();
                                            handleDirectStartLive(p);
                                        }}
                                    >
                                        <Television size={16} />
                                    </MyButton>
                                    <MyButton
                                        buttonType="text"
                                        scale="small"
                                        layoutVariant="icon"
                                        title="Past sessions"
                                        aria-label="Past sessions"
                                        onClick={(e) => {
                                            e.stopPropagation();
                                            openSessionHistory(p);
                                        }}
                                    >
                                        <Clock size={16} />
                                    </MyButton>
                                    <MyButton
                                        buttonType="text"
                                        scale="small"
                                        layoutVariant="icon"
                                        title="Edit"
                                        aria-label="Edit"
                                        onClick={(e) => {
                                            e.stopPropagation();
                                            handleEditPresentationDetails(p);
                                        }}
                                    >
                                        <PencilSimple size={16} />
                                    </MyButton>
                                    <MyButton
                                        buttonType="text"
                                        scale="small"
                                        layoutVariant="icon"
                                        title="Delete"
                                        aria-label="Delete"
                                        onClick={(e) => {
                                            e.stopPropagation();
                                            confirmDeletePresentation(p);
                                        }}
                                    >
                                        <Trash size={16} />
                                    </MyButton>
                                    </div>
                                </div>
                            </div>
                        );
                    })}
                </div>
            ) : (
                <EmptyState
                    title={
                        searchQuery
                            ? `Nothing found for "${searchQuery}"`
                            : `No ${PRODUCT_NAME.toLowerCase()}s yet`
                    }
                    description={
                        searchQuery
                            ? undefined
                            : 'A set of slides you can present live, with questions students answer on their phones.'
                    }
                    action={
                        searchQuery ? (
                            <MyButton
                                buttonType="secondary"
                                scale="medium"
                                onClick={() => setSearchQuery('')}
                            >
                                Clear search
                            </MyButton>
                        ) : undefined
                    }
                />
            )}

            {/* Session History Modal */}
            <Dialog open={isSessionHistoryOpen} onOpenChange={setIsSessionHistoryOpen}>
                <DialogContent className="p-0 sm:max-w-2xl max-h-[85vh] flex flex-col">
                    <DialogHeader className="px-6 pt-6 pb-4 border-b">
                        <DialogTitle>
                            Session History — {historyPresentationTitle}
                        </DialogTitle>
                        <DialogDescription className="text-sm text-slate-500">
                            Past live sessions for this presentation, stored in DB.
                        </DialogDescription>
                    </DialogHeader>
                    <div className="flex-1 overflow-y-auto px-6 py-4">
                        {isLoadingSessionHistory ? (
                            <div className="flex items-center justify-center py-12">
                                <CircleNotch className="size-8 animate-spin text-primary-500" />
                            </div>
                        ) : sessionHistorySessions.length === 0 ? (
                            <EmptyState compact title="No sessions of this presentation yet" />
                        ) : (
                            <div className="space-y-2">
                                {sessionHistorySessions.map((s: any) => (
                                    <div
                                        key={s.session_id}
                                        className="flex items-center justify-between rounded-lg border border-slate-200 bg-slate-50 px-4 py-3"
                                    >
                                        <div className="space-y-0.5">
                                            <div className="flex items-center gap-2">
                                                <span className={`inline-block h-2 w-2 rounded-full ${
                                                    s.status === 'FINISHED' ? 'bg-green-500' :
                                                    s.status === 'LIVE' && isRecentSession(s) ? 'bg-info-500 animate-pulse' :
                                                    'bg-slate-300'
                                                }`} />
                                                <span className="text-sm font-medium text-slate-700">
                                                    {s.started_at
                                                        ? formatDateTime(s.started_at)
                                                        : formatDateTime(s.created_at)}
                                                </span>
                                            </div>
                                            <div className="flex items-center gap-3 text-xs text-neutral-500">
                                                <span className="flex items-center gap-1">
                                                    <Users className="size-3" />
                                                    {s.participant_count} participants
                                                </span>
                                                {s.ended_at && s.started_at && (
                                                    <span>
                                                        {Math.round((new Date(s.ended_at).getTime() - new Date(s.started_at).getTime()) / 60000)} min
                                                    </span>
                                                )}
                                                <span className="font-mono text-neutral-500">#{s.invite_code}</span>
                                            </div>
                                        </div>
                                        <ShadButton
                                            size="sm"
                                            variant="outline"
                                            className="ms-4 shrink-0 gap-1.5 border-neutral-200 text-primary-600 hover:bg-primary-50"
                                            onClick={() => setLeaderboardSessionId(s.session_id)}
                                        >
                                            <Trophy className="size-3.5" />
                                            Results
                                        </ShadButton>
                                    </div>
                                ))}
                            </div>
                        )}
                    </div>
                    <div className="border-t px-6 py-3 flex justify-end">
                        <ShadButton variant="outline" size="sm" onClick={() => setIsSessionHistoryOpen(false)}>
                            Close
                        </ShadButton>
                    </div>
                </DialogContent>
            </Dialog>

            {/* Leaderboard from history */}
            {leaderboardSessionId && (
                <SessionLeaderboardModal
                    isOpen={!!leaderboardSessionId}
                    onClose={() => setLeaderboardSessionId(null)}
                    sessionId={leaderboardSessionId}
                    presentationId={historyPresentationId}
                />
            )}

            <Dialog open={isDeleteDialogOpen} onOpenChange={setIsDeleteDialogOpen}>
                <DialogContent className="p-6 sm:max-w-md">
                    <DialogHeader>
                        <DialogTitle className="text-red-600">
                            Confirm Deletion
                        </DialogTitle>
                        <DialogDescription className="mt-2 text-neutral-600">
                            Are you sure you want to delete the presentation titled "
                            <strong>{presentationToDelete?.title || ''}</strong>"? This action
                            cannot be undone.
                        </DialogDescription>
                    </DialogHeader>
                    <DialogFooter className="mt-6">
                        <MyButton
                            type="button"
                            buttonType="secondary"
                            onClick={() => setIsDeleteDialogOpen(false)}
                            disabled={isProcessingDelete}
                            className="w-full sm:w-auto"
                        >
                            Cancel
                        </MyButton>
                        <MyButton
                            type="button"
                            variant="destructive"
                            onClick={executeDeletePresentation}
                            disabled={isProcessingDelete}
                            className="w-full sm:w-auto"
                        >
                            {isProcessingDelete ? (
                                <>
                                    <CircleNotch className="me-2 h-4 w-4 animate-spin" /> Deleting...
                                </>
                            ) : (
                                'Yes, Delete Volt'
                            )}
                        </MyButton>
                    </DialogFooter>
                </DialogContent>
            </Dialog>

            <Dialog open={isCreateModalOpen} onOpenChange={setIsCreateModalOpen}>
                <DialogContent className="p-6 sm:max-w-lg">
                    <DialogHeader className="mb-4">
                        <DialogTitle>
                            Create New {PRODUCT_NAME}
                        </DialogTitle>
                        <DialogDescription className="text-sm text-neutral-500">
                            Provide a title and description. You'll add slides in the next step.
                        </DialogDescription>
                    </DialogHeader>
                    <form onSubmit={handleCreatePresentation} className="space-y-5">
                        <div>
                            <Label htmlFor="new-title">
                                Title
                            </Label>
                            <Input
                                id="new-title"
                                value={newTitle}
                                onChange={(e) => setNewTitle(e.target.value)}
                                className="mt-1.5 w-full"
                                placeholder="e.g., Quarterly Business Review"
                                required
                            />
                        </div>
                        <div>
                            <Label htmlFor="new-description">
                                Description (Optional)
                            </Label>
                            <Textarea
                                id="new-description"
                                value={newDescription}
                                onChange={(e) => setNewDescription(e.target.value)}
                                className="mt-1.5 min-h-[80px] w-full"
                                placeholder="A brief summary of your Volt"
                                rows={3}
                            />
                        </div>
                        <DialogFooter className="mt-6">
                            <MyButton
                                type="button"
                                buttonType="secondary"
                                onClick={() => setIsCreateModalOpen(false)}
                                className="w-full sm:w-auto"
                            >
                                Cancel
                            </MyButton>
                            <MyButton type="submit" className="w-full sm:w-auto">
                                Create & Add Slides
                            </MyButton>
                        </DialogFooter>
                    </form>
                </DialogContent>
            </Dialog>

            <Dialog open={isAiModalOpen} onOpenChange={setIsAiModalOpen}>
                <DialogContent className="p-6 sm:max-w-lg">
                    {isGenerating ? (
                        <AiGeneratingLoader
                            title="Generating your Volt"
                            description="Our AI is crafting your content. This may take a moment."
                            steps={aiSteps}
                        />
                    ) : (
                        <>
                            <DialogHeader className="mb-4">
                                <DialogTitle>
                                    Generate Volt with AI
                                </DialogTitle>
                                <DialogDescription className="text-sm text-neutral-500">
                                    Provide a topic and language to generate slides and questions.
                                </DialogDescription>
                            </DialogHeader>
                            <form onSubmit={handleAiGenerate} className="space-y-5">
                                <div>
                                    <Label htmlFor="ai-topic">
                                        Topic
                                    </Label>
                                    <Textarea
                                        id="ai-topic"
                                        value={aiTopic}
                                        onChange={(e) => setAiTopic(e.target.value)}
                                        className="mt-1.5 min-h-[100px] w-full"
                                        placeholder="e.g., An overview of the thermite reaction, its chemical properties, applications, and safety precautions."
                                        required
                                        rows={4}
                                    />
                                </div>
                                <div>
                                    <Label htmlFor="ai-language">
                                        Language
                                    </Label>
                                    <Input
                                        id="ai-language"
                                        value={aiLanguage}
                                        onChange={(e) => setAiLanguage(e.target.value)}
                                        className="mt-1.5 w-full"
                                        placeholder="e.g., English"
                                        required
                                    />
                                </div>
                                <div>
                                    <Label htmlFor="ai-model">
                                        AI Model
                                    </Label>
                                    <Select value={aiModel} onValueChange={setAiModel}>
                                        <SelectTrigger aria-label="AI Model" className="mt-1.5 w-full">
                                            <SelectValue placeholder="Select a model" />
                                        </SelectTrigger>
                                        <SelectContent>
                                            {availableModels.map((model) => (
                                                <SelectItem key={model} value={model}>
                                                    {model}
                                                    {model === defaultModel ? ' (default)' : ''}
                                                </SelectItem>
                                            ))}
                                        </SelectContent>
                                    </Select>
                                </div>
                                <DialogFooter className="mt-6">
                                    <MyButton
                                        type="button"
                                        buttonType="secondary"
                                        onClick={() => setIsAiModalOpen(false)}
                                        className="w-full sm:w-auto"
                                    >
                                        Cancel
                                    </MyButton>
                                    <MyButton type="submit" className="w-full sm:w-auto">
                                        Generate & Create
                                    </MyButton>
                                </DialogFooter>
                            </form>
                        </>
                    )}
                </DialogContent>
            </Dialog>

            <Dialog open={isPptModalOpen} onOpenChange={setIsPptModalOpen}>
                <DialogContent className="p-6 sm:max-w-lg">
                    {isImporting ? (
                        <AiGeneratingLoader
                            title="Importing your Volt"
                            description="We're converting your file into editable slides. Please wait."
                            steps={pptSteps}
                        />
                    ) : (
                        <>
                            <DialogHeader className="mb-4">
                                <DialogTitle>
                                    Import from PPT/PPTX
                                </DialogTitle>
                                <DialogDescription className="text-sm text-neutral-500">
                                    Select a .ppt or .pptx file to convert into slides.
                                </DialogDescription>
                            </DialogHeader>
                            <form onSubmit={handlePptImport} className="space-y-5">
                                <div>
                                    <Label htmlFor="ppt-file" className="text-sm font-medium">
                                        Volt File
                                    </Label>
                                    <div
                                        className="mt-1.5 flex justify-center w-full px-6 pt-5 pb-6 border border-neutral-300 border-dashed rounded-lg cursor-pointer hover:border-primary-400 bg-neutral-50"
                                        onClick={() => fileInputRef.current?.click()}
                                    >
                                        <div className="space-y-1 text-center">
                                            <CloudArrowUp className="mx-auto h-12 w-12 text-neutral-400" />
                                            <div className="flex text-sm text-neutral-600">
                                                <span className="relative font-medium text-orange-600 hover:text-orange-500">
                                                    {pptFile ? 'Replace file' : 'Upload a file'}
                                                </span>
                                                <input
                                                    ref={fileInputRef}
                                                    id="ppt-file-input"
                                                    name="ppt-file"
                                                    type="file"
                                                    className="sr-only"
                                                    accept=".ppt,.pptx,application/vnd.ms-powerpoint,application/vnd.openxmlformats-officedocument.presentationml.presentation"
                                                    onChange={(e) => setPptFile(e.target.files?.[0] || null)}
                                                />
                                                {!pptFile && <p className="pl-1">or drag and drop</p>}
                                            </div>
                                            <p className="text-xs text-neutral-500">
                                                {pptFile ? pptFile.name : 'PPT, PPTX up to 50MB'}
                                            </p>
                                        </div>
                                    </div>
                                </div>
                                <DialogFooter className="mt-6">
                                    <MyButton
                                        type="button"
                                        buttonType="secondary"
                                        onClick={() => {
                                            setIsPptModalOpen(false);
                                            setPptFile(null);
                                        }}
                                        className="w-full sm:w-auto"
                                    >
                                        Cancel
                                    </MyButton>
                                    <MyButton
                                        type="submit"
                                        className="w-full sm:w-auto"
                                        disabled={!pptFile}
                                    >
                                        Import & Create
                                    </MyButton>
                                </DialogFooter>
                            </form>
                        </>
                    )}
                </DialogContent>
            </Dialog>

            <Dialog open={isHelpModalOpen} onOpenChange={setIsHelpModalOpen}>
                <DialogContent
                    className="w-[75vw] max-w-7xl h-[90vh] overflow-y-auto"
                    onCloseAutoFocus={handleHelpModalClose}
                >
                    <DialogHeader>
                        <DialogTitle className="text-center">
                            Welcome to {PRODUCT_NAME}! Here's what you can do.
                        </DialogTitle>
                        <DialogDescription className="text-center">
                            Explore the powerful features that make {PRODUCT_NAME} the best way to create and deliver
                            interactive presentations.
                        </DialogDescription>
                    </DialogHeader>
                    <div className="py-4">
                        <VoltFeaturesGrid />
                    </div>
                </DialogContent>
            </Dialog>
        </div>
    );
}
