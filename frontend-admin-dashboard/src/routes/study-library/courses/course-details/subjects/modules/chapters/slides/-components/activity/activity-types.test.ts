import { describe, expect, it } from 'vitest';
import { SIMULATION_PAGE_GUIDE } from './simulation-page-guide';
import {
    activityTypeName,
    createDefaultPollData,
    createDefaultSimulation,
    gameReportsScore,
    hasCharset,
    isActivityDocType,
    isEngagementEligibleSlide,
    isSimulationFileId,
    newPollOptionId,
    pageReportsSteps,
    parseGameData,
    parsePollData,
    parseSimulation,
    pollProblems,
    readPackageDescriptor,
    refusalMessage,
    reportedStepKeys,
    reviewIsValid,
    serializeGameData,
    serializePollData,
    serializeSimulation,
    simulationEditKey,
    simulationPreviewConfig,
    simulationProblems,
    simulationReviewState,
    withPackage,
    withStoredRecord,
    type SimulationManifest,
} from './activity-types';

describe('activity slide data', () => {
    it('knows its document types', () => {
        expect(['FLASHCARDS', 'POLL', 'GAME', 'SIMULATION'].every(isActivityDocType)).toBe(true);
        expect(['FLASHCARDS', 'POLL', 'GAME', 'SIMULATION'].map(activityTypeName)).toEqual([
            'Flashcards',
            'Poll',
            'Game',
            'Simulation',
        ]);
        expect(isEngagementEligibleSlide('DOCUMENT', 'SIMULATION')).toBe(true);
        expect(isActivityDocType('DISCUSSION')).toBe(false);
        expect(isActivityDocType(undefined)).toBe(false);
    });

    it('round-trips a poll and falls back on bad input', () => {
        const poll = {
            question: 'Best time to study?',
            options: [
                { id: 'a', text: 'Morning' },
                { id: 'b', text: 'Night' },
            ],
            settings: { results: 'ALWAYS' as const, allowChange: true },
        };
        expect(parsePollData(serializePollData(poll))).toEqual(poll);
        expect(parsePollData('{bad')).toEqual(createDefaultPollData());
        expect(
            parsePollData(JSON.stringify({ settings: { results: 'NOPE' } })).settings.results
        ).toBe('AFTER_VOTE');
    });

    it('lists what blocks a poll from being ready', () => {
        expect(pollProblems(createDefaultPollData())).toEqual([
            'poll.errors.question',
            'poll.errors.options',
        ]);
        const dup = {
            ...createDefaultPollData(),
            question: 'Q',
            options: [
                { id: 'a', text: 'Yes' },
                { id: 'b', text: 'yes ' },
            ],
        };
        expect(pollProblems(dup)).toEqual(['poll.errors.duplicate']);
    });

    it('mints option ids that are not taken', () => {
        expect(newPollOptionId(['a', 'b'])).toBe('c');
        expect(newPollOptionId('abcdefghijklmnopqrstuvwxyz'.split(''))).toBe('o1');
    });

    it('caps the game max score and notices pages that never report', () => {
        expect(parseGameData(JSON.stringify({ html: 'x', maxScore: 5000 })).maxScore).toBe(1000);
        expect(parseGameData(JSON.stringify({ html: 'x', maxScore: 0 })).maxScore).toBeNull();
        const g = {
            html: '<script>postMessage({type:"vacademy:complete"})</script>',
            maxScore: 10,
            instructions: 'Go',
        };
        expect(parseGameData(serializeGameData(g))).toEqual(g);
        expect(gameReportsScore(g.html)).toBe(true);
        expect(gameReportsScore('<p>hi</p>')).toBe(false);
    });
});

const FILE_A = '0d6f1c1e-2b3a-4c5d-8e9f-000000000001';
const FILE_B = '0d6f1c1e-2b3a-4c5d-8e9f-000000000002';

const page = (block: string, head = '<meta charset="utf-8">') =>
    `<!doctype html><html><head>${head}<script type="application/json" id="vacademy-simulation">${block}</script></head><body></body></html>`;

