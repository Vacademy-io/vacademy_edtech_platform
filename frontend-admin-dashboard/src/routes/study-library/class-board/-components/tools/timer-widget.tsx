import { useEffect, useState } from 'react';
import { ArrowCounterClockwise, Pause, Play } from '@phosphor-icons/react';
import { useTranslation } from 'react-i18next';
import { MyButton } from '@/components/design-system/button';
import { MyInput } from '@/components/design-system/input';
import { cn } from '@/lib/utils';
import {
    CLOCK_IDLE,
    TIMER_PRESETS_SECONDS,
    clockElapsed,
    clockPause,
    clockStart,
    countdownLeft,
    formatClock,
    timerSeconds,
} from '@/components/common/class-board/board-classroom';
import type { ClockState } from '@/components/common/class-board/board-classroom';
import { FloatingPanel } from './floating-panel';

type Mode = 'timer' | 'stopwatch';
const TICK_MS = 200;

/**
 * A countdown timer and a stopwatch for the class, floating over the board:
 * large digits, and a silent end signal (the panel flashes). Lives only on
 * this screen — it is not part of the board and is never saved or shared.
 */
export function TimerWidget({ onClose }: { onClose: () => void }) {
    const { t } = useTranslation('classBoard');
    const [mode, setMode] = useState<Mode>('timer');
    const [total, setTotal] = useState(300);
    const [minutes, setMinutes] = useState('5');
    const [seconds, setSeconds] = useState('0');
    const [clock, setClock] = useState<ClockState>(CLOCK_IDLE);
    const [now, setNow] = useState(() => Date.now());
    const running = clock.startedAt !== null;

    useEffect(() => {
        if (!running) return undefined;
        const timer = window.setInterval(() => setNow(Date.now()), TICK_MS);
        return () => window.clearInterval(timer);
    }, [running]);

    const countdown = countdownLeft(total, clock, now);
    const done = mode === 'timer' && countdown.done;
    // The countdown stops itself at zero.
    useEffect(() => {
        if (done && running) setClock((state) => clockPause(state, Date.now()));
    }, [done, running]);

    const shown = mode === 'timer' ? countdown.left : clockElapsed(clock, now);
    const reset = () => {
        setClock(CLOCK_IDLE);
        setNow(Date.now());
    };
    const toggle = () => {
        const at = Date.now();
        setNow(at);
        if (done) {
            setClock(clockStart(CLOCK_IDLE, at));
            return;
        }
        setClock((state) =>
            state.startedAt === null ? clockStart(state, at) : clockPause(state, at)
        );
    };
    const setLength = (next: number) => {
        setTotal(next);
        setMinutes(String(Math.floor(next / 60)));
        setSeconds(String(next % 60));
        reset();
    };
    const applyTyped = (m: string, s: string) => {
        setMinutes(m);
        setSeconds(s);
        setTotal(timerSeconds(Number(m), Number(s)));
        reset();
    };
    const switchMode = (next: Mode) => {
        if (next === mode) return;
        setMode(next);
        reset();
    };

    return (
        <FloatingPanel
            title={t('timer.title')}
            closeLabel={t('timer.close')}
            onClose={onClose}
            initial={{ x: 16, y: 16 }}
            className="w-80"
            testId="board-timer"
        >
            <div className="flex flex-col gap-3">
                <div className="flex gap-2" role="group" aria-label={t('timer.title')}>
                    {(['timer', 'stopwatch'] as const).map((item) => (
                        <MyButton
                            key={item}
                            type="button"
                            buttonType={mode === item ? 'primary' : 'secondary'}
                            scale="medium"
                            aria-pressed={mode === item}
                            className="h-11 flex-1 sm:min-w-0"
                            onClick={() => switchMode(item)}
                        >
                            {t(`timer.${item}`)}
                        </MyButton>
                    ))}
                </div>

                <div
                    role="timer"
                    aria-live={done ? 'assertive' : 'off'}
                    data-done={done ? 'true' : 'false'}
                    className={cn(
                        'rounded-lg bg-neutral-100 py-4 text-center text-h1 font-semibold tabular-nums text-neutral-700',
                        // Sound-free end signal: the digits flash.
                        done && 'animate-pulse bg-danger-500 text-white'
                    )}
                >
                    {formatClock(shown)}
                    {done && <span className="block text-body">{t('timer.done')}</span>}
                </div>

                {mode === 'timer' && !running && (
                    <>
                        <div className="flex flex-wrap gap-2">
                            {TIMER_PRESETS_SECONDS.map((preset) => (
                                <MyButton
                                    key={preset}
                                    type="button"
                                    buttonType={total === preset ? 'primary' : 'secondary'}
                                    scale="medium"
                                    className="h-11 px-3 sm:min-w-0"
                                    onClick={() => setLength(preset)}
                                >
                                    {formatClock(preset)}
                                </MyButton>
                            ))}
                        </div>
                        <div className="flex items-end gap-2">
                            <MyInput
                                inputType="number"
                                label={t('timer.minutes')}
                                inputPlaceholder="0"
                                input={minutes}
                                onChangeFunction={(event) =>
                                    applyTyped(event.target.value, seconds)
                                }
                                size="large"
                                className="h-11 w-full sm:w-full"
                                min={0}
                                max={180}
                            />
                            <MyInput
                                inputType="number"
                                label={t('timer.seconds')}
                                inputPlaceholder="0"
                                input={seconds}
                                onChangeFunction={(event) =>
                                    applyTyped(minutes, event.target.value)
                                }
                                size="large"
                                className="h-11 w-full sm:w-full"
                                min={0}
                                max={59}
                            />
                        </div>
                    </>
                )}

                <div className="flex gap-2">
                    <MyButton
                        type="button"
                        buttonType="primary"
                        scale="large"
                        className="h-12 flex-1 gap-2 sm:min-w-0"
                        disable={mode === 'timer' && total <= 0}
                        onClick={toggle}
                        data-testid="board-timer-toggle"
                    >
                        {running ? (
                            <Pause size={20} weight="fill" />
                        ) : (
                            <Play size={20} weight="fill" />
                        )}
                        {running ? t('timer.pause') : t('timer.start')}
                    </MyButton>
                    <MyButton
                        type="button"
                        buttonType="secondary"
                        scale="large"
                        className="h-12 gap-2 px-3 sm:min-w-0"
                        onClick={reset}
                    >
                        <ArrowCounterClockwise size={20} />
                        {t('timer.reset')}
                    </MyButton>
                </div>
            </div>
        </FloatingPanel>
    );
}
