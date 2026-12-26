import { render, screen } from '@testing-library/react';
import { describe, expect, it } from 'vitest';
import { AssignmentTypedAnswers } from './assignment-typed-answers';

describe('AssignmentTypedAnswers', () => {
    it('shows each question with what the learner typed or chose', () => {
        render(
            <AssignmentTypedAnswers
                answers={[
                    {
                        question_id: 'q1',
                        question_text: 'Décrivez votre week-end.',
                        answer_text: 'Samedi, je suis allé au marché.\nLe lendemain, je me suis reposé.',
                    },
                    {
                        question_id: 'q2',
                        question_text: 'Choose the auxiliaries',
                        selected_option_texts: ['être', 'avoir'],
                    },
                ]}
            />
        );

        expect(screen.getByText('Typed Answers (2)')).toBeTruthy();
        expect(screen.getByText('1. Décrivez votre week-end.')).toBeTruthy();
        expect(screen.getByText(/Le lendemain, je me suis reposé\./)).toBeTruthy();
        expect(screen.getByText('2. Choose the auxiliaries')).toBeTruthy();
        expect(screen.getByText('être')).toBeTruthy();
        expect(screen.getByText('avoir')).toBeTruthy();
    });

    it('shows nothing when only files were submitted', () => {
        const { container } = render(<AssignmentTypedAnswers answers={[]} />);
        expect(container.textContent).toBe('');
    });
});
