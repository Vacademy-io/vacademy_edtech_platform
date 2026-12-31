/**
 * "Start live" options: Mode (Classic / Game Show), "leaderboard after every question" and
 * how many seconds it waits (both modes; Classic keeps its own choice, off by default) and,
 * for Game Show, the theme picker (swatch rendered with the theme's own classes + ▶ sound
 * preview), speed points, streak bonus, get-ready seconds, phone sounds and photo avatars.
 * Controlled (value / onChange); design-system components only, so the web
 * Session options modal and the classroom panel dialog can both use it.
 * Persist with loadGameShowSettings / saveGameShowSettings (gameShowModel.ts).
 */
import { Play } from '@phosphor-icons/react';
import { MyButton } from '@/components/design-system/button';
import { Segmented, type SegmentedOption } from '@/components/design-system/segmented';
import { Label } from '@/components/ui/label';
import { RadioGroup, RadioGroupItem } from '@/components/ui/radio-group';
import { Switch } from '@/components/ui/switch';
import { cn } from '@/lib/utils';
import { GameGlyph, GAME_THEME_LIST, GameThemeRoot, isGameThemeId, optionGlyph, optionLetter } from '../game-theme';
import type { GameTheme } from '../game-theme';
import { GET_READY_CHOICES, LEADERBOARD_AUTO_CHOICES, STREAK_CHOICES } from './gameShowModel';
import { stageSoundEngine } from './gameSound';
import type { GameShowSessionSettings, GameStreakMode } from './types';
import './game-show.css';

export interface GameShowOptionsFieldsProps {
    value: GameShowSessionSettings;
    onChange: (next: GameShowSessionSettings) => void;
    disabled?: boolean;
    className?: string;
    /** "Show Leaderboard at End" is off: ranks stay hidden, so no leaderboard between questions either. */
    ranksHidden?: boolean;
    /** No question timer: Classic's ranking opens at time's up, so it cannot run. */
    timerOff?: boolean;
}

const MODE_OPTIONS = [
    { value: 'CLASSIC', label: 'Classic' },
    { value: 'GAME_SHOW', label: 'Themed' },
] as const;

const STREAK_LABEL: Record<GameStreakMode, string> = { OFF: 'Off', SMALL: 'Small', SPICY: 'Spicy' };
const STREAK_HINT: Record<GameStreakMode, string> = {
    OFF: 'No streak bonus.',
    SMALL: '+50 per correct answer in a row (up to +150).',
    SPICY: '+100 per correct answer in a row (up to +300).',
};

/** One question with a few short answers under it. */
function Pick<T extends string | number>({
    title,
    hint,
    options,
    value,
    onChange,
    disabled,
}: {
    title: string;
    hint?: string;
    options: readonly SegmentedOption<T>[];
    value: T;
    onChange: (value: T) => void;
    disabled?: boolean;
}) {
    return (
        <div className="flex flex-col items-start gap-2">
            <span className="text-body font-medium text-neutral-900">{title}</span>
            <Segmented
                label={title}
                options={options.map((option) => ({ ...option, disabled }))}
                value={value}
                onChange={onChange}
            />
            {hint && <p className="text-caption text-neutral-600">{hint}</p>}
        </div>
    );
}

function SwitchRow({
    id,
    title,
    hint,
    checked,
    onChange,
    disabled,
}: {
    id: string;
    title: string;
    hint: string;
    checked: boolean;
    onChange: (checked: boolean) => void;
    disabled?: boolean;
}) {
    return (
        <div className="flex items-center justify-between gap-4">
            <Label htmlFor={id} className="flex flex-1 cursor-pointer flex-col gap-0.5">
                <span className="text-body font-medium text-neutral-900">{title}</span>
                <span className="text-caption font-normal text-neutral-600">{hint}</span>
            </Label>
            <Switch id={id} checked={checked} onCheckedChange={onChange} disabled={disabled} />
        </div>
    );
}

