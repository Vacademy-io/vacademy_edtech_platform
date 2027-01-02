/**
 * "Show translation" (side-by-side quiz translation): the quiz settings toggle and
 * what the save sends. Off by default; a save that does not know the setting keeps it.
 */
import { describe, it, expect, vi, afterEach } from 'vitest';
import { render, screen, fireEvent, cleanup } from '@testing-library/react';
import QuizSettingsPanel, { QuizSettings } from '../QuizSettingsPanel';
import { createQuizSlidePayload } from '../../utils/api-helpers';
import { Slide } from '../../types';

const baseSettings: QuizSettings = {
    timeLimitEnabled: false,
    timeLimitMinutes: 30,
    marksPerQuestion: 1,
    negativeMarkingEnabled: false,
    negativeMarking: 0,
    partialMarking: false,
    passPercentageEnabled: false,
    passPercentage: 50,
    reAttemptCountEnabled: false,
    reAttemptCount: 3,
    showAnswerAfterEachQuestion: false,
    showTranslation: false,
};

const slide = (quizSlide: Record<string, unknown> | null) =>
    ({
        id: 'slide-1',
        source_id: 'src-1',
        source_type: 'QUIZ',
        title: 'Quiz',
        image_file_id: '',
        description: '',
        status: 'DRAFT',
        slide_order: 0,
        is_loaded: true,
        new_slide: false,
        quiz_slide: quizSlide,
    }) as unknown as Slide;

afterEach(cleanup);

describe('Show translation — settings panel', () => {
    it('is not offered unless the institute has quiz translation on (the default)', () => {
        render(
            <QuizSettingsPanel
                settings={{ ...baseSettings, showTranslation: true }}
                onChange={() => {}}
                onSave={() => {}}
                isSaving={false}
            />
        );
        expect(screen.queryByLabelText('showTranslation')).toBeNull();
    });

    it('starts unticked and ticking it reports the switch on, nothing else', () => {
        const onChange = vi.fn();
        render(
            <QuizSettingsPanel
                settings={baseSettings}
                onChange={onChange}
                onSave={() => {}}
                isSaving={false}
                showTranslationOption
            />
        );
        const box = screen.getByLabelText('showTranslation') as HTMLInputElement;
        expect(box.checked).toBe(false);
        fireEvent.click(box);
        expect(onChange).toHaveBeenCalledWith({ ...baseSettings, showTranslation: true });
    });

    it('shows the stored value', () => {
        render(
            <QuizSettingsPanel
                settings={{ ...baseSettings, showTranslation: true }}
                onChange={() => {}}
                onSave={() => {}}
                isSaving={false}
                showTranslationOption
            />
        );
        expect((screen.getByLabelText('showTranslation') as HTMLInputElement).checked).toBe(true);
    });
});

describe('Show translation — save payload', () => {
    it('sends the value chosen in the panel', () => {
        const on = createQuizSlidePayload([], slide(null), { showTranslation: true });
        expect(on.quiz_slide).toMatchObject({ show_translation: true });
        const off = createQuizSlidePayload([], slide({ show_translation: true }), {
            showTranslation: false,
        });
        expect(off.quiz_slide).toMatchObject({ show_translation: false });
    });

    it('keeps what the slide has when the caller passes no settings (e.g. a rename)', () => {
        const kept = createQuizSlidePayload([], slide({ show_translation: true }));
        expect(kept.quiz_slide).toMatchObject({ show_translation: true });
    });

    it('sends null — "unchanged" — for a quiz saved before the setting existed', () => {
        const legacy = createQuizSlidePayload([], slide({ id: 'q', title: 'Quiz' }));
        expect(legacy.quiz_slide).toMatchObject({ show_translation: null });
    });
});
