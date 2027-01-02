/**
 * DEV-ONLY demo / QA sheet for the Game Show themes (not routed, not exported from index.ts).
 * Renders every theme: background (stage / phone, intensity, reduced motion), the 6 answer
 * tiles in every state, buttons, chips, timers, big countdown, scoreboard rows, podium, avatars
 * (all categories + backgrounds + photo upload via prepareAvatarImage), confetti, sound
 * buttons for every moment and the music loops.
 *
 * Mount it anywhere temporarily: import { GameThemeDemo } from '…/game-theme/GameThemeDemo';
 *
 * SYNCED FILE (see themes.ts header).
 */
import { useEffect, useState } from 'react';
import type { ChangeEvent, CSSProperties, JSX } from 'react';
import './game-theme-demo.css';
import {
    GAME_AVATAR_BACKGROUNDS,
    GAME_AVATAR_CATEGORIES,
    makeAvatarId,
    prepareAvatarImage,
    randomAvatarId,
    randomNickname,
} from './avatars';
import { GameAvatarView } from './GameAvatarView';
import { GameBackground } from './GameBackground';
import { GameConfetti } from './GameConfetti';
import { GameGlyph, OPTION_GLYPHS, optionLetter } from './glyphs';
import { GameThemeRoot } from './GameThemeRoot';
import { GameSoundEngine } from './sound/engine';
import { GameSoundControls } from './sound/GameSoundControls';
import { GAME_MOMENTS } from './sound/types';
import type { GameMusic } from './sound/types';
import { GAME_THEME_LIST } from './themes';
import type { GameTheme, GameThemeId } from './themes';

type TileState = 'mixed' | 'default' | 'is-selected' | 'is-correct' | 'is-wrong' | 'is-dimmed' | 'is-disabled';

const TILE_STATES: TileState[] = ['mixed', 'default', 'is-selected', 'is-correct', 'is-wrong', 'is-dimmed', 'is-disabled'];
const MIXED: string[] = ['is-selected', 'is-correct', 'is-wrong', 'is-dimmed', 'is-disabled', ''];
const SAMPLE_OPTIONS = [
    'Photosynthesis',
    'Respiration',
    'Transpiration — water vapour leaves the plant through stomata',
    'Germination',
    'प्रकाश संश्लेषण',
    'Pollination',
];
const SAMPLE_ROWS: { rank: number; name: string; avatar: string; score: number; delta: number; streak: number; me?: boolean }[] = [
    { rank: 1, name: 'Aarav S.', avatar: 'tiger.lemon', score: 4820, delta: 2, streak: 4 },
    { rank: 2, name: 'Diya', avatar: 'peacock.mint', score: 4610, delta: -1, streak: 0 },
    { rank: 3, name: 'Kabir', avatar: 'rocket.sky', score: 4475, delta: 0, streak: 2 },
    { rank: 4, name: 'Meera Krishnan', avatar: 'owl.lilac', score: 3990, delta: 3, streak: 3, me: true },
    { rank: 5, name: 'Rohan', avatar: 'img_brokenimage1', score: 3720, delta: -2, streak: 0 },
];
const DEMO_PHOTO_ID = 'img_demo00000000';

const engine = (): GameSoundEngine => GameSoundEngine.get();

function useTicker(ms: number): number {
    const [now, setNow] = useState(() => Date.now());
    useEffect(() => {
        const id = setInterval(() => setNow(Date.now()), ms);
        return () => clearInterval(id);
    }, [ms]);
    return now;
}

function Tiles(props: { state: TileState }): JSX.Element {
    return (
        <div className="gtd-tiles">
            {SAMPLE_OPTIONS.map((text, i) => {
                const st = props.state === 'mixed' ? (MIXED[i] ?? '') : props.state === 'default' ? '' : props.state;
                const glyph = OPTION_GLYPHS[i] ?? 'star';
                return (
                    <button key={i} type="button" className={`gt-tile gt-tile-${i} ${st}`} disabled={st === 'is-disabled'}>
                        <span className="gt-tile-glyph">
                            <GameGlyph glyph={glyph} />
                        </span>
                        <span className="gt-tile-letter">{optionLetter(i)}</span>
                        <span className="gt-tile-text">{text}</span>
                        {st === 'is-correct' ? <span className="gt-tile-status">✓ Correct</span> : null}
                        {st === 'is-wrong' ? <span className="gt-tile-status">✗ Not this</span> : null}
                    </button>
                );
            })}
        </div>
    );
}

