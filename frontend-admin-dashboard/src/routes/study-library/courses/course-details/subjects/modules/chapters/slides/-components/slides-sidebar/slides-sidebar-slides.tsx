import { useLectureReadOnly } from '@/components/study-library/lecture-scope/lecture-scope';
import { useTranslation } from 'react-i18next';
import { AiMark } from '@/components/design-system/ai-mark';
import type { TFunction } from 'i18next';
import { Sortable, SortableDragHandle, SortableItem } from '@/components/ui/sortable';
import { truncateString } from '@/lib/reusable/truncateString';
import { useContentStore } from '@/routes/study-library/courses/course-details/subjects/modules/chapters/slides/-stores/chapter-sidebar-store';
import {
    DotsSixVertical,
    FileDoc,
    FilePdf,
    PlayCircle,
    ClipboardText,
    ListChecks,
    ChatsCircle,
    FileXls,
    Cards,
    ChartBar,
    ChalkboardTeacher,
    Strategy,
} from '@phosphor-icons/react';
import { ReactNode, useEffect, useMemo, useState } from 'react';
import {
    Slide,
    slideOrderPayloadType,
    useSlidesQuery,
} from '@/routes/study-library/courses/course-details/subjects/modules/chapters/slides/-hooks/use-slides';
import { DashboardLoader } from '@/components/core/dashboard-loader';
import { useRouter } from '@tanstack/react-router';
import { useFieldArray, useForm } from 'react-hook-form';
import {
    BookOpen,
    CheckCircle,
    Code,
    File,
    GameController,
    MusicNotes,
    Package,
    Question,
} from '@phosphor-icons/react';
import { getDraftUserId, useSlideDrafts } from '../../-hooks/use-slide-drafts';
import { Tooltip, TooltipContent, TooltipProvider, TooltipTrigger } from '@/components/ui/tooltip';
import { useLearnerViewStore } from '../../-stores/learner-view-store';
import { getTerminologyPlural } from '@/components/common/layout-container/sidebar/utils';
import { ContentTerms, SystemTerms } from '@/routes/settings/-components/NamingSettings';
import { getActiveRoleDisplaySettingsKey } from '@/lib/auth/instituteUtils';
import { getDisplaySettingsFromCache } from '@/services/display-settings';
import { EmptyState } from '@/components/design-system/empty-state';

interface FormValues {
    slides: Slide[];
}

// Function to get the display text for slide type
const getSlideTypeDisplay = (slide: Slide, t: TFunction): string => {
    const sourceType = slide.source_type ?? '';
    // For HTML_VIDEO slides (AI Video, AI Slides, AI Storybook), show "AI Content"
    if (sourceType === 'HTML_VIDEO') {
        return t('slideType.aiContent');
    }

    // For DOCUMENT slides with specific sub-types, show just the sub-type.
    // DOC and HTML are both plain documents to the user (the editor behind
    // them is an implementation detail), so they fall through to "document".
    if (
        sourceType === 'DOCUMENT' &&
        slide.document_slide?.type &&
        slide.document_slide.type !== 'DOC' &&
        slide.document_slide.type !== 'HTML'
    ) {
        return (slide.document_slide.type ?? '').toLowerCase().replace('_', ' ');
    }

    // For VIDEO slides with embedded_type, show the embedded_type
    if (sourceType === 'VIDEO' && slide.video_slide?.embedded_type) {
        const embedded = slide.video_slide.embedded_type ?? '';
        return `${sourceType.toLowerCase().replace('_', ' ')} - ${embedded.toLowerCase().replace('_', ' ')}`;
    }

    // For SCORM slides
    if (sourceType === 'SCORM') {
        return t('slideType.scorm');
    }

    // For all other cases, show the main source_type
    return sourceType ? sourceType.toLowerCase().replace('_', ' ') : t('slideType.slide');
};

