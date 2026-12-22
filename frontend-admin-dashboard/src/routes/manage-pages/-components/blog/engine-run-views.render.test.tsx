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
        fireEvent.click(screen.getByText('Why this topic'));
        expect(screen.getByText('1,900 searches a month in India')).toBeTruthy();
        expect(screen.getByText('AI calling cost')).toBeTruthy();
        expect(screen.getByText(/keyword/)).toBeTruthy();
    });

    it('says so when an older run has no reasons saved', () => {
        render(<RunRow run={run({ why: null })} onOpenPost={vi.fn()} />);
        fireEvent.click(screen.getByText('Why this topic'));
        expect(screen.getByText('The reasons were not saved for this run.')).toBeTruthy();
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