function Timers(props: { progress: number; seconds: number }): JSX.Element {
    const { progress, seconds } = props;
    const urgent = seconds <= 5;
    const progressStyle = { '--gt-progress': progress } as CSSProperties;
    return (
        <div className="gtd-row gtd-timers">
            <div className="gtd-timer-bar-wrap">
                <span
                    className={`gt-timer-bar${urgent ? ' is-urgent' : ''}`}
                    style={progressStyle} // design-lint-ignore (dynamic progress)
                />
                <span className="gt-timer-bar" style={{ '--gt-progress': 0.66 } as CSSProperties} /* design-lint-ignore */ />
            </div>
            <span
                className={`gt-timer-ring${urgent ? ' is-urgent' : ''}`}
                style={progressStyle} // design-lint-ignore (dynamic progress)
            >
                {seconds}
            </span>
            <span className="gt-count-big" key={seconds % 3}>
                {3 - (seconds % 3)}
            </span>
        </div>
    );
}

function Scoreboard(props: { theme: GameTheme }): JSX.Element {
    return (
        <div className="gtd-stack">
            <h3 className="gt-heading gtd-h3">{props.theme.copy.scoreboardTitle}</h3>
            {SAMPLE_ROWS.map((r) => (
                <div key={r.rank} className={`gt-row${r.me ? ' is-me' : ''}`} data-rank={r.rank}>
                    <span className="gt-row-rank">{r.rank}</span>
                    <GameAvatarView avatar={r.avatar} size="sm" imageUrl={() => 'data:image/png;base64,AAAA'} />
                    <span className="gt-row-name">{r.name}</span>
                    {props.theme.copy.streakLabel(r.streak) ? (
                        <span className="gt-row-meta">{props.theme.copy.streakLabel(r.streak)}</span>
                    ) : null}
                    <span className={`gt-row-delta${r.delta > 0 ? ' is-up' : r.delta < 0 ? ' is-down' : ''}`}>
                        {r.delta > 0 ? `↑${r.delta}` : r.delta < 0 ? `↓${-r.delta}` : '–'}
                    </span>
                    <span className="gt-row-score">{r.score.toLocaleString('en-IN')}</span>
                </div>
            ))}
        </div>
    );
}

function Podium(props: { theme: GameTheme }): JSX.Element {
    const order: [number, string, string][] = [
        [2, 'Diya', 'peacock.mint'],
        [1, 'Aarav', 'tiger.lemon'],
        [3, 'Kabir', 'rocket.sky'],
    ];
    return (
        <div className="gtd-stack">
            <h3 className="gt-heading gtd-h3">{props.theme.copy.podiumTitle}</h3>
            <div className="gt-podium">
                {order.map(([place, name, avatar]) => (
                    <div key={place} className="gt-podium-slot">
                        <GameAvatarView avatar={avatar} size="lg" title={name} />
                        <span className="gt-podium-name">{name}</span>
                        <div className={`gt-podium-step gt-podium-${place}`}>
                            <span className="gt-medal">{place}</span>
                        </div>
                    </div>
                ))}
            </div>
            <p className="gt-muted gtd-small">{props.theme.copy.podiumPlaces.join(' · ')}</p>
        </div>
    );
}

