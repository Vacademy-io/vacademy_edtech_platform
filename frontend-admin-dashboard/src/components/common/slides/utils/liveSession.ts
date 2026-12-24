/**
 * Helpers shared by the web presenter (components/common/slides) and the classroom
 * panel (panel/volt). Plain TypeScript, no React, so both bundles can import it.
 */

// ------------------------------------------------------------- responses ---

/** The fields of AdminSlideResponseViewDto these helpers read. */
export interface LiveResponseLike {
    username: string;
    submitted_at?: number | null;
    response_data?: {
        selected_option_ids?: string[] | null;
        text_answer?: string | null;
    } | null;
}

/**
 * One row per participant: their latest attempt. The responses endpoint returns every
 * attempt, so counting rows would count attempts, not students.
 */
export function latestResponsePerParticipant<T extends LiveResponseLike>(responses: T[]): T[] {
    if (!Array.isArray(responses)) return [];
    const latest = new Map<string, T>();
    responses.forEach((response) => {
        if (!response) return;
        const key = (response.username || '').trim().toLowerCase();
        const current = latest.get(key);
        if (!current || (response.submitted_at ?? 0) >= (current.submitted_at ?? 0)) {
            latest.set(key, response);
        }
    });
    return Array.from(latest.values());
}

/** Selected option ids of one response, without duplicates (MCQM can select several). */
export function selectedOptionIds(response: LiveResponseLike): string[] {
    const ids = response.response_data?.selected_option_ids;
    if (!Array.isArray(ids)) return [];
    return Array.from(new Set(ids.filter((id) => typeof id === 'string' && id)));
}

// ----------------------------------------------------------- participants ---

export interface ParticipantLike {
    status?: string | null;
}

/**
 * Not INACTIVE. Participants who left stay in the list as INACTIVE; INIT (joined, stream
 * not open yet) and ACTIVE both count as present.
 */
export function isActiveParticipant(participant: ParticipantLike): boolean {
    return (participant.status || '').toUpperCase() !== 'INACTIVE';
}

/** Active participants first, then the ones who left; order inside each group kept. */
export function sortParticipantsActiveFirst<T extends ParticipantLike>(participants: T[]): T[] {
    const active = participants.filter(isActiveParticipant);
    const left = participants.filter((participant) => !isActiveParticipant(participant));
    return [...active, ...left];
}

// -------------------------------------------------------------- word cloud ---

/**
 * Word cloud rules, shared contract with the server's WordCloudAggregator (which feeds
 * the participant cloud): lower-case; keep letters of any script; drop punctuation and
 * standalone numbers; words of 2-30 characters; English stop words; top 40; one answer
 * per participant (their latest attempt).
 */
export const WORD_CLOUD_MAX_WORDS = 40;
const MIN_WORD_LENGTH = 2;
const MAX_WORD_LENGTH = 30;

export const WORD_CLOUD_STOP_WORDS = new Set(
    (
        'the and or but in on at to for of with by is are was were be been being have has had do does ' +
        'did will would could should may might must can cannot cant wont dont doesnt didnt isnt arent ' +
        'wasnt werent hasnt havent hadnt wouldnt couldnt shouldnt mightnt mustnt i you he she it we they ' +
        'me him her us them my your his its our their mine yours hers ours theirs this that these those ' +
        'here there where when why how what which who whom whose a an some any all each every no none ' +
        'both either neither one two three first second last next previous very much many more most less ' +
        'least few little big small large good bad best worst better worse yes ok okay well just only ' +
        'also too so then now again once always never sometimes often usually maybe perhaps probably'
    ).split(' ')
);

const PUNCTUATION = /[^\p{L}\p{M}\p{N}\s]/gu;
const STANDALONE_NUMBER = /(^|\s)\p{N}+(?=\s|$)/gu;
const LETTERS_ONLY = /^[\p{L}\p{M}]+$/u;

export interface WordCloudWord {
    /** Lower-case word. */
    text: string;
    value: number;
}

/** Words of the given answers (pass one answer per participant), most frequent first. */
export function buildWordCloud(answers: (string | null | undefined)[]): WordCloudWord[] {
    const counts = new Map<string, number>();
    answers.forEach((answer) => {
        if (!answer || !answer.trim()) return;
        const cleaned = answer
            .toLowerCase()
            .replace(PUNCTUATION, '')
            .replace(STANDALONE_NUMBER, '$1');
        cleaned.split(/\s+/).forEach((word) => {
            if (word.length < MIN_WORD_LENGTH || word.length > MAX_WORD_LENGTH) return;
            if (WORD_CLOUD_STOP_WORDS.has(word) || !LETTERS_ONLY.test(word)) return;
            counts.set(word, (counts.get(word) || 0) + 1);
        });
    });
    const list: WordCloudWord[] = [];
    counts.forEach((value, text) => list.push({ text, value }));
    return list
        .sort((a, b) => b.value - a.value || (a.text < b.text ? -1 : a.text > b.text ? 1 : 0))
        .slice(0, WORD_CLOUD_MAX_WORDS);
}

/** Text answers for the cloud: latest attempt per participant, blanks dropped. */
export function wordCloudAnswers(responses: LiveResponseLike[]): string[] {
    return latestResponsePerParticipant(responses)
        .map((response) => response.response_data?.text_answer || '')
        .filter((answer) => answer.trim().length > 0);
}

/** One participant's typed answer (for "who wrote what"). */
export interface TypedAnswer {
    username: string;
    text: string;
    submittedAt: number;
}

/** Who typed what: latest attempt per participant, blanks dropped, earliest answer first. */
export function typedAnswersByParticipant(responses: LiveResponseLike[]): TypedAnswer[] {
    return latestResponsePerParticipant(responses)
        .map((response) => ({
            username: response.username || '',
            text: (response.response_data?.text_answer || '').trim(),
            submittedAt: response.submitted_at ?? 0,
        }))
        .filter((answer) => answer.text.length > 0)
        .sort((a, b) => a.submittedAt - b.submittedAt);
}

// ------------------------------------------------------------------ misc ---

/** Session statuses that mean the class is over (contract C8). */
export function isEndedSessionStatus(status: string | null | undefined): boolean {
    const value = (status || '').toUpperCase();
    return value === 'FINISHED' || value === 'ENDED' || value === 'CANCELLED';
}
