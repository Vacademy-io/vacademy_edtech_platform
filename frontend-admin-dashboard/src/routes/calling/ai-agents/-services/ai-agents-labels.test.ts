import { describe, expect, it } from 'vitest';
import {
    DEFAULT_SAMPLE_TEXT,
    agentLanguageLabel,
    agentLanguageOptions,
    agentVoiceLabel,
    blankAgent,
    sampleTextFor,
} from './ai-agents';

describe('agent labels', () => {
    it('names the saved language', () => {
        expect(agentLanguageLabel('hinglish')).toBe('Hinglish');
        expect(agentLanguageLabel('hi')).toBe('Hindi');
        expect(agentLanguageLabel('en')).toBe('English');
        expect(agentLanguageLabel('english')).toBe('English');
        expect(agentLanguageLabel(undefined)).toBe('Hinglish');
        expect(agentLanguageLabel('marathi')).toBe('Marathi');
    });

    it('keeps an unknown saved language selectable', () => {
        expect(agentLanguageOptions('hi').map((o) => o.value)).toEqual(['hinglish', 'hi', 'en']);
        expect(agentLanguageOptions('').map((o) => o.value)).toEqual(['hinglish', 'hi', 'en']);
        expect(agentLanguageOptions('mr').map((o) => o.value)).toEqual(['hinglish', 'hi', 'en', 'mr']);
    });

    it('names simple voice ids and leaves resource names alone', () => {
        expect(agentVoiceLabel('meera')).toBe('Meera');
        expect(agentVoiceLabel(undefined)).toBe('Priya');
        expect(agentVoiceLabel('hi-IN-Chirp3-HD-Achird')).toBe('hi-IN-Chirp3-HD-Achird');
    });
});

describe('sampleTextFor', () => {
    it("prefers the agent's opening line", () => {
        expect(sampleTextFor({ name: 'Ritika', openingLine: ' Hi, this is Ritika. ' })).toBe(
            'Hi, this is Ritika.'
        );
    });

    it('greets in the agent name, in English for English agents', () => {
        expect(sampleTextFor({ name: 'Ritika', language: 'hinglish' })).toBe(
            'Namaste! Main Ritika hoon. Kya aapke paas do minute hain?'
        );
        expect(sampleTextFor({ name: 'Ritika', language: 'en' })).toBe(
            'Hello! This is Ritika. Do you have two minutes to talk?'
        );
    });

    it('never speaks a made-up name', () => {
        expect(sampleTextFor({ name: '' })).toBe(DEFAULT_SAMPLE_TEXT);
        expect(DEFAULT_SAMPLE_TEXT).not.toMatch(/Aarushi/);
    });
});

describe('blankAgent', () => {
    it('leaves the incoming-call opening out, so opening an agent cannot clear a stored one', () => {
        // The editor opens with { ...blankAgent(), ...agent }; the server reads '' as "clear".
        expect(blankAgent('inst-1')).not.toHaveProperty('inboundOpeningLine');
    });
});