function SoundPanel(props: { themeId: GameThemeId; onConfetti: () => void }): JSX.Element {
    const { themeId } = props;
    const [intensity, setIntensity] = useState(0);
    const prep = () => {
        const e = engine();
        void e.unlock();
        e.setTheme(themeId);
        return e;
    };
    const playMusic = (m: GameMusic) => prep().setMusic(m);
    const onIntensity = (ev: ChangeEvent<HTMLInputElement>) => {
        const v = Number(ev.target.value) / 100;
        setIntensity(v);
        prep().setIntensity(v);
    };
    return (
        <div className="gtd-stack">
            <h3 className="gt-heading gtd-h3">Sound</h3>
            <GameSoundControls showMusic />
            <div className="gtd-wrap">
                {(['lobby', 'question', 'podium'] as const).map((m) => (
                    <button key={m} type="button" className="gt-btn gtd-btn-sm" onClick={() => playMusic(m)}>
                        ▶ {m}
                    </button>
                ))}
                <button type="button" className="gt-btn gtd-btn-sm" onClick={() => playMusic(null)}>
                    ■ music off
                </button>
                <button type="button" className="gt-btn gtd-btn-sm" onClick={() => prep().stopAll()}>
                    stop all
                </button>
                <button type="button" className="gt-btn gtd-btn-sm" onClick={() => engine().previewTheme(themeId)}>
                    preview theme
                </button>
                <label className="gtd-inline gt-body">
                    intensity {Math.round(intensity * 100)}%
                    <input type="range" min={0} max={100} value={Math.round(intensity * 100)} onChange={onIntensity} />
                </label>
            </div>
            <div className="gtd-wrap">
                {GAME_MOMENTS.map((m) => (
                    <button
                        key={m}
                        type="button"
                        className="gt-chip gtd-chip-btn"
                        onClick={() => prep().play(m, m === 'streak' ? { intensity: 4 } : undefined)}
                    >
                        {m}
                    </button>
                ))}
                <button type="button" className="gt-chip is-accent gtd-chip-btn" onClick={props.onConfetti}>
                    confetti
                </button>
            </div>
        </div>
    );
}

function ThemeSection(props: {
    theme: GameTheme;
    variant: 'stage' | 'phone';
    intensity: 'calm' | 'normal' | 'hype';
    reduced: boolean;
    tileState: TileState;
    progress: number;
    seconds: number;
    clarityLight: boolean;
    monsoonDark: boolean;
}): JSX.Element {
    const { theme } = props;
    const [fire, setFire] = useState(0);
    const variantCls = [
        'gtd-theme',
        props.variant === 'phone' ? 'gtd-phone' : 'gtd-stage',
        theme.id === 'clarity' && props.clarityLight ? 'gt-light' : '',
        theme.id === 'monsoon_calm' && props.monsoonDark ? 'gt-dark' : '',
    ]
        .filter(Boolean)
        .join(' ');
    return (
        <section className="gtd-section" aria-label={theme.name}>
            <GameThemeRoot themeId={theme.id} className={variantCls} reducedMotion={props.reduced}>
                <GameBackground themeId={theme.id} variant={props.variant} intensity={props.intensity} reducedMotion={props.reduced} />
                <GameConfetti themeId={theme.id} fire={fire} reducedMotion={props.reduced} />
                <header className="gtd-header">
                    <div>
                        <h2 className="gt-heading gtd-h2">{theme.name}</h2>
                        <p className="gt-muted gt-body">{theme.tagline}</p>
                    </div>
                    <div className="gtd-wrap">
                        <span className="gt-chip">Question 3 of 10</span>
                        <span className="gt-chip is-accent">{theme.copy.streakLabel(3)}</span>
                        <span className="gt-chip is-success">✓ {theme.copy.correct}</span>
                        <span className="gt-chip is-danger">✗ {theme.copy.wrong}</span>
                    </div>
                </header>

                <div className="gt-surface gtd-card">
                    <p className="gt-heading gtd-question">Which process lets green plants make food from sunlight?</p>
                    <Tiles state={props.tileState} />
                </div>

                <div className="gtd-row">
                    <button type="button" className="gt-btn gt-btn-primary">
                        {theme.copy.go}
                    </button>
                    <button type="button" className="gt-btn">
                        Next
                    </button>
                    <button type="button" className="gt-btn" disabled>
                        Disabled
                    </button>
                    <span className="gt-accent gt-heading">{theme.copy.lobbyTitle}</span>
                    <span className="gt-muted">{theme.copy.lockedIn[0]}</span>
                </div>

                <Timers progress={props.progress} seconds={props.seconds} />

                <div className="gtd-cols">
                    <Scoreboard theme={theme} />
                    <Podium theme={theme} />
                </div>

                <div className="gt-surface gtd-card">
                    <SoundPanel themeId={theme.id} onConfetti={() => setFire((f) => f + 1)} />
                </div>
            </GameThemeRoot>
        </section>
    );
}

