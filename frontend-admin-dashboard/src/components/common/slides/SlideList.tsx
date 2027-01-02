/* eslint-disable */
// @ts-nocheck
'use client';

import React, { useState, useEffect, memo } from 'react';
import { DragDropContext, Droppable, Draggable, DropResult } from 'react-beautiful-dnd';
import { MyButton } from '@/components/design-system/button';
import { Separator } from '@/components/ui/separator';
import { ScrollArea } from '@/components/ui/scroll-area';
import { cn } from '@/lib/utils';
import { exportToSvg } from '@excalidraw/excalidraw';
import { DotsSixVertical, Plus, Presentation, Trash, ImageBroken, Warning } from '@phosphor-icons/react';
import { ExportIcon, ImportIcon } from './Icons';
import { SlideTypeSheet } from '../slides/slideTypeSheet';
import { getTerminologyPlural } from '@/components/common/layout-container/sidebar/utils';
import { ContentTerms, SystemTerms } from '@/routes/settings/-components/NamingSettings';
import type {
    Slide as AppSlide,
    ExcalidrawSlideData,
    QuizSlideData,
    FeedbackSlideData,
    PartialAppState,
} from './types';
import { SlideTypeEnum } from '././utils/types';
import { QuzizIcon, feedbackIcon } from '@/svgs';
import { actionName } from '@/lib/action-names';

interface SlideListProps {
    slides: AppSlide[];
    currentSlideId: string | undefined;
    onSlideChange: (id: string) => void;
    onAddSlide: (type: SlideTypeEnum) => void;
    onDeleteSlide: (id: string) => void;
    onExport: () => void;
    onImport: (event: React.ChangeEvent<HTMLInputElement>) => void;
    onReorderSlides: (newSlides: AppSlide[]) => void;
    onAiGenerateClick: () => void;
}

interface PreviewProps {
    slide: AppSlide;
}

function stripHtml(html: string): string {
    if (typeof document === 'undefined') return html;
    const tempDiv = new DOMParser().parseFromString('<body>' + html, 'text/html').body;
    return tempDiv.textContent || tempDiv.innerText || '';
}

