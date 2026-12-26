import { createContext, useContext } from 'react';
import type { BoardRuntime } from '@/components/common/class-board/board-runtime';

/**
 * The board's runtime, handed to the players. They are rendered inside the
 * editor (through renderEmbeddable), so they cannot take props from the
 * screen without re-rendering on every stroke — context reaches them instead.
 */
export const BoardRuntimeContext = createContext<BoardRuntime | null>(null);

export function useBoardRuntime(): BoardRuntime {
    const runtime = useContext(BoardRuntimeContext);
    if (!runtime) throw new Error('BoardRuntimeContext is missing');
    return runtime;
}

/** The batch the open board belongs to ('' until it is known). */
export const BoardBatchContext = createContext<string>('');

export function useBoardBatchId(): string {
    return useContext(BoardBatchContext);
}
