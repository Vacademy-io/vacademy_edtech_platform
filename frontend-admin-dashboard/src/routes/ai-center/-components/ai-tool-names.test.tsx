/** Every AI tool has one plain name, the same on its card and its page, in every language. */
import { describe, expect, it, vi } from 'vitest';
import { fireEvent, render, screen } from '@testing-library/react';
import { readFileSync } from 'node:fs';
import { TASK_TYPE_BY_TOOL } from '../-utils/format';

const navigate = vi.fn();
vi.mock('@tanstack/react-router', () => ({ useNavigate: () => navigate }));
const { AiToolCards } = await import('./AiToolCards');

type Words = { [key: string]: Words | string };
const LANGUAGES = ['en', 'hi', 'fr', 'es', 'ar', 'ru', 'kk'];
const words = (language: string, namespace: string): Words =>
    JSON.parse(readFileSync(`public/locales/${language}/${namespace}.json`, 'utf8'));
const at = (from: Words, path: string) =>
    path
        .split('.')
        .reduce<
            Words | string | undefined
        >((node, key) => (typeof node === 'object' ? node[key] : undefined), from);

/** address of the tool → words of its page title → words of its card */
const TOOLS = [
    ['prompt', 'aiCenterVsmartPromptIndex', 'subOptions.assessment.fromTopic'],
    ['upload', 'aiCenterVsmartUploadIndex', 'subOptions.assessment.fromDocument'],
    ['audio', 'aiCenterVsmartAudioIndex', 'subOptions.assessment.fromAudio'],
    ['image', 'aiCenterVsmartImageIndex', 'subOptions.assessment.fromPhoto'],
    ['extract', 'aiCenterVsmartExtractIndex', 'subOptions.assessment.fromExistingPaper'],
    ['organizer', 'aiCenterVsmartOrganizerIndex', 'subOptions.assessment.pickQuestions'],
    ['sorter', 'aiCenterVsmartSorterIndex', 'subOptions.assessment.sortQuestions'],
    ['chat', 'aiCenterVsmartChatIndex', 'subOptions.assessment.chatWithDocument'],
    ['lecture', 'aiCenterVsmartLectureIndex', 'categories.lecture-plan'],
    ['feedback', 'aiCenterVsmartFeedbackIndex', 'categories.lecture-review'],
] as const;

describe('the AI tools', () => {
    it('are all on the list, each opening its own page', () => {
        render(<AiToolCards />);
        expect(screen.getAllByRole('button')).toHaveLength(TOOLS.length);
        for (const [tool, , card] of TOOLS) {
            fireEvent.click(screen.getByText(new RegExp(`${card.replaceAll('.', '\\.')}\\.title`)));
            expect(navigate).toHaveBeenLastCalledWith({ to: `/ai-center/ai-tools/vsmart-${tool}` });
        }
    });

    it.each(LANGUAGES)('have a name, a sentence and a list title in %s', (language) => {
        const cards = words(language, 'aiCenterAiToolsIndex');
        const lists = words(language, 'aiCenterFormat');
        for (const [tool, page, card] of TOOLS) {
            expect(at(words(language, page), 'navHeading'), `${tool} page`).toBeTruthy();
            expect(at(cards, `${card}.title`), `${tool} card`).toBeTruthy();
            expect(at(cards, `${card}.subtitle`), `${tool} sentence`).toBeTruthy();
            expect(at(lists, `taskListTitle.${tool}`), `${tool} list`).toBeTruthy();
        }
        expect(Object.keys(TASK_TYPE_BY_TOOL).sort()).toEqual(TOOLS.map(([tool]) => tool).sort());
    });
});
