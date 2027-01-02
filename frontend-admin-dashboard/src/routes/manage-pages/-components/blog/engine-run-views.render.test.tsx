import { describe, expect, it, vi } from 'vitest';
import { fireEvent, render, screen } from '@testing-library/react';
import { RunProgress, RunRow, runStatus, visibleSteps } from './EngineRunViews';
import type { EngineRun } from '../../-services/blog-topics-api';

const STEPS = ['find', 'context', 'brief', 'plan', 'collect', 'group', 'measure', 'rank', 'research', 'outline', 'write',
    'check', 'images', 'seo', 'save'];

const run = (over: Partial<EngineRun> = {}): EngineRun => ({
    id: 'r1', day: '2026-12-22', at: '2026-12-22T08:11:00Z', by: 'admin', group: 'compare',
    status: 'drafted', credits: 11.7, post_id: 'p1', post_title: 'Multilingual Voice AI in India',
    topic_title: 'Which Indian languages voice AI handles', topic_keyword: 'multilingual voice ai india',
    ...over,
});

describe('run status follows the post as it is now', () => {
    it('a draft published later shows Published, not Draft to review', () => {
        expect(runStatus(run({ post_status: 'published' })).label).toBe('Published');
        expect(runStatus(run({ post_status: 'drafted' })).label).toBe('Draft to review');
        expect(runStatus(run({ post_status: 'archived' })).label).toBe('Taken down');
        expect(runStatus(run({ post_status: 'deleted' })).label).toBe('Deleted');
        expect(runStatus(run({ status: 'skipped', post_id: undefined })).label).toBe('Skipped');
    });

    it('a published post links to the website and hides the old fact-check note', () => {
        render(<RunRow run={run({ post_status: 'published', needs_review: true, post_url: 'https://yourdomain.com/blog/x/' })} onOpenPost={vi.fn()} />);
        expect(screen.getByText('Published')).toBeTruthy();
        expect(screen.getByText('View on website').closest('a')?.getAttribute('href')).toBe('https://yourdomain.com/blog/x/');
        expect(screen.queryByText(/fact check flagged/)).toBeNull();
    });
});

describe('why this topic', () => {
    it('shows the reasons and what it beat', () => {
        render(
            <RunRow
                run={run({ why: { score: 72, reasons: ['1,900 searches a month in India'], notes: [],
                                  versus: [{ id: 't2', title: 'AI calling cost', score: 60, lost_on: 'fewer searches' }] } })}
                onOpenPost={vi.fn()}
            />
        );
        fireEvent.click(screen.getByText('How this topic was chosen'));
        expect(screen.getByText(/1,900 searches a month in India/)).toBeTruthy(); // the headline
        fireEvent.click(screen.getByText('Details'));
        expect(screen.getByText('AI calling cost')).toBeTruthy();
        expect(screen.getByText(/keyword/)).toBeTruthy();
    });

    it('says so when an older run has no reasons saved', () => {
        render(<RunRow run={run({ why: null })} onOpenPost={vi.fn()} />);
        fireEvent.click(screen.getByText('How this topic was chosen'));
        expect(screen.getByText('The research was not saved for this run.')).toBeTruthy();
    });
});

describe('progress', () => {
    it('shows each step in plain words with the current one', () => {
        render(<RunProgress steps={STEPS} current="write" since={new Date().toISOString()} hasContext isWebsite />);
        expect(screen.getByText('Writing a post now')).toBeTruthy();
        expect(screen.getByText('Writing the article')).toBeTruthy();
        expect(screen.getByText('Reading what you asked it to write about')).toBeTruthy();
        // a website engine has no money plan step
        expect(screen.queryByText('Working out what makes you money')).toBeNull();
    });

    it('leaves out steps that do not apply', () => {
        expect(visibleSteps(STEPS, false, false)).not.toContain('context');
        expect(visibleSteps(STEPS, false, false)).not.toContain('find');
        expect(visibleSteps(STEPS, true, true)).not.toContain('plan');
    });
});

describe('how the topic was chosen', () => {
    it('shows what was researched, how many topics were considered and every check', () => {
        render(
            <RunRow
                run={run({
                    posts: 3, post_no: 2,
                    research: {
                        sources: [{ key: 'autocomplete', label: 'Google search suggestions', count: 12 },
                                  { key: 'news', label: 'News', count: 0 }],
                        new_signals: 5, considered: 14, posts_checked: 42, score: 71.4,
                        checks: [{ key: 'volume', label: 'How many people search for it', result: '1,900 searches a month', points: 7, max: 10 },
                                 { key: 'winnability', label: 'Chance to rank on Google', result: 'Difficulty 30/100 (easy)', points: 10, max: 15 }],
                        top_results: [{ title: 'A rival guide', domain: 'rival.com', position: 1 }],
                        keyword: 'multilingual voice ai india', questions: ['Which languages work?'],
                    },
                })}
                onOpenPost={vi.fn()}
            />
        );
        expect(screen.getByText(/post 2 of 3/)).toBeTruthy();
        fireEvent.click(screen.getByText('How this topic was chosen'));
        // first what was found: demand and who is on Google, one line on what was compared
        expect(screen.getByText(/1,900 searches a month/)).toBeTruthy();
        expect(screen.getByText(/#1 rival.com/)).toBeTruthy();
        expect(screen.getByText(/Compared 14 topics; checked 42 existing posts/)).toBeTruthy();
        expect(screen.queryByText('Google search suggestions')).toBeNull();
        // the counts and every check under Details
        fireEvent.click(screen.getByText('Details'));
        expect(screen.getByText('Google search suggestions')).toBeTruthy();
        expect(screen.getByText(/14 topics in the running/)).toBeTruthy();
        expect(screen.getByText(/Checked against 42 existing posts/)).toBeTruthy();
        expect(screen.getByLabelText('10 of 15')).toBeTruthy();
        expect(screen.getByText(/score 71 of 100/)).toBeTruthy();
        expect(screen.getByText('A rival guide')).toBeTruthy();
        expect(screen.getByText('Which languages work?')).toBeTruthy();
    });

    it('shows which post of the run is being written', () => {
        render(<RunProgress steps={STEPS} post={2} posts={3} current="rank" hasContext={false} isWebsite={false} />);
        expect(screen.getByText('Writing post 2 of 3')).toBeTruthy();
    });

    it('shows the page a post leads to and when it fills a gap', () => {
        render(
            <RunRow
                run={run({ research: { sources: [], new_signals: 0, considered: 3, posts_checked: 25, score: 70, checks: [],
                                       top_results: [], keyword: 'ai calling for clinics', questions: [],
                                       target_page: '/industries/healthcare/', fills_gap: true } })}
                onOpenPost={vi.fn()}
            />
        );
        fireEvent.click(screen.getByText('How this topic was chosen'));
        expect(screen.getByText(/\/industries\/healthcare\//)).toBeTruthy();
        expect(screen.getByText(/a selling page no post led to yet/)).toBeTruthy();
    });

    it('website engines show the learning step', () => {
        expect(visibleSteps(STEPS.concat(['learn']), false, true)).toContain('learn');
        expect(visibleSteps(STEPS.concat(['learn']), false, false)).not.toContain('learn');
    });
});
