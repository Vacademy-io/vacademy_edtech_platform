// components/SessionOptionsModal.tsx
/* eslint-disable */
// @ts-nocheck
'use client';

import React, { useState } from 'react';
import { Button } from '@/components/ui/button';
import { Input } from '@/components/ui/input';
import { Label } from '@/components/ui/label';
import { CircleNotch, X } from '@phosphor-icons/react';
import { Switch } from '@/components/ui/switch';
import { GameShowOptionsFields } from '../game-show/GameShowOptionsFields';
import {
    gameShowCreateFields,
    loadGameShowSettings,
    saveGameShowSettings,
} from '../game-show/gameShowModel';
import { unlockStageSound } from '../game-show/gameSound';
import type { GameShowSessionSettings } from '../game-show/types';
import { actionName } from '@/lib/action-names';

export interface SessionOptions {
    can_join_in_between: boolean;
    show_results_at_last_slide: boolean;
    is_session_recorded: boolean;
    allow_chat: boolean;
    default_seconds_for_question: number;
    student_attempts: number;
    points_per_correct_answer: number;
    negative_marking_enabled: boolean;
    negative_marks_per_wrong_answer: number;
}

/** Create payload: the classic options plus gameShowCreateFields() (Classic: only its leaderboard choice). */
export type SessionCreateOptions = SessionOptions & Partial<GameShowSessionSettings>;

interface SessionOptionsModalProps {
    isOpen: boolean;
    onClose: () => void;
    onSubmit: (options: SessionCreateOptions) => void;
    isCreatingSession: boolean;
    /** Deck id: the Game Show choices are remembered per presentation. */
    presentationId?: string;
}