export const getIcon = (
    source_type: string,
    document_slide_type: string | undefined,
    size?: string,
    slide?: any // Optional slide object to check for html_video_slide
): ReactNode => {
    const sizeClass = `size-${size ? size : '5'}`;
    const iconClass = `${sizeClass} text-neutral-500`;

    // Check if it's HTML_VIDEO by source_type or by html_video_slide property
    const isHtmlVideo = source_type === 'HTML_VIDEO' || (slide && (slide as any).html_video_slide);

    if (source_type === 'ASSIGNMENT') {
        return <File className={iconClass} />;
    }

    if (source_type === 'QUIZ') {
        return <ClipboardText className={iconClass} />;
    }

    if (source_type === 'ASSESSMENT') {
        return <ListChecks className={iconClass} />;
    }

    if (isHtmlVideo) {
        return <AiMark className={iconClass} />;
    }

    const type =
        source_type === 'QUESTION'
            ? 'QUESTION'
            : source_type === 'VIDEO'
              ? 'VIDEO'
              : source_type === 'AUDIO'
                ? 'AUDIO'
                : source_type === 'SCORM'
                  ? 'SCORM'
                  : source_type === 'DOCUMENT' && document_slide_type;

    switch (type) {
        case 'PDF':
            return <FilePdf className={iconClass} />;
        case 'VIDEO':
            return <PlayCircle className={iconClass} />;
        case 'DOC':
        case 'DOCX':
        case 'HTML':
            return <FileDoc className={iconClass} />;
        case 'QUESTION':
            return <Question className={iconClass} />;
        case 'JUPYTER':
            return <BookOpen className={iconClass} />;
        case 'SCRATCH':
            return <GameController className={iconClass} />;
        case 'CODE':
            return <Code className={iconClass} />;
        case 'DISCUSSION':
            return <ChatsCircle className={iconClass} />;
        case 'SPREADSHEET':
            return <FileXls className={iconClass} />;
        case 'FLASHCARDS':
            return <Cards className={iconClass} />;
        case 'POLL':
            return <ChartBar className={iconClass} />;
        case 'GAME':
            return <GameController className={iconClass} />;
        case 'SIMULATION':
            return <Strategy className={iconClass} />;
        case 'AI_SESSION':
            return <ChalkboardTeacher className={iconClass} />;
        case 'PRESENTATION':
            return <FileDoc className={iconClass} />;
        case 'AUDIO':
            return <MusicNotes className={iconClass} />;
        case 'SCORM':
            return <Package className={iconClass} />;
        default:
            return <></>;
    }
};