function AvatarLab(): JSX.Element {
    const [cat, setCat] = useState(GAME_AVATAR_CATEGORIES[0]?.id ?? 'animals');
    const [emojiId, setEmojiId] = useState('tiger');
    const [bg, setBg] = useState<string | null>('sky');
    const [nick, setNick] = useState(() => randomNickname());
    const [photo, setPhoto] = useState<string | null>(null);
    const [photoInfo, setPhotoInfo] = useState('');
    const category = GAME_AVATAR_CATEGORIES.find((c) => c.id === cat) ?? GAME_AVATAR_CATEGORIES[0];
    const avatarId = makeAvatarId(emojiId, bg);

    const onFile = async (e: ChangeEvent<HTMLInputElement>) => {
        const file = e.target.files?.[0];
        if (!file) return;
        setPhotoInfo('Preparing…');
        try {
            const url = await prepareAvatarImage(file);
            const bytes = Math.floor(((url.length - url.indexOf(',') - 1) * 3) / 4);
            setPhoto(url);
            setPhotoInfo(`${url.slice(5, url.indexOf(';'))} · ${(bytes / 1024).toFixed(1)} KB (from ${(file.size / 1024).toFixed(0)} KB)`);
        } catch (err) {
            setPhoto(null);
            setPhotoInfo(err instanceof Error ? err.message : 'Failed');
        }
    };

    return (
        <section className="gtd-section" aria-label="Avatars">
            <GameThemeRoot themeId="prime_time" className="gtd-theme gtd-stage gtd-avatars">
                <h2 className="gt-heading gtd-h2">Avatars</h2>
                <div className="gtd-row">
                    {(['xs', 'sm', 'md', 'lg', 'xl'] as const).map((sz) => (
                        <GameAvatarView key={sz} avatar={avatarId} size={sz} title={`${avatarId} (${sz})`} />
                    ))}
                    <code className="gt-chip">{avatarId}</code>
                    <span className="gt-chip">{nick}</span>
                    <button type="button" className="gt-btn gtd-btn-sm" onClick={() => setNick(randomNickname())}>
                        🎲 name
                    </button>
                    <button
                        type="button"
                        className="gt-btn gtd-btn-sm"
                        onClick={() => {
                            const id = randomAvatarId();
                            const [e2, b2] = id.split('.');
                            setEmojiId(e2 ?? 'tiger');
                            setBg(b2 ?? null);
                        }}
                    >
                        Surprise me
                    </button>
                </div>
                <div className="gtd-wrap">
                    {GAME_AVATAR_CATEGORIES.map((c) => (
                        <button
                            key={c.id}
                            type="button"
                            className={`gt-chip gtd-chip-btn${c.id === cat ? ' is-accent' : ''}`}
                            onClick={() => setCat(c.id)}
                        >
                            {c.label} ({c.avatars.length})
                        </button>
                    ))}
                </div>
                <div className="gtd-wrap">
                    {(category?.avatars ?? []).map((a) => (
                        <button key={a.id} type="button" className="gtd-avatar-btn" onClick={() => setEmojiId(a.id)} title={`${a.label} (${a.id})`}>
                            <GameAvatarView avatar={makeAvatarId(a.id, bg)} size="md" />
                        </button>
                    ))}
                </div>
                <div className="gtd-wrap">
                    <button type="button" className={`gt-chip gtd-chip-btn${bg === null ? ' is-accent' : ''}`} onClick={() => setBg(null)}>
                        default
                    </button>
                    {GAME_AVATAR_BACKGROUNDS.map((b) => (
                        <button key={b.id} type="button" className="gtd-avatar-btn" onClick={() => setBg(b.id)} title={b.label}>
                            <GameAvatarView avatar={makeAvatarId(emojiId, b.id)} size="sm" />
                        </button>
                    ))}
                </div>
                <div className="gtd-row">
                    <label className="gt-btn gtd-btn-sm">
                        Upload photo
                        <input type="file" accept="image/*" className="gtd-file" onChange={(e) => void onFile(e)} />
                    </label>
                    <GameAvatarView avatar={photo ? DEMO_PHOTO_ID : null} size="xl" imageUrl={() => photo ?? ''} title="Photo avatar" />
                    <span className="gt-muted">{photoInfo || 'Pick a phone photo: centre-cropped, 128 px, ≤ 40 KB.'}</span>
                    <GameAvatarView avatar="img_brokenimage1" size="md" imageUrl={() => 'data:image/png;base64,AAAA'} title="Broken photo falls back" />
                </div>
            </GameThemeRoot>
        </section>
    );
}