/** A tiny live preview of a theme, rendered with its own gt-* classes. */
export function GameThemeSwatch({ themeId, label }: { themeId: string; label?: string }) {
    return (
        <GameThemeRoot themeId={themeId} className="gs-swatch" reducedMotion>
            <span className="gt-heading">{label ?? 'Q1 of 10'}</span>
            <div className="gs-swatch-tiles">
                {[0, 1, 2, 3].map((i) => (
                    <div key={i} className={`gt-tile gt-tile-${i}`}>
                        <span className="gt-tile-glyph">
                            <GameGlyph glyph={optionGlyph(i)} />
                        </span>
                        <span className="gt-tile-letter">{optionLetter(i)}</span>
                    </div>
                ))}
            </div>
        </GameThemeRoot>
    );
}

function ThemeCard({
    theme,
    selected,
    disabled,
}: {
    theme: GameTheme;
    selected: boolean;
    disabled?: boolean;
}) {
    const id = `game-theme-${theme.id}`;
    const preview = () => {
        const engine = stageSoundEngine();
        void engine.unlock().then(() => engine.play('correct', { themeId: theme.id }));
    };
    return (
        <div
            className={cn(
                'flex items-start gap-3 rounded-lg border p-3 transition-colors',
                selected ? 'border-primary-300 bg-primary-50' : 'border-neutral-200 hover:border-primary-200'
            )}
        >
            <RadioGroupItem value={theme.id} id={id} className="mt-1" disabled={disabled} />
            <Label htmlFor={id} className="flex min-w-0 flex-1 cursor-pointer flex-col gap-2">
                <span className="text-body font-medium text-neutral-900">{theme.name}</span>
                <span className="text-caption font-normal text-neutral-600">{theme.tagline}</span>
                <GameThemeSwatch themeId={theme.id} />
            </Label>
            <MyButton
                type="button"
                buttonType="secondary"
                layoutVariant="icon"
                scale="small"
                aria-label={`Play a ${theme.name} sound`}
                title="Preview sound"
                onClick={preview}
            >
                <Play weight="fill" />
            </MyButton>
        </div>
    );
}