const simulation = (over: Partial<SimulationManifest> = {}): SimulationManifest => ({
    package: {
        file_id: FILE_A,
        file_name: 'night-at-bed-4.html',
        bytes: 1481666,
        version: '0.2.0',
        reports_steps: true,
        uploaded_at: '2026-12-24T13:00:00Z',
    },
    name: 'Night at bed 4',
    summary: 'A night on the ICU.',
    minutes: 25,
    parts: [
        { id: 'B00', label: '1. The handover' },
        { id: 'C01', label: '2. Another night' },
    ],
    blocks: ['look', 'say'],
    mode: 'ASSESSMENT',
    max_attempts: 2,
    review: {
        name: 'Dr Rao',
        role: 'Consultant',
        reviewed_on: '2026-12-20',
        show_to_learners: true,
        file_id: FILE_A,
        version: '0.2.0',
        recorded_by: 'u1',
        recorded_by_name: 'Asha',
        recorded_at: '2026-12-24T14:00:00Z',
    },
    ...over,
});

describe('simulation manifest', () => {
    it('writes the fields of the contract, in its order, and reads them back', () => {
        const json = serializeSimulation(simulation());
        expect(Object.keys(JSON.parse(json))).toEqual([
            'format',
            'package',
            'name',
            'summary',
            'minutes',
            'parts',
            'blocks',
            'mode',
            'max_attempts',
            'review',
        ]);
        expect(JSON.parse(json).format).toBe(1);
        expect(parseSimulation(json)).toEqual(simulation());
    });

    it('leaves out a page and minutes that are not there', () => {
        const raw = JSON.parse(serializeSimulation(createDefaultSimulation()));
        expect(raw).not.toHaveProperty('package');
        expect(raw).not.toHaveProperty('minutes');
        expect(raw).toMatchObject({ format: 1, mode: 'PRACTICE', max_attempts: 0, parts: [] });
    });

    it('never throws on something that is not a manifest', () => {
        for (const bad of [null, undefined, '', '{bad', '[]', '7', 'null', '<p>old page</p>']) {
            expect(parseSimulation(bad)).toEqual(createDefaultSimulation());
        }
        expect(
            parseSimulation('{"package":[],"parts":{},"review":"x","blocks":7,"minutes":"25"}')
        ).toEqual(createDefaultSimulation());
    });

    it('treats an address in place of a file id as a missing page', () => {
        expect(isSimulationFileId('https://evil.example/x.html')).toBe(false);
        expect(isSimulationFileId('short')).toBe(false);
        expect(isSimulationFileId(undefined)).toBe(false);
        const json = JSON.stringify({ package: { file_id: 'http-is-not-an-id/x' } });
        expect(parseSimulation(json).package).toBeNull();
    });

    it('keeps parts, blocks, mode and attempts inside their limits', () => {
        const m = parseSimulation(
            JSON.stringify({
                parts: [
                    { id: ' A ', label: 'One\nline' },
                    { id: 'A', label: 'again' },
                    { id: '' },
                    { id: 'x'.repeat(81) },
                    { id: 'a\u0001b' },
                    null,
                    { id: 'B' },
                ],
                blocks: ['step', 'look', 'dance'],
                mode: 'EXAM',
                max_attempts: 99,
                minutes: 601,
            })
        );
        expect(m.parts).toEqual([
            { id: 'A', label: 'One line' },
            { id: 'B', label: '' },
        ]);
        expect(m.blocks).toEqual(['look', 'step']);
        expect(m.mode).toBe('PRACTICE');
        expect(m.max_attempts).toBe(20);
        expect(m.minutes).toBeNull();
        const many = Array.from({ length: 60 }, (_, i) => ({ id: `p${i}` }));
        expect(parseSimulation(JSON.stringify({ parts: many })).parts).toHaveLength(50);
    });

    it('cuts text where the server would: never inside an emoji, no control characters', () => {
        const face = '\ud83d\ude00';
        const m = parseSimulation(
            JSON.stringify({
                // 201 units: the cut at 200 would leave half of the face behind.
                parts: [{ id: 'A', label: 'x'.repeat(199) + face }],
                name: 'Bed\u00004\u0085 night ',
                summary: 'a\ud83d b \ude00',
            })
        );
        expect(m.parts[0]!.label).toBe('x'.repeat(199));
        expect(m.name).toBe('Bed 4 night');
        expect(m.summary).toBe('a b');
        // A whole one that fits stays, and so does one that ends exactly at the limit.
        expect(parseSimulation(JSON.stringify({ name: `Night ${face}` })).name).toBe(
            `Night ${face}`
        );
        const full = 'y'.repeat(118) + face;
        expect(parseSimulation(JSON.stringify({ name: full })).name).toBe(full);
        // Nothing the server refuses survives a save: no control character, no lone half.
        const sent = serializeSimulation(
            parseSimulation(JSON.stringify({ name: `\u0007${'z'.repeat(119)}${face}`, parts: [] }))
        );
        // eslint-disable-next-line no-control-regex
        expect(sent).not.toMatch(/[\u0000-\u001f\u007f-\u009f]/);
        expect(JSON.parse(sent).name).toBe('z'.repeat(119));
    });

    it('asks the server to record a sign-off only when told to', () => {
        expect(JSON.parse(serializeSimulation(simulation())).review).not.toHaveProperty('confirm');
        expect(
            JSON.parse(serializeSimulation(simulation(), { confirm: true })).review.confirm
        ).toBe(true);
    });

    it('says what to look at before publishing', () => {
        expect(simulationProblems(createDefaultSimulation())).toEqual([
            'simulation.problems.package',
        ]);
        expect(simulationProblems(simulation())).toEqual([]);
        const silent = simulation({
            package: { ...simulation().package!, reports_steps: false },
        });
        expect(simulationProblems(silent)).toEqual(['simulation.problems.noSteps']);
    });
});

