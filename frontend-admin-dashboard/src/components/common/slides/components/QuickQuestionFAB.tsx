import React, { useState, useId } from 'react';
import { Button } from '@/components/ui/button';
import { Popover, PopoverContent, PopoverTrigger } from '@/components/ui/popover';
import { Input } from '@/components/ui/input';
import { Label } from '@/components/ui/label';
import { Segmented } from '@/components/design-system/segmented';
import { Plus, X } from '@phosphor-icons/react';
import { Tabs, TabsContent, TabsList, TabsTrigger } from '@/components/ui/tabs';
import { toast } from 'sonner';
import { createNewSlide } from '../utils/util';
import { SlideTypeEnum } from '../utils/types';
import type { Slide as AppSlide, QuizSlideData } from '../utils/types';
import { actionName } from '@/lib/action-names';

export type InsertionBehavior = 'next' | 'end';

interface QuickQuestionFABProps {
    onAddQuickQuestion: (slideData: AppSlide, insertionBehavior: InsertionBehavior) => void;
    disabled?: boolean;
}

export const QuickQuestionFAB: React.FC<QuickQuestionFABProps> = ({
    onAddQuickQuestion,
    disabled,
}) => {
    const [isOpen, setIsOpen] = useState(false);
    const [questionText, setQuestionText] = useState('');
    const [options, setOptions] = useState(['', '', '', '']);
    const [insertionBehavior, setInsertionBehavior] = useState<InsertionBehavior>('next');
    const formId = useId();

    const handleAddOption = () => {
        if (options.length < 5) {
            setOptions([...options, '']);
        } else {
            toast.info('You can add a maximum of 5 options.');
        }
    };

    const handleRemoveOption = (index: number) => {
        if (options.length > 2) {
            const newOptions = [...options];
            newOptions.splice(index, 1);
            setOptions(newOptions);
        } else {
            toast.info('You need at least 2 options for a quiz.');
        }
    };

    const handleOptionChange = (index: number, value: string) => {
        const newOptions = [...options];
        newOptions[index] = value;
        setOptions(newOptions);
    };

    const resetForm = () => {
        setQuestionText('');
        setOptions(['', '', '', '']);
        setInsertionBehavior('next');
    };

    const handleSubmit = (type: 'poll' | 'question') => {
        if (!questionText.trim()) {
            toast.error('Question text cannot be empty.');
            return;
        }

        let newSlide: AppSlide;

        if (type === 'poll') {
            newSlide = createNewSlide(SlideTypeEnum.Feedback);
            // For feedback slides, the question text is stored in `questionName` within `elements`.
            (newSlide as QuizSlideData).elements = {
                ...((newSlide as QuizSlideData).elements || {}),
                questionName: questionText,
                feedbackAnswer: '', // Default empty answer field
            };
        } else {
            // type === 'question'
            if (options.some((opt) => !opt.trim())) {
                toast.error('All option fields must be filled out.');
                return;
            }
            newSlide = createNewSlide(SlideTypeEnum.Quiz);
            (newSlide as QuizSlideData).elements = {
                questionName: questionText,
                singleChoiceOptions: options.map((opt, index) => ({
                    id: `temp-opt-${Date.now()}-${index}`,
                    name: opt,
                    isSelected: false,
                })),
                timeLimit: 60,
            };
        }

        onAddQuickQuestion(newSlide, insertionBehavior);
        resetForm();
        setIsOpen(false);
    };

    return (
        <Popover open={isOpen} onOpenChange={setIsOpen}>
            <PopoverTrigger asChild>
                <Button
                    className="fixed bottom-16 end-5 z-[1003] size-14 rounded-full shadow-lg"
                    size="icon"
                    disabled={disabled}
                    title="Add a Quick Question"
                >
                    <Plus
                        className={`transition-transform duration-200 motion-reduce:transition-none ${isOpen ? 'rotate-45' : ''}`}
                        size={24}
                    />
                </Button>
            </PopoverTrigger>
            <PopoverContent
                className="z-[2000] me-5 w-[380px] overflow-hidden rounded-xl p-0 shadow-lg"
                align="end"
            >
                <Tabs defaultValue="question" className="w-full">
                    <div className="flex items-center justify-between gap-3 border-b border-neutral-200 px-4 py-3">
                        <h3 className="text-subtitle font-semibold text-neutral-900">
                            Quick Question
                        </h3>
                        <TabsList>
                            <TabsTrigger value="question">Quiz</TabsTrigger>
                            <TabsTrigger value="poll">Poll</TabsTrigger>
                        </TabsList>
                    </div>

                    <div className="space-y-4 p-4">
                        <TabsContent value="question" className="m-0 space-y-4">
                            <div className="space-y-2">
                                <Label htmlFor={`q-text-${formId}`}>Quiz Question</Label>
                                <Input
                                    id={`q-text-${formId}`}
                                    value={questionText}
                                    onChange={(e) => setQuestionText(e.target.value)}
                                    placeholder="e.g., What is the capital of France?"
                                />
                            </div>
                            <div className="space-y-3">
                                <Label>Answer Options</Label>
                                <div className="space-y-2">
                                    {options.map((opt, index) => (
                                        <div key={index} className="group flex items-center gap-2">
                                            <div className="w-4 shrink-0 text-body font-semibold text-neutral-600">
                                                {String.fromCharCode(65 + index)}
                                            </div>
                                            <Input
                                                value={opt}
                                                onChange={(e) =>
                                                    handleOptionChange(index, e.target.value)
                                                }
                                                placeholder={`Option ${index + 1}`}
                                                className="flex-1"
                                            />
                                            <Button
                                                title={actionName('remove')}
                                                variant="ghost"
                                                size="icon"
                                                className="size-8 shrink-0 text-neutral-500 hover:bg-danger-50 hover:text-danger-600"
                                                onClick={() => handleRemoveOption(index)}
                                            >
                                                <X size={14} />
                                            </Button>
                                        </div>
                                    ))}
                                </div>
                                <Button
                                    variant="outline"
                                    size="sm"
                                    className="w-full border-dashed"
                                    onClick={handleAddOption}
                                >
                                    <Plus size={12} /> Add Option
                                </Button>
                            </div>
                            <Button className="w-full" onClick={() => handleSubmit('question')}>
                                Launch Quiz Question
                            </Button>
                        </TabsContent>

                        <TabsContent value="poll" className="m-0 space-y-4">
                            <div className="space-y-2">
                                <Label htmlFor={`poll-text-${formId}`}>Poll Question</Label>
                                <Input
                                    id={`poll-text-${formId}`}
                                    value={questionText}
                                    onChange={(e) => setQuestionText(e.target.value)}
                                    placeholder="e.g., What topics should we cover next?"
                                />
                            </div>
                            <p className="text-caption text-neutral-600">
                                Participants can type short text responses for opinions or feedback.
                            </p>

                            <Button className="w-full" onClick={() => handleSubmit('poll')}>
                                Launch Feedback Poll
                            </Button>
                        </TabsContent>
                        <div className="border-t border-neutral-200 pt-4">
                            <Label id={`placement-${formId}`} className="mb-2 block">
                                Placement
                            </Label>
                            <Segmented<InsertionBehavior>
                                asRadio
                                labelledBy={`placement-${formId}`}
                                value={insertionBehavior}
                                onChange={setInsertionBehavior}
                                options={[
                                    { value: 'next', label: 'After This' },
                                    { value: 'end', label: 'At The End' },
                                ]}
                            />
                        </div>
                    </div>
                </Tabs>
            </PopoverContent>
        </Popover>
    );
};
