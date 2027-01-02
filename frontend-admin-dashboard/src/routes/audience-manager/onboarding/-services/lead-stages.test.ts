import { describe, expect, it } from 'vitest';
import { draftOf, isChanged, placesOf, rulesOf, suggest } from './lead-stages';
import type { OnboardingStepDTO } from './onboarding-service';

const step = (id: string, step_type: string) => ({ id, step_type }) as OnboardingStepDTO;
const PLACES = placesOf([
    step('form', 'FORM'),
    step('docs', 'DOCUMENTS'),
    step('meet', 'INTERVIEW'),
    step('offer', 'SELECTION'),
    step('enrol', 'ENROL'),
]);
const stage = (status_key: string) => ({ id: `id-${status_key}`, status_key, parent_id: null });

describe('lead stages of a process', () => {
    it('has a place per step, for the offer and for closing, but none for enrolling', () => {
        expect(PLACES.map((p) => p.key)).toEqual([
            'STEP:form',
            'STEP:docs',
            'STEP:meet',
            'STEP:offer',
            'OFFER',
            'CLOSED',
        ]);
    });

    it('suggests the university stages', () => {
        const stages = [
            'APPLICATION_STARTED',
            'APPLICATION_SUBMITTED',
            'TEST_OR_INTERVIEW',
            'OFFER_MADE',
        ].map(stage);
        expect(suggest(PLACES, stages, {})).toEqual({
            'STEP:form': 'id-APPLICATION_STARTED',
            'STEP:docs': 'id-APPLICATION_SUBMITTED',
            'STEP:meet': 'id-TEST_OR_INTERVIEW',
            OFFER: 'id-OFFER_MADE',
        });
    });

    it('suggests the school stages, and keeps what was chosen', () => {
        const stages = ['FORM_GIVEN', 'INTERACTION_DONE', 'ADMISSION_OFFERED'].map(stage);
        expect(suggest(PLACES, stages, { OFFER: 'mine' })).toEqual({
            'STEP:form': 'id-FORM_GIVEN',
            'STEP:offer': 'id-INTERACTION_DONE',
            OFFER: 'mine',
        });
    });

    it('suggests nothing when the institute has only its own stages', () => {
        expect(suggest(PLACES, [stage('WARM')], {})).toEqual({});
    });

    it('reads back what it saves', () => {
        const draft = { 'STEP:docs': 'a', CLOSED: 'b' };
        const rules = rulesOf(draft, PLACES);
        expect(rules).toHaveLength(2);
        expect(isChanged(draft, draftOf(rules), PLACES)).toBe(false);
        expect(isChanged({ ...draft, CLOSED: '' }, draftOf(rules), PLACES)).toBe(true);
    });
});