describe('simulation sign-off', () => {
    it('holds only for the exact file it was recorded against', () => {
        expect(reviewIsValid(simulation())).toBe(true);
        expect(simulationReviewState(simulation())).toBe('RECORDED');
        // Same version text, another file.
        const replaced = simulation({ package: { ...simulation().package!, file_id: FILE_B } });
        expect(reviewIsValid(replaced)).toBe(false);
        expect(simulationReviewState(replaced)).toBe('STALE');
        expect(reviewIsValid(simulation({ package: null }))).toBe(false);
        expect(reviewIsValid(createDefaultSimulation())).toBe(false);
        expect(simulationReviewState(createDefaultSimulation())).toBe('NONE');
        const review = { ...simulation().review, name: '  ' };
        expect(simulationReviewState(simulation({ review }))).toBe('NONE');
    });

    it('takes the record from the stored copy while name, role and date are the same', () => {
        const typed = {
            ...createDefaultSimulation().review,
            name: 'Dr Rao ',
            role: 'Consultant',
            reviewed_on: '2026-12-20',
        };
        const edited = simulation({ mode: 'PRACTICE', review: typed });
        expect(reviewIsValid(edited)).toBe(false);
        const merged = withStoredRecord(edited, simulation());
        expect(reviewIsValid(merged)).toBe(true);
        expect(merged.mode).toBe('PRACTICE');
        // What is being typed is left as typed, and so is the switch.
        expect(merged.review.name).toBe('Dr Rao ');
        expect(merged.review.show_to_learners).toBe(false);
    });

    it('drops the record as soon as the name, role or date changes', () => {
        for (const change of [{ name: 'Dr Sen' }, { role: 'Nurse' }, { reviewed_on: '' }]) {
            const review = { ...simulation().review, ...change };
            const merged = withStoredRecord(simulation({ review }), simulation());
            expect(merged.review.recorded_at).toBe('');
            expect(simulationReviewState(merged)).toBe('NONE');
        }
    });

    it('sees the copy the server stored as the same edit', () => {
        const sent = serializeSimulation(simulation(), { confirm: true });
        const stored = JSON.stringify({
            ...JSON.parse(serializeSimulation(simulation())),
            review: { ...simulation().review, recorded_at: '2026-12-25T00:00:00Z' },
        });
        expect(simulationEditKey(stored)).toBe(simulationEditKey(sent));
        expect(simulationEditKey(serializeSimulation(simulation({ max_attempts: 3 })))).not.toBe(
            simulationEditKey(sent)
        );
    });
});

