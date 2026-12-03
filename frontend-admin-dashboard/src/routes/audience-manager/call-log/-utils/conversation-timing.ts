/**
 * Places an AI call's transcript lines on its recording, so the line being
 * spoken can be highlighted while it plays.
 *
 * The bot stamps each line with seconds since the call connected (`t` = start,
 * `te` = last time the line grew). The recording starts on the carrier's clock,
 * a little before or after that, and is STEREO: channel 0 = the caller,
 * channel 1 = the bot (verified 12-03 on inbound and outbound AI calls). So we
 * find each channel's speech blocks, estimate the clock offset from where the
 * bot's lines start against where channel 1 starts talking, and snap every line
 * to the speech on its own channel.
 */

export type Speaker = 'agent' | 'caller';

export interface ConversationTurn {
    role: Speaker;
    text: string;
    /** seconds since connect (bot clock); absent on calls before 2026-12 */
    t?: number;
    te?: number;
}

export interface PlacedTurn extends ConversationTurn {
    /** seconds into the recording; null when the line could not be placed */
    start: number | null;
    end: number | null;
}

export type Block = [number, number];

const FRAME_S = 0.02;

/** Speech blocks of one channel: 20 ms frames above (noise floor + 12 dB),
 *  gaps up to `closeGap` joined, blocks shorter than `minLen` dropped. */
export function speechBlocks(
    samples: Float32Array,
    sampleRate: number,
    closeGap = 0.35,
    minLen = 0.15
): Block[] {
    const hop = Math.max(1, Math.round(sampleRate * FRAME_S));
    const frames = Math.floor(samples.length / hop);
    if (frames === 0) return [];
    const db = new Float32Array(frames);
    for (let f = 0; f < frames; f++) {
        let sum = 0;
        for (let i = f * hop; i < (f + 1) * hop; i++) {
            const v = samples[i] ?? 0;
            sum += v * v;
        }
        db[f] = 10 * Math.log10(sum / hop + 1e-12);
    }
    const sorted = Array.from(db).sort((a, b) => a - b);
    const floor = sorted[Math.floor(sorted.length * 0.2)] ?? -90;
    const threshold = Math.max(floor + 12, -55);
    const raw: Block[] = [];
    let open: number | null = null;
    for (let f = 0; f < frames; f++) {
        const loud = (db[f] ?? -120) > threshold;
        if (loud && open === null) open = f;
        if (!loud && open !== null) {
            raw.push([open * FRAME_S, f * FRAME_S]);
            open = null;
        }
    }
    if (open !== null) raw.push([open * FRAME_S, frames * FRAME_S]);
    const merged: Block[] = [];
    for (const b of raw) {
        const last = merged[merged.length - 1];
        if (last && b[0] - last[1] <= closeGap) last[1] = b[1];
        else merged.push([b[0], b[1]]);
    }
    return merged.filter((b) => b[1] - b[0] >= minLen);
}

/** Recording time minus bot time: the shift that puts the most bot-line starts
 *  within 0.5 s of a channel-1 speech start. 0 when nothing lines up. */
export function estimateOffset(turns: ConversationTurn[], agentBlocks: Block[]): number {
    const starts = turns
        .filter((t) => t.role === 'agent' && typeof t.t === 'number')
        .map((t) => t.t as number);
    if (!starts.length || !agentBlocks.length) return 0;
    let best = 0;
    let bestHits = 0;
    let bestErr = Infinity;
    for (const s of starts.slice(0, 8)) {
        for (const b of agentBlocks.slice(0, 16)) {
            const d = b[0] - s;
            if (Math.abs(d) > 6) continue;
            let hits = 0;
            let err = 0;
            for (const x of starts) {
                const near = nearest(agentBlocks.map((bb) => bb[0]), x + d);
                if (near !== null && Math.abs(near - (x + d)) <= 0.5) {
                    hits++;
                    err += Math.abs(near - (x + d));
                }
            }
            if (hits > bestHits || (hits === bestHits && err < bestErr)) {
                best = d;
                bestHits = hits;
                bestErr = err;
            }
        }
    }
    return bestHits >= Math.min(2, starts.length) ? best : 0;
}

function nearest(values: number[], x: number): number | null {
    let out: number | null = null;
    for (const v of values) if (out === null || Math.abs(v - x) < Math.abs(out - x)) out = v;
    return out;
}

/**
 * Recording start/end for every line. With channel blocks the times snap to
 * real speech; without them (mono, or audio that could not be read) they are
 * the bot's stamps shifted by `offset`.
 */
export function placeTurns(
    turns: ConversationTurn[],
    blocks: { caller: Block[]; agent: Block[] } | null,
    offset: number
): PlacedTurn[] {
    let lastCallerEnd = 0;
    return turns.map((turn) => {
        if (typeof turn.t !== 'number') return { ...turn, start: null, end: null };
        const t = turn.t + offset;
        const te = (typeof turn.te === 'number' ? turn.te : turn.t) + offset;
        if (turn.role === 'agent') {
            // t = playout of the line's first sentence; te = playout of its last.
            let start = t;
            let end = te + 1.5;
            if (blocks?.agent.length) {
                const first = blocks.agent.find((b) => b[1] >= t - 0.8 && b[0] <= t + 0.8);
                if (first) start = Math.min(Math.max(first[0], t - 0.8), t + 0.8);
                const last = blocks.agent.find((b) => b[1] >= te && b[0] <= te + 0.8);
                end = last ? last[1] : Math.max(te, start) + 1.5;
            }
            return { ...turn, start, end: Math.max(end, start + 0.3) };
        }
        // Caller: t = when the final transcript arrived, just AFTER they stopped.
        let start = Math.max(t - 1.2, 0);
        let end = t;
        if (blocks?.caller.length) {
            const candidates = blocks.caller.filter(
                (b) => b[1] >= t - 2.5 && b[1] <= te + 0.3 && b[0] >= lastCallerEnd - 0.05
            );
            const last = candidates[candidates.length - 1];
            if (last) {
                end = last[1];
                start = last[0];
                // walk back over this utterance's earlier pieces
                for (let i = blocks.caller.indexOf(last) - 1; i >= 0; i--) {
                    const b = blocks.caller[i] as Block;
                    if (start - b[1] > 0.6 || end - b[0] > 15 || b[0] < lastCallerEnd) break;
                    start = b[0];
                }
            }
        }
        lastCallerEnd = end;
        return { ...turn, start, end: Math.max(end, start + 0.3) };
    });
}

/** Index of the line being spoken at `time`: the latest-starting line that
 *  covers it (lines overlap when someone talks over the other). */
export function activeTurnIndex(placed: PlacedTurn[], time: number): number {
    let idx = -1;
    let bestStart = -Infinity;
    placed.forEach((p, i) => {
        if (p.start === null || p.end === null) return;
        if (time >= p.start && time <= p.end + 0.25 && p.start >= bestStart) {
            idx = i;
            bestStart = p.start;
        }
    });
    return idx;
}

export function formatClock(seconds: number): string {
    const s = Math.max(0, Math.floor(seconds));
    return `${Math.floor(s / 60)}:${String(s % 60).padStart(2, '0')}`;
}