export function GameShowOptionsFields({
    value,
    onChange,
    disabled,
    className,
    ranksHidden,
    timerOff,
}: GameShowOptionsFieldsProps) {
    const set = <K extends keyof GameShowSessionSettings>(key: K, v: GameShowSessionSettings[K]) =>
        onChange({ ...value, [key]: v });
    const isGame = value.game_mode === 'GAME_SHOW';

    // "Leaderboard after every question": Game Show and Classic keep separate choices.
    const boardKey = isGame ? 'scoreboard_each_question' : 'classic_scoreboard_each_question';
    const boardOn = value[boardKey];
    const boardTimerOff = !isGame && !!timerOff;
    const boardBlocked = !!ranksHidden || boardTimerOff;
    const boardHint = ranksHidden
        ? `Off because "Show Leaderboard at End" is off: ranks stay hidden for the whole ${isGame ? 'game' : 'session'}.`
        : boardTimerOff
          ? 'Needs the question timer: the ranking comes up when time is up.'
          : isGame
            ? boardOn
                ? 'On: after each answer reveal the top 5 comes up on its own, with rank changes and streaks.'
                : 'Off: no leaderboard between questions, only the podium at the end.'
            : boardOn
              ? 'On: when time is up on a question, the overall ranking comes up on the big screen.'
              : 'Off: no ranking between questions, only the leaderboard at the end.';

    return (
        <div className={cn('flex flex-col gap-5', className)}>
            <Pick
                title="Mode"
                hint={
                    isGame
                        ? 'Themed screens: get-ready countdown, a reveal after every question and a podium at the end. Points, streaks and leaderboards can be changed below.'
                        : 'The usual live session.'
                }
                options={MODE_OPTIONS}
                value={isGame ? 'GAME_SHOW' : 'CLASSIC'}
                onChange={(mode) => set('game_mode', mode)}
                disabled={disabled}
            />

            {/* The choice a host should notice before starting, so it stands in its own box. */}
            <div className="flex flex-col gap-4 rounded-lg border border-neutral-200 bg-neutral-50 p-4">
                <SwitchRow
                    id="game_scoreboard_each_question"
                    title="Show leaderboard after every question?"
                    hint={boardHint}
                    checked={boardOn && !boardBlocked}
                    onChange={(c) => set(boardKey, c)}
                    disabled={disabled || boardBlocked}
                />
                {boardOn && !boardBlocked ? (
                    <Pick
                        title={
                            isGame
                                ? 'Leaderboard comes up after the answer in'
                                : "Ranking comes up after time's up in"
                        }
                        hint={
                            isGame
                                ? 'Press "Stay on answer" during the countdown to explain the answer first.'
                                : 'Press "Stay" during the countdown to keep the question on screen.'
                        }
                        options={LEADERBOARD_AUTO_CHOICES.map((s) => ({ value: s, label: `${s} s` }))}
                        value={value.leaderboard_auto_seconds}
                        onChange={(s) => set('leaderboard_auto_seconds', s)}
                        disabled={disabled}
                    />
                ) : null}
            </div>

            {isGame ? (
                <>
                    <div className="flex flex-col gap-2">
                        <span className="text-body font-medium text-neutral-900">Theme</span>
                        <RadioGroup
                            value={value.theme_id}
                            onValueChange={(v) => {
                                if (isGameThemeId(v)) set('theme_id', v);
                            }}
                            className="grid grid-cols-1 gap-2 sm:grid-cols-2"
                            aria-label="Theme"
                        >
                            {GAME_THEME_LIST.map((theme) => (
                                <ThemeCard
                                    key={theme.id}
                                    theme={theme}
                                    selected={value.theme_id === theme.id}
                                    disabled={disabled}
                                />
                            ))}
                        </RadioGroup>
                    </div>

                    <Pick
                        title="Streak bonus"
                        hint={STREAK_HINT[value.streak_mode]}
                        options={STREAK_CHOICES.map((mode) => ({
                            value: mode,
                            label: STREAK_LABEL[mode],
                        }))}
                        value={value.streak_mode}
                        onChange={(mode) => set('streak_mode', mode)}
                        disabled={disabled}
                    />
                    <Pick
                        title="Get-ready countdown"
                        options={GET_READY_CHOICES.map((s) => ({
                            value: s,
                            label: s === 0 ? 'Off' : `${s} s`,
                        }))}
                        value={value.get_ready_seconds}
                        onChange={(s) => set('get_ready_seconds', s)}
                        disabled={disabled}
                    />

                    <div className="divide-y divide-neutral-100 [&>*]:py-3">
                        <SwitchRow
                            id="game_speed_scoring"
                            title="Speed points"
                            hint={
                                value.speed_scoring
                                    ? 'Faster correct answers earn more (1000 down to 500).'
                                    : 'Accuracy mode: every correct answer earns 1000, however fast.'
                            }
                            checked={value.speed_scoring}
                            onChange={(c) => set('speed_scoring', c)}
                            disabled={disabled}
                        />
                        <SwitchRow
                            id="game_phone_sounds"
                            title="Phones play sounds"
                            hint="Off: only the big screen plays music and sounds; phones vibrate. On for remote classes."
                            checked={value.phone_sounds}
                            onChange={(c) => set('phone_sounds', c)}
                            disabled={disabled}
                        />
                        <SwitchRow
                            id="game_phone_buttons_only"
                            title="Phones show answer buttons only"
                            hint="For a classroom with a projector: the question and options stay on the big screen, phones show just the coloured buttons. Leave off for remote classes."
                            checked={value.phone_buttons_only}
                            onChange={(c) => set('phone_buttons_only', c)}
                            disabled={disabled}
                        />
                        <SwitchRow
                            id="game_phone_show_result"
                            title="Phones show right / wrong after each question"
                            hint={
                                value.phone_show_result
                                    ? 'On: after each reveal, every phone shows if its answer was right, with its points.'
                                    : 'Off: after each question phones only show that the answer was saved (good for tests and surveys). The summary at the end follows "Leaderboard at the end".'
                            }
                            checked={value.phone_show_result}
                            onChange={(c) => set('phone_show_result', c)}
                            disabled={disabled}
                        />
                        <SwitchRow
                            id="game_allow_custom_avatars"
                            title="Allow photo avatars"
                            hint="Learners may use a photo as their avatar. You can reset any avatar from the lobby."
                            checked={value.allow_custom_avatars}
                            onChange={(c) => set('allow_custom_avatars', c)}
                            disabled={disabled}
                        />
                    </div>
                </>
            ) : null}
        </div>
    );
}
