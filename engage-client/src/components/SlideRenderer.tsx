// src/components/SlideRenderer.tsx
import React from 'react';
import { type Slide, SlideSourceType, type UserSession } from '../types';
import { ExcalidrawViewer } from './ExcalidrawViewer';
import { QuizInteraction } from './QuizInteraction';
// import { FeedbackInteraction } from './FeedbackInteraction'; // If distinct
import { Card, CardContent, CardHeader, CardTitle } from '@/components/ui/card';
import { FileQuestion } from 'lucide-react';

interface SlideRendererProps {
  currentSlide: Slide;
  sessionState: UserSession; // Pass the whole session state for context
}

export const SlideRenderer: React.FC<SlideRendererProps> = ({ currentSlide, sessionState }) => {
  if (!sessionState.sessionData) {
    // Should not happen if a slide is being rendered, but good for safety
    return <div className="p-4 text-center text-red-500">Session data unavailable.</div>;
  }
  
  // Drawings need a fixed-height box (4rem = header). dvh follows the visible area on phones.
  const slideContainerStyle = "w-full h-[calc(100vh-4rem)] supports-[height:100dvh]:h-[calc(100dvh-4rem)] flex items-center justify-center p-2 sm:p-4";
  // Questions grow with their content and the page scrolls. The child's my-auto centres a short card
  // but lets a tall one start at the top, so the question and timer are never cut off (L12).
  const questionContainerStyle = "w-full min-h-[calc(100vh-4rem)] supports-[height:100dvh]:min-h-[calc(100dvh-4rem)] flex flex-col p-2 sm:p-4";

  switch (currentSlide.source) {
    case SlideSourceType.Excalidraw:
      return (
        <div className={slideContainerStyle + " bg-slate-200"}>
          <div className="w-full h-full max-w-6xl">
            <ExcalidrawViewer
              key={currentSlide.id}
              fileId={currentSlide.source_id}
              slideTitle={currentSlide.title}
            />
          </div>
        </div>
      );

    case SlideSourceType.Question:
      if (currentSlide.added_question) {
        // Assuming Feedback might also use 'question' source and have added_question
        // Differentiate by slide title, or a specific field if backend provides it.
        // For now, using QuizInteraction for any 'question' type.
        // if (currentSlide.title.toLowerCase().includes("feedback")) {
        //   return <FeedbackInteraction questionData={currentSlide.added_question} ... />;
        // }
        return (
            <div className={questionContainerStyle + " bg-transparent"}>
              <div className="w-full my-auto">
                 <QuizInteraction
                    key={currentSlide.id}
                    questionData={currentSlide.added_question}
                    sessionId={sessionState.sessionId}
                    slideId={currentSlide.id}
                    username={sessionState.username}
                    participantToken={sessionState.participantToken}
                    studentAttemptsAllowed={sessionState.sessionData.student_attempts || 1}
                    defaultSecondsForQuestion={sessionState.sessionData.default_seconds_for_question || 0}
                    slideStartTimestamp={sessionState.sessionData.slide_start_timestamp || null}
                    clockOffsetMs={sessionState.clockOffsetMs}
                    liveWordCloud={sessionState.wordCloud?.slide_id === currentSlide.id ? sessionState.wordCloud : null}
                />
              </div>
            </div>
        );
      } else {
        // This block is executed if source is "question" but added_question is missing
        console.error("[SlideRenderer] Slide source is 'question' but added_question is missing:", currentSlide.id);
        return (
            <div className={slideContainerStyle}>
                <Card className="max-w-md text-center">
                    <CardHeader>
                        <FileQuestion className="mx-auto size-12 text-amber-500 mb-2"/>
                        <CardTitle>Question Data Missing</CardTitle> {/* More specific title */}
                    </CardHeader>
                    <CardContent>
                        <p className="text-slate-600">This question could not be loaded. Please wait for the presenter to continue.</p>
                    </CardContent>
                </Card>
            </div>
        );
      }

    default:
      return (
        <div className={slideContainerStyle}>
            <Card className="max-w-md text-center">
                <CardHeader>
                    <CardTitle>Unsupported Slide</CardTitle>
                </CardHeader>
                <CardContent>
                     <p className="text-slate-600">This slide type ({currentSlide.source}) is not yet supported for display.</p>
                     <p className="text-sm text-muted-foreground mt-1">Slide: {currentSlide.title}</p>
                </CardContent>
            </Card>
        </div>
      );
  }
};