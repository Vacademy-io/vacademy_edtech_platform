/**
 * Web presenter lobby for a Game Show session: the presenter stream (participants with
 * avatars) + the game API, rendered by the reusable GameLobby. Replaces SessionWaitingRoom
 * only when the session's game_mode is GAME_SHOW. Holds the one presenter stream while it
 * is mounted (the live view opens its own after Start).
 */
import { useEffect, useMemo, useState } from 'react';
import { toast } from 'sonner';
import authenticatedAxiosInstance from '@/lib/auth/axiosInstance';
import { BASE_URL } from '@/constants/urls';
import { GameLobby } from '../game-show/GameLobby';
import { createGameShowApi, gameErrorMessage } from '../game-show/gameShowApi';
import type { GamePlayer } from '../game-show/types';
import type { GameThemeId } from '../game-theme';
import { createPresenterSse } from '../utils/presenterSseCore';
import type { PresenterSseStatus } from '../utils/presenterSseCore';
import { isStreamKeyRefused, presenterHeaders, presenterStreamUrl } from '../utils/presenterAuth';

interface GameShowWaitingRoomProps {
    sessionDetails: {
        session_id: string;
        invite_code: string;
        title?: string;
        theme_id?: string | null;
    };
    onStartVolt: () => void;
    onCancelSession: () => void;
    isStarting?: boolean;
    /** The theme was switched live (keep the session copy in step). */
    onThemeChanged?: (themeId: string) => void;
}

const ENGAGE_DOMAIN = (import.meta.env.VITE_ENGAGE_DOMAIN as string | undefined) || 'engage.vacademy.io';

export function GameShowWaitingRoom({
    sessionDetails,
    onStartVolt,
    onCancelSession,
    isStarting,
    onThemeChanged,
}: GameShowWaitingRoomProps) {
    const { session_id: sessionId, invite_code: inviteCode } = sessionDetails;
    const [players, setPlayers] = useState<GamePlayer[]>([]);
    const [status, setStatus] = useState<PresenterSseStatus>('connecting');
    const [themeId, setThemeId] = useState<string | null | undefined>(sessionDetails.theme_id);

    useEffect(() => {
        setThemeId(sessionDetails.theme_id);
    }, [sessionDetails.theme_id]);

    const api = useMemo(
        () =>
            createGameShowApi({
                baseUrl: BASE_URL,
                sessionId,
                http: authenticatedAxiosInstance,
                headers: () => presenterHeaders(sessionId),
            }),
        [sessionId]
    );

    useEffect(() => {
        if (!sessionId) return undefined;
        setPlayers([]);
        const connection = createPresenterSse<GamePlayer & { username: string }>(
            sessionId,
            {
                onParticipants: (list) => setPlayers(list),
                onStatus: setStatus,
                onRefused: () => toast.error('This browser can no longer control that live session.'),
            },
            { streamUrl: presenterStreamUrl, isStreamKeyRefused, logTag: '[GameShowWaitingRoom]' }
        );
        return () => connection.close();
    }, [sessionId]);

    const joinUrl = `https://${ENGAGE_DOMAIN}/${inviteCode}`;

    const handleTheme = async (id: GameThemeId) => {
        try {
            const res = await api.setTheme(id);
            const next = res?.theme_id || id;
            setThemeId(next);
            onThemeChanged?.(next);
        } catch (error) {
            toast.error(gameErrorMessage(error, 'Could not change the theme.'));
        }
    };

    const handleReset = async (username: string) => {
        try {
            await api.resetAvatar(username);
            toast.success('Avatar reset.');
        } catch (error) {
            toast.error(gameErrorMessage(error, 'Could not reset that avatar.'));
        }
    };

    return (
        <div className="fixed inset-0 z-50">
            <GameLobby
                themeId={themeId}
                title={sessionDetails.title}
                joinCode={inviteCode}
                joinUrl={joinUrl}
                joinUrlLabel={`${ENGAGE_DOMAIN}/${inviteCode}`}
                players={players}
                connection={status === 'closed' ? 'reconnecting' : status}
                onStart={onStartVolt}
                isStarting={isStarting}
                onCancel={onCancelSession}
                onThemeChange={handleTheme}
                onResetAvatar={handleReset}
                avatarImageUrl={api.avatarImageUrl}
            />
        </div>
    );
}
