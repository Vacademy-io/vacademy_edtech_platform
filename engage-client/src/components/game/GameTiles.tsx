// src/components/game/GameTiles.tsx
// Answer tiles: letter + glyph + theme colour (gt-tile-{i}) + text. Never colour alone.
import React from 'react';
import { GameGlyph, glyphName, optionGlyph, optionLetter } from '@/game-theme';
import type { Option } from '@/types';

/** Accessible name, e.g. "Option A, star, Photosynthesis". */
export const tileLabel = (index: number, text: string): string =>
    `Option ${optionLetter(index)}, ${glyphName(optionGlyph(index)).toLowerCase()}, ${text || 'no text'}`;

/** 2×2 only for 2–4 short, text-only options (no word over 14 letters); otherwise stacked tiles. */
export const isGridLayout = (options: Option[], texts: string[]): boolean =>
    options.length >= 2 &&
    options.length <= 4 &&
    texts.every((t) => t.length > 0 && t.length <= 18 && t.split(/\s+/).every((w) => w.length <= 14)) &&
    options.every((o) => !/<img/i.test(o.text?.content ?? ''));

interface TileBodyProps {
    index: number;
    html: string;
    fallbackText: string;
    tick?: boolean | null; // MCQM: show the tick box (true = ticked)
    status?: string | null; // "✓ Correct" etc.
    glyphOnly?: boolean; // "Phones show answer buttons only": shape + letter, the text is on the big screen
}

const TileBody: React.FC<TileBodyProps> = ({ index, html, fallbackText, tick, status, glyphOnly }) => (
    <>
        <span className="gt-tile-glyph" aria-hidden="true">
            <GameGlyph glyph={optionGlyph(index)} />
        </span>
        <span className="gt-tile-letter" aria-hidden="true">
            {optionLetter(index)}
        </span>
        {glyphOnly ? null : html ? (
            <span className="gt-tile-text gs-rich" aria-hidden="true" dangerouslySetInnerHTML={{ __html: html }} />
        ) : (
            <span className="gt-tile-text" aria-hidden="true">
                {fallbackText}
            </span>
        )}
        {tick !== undefined && tick !== null ? (
            <span className="gs-tick" aria-hidden="true">
                {tick ? '✓' : ''}
            </span>
        ) : null}
        {status ? (
            <span className="gt-tile-status" aria-hidden="true">
                {status}
            </span>
        ) : null}
    </>
);

interface AnswerTileProps {
    index: number;
    option: Option;
    text: string;
    stateClass: string; // '' | 'is-selected' | 'is-dimmed' | …
    multi: boolean;
    checked: boolean;
    busy: boolean;
    onPress: () => void;
    /** Shape + letter only (the option text is on the big screen); the screen-reader label keeps the text. */
    glyphOnly?: boolean;
}

export const AnswerTile: React.FC<AnswerTileProps> = ({ index, option, text, stateClass, multi, checked, busy, onPress, glyphOnly }) => (
    <button
        type="button"
        className={`gt-tile gt-tile-${index % 6}${stateClass ? ` ${stateClass}` : ''}`}
        aria-label={tileLabel(index, text)}
        aria-pressed={multi ? checked : undefined}
        aria-disabled={busy || undefined}
        onClick={() => {
            if (!busy) onPress();
        }}
    >
        <TileBody index={index} html={option.text?.content ?? ''} fallbackText={text} tick={multi ? checked : null} glyphOnly={glyphOnly} />
    </button>
);

/** Non-interactive tile used on the locked-in and result cards. */
export const MiniTile: React.FC<{ index: number; option: Option; text: string; stateClass: string; status?: string | null; srPrefix?: string }> = ({
    index,
    option,
    text,
    stateClass,
    status,
    srPrefix,
}) => (
    <div className={`gt-tile gt-tile-${index % 6} gs-tile-mini${stateClass ? ` ${stateClass}` : ''}`} role="listitem">
        <span className="sr-only">{`${srPrefix ? `${srPrefix}: ` : ''}${tileLabel(index, text)}`}</span>
        <TileBody index={index} html={option.text?.content ?? ''} fallbackText={text} status={status} />
    </div>
);