export function GameThemeDemo(): JSX.Element {
    const [variant, setVariant] = useState<'stage' | 'phone'>('stage');
    const [intensity, setIntensity] = useState<'calm' | 'normal' | 'hype'>('normal');
    const [reduced, setReduced] = useState(false);
    const [tileState, setTileState] = useState<TileState>('mixed');
    const [clarityLight, setClarityLight] = useState(false);
    const [monsoonDark, setMonsoonDark] = useState(false);
    const now = useTicker(250);
    const total = 20;
    const elapsed = (now / 1000) % total;
    const progress = 1 - elapsed / total;
    const seconds = Math.max(0, Math.ceil(total - elapsed));

    return (
        <div className="gtd-page">
            <GameThemeRoot themeId="clarity" className="gt-light gtd-toolbar">
                <strong className="gt-heading">Game Show themes (dev demo)</strong>
                <div className="gtd-wrap">
                    {(['stage', 'phone'] as const).map((v) => (
                        <button key={v} type="button" className={`gt-chip gtd-chip-btn${variant === v ? ' is-accent' : ''}`} onClick={() => setVariant(v)}>
                            {v}
                        </button>
                    ))}
                    {(['calm', 'normal', 'hype'] as const).map((v) => (
                        <button key={v} type="button" className={`gt-chip gtd-chip-btn${intensity === v ? ' is-accent' : ''}`} onClick={() => setIntensity(v)}>
                            {v}
                        </button>
                    ))}
                    <label className="gtd-inline">
                        <input type="checkbox" checked={reduced} onChange={(e) => setReduced(e.target.checked)} /> reduced motion
                    </label>
                    <label className="gtd-inline">
                        <input type="checkbox" checked={clarityLight} onChange={(e) => setClarityLight(e.target.checked)} /> clarity light
                    </label>
                    <label className="gtd-inline">
                        <input type="checkbox" checked={monsoonDark} onChange={(e) => setMonsoonDark(e.target.checked)} /> monsoon dark
                    </label>
                </div>
                <div className="gtd-wrap">
                    {TILE_STATES.map((s) => (
                        <button key={s} type="button" className={`gt-chip gtd-chip-btn${tileState === s ? ' is-accent' : ''}`} onClick={() => setTileState(s)}>
                            {s}
                        </button>
                    ))}
                </div>
            </GameThemeRoot>
            <AvatarLab />
            {GAME_THEME_LIST.map((theme) => (
                <ThemeSection
                    key={theme.id}
                    theme={theme}
                    variant={variant}
                    intensity={intensity}
                    reduced={reduced}
                    tileState={tileState}
                    progress={progress}
                    seconds={seconds}
                    clarityLight={clarityLight}
                    monsoonDark={monsoonDark}
                />
            ))}
        </div>
    );
}

export default GameThemeDemo;