describe('reading an uploaded page', () => {
    it('reads the description block', () => {
        const d = readPackageDescriptor(
            page(
                '{"format":1,"name":"Night at bed 4","version":"0.2.0","summary":"S","minutes":25,"parts":[{"id":"B00","label":"1. The handover"}],"blocks":["look"]}'
            )
        );
        expect(d).toEqual({
            found: 'ok',
            name: 'Night at bed 4',
            version: '0.2.0',
            summary: 'S',
            minutes: 25,
            parts: [{ id: 'B00', label: '1. The handover' }],
            skippedParts: 0,
            blocks: ['look'],
        });
    });

    it('accepts a page without one, or with one it cannot read', () => {
        const none = readPackageDescriptor('<p>vacademy-simulation</p>');
        expect(none).toMatchObject({ found: 'none', name: '', version: '1', parts: [] });
        expect(readPackageDescriptor(page('{oops')).found).toBe('bad');
        expect(readPackageDescriptor(page('{"name":"No format"}'))).toMatchObject({
            found: 'bad',
            name: '',
        });
        expect(
            readPackageDescriptor('<script id="vacademy-simulation-extra">{"format":1}</script>')
                .found
        ).toBe('none');
    });

    it('makes the version safe and counts parts it could not use', () => {
        const d = readPackageDescriptor(
            page('{"format":1,"version":"v 2 (final)","parts":[{"id":"A"},{"id":"A"},{}]}')
        );
        expect(d.version).toBe('v-2-final-');
        expect(d.parts).toHaveLength(1);
        expect(d.skippedParts).toBe(2);
    });

    it('knows a page that reports steps from one that only says hello', () => {
        expect(pageReportsSteps("post({type:'vacademy:sim',events})")).toBe(true);
        expect(pageReportsSteps("post({type:'vacademy:sim:hello'})")).toBe(false);
        expect(pageReportsSteps('id="vacademy-simulation"')).toBe(false);
    });

    it('looks for the text encoding where browsers do', () => {
        expect(hasCharset(page('{}'))).toBe(true);
        expect(
            hasCharset('<meta http-equiv="Content-Type" content="text/html; charset=utf-8">')
        ).toBe(true);
        expect(hasCharset(page('{}', ''))).toBe(false);
        expect(hasCharset(`<!--${'x'.repeat(1100)}--><meta charset="utf-8">`)).toBe(false);
    });

    it('puts a new page in the manifest and keeps how it is used', () => {
        const file = {
            file_id: FILE_B,
            file_name: 'My case.HTML',
            bytes: 10,
            reports_steps: false,
        };
        const next = withPackage(
            simulation(),
            readPackageDescriptor('<p>plain</p>'),
            file,
            '2026-12-25T00:00:00Z'
        );
        expect(next.package).toEqual({
            ...file,
            version: '1',
            uploaded_at: '2026-12-25T00:00:00Z',
        });
        expect(next).toMatchObject({
            name: 'My case',
            summary: '',
            minutes: null,
            parts: [],
            mode: 'ASSESSMENT',
            max_attempts: 2,
        });
        expect(simulationReviewState(next)).toBe('STALE');
    });
});

describe('simulation preview', () => {
    it('tells the page it is a preview with no limits', () => {
        expect(simulationPreviewConfig(simulation())).toEqual({
            type: 'vacademy:sim:config',
            format: 1,
            preview: true,
            mode: 'ASSESSMENT',
            parts: { B00: { left: null }, C01: { left: null } },
            left: null,
        });
        expect(simulationPreviewConfig(simulation({ parts: [] })).parts).toBeNull();
    });

    it('counts only the steps the recorder would keep', () => {
        const message = {
            type: 'vacademy:sim',
            attempt: 'k3j9x2ab',
            events: [{ n: 1, action: 'a' }, { n: 2, action: ' ' }, { action: 'c' }, null],
        };
        expect(reportedStepKeys(message)).toEqual(['k3j9x2ab:1']);
        expect(reportedStepKeys({ ...message, attempt: 'short' })).toEqual([]);
        expect(reportedStepKeys({ ...message, type: 'vacademy:sim:hello' })).toEqual([]);
        expect(reportedStepKeys(null)).toEqual([]);
    });

    it('shows the server its own words only when it refused the save', () => {
        const error = (status: number, data: unknown) => ({ response: { status, data } });
        expect(refusalMessage(error(400, { ex: 'Upload a page first.' }))).toBe(
            'Upload a page first.'
        );
        expect(refusalMessage(error(400, { message: 'No.' }))).toBe('No.');
        expect(refusalMessage(error(400, ''))).toBeNull();
        expect(refusalMessage(error(500, { ex: 'Boom' }))).toBeNull();
        expect(refusalMessage(new Error('offline'))).toBeNull();
    });

    it('gives page authors an example this app can read', () => {
        const d = readPackageDescriptor(SIMULATION_PAGE_GUIDE);
        expect(d).toMatchObject({ found: 'ok', skippedParts: 0, minutes: 25 });
        expect(d.parts).toHaveLength(2);
        expect(pageReportsSteps(SIMULATION_PAGE_GUIDE)).toBe(true);
    });

    it('tells page authors the limits a page can run into', () => {
        expect(SIMULATION_PAGE_GUIDE).toContain('never counts');
        expect(SIMULATION_PAGE_GUIDE).not.toContain('nothing is saved');
        expect(SIMULATION_PAGE_GUIDE).toContain('at most 600 steps');
        expect(SIMULATION_PAGE_GUIDE).toContain('30 attempts on one slide in 24 hours');
        expect(SIMULATION_PAGE_GUIDE).toContain("path_xzh: 'x,z,height;x,z,height;...'");
    });
});
