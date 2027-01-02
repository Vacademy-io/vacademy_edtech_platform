import { describe, expect, it } from 'vitest';
import {
    cloneQuestion,
    draftFromSurvey,
    draftProblems,
    emptyDraft,
    isoToLocalInput,
    localInputToIso,
    moveItem,
    newQuestion,
    newSection,
    optionsFromPreset,
    retypeQuestion,
    toSurveyPayload,
    withDetailsSection,
    withPublicLink,
} from './survey-draft';

const filled = () => {
    const d = emptyDraft();
    d.title = 'Culture';
    d.sections[0]!.title = 'Trust';
    const q = newQuestion('RATING');
    q.title = 'Leaders explain decisions';
    d.sections[0]!.questions.push(q);
    return d;
};

describe('draftProblems', () => {
    it('is clean for a complete draft', () => {
        expect(draftProblems(filled(), true)).toEqual([]);
    });

    it('asks for a title, section titles and question text', () => {
        const d = emptyDraft();
        d.sections[0]!.questions.push(newQuestion('SHORT_TEXT'));
        const codes = draftProblems(d, true).map((p) => p.code);
        expect(codes).toEqual(['titleRequired', 'sectionTitle', 'questionTitle']);
    });

    it('needs two options for a choice but one is enough for a rating', () => {
        const d = filled();
        d.sections[0]!.questions[0]!.options = [optionsFromPreset('yesno')[0]!];
        expect(draftProblems(d, true)).toEqual([]);
        const single = newQuestion('SINGLE_CHOICE');
        single.title = 'Pick';
        single.options = [single.options[0]!];
        d.sections[0]!.questions.push(single);
        expect(draftProblems(d, true).map((p) => p.code)).toEqual(['needTwoOptions']);
    });

    it('wants a minimum group of two for an anonymous survey', () => {
        const d = filled();
        d.anonymous = true;
        d.minGroupSize = 1;
        expect(draftProblems(d, true).map((p) => p.code)).toEqual(['minGroupSize']);
    });

    it('rejects an end before the start and a bad scale', () => {
        const d = filled();
        d.startsAt = '2026-12-20T10:00';
        d.endsAt = '2026-12-19T10:00';
        const s = newQuestion('SCALE');
        s.title = 'Recommend?';
        s.scaleMin = 5;
        s.scaleMax = 5;
        d.sections[0]!.questions.push(s);
        expect(draftProblems(d, true).map((p) => p.code)).toEqual(['endBeforeStart', 'scaleRange']);
    });

    it('skips the structure checks when the questions are locked', () => {
        const d = emptyDraft();
        d.title = 'Locked';
        expect(draftProblems(d, false)).toEqual([]);
    });
});

describe('toSurveyPayload', () => {
    it('sends scores only for a rating and options only for a choice', () => {
        const d = filled();
        const pick = newQuestion('SINGLE_CHOICE');
        pick.title = 'Team';
        pick.options.forEach((o) => (o.score = 9));
        pick.breakdown = true;
        d.sections[0]!.questions.push(pick);
        const text = newQuestion('LONG_TEXT');
        text.title = 'Any comment?';
        text.breakdown = true;
        d.sections[0]!.questions.push(text);

        const body = toSurveyPayload(d, true);
        const [rating, single, long] = body.sections![0]!.questions;
        expect(rating!.options!.map((o) => o.score)).toEqual([1, 2, 3, 4, 5]);
        expect(single!.options!.every((o) => o.score === null)).toBe(true);
        expect(single!.breakdown).toBe(true);
        expect(long!.options).toBeUndefined();
        expect(long!.breakdown).toBe(false);
    });

    it('leaves the sections out once the questions are locked', () => {
        expect(toSurveyPayload(filled(), false).sections).toBeUndefined();
    });

    it('trims text and turns blanks into null', () => {
        const d = filled();
        d.title = '  Culture  ';
        d.description = '   ';
        const body = toSurveyPayload(d, true);
        expect(body.title).toBe('Culture');
        expect(body.description).toBeNull();
    });
});

describe('round trip', () => {
    it('reads a saved survey back into a draft and out again unchanged', () => {
        const d = filled();
        d.anonymous = true;
        d.allowPublic = true;
        d.targetPackageIds = ['p1'];
        d.sections[0]!.questions[0]!.reverseScored = true;
        const saved = toSurveyPayload(d, true);
        const back = toSurveyPayload(draftFromSurvey(saved), true);
        expect(back).toEqual(saved);
    });

    it('keeps a local date-time through ISO and back', () => {
        const local = '2026-12-31T18:30';
        expect(isoToLocalInput(localInputToIso(local))).toBe(local);
        expect(localInputToIso('')).toBeNull();
        expect(isoToLocalInput(null)).toBe('');
    });
});

describe('list helpers', () => {
    it('moves an item and ignores moves off either end', () => {
        expect(moveItem([1, 2, 3], 0, 1)).toEqual([2, 1, 3]);
        expect(moveItem([1, 2, 3], 0, -1)).toEqual([1, 2, 3]);
        expect(moveItem([1, 2, 3], 2, 1)).toEqual([1, 2, 3]);
    });

    it('clones a question with fresh keys', () => {
        const q = newQuestion('MULTI_CHOICE');
        const c = cloneQuestion(q);
        expect(c.key).not.toBe(q.key);
        expect(c.options.map((o) => o.key)).not.toEqual(q.options.map((o) => o.key));
        expect(c.options.map((o) => o.label)).toEqual(q.options.map((o) => o.label));
    });

    it('keeps options and drops scores when a rating becomes a single choice', () => {
        const q = newQuestion('RATING');
        q.title = 'Keep me';
        const r = retypeQuestion(q, 'SINGLE_CHOICE');
        expect(r.title).toBe('Keep me');
        expect(r.options).toHaveLength(5);
        expect(r.options.every((o) => o.score === null)).toBe(true);
        expect(retypeQuestion(q, 'SHORT_TEXT').options).toEqual([]);
        expect(newSection('x').questions).toEqual([]);
    });
});

describe('registration form block', () => {
    it('sits first, round-trips its kind, and is not sent when empty', () => {
        const base = emptyDraft();
        base.title = 'S';
        base.sections[0]!.title = 'Questions';

        const empty = withDetailsSection(base, 'Your details', []);
        expect(empty.sections.map((s) => s.kind)).toEqual(['DETAILS', undefined]);
        expect(toSurveyPayload(empty, true).sections).toHaveLength(1);

        const name = { ...newQuestion('SHORT_TEXT'), title: 'Full Name' };
        const filled = withDetailsSection(base, 'Your details', [name]);
        const body = toSurveyPayload(filled, true);
        expect(body.sections?.map((s) => s.kind)).toEqual(['DETAILS', undefined]);
        expect(draftFromSurvey(body).sections[0]!.kind).toBe('DETAILS');
        expect(withDetailsSection(filled, 'Other', []).sections).toHaveLength(2);
    });
});

describe('turning the public link on from the list', () => {
    it('keeps the audience and settings and leaves the questions alone', () => {
        const base = emptyDraft();
        base.title = 'S';
        base.allowPublic = false;
        base.allowStaff = true;
        base.targetUserIds = ['u1'];
        base.targetPackageSessionIds = ['ps1'];
        const saved = toSurveyPayload(base, true);

        const body = withPublicLink(saved);
        expect(body.allow_public).toBe(true);
        expect(body.allow_staff).toBe(true);
        expect(body.target_user_ids).toEqual(['u1']);
        expect(body.target_package_session_ids).toEqual(['ps1']);
        expect(body.sections).toBeUndefined();
    });
});
