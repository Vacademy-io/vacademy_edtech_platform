/**
 * "Present live" confirmation with the two session options a teacher changes in
 * class: the per-question timer and the end-of-session leaderboard. Everything
 * else uses the admin defaults (SessionOptionModel.tsx:38-48).
 *
 * Below them, the Mode (Classic / Game Show) and the Game Show options (shared
 * GameShowOptionsFields), remembered per deck. Both add gameShowCreateFields() (for Classic
 * only its "leaderboard after every question" choice); Game Show also unlocks the
 * big-screen sound inside the Create tap (the user gesture the browser needs).
 */
import { useState } from 'react';
import { useTranslation } from 'react-i18next';
import { Broadcast } from '@phosphor-icons/react';
import { MyButton } from '@/components/design-system/button';
import {
    Dialog,
    DialogContent,
    DialogDescription,
    DialogFooter,
    DialogHeader,
    DialogTitle,
} from '@/components/ui/dialog';
import { GameShowOptionsFields } from '@/components/common/slides/game-show/GameShowOptionsFields';
import {
    gameShowCreateFields,
    loadGameShowSettings,
    saveGameShowSettings,
} from '@/components/common/slides/game-show/gameShowModel';
import { unlockStageSound } from '@/components/common/slides/game-show/gameSound';
import type { GameShowSessionSettings } from '@/components/common/slides/game-show/types';
import { cn } from '@/lib/utils';
import { DEFAULT_SESSION_OPTIONS } from './voltApi';
import type { VoltCreateOptions } from './types';

const TIMER_CHOICES = [0, 30, 60, 90, 120];

function Choice({
    selected,
    label,
    onSelect,
}: {
    selected: boolean;
    label: string;
    onSelect: () => void;
}) {
    return (
        <MyButton
            buttonType={selected ? 'primary' : 'secondary'}
            scale="large"
            className="h-16 px-6 sm:min-w-0"
            aria-pressed={selected}
            onClick={onSelect}
        >
            {label}
        </MyButton>
    );
}

/**
 * The shared Game Show fields use medium buttons (36 px) and a 24 px sound-preview button;
 * on a touch board the choice buttons and the preview grow to 48 px. Switch and theme rows
 * are already large: their whole label toggles them.
 */
const GAME_FIELDS_TOUCH =
    '[&_button[aria-pressed]]:h-12 [&_button[aria-pressed]]:px-6 [&_button[title]]:size-12';

export interface LiveSessionDialogProps {
    open: boolean;
    onOpenChange: (open: boolean) => void;
    onConfirm: (options: VoltCreateOptions) => Promise<void>;
    /** Deck id: the Mode and Game Show choices are remembered per presentation. */
    deckId?: string;
}

export function LiveSessionDialog({
    open,
    onOpenChange,
    onConfirm,
    deckId,
}: LiveSessionDialogProps) {
    const { t } = useTranslation('volt');
    const [seconds, setSeconds] = useState(DEFAULT_SESSION_OPTIONS.default_seconds_for_question);
    const [leaderboard, setLeaderboard] = useState(
        DEFAULT_SESSION_OPTIONS.show_results_at_last_slide
    );
    const [game, setGame] = useState<GameShowSessionSettings>(() => loadGameShowSettings(deckId));
    const isGameShow = game.game_mode === 'GAME_SHOW';

    const confirm = () => {
        saveGameShowSettings(deckId, game);
        const options = {
            default_seconds_for_question: seconds,
            show_results_at_last_slide: leaderboard,
        };
        // Runs before the first await of the tap handler, so it counts as the gesture.
        if (isGameShow) unlockStageSound(game.theme_id);
        return onConfirm({ ...options, ...gameShowCreateFields(game) });
    };

    return (
        <Dialog open={open} onOpenChange={onOpenChange}>
            <DialogContent
                className={cn(
                    'flex max-h-screen w-11/12 max-w-3xl flex-col p-8',
                    isGameShow && 'max-w-5xl'
                )}
            >
                <DialogHeader className="shrink-0 space-y-3">
                    <DialogTitle className="flex items-center space-x-3 text-h2 font-semibold text-neutral-800">
                        <Broadcast size={36} className="text-primary-500" aria-hidden />
                        <span>{t('liveDialog.title')}</span>
                    </DialogTitle>
                    <DialogDescription className="text-title text-neutral-600">
                        {t('liveDialog.body')}
                    </DialogDescription>
                </DialogHeader>

                <div className="min-h-0 flex-1 space-y-8 overflow-y-auto pt-6">
                    <fieldset className="space-y-3">
                        <legend className="text-h3 font-semibold text-neutral-800">
                            {t('liveDialog.timer')}
                        </legend>
                        <div className="grid grid-cols-5 gap-3">
                            {TIMER_CHOICES.map((value) => (
                                <Choice
                                    key={value}
                                    selected={seconds === value}
                                    label={
                                        value === 0
                                            ? t('liveDialog.timerOff')
                                            : t('liveDialog.seconds', { count: value })
                                    }
                                    onSelect={() => setSeconds(value)}
                                />
                            ))}
                        </div>
                    </fieldset>

                    <fieldset className="space-y-3">
                        <legend className="text-h3 font-semibold text-neutral-800">
                            {t('liveDialog.leaderboard')}
                        </legend>
                        <div className="grid grid-cols-2 gap-3">
                            <Choice
                                selected={leaderboard}
                                label={t('liveDialog.leaderboardOn')}
                                onSelect={() => setLeaderboard(true)}
                            />
                            <Choice
                                selected={!leaderboard}
                                label={t('liveDialog.leaderboardOff')}
                                onSelect={() => setLeaderboard(false)}
                            />
                        </div>
                    </fieldset>

                    <GameShowOptionsFields
                        value={game}
                        onChange={setGame}
                        ranksHidden={!leaderboard}
                        timerOff={seconds <= 0}
                        className={cn('border-t border-border pt-6', GAME_FIELDS_TOUCH)}
                    />
                </div>

                <DialogFooter className="shrink-0 pt-8 sm:space-x-4">
                    <MyButton
                        buttonType="secondary"
                        scale="large"
                        className="h-16 px-8"
                        onClick={() => onOpenChange(false)}
                    >
                        {t('common.cancel', { ns: 'panel' })}
                    </MyButton>
                    <MyButton
                        buttonType="primary"
                        scale="large"
                        className="h-16 px-8"
                        onAsyncClick={confirm}
                    >
                        {t('liveDialog.confirm')}
                    </MyButton>
                </DialogFooter>
            </DialogContent>
        </Dialog>
    );
}

export default LiveSessionDialog;
