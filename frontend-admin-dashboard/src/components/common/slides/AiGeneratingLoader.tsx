import React, { useState, useEffect } from 'react';
import {
    StopCircle,
    Waveform,
    PaperPlaneTilt,
    Question,
    FileText,
    Brain,
    CheckCircle,
    FileArrowUp,
    ArrowsClockwise,
    Stack,
} from '@phosphor-icons/react';
import { AiMark } from '@/components/design-system/ai-mark';
import { cn } from '@/lib/utils';

export const aiSteps = [
    { text: 'Analyzing your topic...', icon: Brain },
    { text: 'Structuring the outline...', icon: FileText },
    { text: 'Drafting content for each slide...', icon: AiMark },
    { text: 'Creating assessment questions...', icon: Question },
    { text: 'Finalizing your Volt...', icon: CheckCircle },
];

export const pptSteps = [
    { text: 'Uploading your Volt...', icon: FileArrowUp },
    { text: 'Converting file format...', icon: ArrowsClockwise },
    { text: 'Extracting slides and content...', icon: Stack },
    { text: 'Processing images and text...', icon: AiMark },
    { text: 'Finalizing your new slides...', icon: CheckCircle },
];

export const finishSessionSteps = [
    { text: 'Ending session on server...', icon: StopCircle },
    { text: 'Transcribing audio...', icon: Waveform },
    { text: 'Sending summary...', icon: PaperPlaneTilt },
];

interface Step {
    text: string;
    icon?: React.ComponentType<{ className?: string }>;
}

interface AiGeneratingLoaderProps {
    title?: string;
    description?: string;
    steps: Step[];
}

export const AiGeneratingLoader = ({
    title = 'Generating your Volt',
    description = 'Our AI is crafting your content. This may take a moment.',
    steps,
}: AiGeneratingLoaderProps) => {
    const [currentStepIndex, setCurrentStepIndex] = useState(0);

    useEffect(() => {
        // This simulates progress. The total duration is roughly in line with the expected wait time.
        const stepDuration = Math.max(1000, 50000 / steps.length); // Aim for a ~50s total time
        const interval = setInterval(() => {
            setCurrentStepIndex((prev) => {
                if (prev < steps.length - 1) {
                    return prev + 1;
                }
                clearInterval(interval); // Stop interval on the last step
                return prev;
            });
        }, stepDuration);

        return () => clearInterval(interval);
    }, [steps.length]);

    return (
        <div className="flex min-h-[350px] flex-col items-center justify-center space-y-4 rounded-lg bg-white p-8">
            <AiMark className="size-10 animate-pulse text-neutral-500" />
            <h2 className="text-center text-h3 text-neutral-900">{title}</h2>
            <p className="px-4 text-center text-body text-neutral-600">{description}</p>

            <div className="w-full space-y-3 px-4 pt-2">
                {steps.map((step, index) => {
                    // A step without an icon must not crash the loader (React cannot render undefined)
                    const Icon = step.icon ?? AiMark;
                    const isActive = index === currentStepIndex;
                    const isCompleted = index < currentStepIndex;

                    return (
                        <div
                            key={index}
                            className="flex items-center space-x-4 transition-all duration-300"
                        >
                            <div className="flex size-8 items-center justify-center">
                                {isCompleted ? (
                                    <CheckCircle className="size-5 text-success-600" />
                                ) : (
                                    <Icon
                                        className={cn(
                                            'size-5',
                                            isActive
                                                ? 'animate-pulse text-neutral-900'
                                                : 'text-neutral-400'
                                        )}
                                    />
                                )}
                            </div>
                            <span
                                className={cn(
                                    'text-body',
                                    isActive ? 'font-medium text-neutral-900' : 'text-neutral-600'
                                )}
                            >
                                {step.text}
                            </span>
                        </div>
                    );
                })}
            </div>
        </div>
    );
};