export const SessionOptionsModal: React.FC<SessionOptionsModalProps> = ({
    isOpen,
    onClose,
    onSubmit,
    isCreatingSession,
    presentationId,
}) => {
    const [game, setGame] = useState<GameShowSessionSettings>(() => loadGameShowSettings(presentationId));
    const isGameShow = game.game_mode === 'GAME_SHOW';

    const [options, setOptions] = useState<SessionOptions>({
        can_join_in_between: true,
        show_results_at_last_slide: true,
        default_seconds_for_question: 60,
        student_attempts: 1,
        is_session_recorded: false,
        allow_chat: false,
        points_per_correct_answer: 10,
        negative_marking_enabled: false,
        negative_marks_per_wrong_answer: 0,
    });

    const handleInputChange = (e: React.ChangeEvent<HTMLInputElement>) => {
        const { name, value, type } = e.target;
        setOptions((prev) => ({
            ...prev,
            [name]: type === 'number' ? parseFloat(value) || 0 : value,
        }));
    };

    const handleSwitchChange = (name: keyof SessionOptions, checked: boolean) => {
        setOptions((prev) => ({
            ...prev,
            [name]: checked,
        }));
    };

    const handleFormSubmit = (e: React.FormEvent) => {
        e.preventDefault();
        saveGameShowSettings(presentationId, game);
        // Start Live click = the gesture that unlocks the big-screen sound.
        if (isGameShow) unlockStageSound(game.theme_id);
        // Classic adds only its "leaderboard after every question" choice.
        onSubmit({ ...options, ...gameShowCreateFields(game) });
    };

    if (!isOpen) return null;

    return (
        <div className="fixed inset-0 z-[200] flex items-center justify-center bg-neutral-900/50 p-4">
            <div className={`w-full ${isGameShow ? 'max-w-2xl' : 'max-w-md'} max-h-[90vh] overflow-y-auto rounded-xl bg-white p-6 shadow-lg`}>
                <div className="-mx-6 -mt-6 mb-5 flex items-center justify-between border-b border-neutral-200 px-6 py-4">
                    <h2 className="text-h3 text-neutral-900">
                        Session Options
                    </h2>
                    <Button title={actionName('close')}
                        variant="ghost"
                        size="icon"
                        onClick={onClose}
                        className="size-8 text-neutral-500"
                    >
                        <X className="size-5" />
                    </Button>
                </div>

                <form onSubmit={handleFormSubmit} className="space-y-6">
                    <GameShowOptionsFields
                        value={game}
                        onChange={setGame}
                        disabled={isCreatingSession}
                        ranksHidden={!options.show_results_at_last_slide}
                        timerOff={!(Number(options.default_seconds_for_question) > 0)}
                    />

                    <div className="divide-y divide-neutral-100">
                        <div className="flex items-center justify-between gap-4 py-3 first:pt-0">
                            <Label
                                htmlFor="can_join_in_between"
                                className="flex-1 cursor-pointer text-body text-neutral-900"
                            >
                                Allow Join In-Between
                            </Label>
                            <Switch
                                id="can_join_in_between"
                                name="can_join_in_between"
                                checked={options.can_join_in_between}
                                onCheckedChange={(checked) =>
                                    handleSwitchChange('can_join_in_between', checked)
                                }
                            />
                        </div>

                        <div className="flex items-center justify-between gap-4 py-3 first:pt-0">
                            <Label
                                htmlFor="show_results_at_last_slide"
                                className="flex-1 cursor-pointer text-body text-neutral-900"
                            >
                                Show Leaderboard at End
                                <p className="mt-0.5 text-caption font-normal text-neutral-600">
                                    Hides correct/wrong during session. Shows final leaderboard.
                                </p>
                            </Label>
                            <Switch
                                id="show_results_at_last_slide"
                                name="show_results_at_last_slide"
                                checked={options.show_results_at_last_slide}
                                onCheckedChange={(checked) =>
                                    handleSwitchChange('show_results_at_last_slide', checked)
                                }
                            />
                        </div>

                        {/* Scoring Config — visible only when show_results_at_last_slide is ON */}
                        {options.show_results_at_last_slide && !isGameShow && (
                            <div className="my-3 space-y-3 rounded-lg border border-neutral-200 bg-neutral-50 p-4">
                                <p className="text-body font-semibold text-neutral-900">
                                    Scoring Configuration
                                </p>

                                <div>
                                    <Label
                                        htmlFor="points_per_correct_answer"
                                        className="mb-1 block"
                                    >
                                        Points per Correct Answer
                                    </Label>
                                    <Input
                                        type="number"
                                        id="points_per_correct_answer"
                                        name="points_per_correct_answer"
                                        value={options.points_per_correct_answer}
                                        onChange={handleInputChange}
                                        min="1"
                                        placeholder="e.g., 10"
                                    />
                                </div>

                                <div className="flex items-center justify-between gap-4">
                                    <Label
                                        htmlFor="negative_marking_enabled"
                                        className="flex-1 cursor-pointer text-body text-neutral-900"
                                    >
                                        Enable Negative Marking
                                    </Label>
                                    <Switch
                                        id="negative_marking_enabled"
                                        name="negative_marking_enabled"
                                        checked={options.negative_marking_enabled}
                                        onCheckedChange={(checked) =>
                                            handleSwitchChange('negative_marking_enabled', checked)
                                        }
                                    />
                                </div>

                                {options.negative_marking_enabled && (
                                    <div>
                                        <Label
                                            htmlFor="negative_marks_per_wrong_answer"
                                            className="mb-1 block"
                                        >
                                            Marks Deducted per Wrong Answer
                                        </Label>
                                        <Input
                                            type="number"
                                            id="negative_marks_per_wrong_answer"
                                            name="negative_marks_per_wrong_answer"
                                            value={options.negative_marks_per_wrong_answer}
                                            onChange={handleInputChange}
                                            min="0"
                                            step="0.5"
                                            placeholder="e.g., 2"
                                        />
                                    </div>
                                )}
                            </div>
                        )}

                        <div className="flex items-center justify-between gap-4 py-3 first:pt-0">
                            <Label
                                htmlFor="allow_chat"
                                className="flex-1 cursor-pointer text-body text-neutral-900"
                            >
                                Allow Learners Chat
                            </Label>
                            <Switch
                                id="allow_chat"
                                name="allow_chat"
                                checked={options.allow_chat}
                                onCheckedChange={(checked) =>
                                    handleSwitchChange('allow_chat', checked)
                                }
                            />
                        </div>

                        <div className="flex items-center justify-between gap-4 py-3 first:pt-0">
                            <Label
                                htmlFor="is_session_recorded"
                                className="flex-1 cursor-pointer text-body text-neutral-900"
                            >
                                Record Presentation Audio
                            </Label>
                            <Switch
                                id="is_session_recorded"
                                name="is_session_recorded"
                                checked={options.is_session_recorded}
                                onCheckedChange={(checked) =>
                                    handleSwitchChange('is_session_recorded', checked)
                                }
                            />
                        </div>
                    </div>

                    <div>
                        <div>
                            <Label
                                htmlFor="default_seconds_for_question"
                                className="mb-1.5 block"
                            >
                                Seconds per Question (Timer)
                                <p className="mt-0.5 text-caption font-normal text-neutral-600">
                                    Participants see a countdown. Submission disabled when time's up.
                                </p>
                            </Label>
                            <Input
                                type="number"
                                id="default_seconds_for_question"
                                name="default_seconds_for_question"
                                value={options.default_seconds_for_question}
                                onChange={handleInputChange}
                                min="10"
                                placeholder="e.g., 60"
                            />
                        </div>
                    </div>

                    <div className="-mx-6 -mb-6 flex justify-end gap-2 border-t border-neutral-200 px-6 py-3">
                        <Button
                            type="button"
                            variant="outline"
                            onClick={onClose}
                            disabled={isCreatingSession}
                        >
                            Cancel
                        </Button>
                        <Button
                            type="submit"
                            disabled={isCreatingSession}
                        >
                            {isCreatingSession ? (
                                <>
                                    <CircleNotch className="size-4 animate-spin" />
                                    Creating...
                                </>
                            ) : (
                                'Create & Start'
                            )}
                        </Button>
                    </div>
                </form>
            </div>
        </div>
    );
};