const SlideTypePreview = memo(({ slide }: PreviewProps) => {
    const [svg, setSvg] = useState<string | null>(null);
    const [previewError, setPreviewError] = useState(false);

    useEffect(() => {
        let isMounted = true;
        setPreviewError(false);
        setSvg(null);

        const generateThumbnail = async () => {
            if (slide.type === SlideTypeEnum.Quiz || slide.type === SlideTypeEnum.Feedback) {
                return;
            }
            const excalidrawSlide = slide as ExcalidrawSlideData;
            if (!excalidrawSlide.elements || excalidrawSlide.elements.length === 0) {
                if (isMounted) setSvg(null);
                return;
            }
            try {
                const appStateForExport: PartialAppState & {
                    exportWithDarkMode: boolean;
                    viewBackgroundColor: string;
                    theme: string;
                    exportEmbedScene: boolean;
                } = {
                    ...(excalidrawSlide.appState || {}),
                    exportEmbedScene: true,
                    exportWithDarkMode: false,
                    viewBackgroundColor: excalidrawSlide.appState?.viewBackgroundColor || '#FFFFFF',
                    theme: 'light',
                };
                const svgElement = await exportToSvg({
                    elements: excalidrawSlide.elements,
                    appState: appStateForExport,
                    files: excalidrawSlide.files || null,
                });
                svgElement.setAttribute('width', '100%');
                svgElement.setAttribute('height', '100%');
                const serializer = new XMLSerializer();
                let svgStr = serializer.serializeToString(svgElement);
                if (!svgStr.includes('xmlns="http://www.w3.org/2000/svg"')) {
                    svgStr = svgStr.replace('<svg', '<svg xmlns="http://www.w3.org/2000/svg"');
                }
                const dataUrl = `data:image/svg+xml;base64,${btoa(unescape(encodeURIComponent(svgStr)))}`;
                if (isMounted) setSvg(dataUrl);
            } catch (error) {
                console.error('Error generating Excalidraw thumbnail for slide:', slide.id, error);
                if (isMounted) {
                    setSvg(null);
                    setPreviewError(true);
                }
            }
        };
        generateThumbnail();
        return () => {
            isMounted = false;
        };
    }, [slide]);

    const commonPreviewContainerClass =
        'h-full w-full rounded-md flex flex-col items-center justify-center p-1 text-xs overflow-hidden';
    const commonImageContainerClass =
        'h-full w-full rounded-md bg-white overflow-hidden border flex items-center justify-center';
    const commonTitleClass = 'text-sm text-center font-medium truncate w-full px-1 py-0.5';
    const placeholderIconClass = 'mb-1 h-6 w-6 text-gray-400';

    const renderPlaceholder = (text: string, icon?: React.ReactNode) => (
        <div className={cn(commonPreviewContainerClass, 'border border-gray-200 bg-gray-50')}>
            {icon || <Presentation className={placeholderIconClass} />}
            <div className="text-center text-gray-500">{text}</div>
        </div>
    );

    if (previewError && slide.type !== SlideTypeEnum.Quiz && slide.type !== SlideTypeEnum.Feedback) {
        return renderPlaceholder('Preview Error', <Warning size={24} className={cn(placeholderIconClass, 'text-red-400')} />);
    }

    switch (slide.type) {
        case SlideTypeEnum.Quiz: {
            const quizSlide = slide as QuizSlideData;
            return (
                <div className={cn(commonPreviewContainerClass, 'border border-neutral-200 bg-neutral-50 justify-center')}>
                    {quizSlide.elements?.questionName ? (
                        <div className={cn(commonTitleClass, 'text-neutral-800 break-words whitespace-normal line-clamp-3')}>
                            {stripHtml(quizSlide.elements.questionName)}
                        </div>
                    ) : (
                        <div className={cn(commonTitleClass, 'text-neutral-500')}>
                            Quiz
                        </div>
                    )}
                </div>
            );
        }
        case SlideTypeEnum.Feedback: {
            const feedbackSlide = slide as FeedbackSlideData;
            return (
                <div className={cn(commonPreviewContainerClass, 'border border-neutral-200 bg-neutral-50 justify-center')}>
                    {feedbackSlide.elements?.questionName ? (
                        <div className={cn(commonTitleClass, 'text-neutral-800 break-words whitespace-normal line-clamp-3')}>
                            {stripHtml(feedbackSlide.elements.questionName)}
                        </div>
                    ) : (
                        <div className={cn(commonTitleClass, 'text-neutral-500')}>
                            Feedback
                        </div>
                    )}
                </div>
            );
        }
        default: {
            const excalidrawSlide = slide as ExcalidrawSlideData;
            if (svg) {
                return (
                    <div className={cn(commonImageContainerClass, 'border-gray-200')}>
                        <img
                            src={svg}
                            alt="Slide thumbnail"
                            className="pointer-events-none h-full w-full bg-white object-contain"
                            onError={() => {
                                setSvg(null);
                                setPreviewError(true);
                            }}
                        />
                    </div>
                );
            }
            if (!excalidrawSlide.elements || excalidrawSlide.elements.length === 0) {
                return renderPlaceholder(
                    slide.type === SlideTypeEnum.Title
                        ? 'Title (Empty)'
                        : slide.type === SlideTypeEnum.Text
                          ? 'Text (Empty)'
                          : 'Blank Slide',
                    <ImageBroken className={placeholderIconClass} />
                );
            }
            return renderPlaceholder(
                slide.type === SlideTypeEnum.Title
                    ? 'Title Slide'
                    : slide.type === SlideTypeEnum.Text
                      ? 'Text Slide'
                      : 'Drawing'
            );
        }
    }
});
SlideTypePreview.displayName = 'SlideTypePreview';