// Enhanced Slide Item Component
const SlideItem = ({
    slide,
    index,
    isActive,
    isDirty = false,
    onClick,
    assessmentOrdinal,
    showNumbering = true,
}: {
    slide: Slide;
    index: number;
    isActive: boolean;
    /** Slide has a local (browser-only) unsaved draft — show the amber badge. */
    isDirty?: boolean;
    onClick: () => void;
    /**
     * 1-indexed position of this slide among ASSESSMENT slides in the
     * sidebar, used as a default name when the slide.title is empty.
     * undefined for non-ASSESSMENT slides.
     */
    assessmentOrdinal?: number;
    /**
     * Whether to show the 1-indexed position badge. Driven by the
     * `coursePage.viewContentNumbering` display setting; when the admin
     * toggles numbering off, the badge is hidden.
     */
    showNumbering?: boolean;
}) => {
    const { t } = useTranslation('studyLibrarySlidesSidebarSlides');
    const getSlideTitle = () => {
        // ASSESSMENT slides without a title fall back to "Assessment N" so
        // pre-existing rows that were saved before titles were enforced still
        // get a sensible label.
        if (slide.source_type === 'ASSESSMENT') {
            return (
                slide?.title ||
                t('slideTitle.assessmentFallback', {
                    replace: { ordinal: assessmentOrdinal ?? '' },
                }).trim()
            );
        }
        return (
            (slide.source_type === 'DOCUMENT' && slide.document_slide?.title) ||
            (slide.source_type === 'VIDEO' && slide.video_slide?.title) ||
            (slide.source_type === 'HTML_VIDEO' &&
                ((slide as any).html_video_slide?.title || slide.title)) ||
            (slide.source_type === 'QUESTION' && slide?.title) ||
            (slide.source_type === 'ASSIGNMENT' && slide?.title) ||
            (slide.source_type === 'QUIZ' && slide.title) || // Always use slide.title for QUIZ
            (slide.source_type === 'AUDIO' && slide?.title) ||
            (slide.source_type === 'SCORM' && slide?.title) ||
            t('slideTitle.untitled')
        );
    };

    const lectureReadOnly = useLectureReadOnly();
    const getStatusBadge = () => {
        const status = slide.status;
        if (status === 'DRAFT') {
            return (
                <div className="inline-flex items-center rounded-full bg-warning-50 px-2 py-0.5 text-caption font-medium text-warning-700">
                    {t('statusBadge.draft')}
                </div>
            );
        }
        if (status === 'PUBLISHED') {
            return (
                <CheckCircle
                    weight="fill"
                    className="text-green-500"
                    size={14}
                />
            );
        }
        if (status === 'UNSYNC') {
            return (
                <div className="inline-flex items-center rounded-full bg-warning-50 px-2 py-0.5 text-caption font-medium text-warning-700">
                    {t('statusBadge.unsync')}
                </div>
            );
        }
        if (status === 'DELETED') {
            return (
                <div className="inline-flex items-center rounded-full bg-danger-50 px-2 py-0.5 text-caption font-medium text-danger-700">
                    {t('statusBadge.deleted')}
                </div>
            );
        }
        return null;
    };

    return (
        <SortableItem value={slide.id} asChild className="group cursor-pointer">
            {/* No hover scale here: a transform widens the row's scrollable
                overflow inside the sidebar and blurs the text mid-transition.
                The border/shadow change below carries the hover state. */}
            <div
                className="w-full transition-all duration-300 ease-in-out animate-in fade-in ltr:slide-in-from-left-2 rtl:slide-in-from-right-2"
                onClick={slide.status === 'DELETED' ? undefined : onClick}
            >
                <div
                    className={`
                        flex w-full items-center gap-2 overflow-hidden rounded-lg border
                        px-2 py-2 transition-all
                        duration-300 ease-in-out
                        ${
                            slide.status === 'DELETED'
                                ? 'cursor-not-allowed border-red-200 bg-red-50/30 text-red-600 opacity-50'
                                : isActive
                                  ? 'border-primary-300 bg-primary-50 text-primary-700'
                                  : isDirty
                                    ? 'border-warning-300 bg-warning-50/60 text-neutral-600 hover:border-warning-400'
                                    : 'border-neutral-100 bg-white text-neutral-600 hover:border-neutral-300 hover:bg-neutral-50 hover:text-neutral-900'
                        }
                        ${slide.status !== 'DELETED'? 'group-hover:shadow-md': ''}
                    `}
                >
                    <TooltipProvider>
                        <Tooltip>
                            <TooltipTrigger className="w-full min-w-0">
                                <div className="flex min-w-0 flex-1 items-center gap-2">
                                    {/* Slide Number with enhanced styling — hidden
                                        when the admin turns off content numbering */}
                                    {showNumbering && (
                                        <div
                                            className={`
                                        flex size-6 items-center justify-center rounded-md text-xs font-semibold transition-all
                                        duration-200 ease-in-out
                                        ${
                                            slide.status === 'DELETED'
                                                ? 'bg-red-200 text-red-600'
                                                : isActive
                                                  ? 'bg-primary-500 text-primary-foreground shadow-sm'
                                                  : 'bg-neutral-100 text-neutral-500 group-hover:bg-primary-100 group-hover:text-primary-600'
                                        }
                                    `}
                                        >
                                            {index + 1}
                                        </div>
                                    )}

                                    {/* Icon with enhanced styling */}
                                    <div className="shrink-0">
                                        {getIcon(
                                            slide.source_type,
                                            slide.document_slide?.type,
                                            '4',
                                            slide
                                        )}
                                    </div>

                                    {/* Content area. Hard char cap is the reliable
                                        containment: an unbroken runaway string (no spaces)
                                        escapes the flex/overflow chain and widens the whole
                                        sidebar, so cap the length here. 25 shows real names
                                        in full ("Portfolio Instructions", "SamplePPTX-Dummy-
                                        Text") while a 200-char string can never break the
                                        layout. `truncate` stays as the width-level ellipsis. */}
                                    <div className="min-w-0 flex-1 text-left">
                                        <p className="truncate text-sm font-medium leading-tight">
                                            {truncateString(getSlideTitle(), 25)}
                                        </p>
                                        <p className="mt-0.5 text-xs capitalize leading-tight text-neutral-500">
                                            {getSlideTypeDisplay(slide, t)}
                                        </p>
                                    </div>

                                    {/* Status indicator (+ amber dot while the slide has
                                        unsaved local edits — shown alongside, never replacing,
                                        the ✓/D/U badge; also readable on the ACTIVE row, whose
                                        primary border overrides the amber dirty border) */}
                                    <div className="flex shrink-0 items-center gap-1.5">
                                        {isDirty && (
                                            <span
                                                title={t('unsavedChangesTitle')}
                                                className="size-2 rounded-full bg-warning-500 ring-2 ring-warning-100"
                                            />
                                        )}
                                        {getStatusBadge()}
                                    </div>
                                </div>
                            </TooltipTrigger>
                            <TooltipContent
                                className="max-w-xs border border-neutral-300 bg-white text-neutral-700 shadow-lg"
                                side="right"
                            >
                                <div className="space-y-1">
                                    <p className="font-medium">{getSlideTitle()}</p>
                                    <p className="text-xs capitalize text-neutral-500">
                                        {(slide.source_type ?? '').toLowerCase().replace('_', ' ')}{' '}
                                        • {(slide.status ?? '').toLowerCase()}
                                    </p>
                                </div>
                            </TooltipContent>
                        </Tooltip>
                    </TooltipProvider>

                    {/* Drag handle with enhanced styling. Not shown on a shared
                        lecture opened view-only (branch lectures). */}
                    {!lectureReadOnly && (
                        <div className="drag-handle-container opacity-100 transition-opacity duration-200">
                            <SortableDragHandle
                                variant="ghost"
                                size="icon"
                                className="size-6 cursor-grab rounded-md transition-all duration-200 hover:bg-neutral-100 active:cursor-grabbing"
                                onClick={(e) => {
                                    // Prevent the slide click when clicking the drag handle
                                    e.stopPropagation();
                                }}
                            >
                                <DotsSixVertical className="size-3 shrink-0 text-neutral-400" />
                            </SortableDragHandle>
                        </div>
                    )}
                </div>
            </div>
        </SortableItem>
    );
};

