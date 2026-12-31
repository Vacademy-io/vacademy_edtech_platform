/* eslint-disable */
// @ts-nocheck
import { sanitizeContentHtml } from '@/lib/sanitize-content-html';
import React, { useEffect, useMemo, useRef, useCallback } from 'react';
import { useForm } from 'react-hook-form';
import {
    Form,
    FormControl,
    FormField,
    FormItem,
    FormMessage,
    FormLabel,
} from '@/components/ui/form';
import { Checkbox } from '@/components/ui/checkbox';
import { RichTextEditor } from '@/components/editor/RichTextEditor';
import { ScrollArea } from '@/components/ui/scroll-area';
import { useSlideStore } from '@/stores/Slides/useSlideStore'; // Adjust path
import debounce from 'lodash.debounce'; // Import debounce
import { Button } from '@/components/ui/button';
import { Plus, Trash } from '@phosphor-icons/react';
import { toast } from 'sonner';

// Assuming QuestionFormData and SlideTypeEnum are from your types file
import type { QuestionFormData } from '@/components/common/slides/utils/types'; // Import QuestionFormData as type
import { SlideTypeEnum } from '@/components/common/slides/utils/types';

interface QuizSlideProps {
    formdata: QuestionFormData; // Initial data for the form
    questionType: SlideTypeEnum.Quiz | SlideTypeEnum.Feedback;
    className?: string;
    currentSlideId: string;
    isPresentationMode?: boolean;
    /** MCQM: more than one option can be marked correct. */
    multipleCorrect?: boolean;
    /** Shown on a free-text slide whose question type and answer key are kept as loaded. */
    preservedTypeLabel?: string;
}