const SlideList = ({
    slides,
    currentSlideId,
    onSlideChange,
    onAddSlide,
    onDeleteSlide,
    onExport,
    onImport,
    onReorderSlides,
    onAiGenerateClick,
}: SlideListProps) => {
    const [isTypeSheetOpen, setIsTypeSheetOpen] = useState(false);

    const handleSelectSlideType = (type: SlideTypeEnum) => {
        onAddSlide(type);
        setIsTypeSheetOpen(false);
    };

    const handleDragEnd = (result: DropResult) => {
        if (!result.destination || result.source.index === result.destination.index) return;

        const reordered = Array.from(slides);
        const [moved] = reordered.splice(result.source.index, 1);
        reordered.splice(result.destination.index, 0, moved);
        onReorderSlides(reordered);
    };

    return (
        <>
            <div className="flex h-full w-72 flex-col border-e border-neutral-200 bg-white p-3">
                <div className="flex flex-col gap-y-2 pb-2 pt-1">
                    <MyButton
                        type="button"
                        buttonType="secondary"
                        scale="medium"
                        className="w-full"
                        onClick={() => setIsTypeSheetOpen(true)}
                    >
                        <Plus />
                        Add slide
                    </MyButton>
                    <MyButton
                        type="button"
                        buttonType="secondary"
                        scale="medium"
                        className="w-full"
                        onClick={onAiGenerateClick}
                    >
                        Generate with AI
                    </MyButton>
                </div>
                <Separator className="my-3 bg-gray-200" />
                <div className="mb-2 flex items-center justify-between px-1">
                    <h2 className="text-title text-neutral-900">{getTerminologyPlural(ContentTerms.Slides, SystemTerms.Slides)}</h2>
                    <div className="flex gap-1">
                        <button
                            className="rounded p-1.5 text-gray-500 transition-colors hover:bg-gray-100 hover:text-gray-700"
                            onClick={onExport}
                            title="Export Volt"
                        >
                            <ExportIcon width={18} height={18} />
                        </button>
                        <label
                            title="Import Volt"
                            className="cursor-pointer rounded p-1.5 text-gray-500 transition-colors focus-within:ring-2 focus-within:ring-ring/40 hover:bg-gray-100 hover:text-gray-700"
                        >
                            <ImportIcon width={18} height={18} />
                            <input
                                type="file"
                                aria-label="Import Volt"
                                onChange={onImport}
                                className="sr-only"
                                accept=".excalidraw,application/json"
                            />
                        </label>
                    </div>
                </div>
                <div className="flex-1 overflow-hidden">
                    <ScrollArea className="scrollbar-thin scrollbar-thumb-slate-300 h-full rounded-md">
                        <DragDropContext onDragEnd={handleDragEnd}>
                            <Droppable droppableId="slides">
                                {(provided) => (
                                    <ul
                                        ref={provided.innerRef}
                                        {...provided.droppableProps}
                                        className="space-y-2"
                                    >
                                        {slides.map((slide, index) => (
                                            <Draggable
                                                key={slide.id}
                                                draggableId={slide.id}
                                                index={index}
                                            >
                                                {(providedDraggable, snapshot) => (
                                                    <li
                                                        ref={providedDraggable.innerRef}
                                                        {...providedDraggable.draggableProps}
                                                        className={cn(
                                                            'group relative mb-2 flex h-28 cursor-pointer flex-col overflow-hidden rounded-lg border bg-white p-1.5 transition-colors',
                                                            slide.id === currentSlideId
                                                                ? 'border-primary-500 ring-1 ring-primary-500'
                                                                : 'border-neutral-200 hover:border-neutral-300'
                                                        )}
                                                        onClick={() => onSlideChange(slide.id)}
                                                    >
                                                        <div className="pointer-events-none flex-1"> {/* Ensure preview takes space */}
                                                            <SlideTypePreview slide={slide} />
                                                        </div>
                                                        {/* CONTROLS BAR - Ensure classes are correct for hover visibility */}
                                                        <div className="absolute bottom-0 start-0 end-0 flex items-center justify-between rounded-b-md border-t border-gray-200 bg-gray-50/80 px-1.5 py-1 transition-opacity duration-150 z-10 opacity-0 group-focus-within:opacity-100 group-hover:opacity-100 pointer-events-none group-focus-within:pointer-events-auto group-hover:pointer-events-auto">
                                                            <div
                                                                {...providedDraggable.dragHandleProps}
                                                                title={actionName('drag')}
                                                                className="cursor-grab rounded p-1 text-gray-400 hover:bg-gray-200 hover:text-gray-600 active:cursor-grabbing"
                                                            >
                                                                <DotsSixVertical className="h-4 w-4" />
                                                            </div>
                                                            <span className="text-xs font-medium text-gray-500">
                                                                {index + 1}
                                                            </span>
                                                            <button
                                                                className="rounded p-1 text-gray-400 transition-colors hover:bg-red-100 hover:text-red-600"
                                                                onClick={(e) => {
                                                                    e.stopPropagation(); // Prevent li's onClick
                                                                    onDeleteSlide(slide.id);
                                                                }}
                                                                title="Delete slide"
                                                            >
                                                                <Trash className="h-4 w-4" />
                                                            </button>
                                                        </div>
                                                    </li>
                                                )}
                                            </Draggable>
                                        ))}
                                        {provided.placeholder}
                                    </ul>
                                )}
                            </Droppable>
                        </DragDropContext>
                    </ScrollArea>
                </div>
            </div>

            <SlideTypeSheet
                open={isTypeSheetOpen}
                onOpenChange={setIsTypeSheetOpen}
                onSelectType={handleSelectSlideType}
            />
        </>
    );
};

export default memo(SlideList);