export const ChapterSidebarSlides = ({
    handleSlideOrderChange,
}: {
    handleSlideOrderChange: (slideOrderPayloadType: slideOrderPayloadType) => void;
}) => {
    const { t } = useTranslation('studyLibrarySlidesSidebarSlides');
    const { setItems, activeItem, setActiveItem, items } = useContentStore();
    const { isLearnerView } = useLearnerViewStore();

    // Content numbering badge visibility — driven by the active role's display
    // settings (coursePage.viewContentNumbering). Mirrors the course-structure
    // / subject-material sidebars so toggling it off in Settings hides the
    // 1..N badges here too. Defaults to shown when the setting is absent.
    const showNumbering =
        getDisplaySettingsFromCache(getActiveRoleDisplaySettingsKey())?.coursePage
            ?.viewContentNumbering !== false;
    const router = useRouter();
    const searchParams = router.state.location.search;
    const { chapterId, slideId, courseId, levelId, moduleId, subjectId, sessionId } = searchParams;

    const { slides, isLoading, refetch } = useSlidesQuery(chapterId || '');

    // Local unsaved drafts (course-scoped) → amber border on dirty rows. The
    // course-level rollup lives in CourseUnsavedBanner (sidebar top), and the
    // DB status badge (✓/D/U) is deliberately left untouched — dirty is a
    // separate fact from saved-status.
    const [draftUserId] = useState<string>(() => getDraftUserId());
    const { dirtySlideIds } = useSlideDrafts(draftUserId, courseId || '');

    // Memoize filtered slides to prevent infinite loops
    const filteredSlides = useMemo(() => {
        return isLearnerView
            ? slides?.filter((slide) => slide.status === 'PUBLISHED' || slide.status === 'UNSYNC')
            : slides;
    }, [slides, isLearnerView]);

    useEffect(() => {
        refetch();
    }, []);

    const handleSlideClick = async (slide: Slide) => {
        // Update URL with new slideId
        router.navigate({
            to: '/study-library/courses/course-details/subjects/modules/chapters/slides',
            search: {
                courseId: courseId || '',
                levelId: levelId || '',
                subjectId: subjectId || '',
                moduleId: moduleId || '',
                chapterId: chapterId || '',
                slideId: slide.id, // ✅ Update slideId in URL
                sessionId: sessionId || '',
            },
            replace: true, // Replace history entry instead of pushing new one
        });

        // Set the new active item
        setActiveItem(slide);
    };

    const form = useForm<FormValues>({
        defaultValues: {
            slides: items || [],
        },
    });

    const { move } = useFieldArray({
        control: form.control,
        name: 'slides',
    });

    const handleMove = ({ activeIndex, overIndex }: { activeIndex: number; overIndex: number }) => {
        move(activeIndex, overIndex);

        // Create order payload after move
        const updatedFields = form.getValues('slides');

        // Create order payload with the updated order
        const orderPayload = updatedFields.map((slide, index) => ({
            slide_id: slide.id,
            slide_order: index + 1,
        }));
        // Call the handler to update the order through API
        handleSlideOrderChange(orderPayload);
    };

    useEffect(() => {
        form.setValue('slides', items || []);
    }, [items]);

    useEffect(() => {
        // Debug quiz slides specifically
        const quizSlides = filteredSlides?.filter((slide) => slide.source_type === 'QUIZ') || [];

        if (filteredSlides?.length) {
            form.reset({ slides: filteredSlides });
            setItems(filteredSlides as Slide[]);

            // Check if current active slide still exists in updated slides
            const activeSlideStillExists =
                activeItem && filteredSlides.find((slide) => slide.id === activeItem.id);

            if (activeSlideStillExists) {
                setActiveItem(activeSlideStillExists as Slide);
                return;
            }

            // Priority 1: Use slideId from URL if available
            if (slideId) {
                const targetSlide = filteredSlides.find((item) => item.id === slideId) as
                    | Slide
                    | undefined;
                if (targetSlide) {
                    setActiveItem(targetSlide);
                    return;
                }
            }

            // Priority 2: Always set first slide as active (handles creation/deletion)
            const firstSlide = filteredSlides[0] as Slide;
            setActiveItem(firstSlide);
        } else {
            setItems([]);
            if (slideId === undefined) {
                setActiveItem(null);
            } else {
                // In learner view, if slideId doesn't exist in published slides, don't create placeholder
                if (isLearnerView) {
                    setActiveItem(null);
                } else {
                    // Create placeholder slide for URL slideId
                    setActiveItem({
                        id: slideId,
                        source_id: '',
                        source_type: '',
                        title: '',
                        image_file_id: '',
                        description: '',
                        status: '',
                        slide_order: 0,
                        video_slide: null,
                        document_slide: null,
                        question_slide: null,
                        assignment_slide: null,
                        is_loaded: false,
                        new_slide: false,
                    });
                }
            }
        }
    }, [filteredSlides, slideId]); // Removed isLearnerView from deps as it's already in filteredSlides memo

    if (isLoading) {
        return (
            <div className="flex items-center justify-center py-6 duration-500 animate-in fade-in">
                <DashboardLoader />
            </div>
        );
    }

    if (!items || items.length === 0) {
        return (
            <EmptyState
                compact
                title={t('empty.heading', {
                    term: getTerminologyPlural(ContentTerms.Slide, SystemTerms.Slide).toLowerCase(),
                })}
                description={t('empty.description', {
                    term: getTerminologyPlural(ContentTerms.Slide, SystemTerms.Slide).toLowerCase(),
                })}
            />
        );
    }

    return (
        <div className="duration-500 animate-in fade-in slide-in-from-bottom-2">
            <Sortable value={items} onMove={handleMove} fast={false}>
                <div className="flex w-full flex-col gap-1.5 px-1 text-neutral-600">
                    {(() => {
                        // Build a stable 1-indexed ordinal per ASSESSMENT slide
                        // in iteration order so the fallback names ("Assessment
                        // 1", "Assessment 2", ...) line up with the visible row
                        // order in the sidebar.
                        let nextAssessmentOrdinal = 0;
                        return items.map((slide, index) => {
                            const assessmentOrdinal =
                                slide.source_type === 'ASSESSMENT'
                                    ? ++nextAssessmentOrdinal
                                    : undefined;
                            return (
                                <SlideItem
                                    key={slide.id}
                                    slide={slide}
                                    index={index}
                                    isActive={slide.id === activeItem?.id}
                                    isDirty={dirtySlideIds.has(slide.id)}
                                    onClick={() => handleSlideClick(slide)}
                                    assessmentOrdinal={assessmentOrdinal}
                                    showNumbering={showNumbering}
                                />
                            );
                        });
                    })()}
                </div>
            </Sortable>
        </div>
    );
};