export const QuizSlide: React.FC<QuizSlideProps> = ({
    formdata,
    questionType,
    className,
    currentSlideId,
    isPresentationMode = false,
    multipleCorrect = false,
    preservedTypeLabel,
}) => {
    const { updateQuizFeedbackSlide } = useSlideStore();

    // console.log(`[QuizSlide] ID: ${currentSlideId}, PresentationMode: ${isPresentationMode}, Received formdata:`, JSON.parse(JSON.stringify(formdata)));

    const form = useForm<QuestionFormData>({
        defaultValues: formdata || {
            questionName: '',
            singleChoiceOptions: [],
            feedbackAnswer: '',
        },
    });

    const { control, getValues, setValue, watch, reset } = form;

    // Using watch() on the entire form could be expensive.
    // It's better to use useEffect with specific field watches or a debounced submit.
    const watchedFormValues = watch();

    // Use refs to store previous values for comparison and track initialization
    const hasInitialized = useRef(false);
    const previousSlideId = useRef(currentSlideId);
    const previousFormValues = useRef<QuestionFormData>(watchedFormValues);

    useEffect(() => {
        // Only reset if the slide ID changed (different slide) or if this is the first initialization
        const slideChanged = previousSlideId.current !== currentSlideId;

        if (!hasInitialized.current || slideChanged) {
            const resetData = formdata || { questionName: '', singleChoiceOptions: [], feedbackAnswer: '' };
            reset(resetData);

            // Initialize the previous form values ref
            previousFormValues.current = resetData;

            hasInitialized.current = true;
            previousSlideId.current = currentSlideId;
        }
    }, [formdata, reset, currentSlideId]);

    // Function to update store - called on blur events instead of during typing
    const updateStoreIfChanged = useCallback((data: QuestionFormData) => {
        if (!isPresentationMode && hasInitialized.current) {
            const hasChanged = JSON.stringify(previousFormValues.current) !== JSON.stringify(data);
            if (hasChanged) {
                // console.log("QuizSlide: Update to store for slide", currentSlideId, data);
                updateQuizFeedbackSlide(currentSlideId, data);
                previousFormValues.current = data;
            }
        }
    }, [currentSlideId, isPresentationMode, updateQuizFeedbackSlide]);

    // Handle blur events for question name editor
    const handleQuestionNameBlur = useCallback(() => {
        const currentValues = getValues();
        updateStoreIfChanged(currentValues);
    }, [getValues, updateStoreIfChanged]);

    // Handle blur events for option editors
    const handleOptionBlur = useCallback(() => {
        const currentValues = getValues();
        updateStoreIfChanged(currentValues);
    }, [getValues, updateStoreIfChanged]);

    // Update store immediately for option changes (adding/removing/selecting) since these don't involve typing
    const lastOptionsLength = useRef(watchedFormValues.singleChoiceOptions?.length || 0);
    useEffect(() => {
        if (hasInitialized.current) {
            const currentValues = getValues();
            const currentOptions = currentValues.singleChoiceOptions || [];
            const previousOptions = previousFormValues.current.singleChoiceOptions || [];

            // Check for structural changes (length change or selection change)
            const lengthChanged = currentOptions.length !== previousOptions.length;
            const selectionChanged = currentOptions.some((opt, idx) =>
                opt.isSelected !== previousOptions[idx]?.isSelected
            );

            if (lengthChanged || selectionChanged) {
                updateStoreIfChanged(currentValues);
            }

            lastOptionsLength.current = currentOptions.length;
        }
    }, [watchedFormValues.singleChoiceOptions, getValues, updateStoreIfChanged]);

    const handleOptionSelectionChange = (optionIndex: number) => {
        if (isPresentationMode) return;

        const currentOptions = getValues('singleChoiceOptions') || [];
        const isCurrentlySelected = currentOptions[optionIndex]?.isSelected;

        const updatedOptions = currentOptions.map((option: any, index: number) => ({
            ...option,
            isSelected:
                index === optionIndex
                    ? !isCurrentlySelected
                    : multipleCorrect
                      ? !!option.isSelected
                      : false,
        }));

        setValue('singleChoiceOptions', updatedOptions, {
            shouldDirty: true,
            shouldValidate: true,
        });
    };

    const handleAddOption = () => {
        const currentOptions = getValues('singleChoiceOptions') || [];
        if (currentOptions.length >= 5) {
            toast.info('You can add a maximum of 5 options.');
            return;
        }
        const newOption = {
            id: `temp-opt-${Date.now()}`,
            name: '',
            isSelected: false,
        };
        setValue('singleChoiceOptions', [...currentOptions, newOption], {
            shouldDirty: true,
            shouldValidate: true,
        });
    };

    const handleRemoveOption = (indexToRemove: number) => {
        const currentOptions = getValues('singleChoiceOptions') || [];
        if (currentOptions.length <= 2) {
            toast.info('You need at least 2 options for a quiz.');
            return;
        }
        const updatedOptions = currentOptions.filter((_, index) => index !== indexToRemove);
        setValue('singleChoiceOptions', updatedOptions, {
            shouldDirty: true,
            shouldValidate: true,
        });
    };

    if (isPresentationMode) {
        const displayData = formdata || {};
        // console.log(`[QuizSlide] Presentation Mode - ID: ${currentSlideId}, DisplayData:`, JSON.parse(JSON.stringify(displayData)));

        return (
            <div
                className={`relative flex size-full flex-col items-center justify-center overflow-hidden ${className}`}
                style={{ boxSizing: 'border-box' }}
            >
                <ScrollArea className="size-full">
                    <div className="mx-auto w-full max-w-4xl px-4 py-6 text-start sm:px-6 md:px-8 lg:py-8">
                        {displayData?.questionName && (
                            <div className="mb-6 lg:mb-8">
                                <p className="mb-2 text-body text-neutral-500">
                                    {questionType === SlideTypeEnum.Quiz
                                        ? 'Interactive Quiz'
                                        : 'Feedback Poll'}
                                </p>
                                <h2
                                    className="text-xl font-semibold leading-tight text-neutral-900 sm:text-2xl md:text-3xl lg:text-4xl"
                                    dangerouslySetInnerHTML={{
                                        __html: sanitizeContentHtml(displayData.questionName),
                                    }}
                                />
                            </div>
                        )}

                        {questionType === SlideTypeEnum.Quiz &&
                            displayData?.singleChoiceOptions &&
                            Array.isArray(displayData.singleChoiceOptions) && (
                                // Room at the bottom so the answers bar never covers the last option.
                                <ol className="space-y-3 pb-24">
                                    {displayData.singleChoiceOptions.map(
                                        (option: any, index: number) => (
                                            <li
                                                key={option.id || `option-${index}`}
                                                className="flex min-h-14 items-start gap-3 rounded-xl border border-neutral-200 bg-white p-3 lg:gap-4 lg:p-4"
                                            >
                                                <span className="flex size-7 shrink-0 items-center justify-center rounded-full bg-neutral-100 text-body font-semibold text-neutral-700 lg:size-8 lg:text-lg">
                                                    {String.fromCharCode(65 + index)}
                                                </span>
                                                <span
                                                    className="mt-0.5 min-w-0 whitespace-normal break-words text-body font-medium text-neutral-800 lg:text-lg"
                                                    dangerouslySetInnerHTML={{
                                                        __html: sanitizeContentHtml(
                                                            option.name || 'Option text missing'
                                                        ),
                                                    }}
                                                />
                                            </li>
                                        )
                                    )}
                                </ol>
                            )}

                        {questionType === SlideTypeEnum.Feedback && (
                            <div>
                                <p className="mb-3 text-body text-neutral-600">
                                    Your feedback is valuable!
                                </p>
                                {displayData?.feedbackAnswer ? (
                                    <div className="rounded-xl border border-neutral-200 bg-white p-4 lg:p-6">
                                        <p
                                            className="text-body leading-relaxed text-neutral-800 lg:text-base"
                                            dangerouslySetInnerHTML={{
                                                __html: sanitizeContentHtml(displayData.feedbackAnswer),
                                            }}
                                        />
                                    </div>
                                ) : (
                                    <p className="rounded-xl bg-neutral-50 p-8 text-center text-body text-neutral-600 lg:p-12">
                                        Feedback area - participants can share their thoughts here
                                    </p>
                                )}
                            </div>
                        )}

                        {!(
                            displayData?.questionName ||
                            (questionType === SlideTypeEnum.Quiz &&
                                displayData?.singleChoiceOptions?.length > 0) ||
                            (questionType === SlideTypeEnum.Feedback && displayData?.feedbackAnswer)
                        ) && (
                            <p className="py-12 text-center text-body text-neutral-500">
                                This slide is awaiting content
                            </p>
                        )}
                    </div>
                </ScrollArea>
            </div>
        );
    }

    const currentOptions = watch('singleChoiceOptions') || [];

    return (
        <div className="relative size-full overflow-hidden">
            <ScrollArea className="size-full">
            <Form {...form}>
                    <form className={`space-y-6 p-6 lg:p-8 ${className}`}>
                        <div className="rounded-lg border border-neutral-200 bg-white p-5">
                            <FormLabel className="mb-3 block text-subtitle font-semibold text-neutral-900">
                            Question Title/Prompt
                        </FormLabel>
                        <FormField
                            control={control}
                            name="questionName"
                            render={({ field }) => (
                                <FormItem className="w-full">
                                    <FormControl>
                                            <div className="overflow-hidden rounded-lg border border-neutral-200 bg-white">
                                        <RichTextEditor
                                            value={field.value || ''}
                                            onChange={field.onChange}
                                            onBlur={handleQuestionNameBlur}
                                            placeholder="Type your question or prompt here..."
                                            minHeight={120}
                                        />
                                            </div>
                                    </FormControl>
                                    <FormMessage />
                                </FormItem>
                            )}
                        />
                    </div>

                    {questionType === SlideTypeEnum.Quiz && (
                            <div className="rounded-lg border border-neutral-200 bg-white p-5 space-y-4">
                                <FormLabel className="mb-3 block text-subtitle font-semibold text-neutral-900">
                                {multipleCorrect
                                    ? 'Answer Options (Mark every correct one)'
                                    : 'Answer Options (Mark the correct one)'}
                            </FormLabel>
                            {Array.isArray(currentOptions) &&
                                currentOptions.length > 0 &&
                                !currentOptions.some((option: any) => option?.isSelected) && (
                                    <p className="rounded-lg border border-warning-200 bg-warning-50 px-3 py-2 text-sm font-medium text-warning-700">
                                        Poll – no correct answer. Responses are not scored; mark an
                                        option as correct to grade this question.
                                    </p>
                                )}
                            {Array.isArray(currentOptions) &&
                                currentOptions.map((option: any, idx: number) => (
                                    <div
                                        key={option?.id || `edit-option-${idx}`}
                                            className={`rounded-lg border p-3 ${
                                            option?.isSelected
                                                ? 'border-primary-500 ring-1 ring-inset ring-primary-500'
                                                : 'border-neutral-200'
                                        }`}
                                    >
                                            <div className="flex items-start gap-3">
                                                <div className="flex items-center pt-2">
                                            <FormField
                                                control={control}
                                                name={`singleChoiceOptions.${idx}.isSelected`}
                                                render={({ field }) => (
                                                    <FormItem className="flex items-center">
                                                        <FormControl>
                                                            <Checkbox
                                                                checked={!!field.value}
                                                                onCheckedChange={() =>
                                                                    handleOptionSelectionChange(idx)
                                                                }
                                                            />
                                                        </FormControl>
                                                    </FormItem>
                                                )}
                                            />
                                                    <span className="ms-3 w-4 text-body font-semibold text-neutral-600">
                                                        {String.fromCharCode(65 + idx)}
                                            </span>
                                        </div>
                                        <FormField
                                            control={control}
                                            name={`singleChoiceOptions.${idx}.name`}
                                            render={({ field }) => (
                                                <FormItem className="flex-1">
                                                    <FormControl>
                                                                <div className="overflow-hidden rounded-lg border border-neutral-200 bg-white">
                                                        <RichTextEditor
                                                            value={field.value || ''}
                                                            onChange={field.onChange}
                                                            onBlur={handleOptionBlur}
                                                            placeholder={`Option ${String.fromCharCode(65 + idx)} content`}
                                                            minHeight={80}
                                                            className="text-sm"
                                                        />
                                                                </div>
                                                    </FormControl>
                                                    <FormMessage />
                                                </FormItem>
                                            )}
                                        />
                                        <Button
                                            type="button"
                                            variant="ghost"
                                            size="icon"
                                                    className="mt-1 size-8 shrink-0 text-neutral-500 hover:bg-danger-50 hover:text-danger-600"
                                            onClick={() => handleRemoveOption(idx)}
                                            title="Remove Option"
                                        >
                                            <Trash size={16} />
                                        </Button>
                                            </div>
                                    </div>
                                ))}
                            <Button
                                type="button"
                                variant="outline"
                                className="w-full border-dashed"
                                onClick={handleAddOption}
                            >
                                    <Plus size={16} /> Add Option
                            </Button>
                        </div>
                    )}

                    {questionType === SlideTypeEnum.Feedback && (
                            <div className="rounded-lg border border-neutral-200 bg-white p-5">
                                <FormLabel className="mb-3 block text-subtitle font-semibold text-neutral-900">
                                Feedback Area Configuration
                            </FormLabel>
                            {preservedTypeLabel && (
                                <p className="mb-4 text-caption text-neutral-600">
                                    {preservedTypeLabel} question. Its answer key is kept as saved;
                                    only the question text can be edited here.
                                </p>
                            )}
                            <FormField
                                control={control}
                                    name="feedbackAnswer"
                                render={({ field }) => (
                                    <FormItem className="w-full">
                                        <FormControl>
                                                <div className="overflow-hidden rounded-lg border border-neutral-200 bg-white">
                                            <RichTextEditor
                                                value={field.value || ''}
                                                onChange={field.onChange}
                                                onBlur={handleQuestionNameBlur}
                                                placeholder="Configure feedback prompt or display area..."
                                                minHeight={120}
                                            />
                                                </div>
                                        </FormControl>
                                        <FormMessage />
                                    </FormItem>
                                )}
                            />
                        </div>
                    )}
                </form>
            </Form>
        </ScrollArea>
        </div>
    );
};
