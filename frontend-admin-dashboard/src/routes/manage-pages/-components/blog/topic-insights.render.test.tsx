import { describe, expect, it } from 'vitest';
import { fireEvent, render, screen } from '@testing-library/react';
import { TopicInsights } from './TopicInsights';
import type { FindWhy, ResearchTrail } from '../../-services/blog-topics-api';

const trail = (over: Partial<ResearchTrail> = {}): ResearchTrail => ({
    sources: [
        { key: 'autocomplete', label: 'Google search suggestions', count: 12 },
        { key: 'serp', label: 'Google results and People also ask', count: 0 },
    ],
    new_signals: 0,
    considered: 11,
    posts_checked: 28,
    score: 64,
    checks: [
        {
            key: 'volume',
            label: 'How many people search for it',
            result: 'Google Trends 40/100 against the other topics in the running',
            points: 6,
            max: 10,
        },
        {
            key: 'winnability',
            label: 'Chance to rank on Google',
            result: 'Difficulty 40/100 (medium)',
            points: 9,
            max: 15,
        },
        { key: 'momentum', label: 'Searches are rising', result: null, points: 2, max: 5 },
    ],
    top_results: [
        { title: 'Test paper checking', domain: 'catestseries.org', position: 1 },
        { title: 'Test series checking cost', domain: 'yourdomain.com', position: 2 },
    ],
    keyword: 'ca test series paper checking',
    questions: ['How fast is checking?'],
    target_page: '/pricing/',
    fills_gap: true,
    evidence: {
        searches: [
            { text: 'ca test series paper checking', where: 'Google suggests' },
            { text: 'ca test series paper checker' },
        ],
        questions: [
            {
                text: 'Is paid CA test series checking worth it?',
                url: 'https://reddit.com/r/x',
                where: 'reddit.com',
            },
        ],
    },
    summary:
        'Read 61 searches, questions and news; compared 11 topics; checked 28 existing posts so it is not a repeat.',
    ...over,
});
const why = {
    score: 64,
    reasons: ['Coaching institutes search for it and your website has no post on it yet'],
    versus: [],
    notes: [],
} as unknown as FindWhy;

describe('TopicInsights', () => {
    it('shows the real evidence and hides empty sources and counts', () => {
        render(<TopicInsights trail={trail()} why={why} />);
        expect(screen.getByText(/Coaching institutes search for it/)).toBeTruthy();
        expect(screen.getByText('ca test series paper checker')).toBeTruthy();
        expect(
            screen
                .getByText(/Is paid CA test series checking worth it/)
                .closest('a')
                ?.getAttribute('href')
        ).toBe('https://reddit.com/r/x');
        expect(screen.getByText(/#1 catestseries.org · #2 yourdomain.com/)).toBeTruthy();
        expect(screen.getByText(/Difficulty 40\/100/)).toBeTruthy();
        expect(
            screen.getByText('Google Trends 40/100 against the other topics in the running')
        ).toBeTruthy();
        expect(screen.getByText(/a selling page no post led to yet/)).toBeTruthy();
        expect(screen.getByText(/Read 61 searches/)).toBeTruthy();
        // the counts and the empty People-also-ask source are only under Details
        expect(screen.queryByText('Google results and People also ask')).toBeNull();
        expect(screen.queryByText(/Little real evidence/)).toBeNull();
        fireEvent.click(screen.getByText('Details'));
        expect(screen.getByText('Google results and People also ask')).toBeTruthy();
        expect(screen.getByText('Questions the post answers')).toBeTruthy();
    });

    it('says plainly when a topic rests on one search phrase', () => {
        render(
            <TopicInsights
                trail={trail({ evidence: { searches: [{ text: 'eklavvya pricing' }] } })}
                why={null}
            />
        );
        expect(screen.getByText(/one search phrase. Consider changing it/)).toBeTruthy();
    });

    it('still explains an older run saved before the evidence existed', () => {
        render(
            <TopicInsights trail={trail({ evidence: undefined, summary: undefined })} why={why} />
        );
        expect(screen.getByText(/Compared 11 topics; checked 28 existing posts/)).toBeTruthy();
        render(<TopicInsights trail={null} why={null} />);
        expect(screen.getByText('The research was not saved for this run.')).toBeTruthy();
    });
});
