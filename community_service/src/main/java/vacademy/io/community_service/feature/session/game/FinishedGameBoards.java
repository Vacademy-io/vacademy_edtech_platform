package vacademy.io.community_service.feature.session.game;

import vacademy.io.community_service.feature.session.dto.admin.LeaderboardEntryDto;

import java.util.Iterator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * Final leaderboards of Game Show sessions that the hourly sweep has taken out of memory. The DB
 * keeps only Classic scoring, so without this the leaderboard, CSV and learner leaderboard would
 * switch to Classic numbers after the sweep. In memory only: kept {@link #TTL_MS}, at most
 * {@link #MAX_SESSIONS} sessions (oldest dropped first), lost on a server restart.
 */
public final class FinishedGameBoards {

    public static final long TTL_MS = 48L * 60 * 60 * 1000;
    public static final int MAX_SESSIONS = 500;

    /** The rows exactly as the in-memory leaderboard returned them, and the session's results setting. */
    public record Board(long expiresAt, List<LeaderboardEntryDto> entries, Boolean showResultsAtLastSlide) {
    }

    private final long ttlMs;
    private final int maxSessions;
    // Insertion order = oldest first. Guarded by this.
    private final LinkedHashMap<String, Board> boards = new LinkedHashMap<>();

    public FinishedGameBoards() {
        this(TTL_MS, MAX_SESSIONS);
    }

    public FinishedGameBoards(long ttlMs, int maxSessions) {
        this.ttlMs = ttlMs;
        this.maxSessions = maxSessions;
    }

    public synchronized void put(String sessionId, List<LeaderboardEntryDto> entries, Boolean showResultsAtLastSlide,
            long now) {
        if (sessionId == null || entries == null) {
            return;
        }
        boards.remove(sessionId);
        boards.put(sessionId, new Board(now + ttlMs, List.copyOf(entries), showResultsAtLastSlide));
        Iterator<Map.Entry<String, Board>> oldestFirst = boards.entrySet().iterator();
        while (boards.size() > maxSessions && oldestFirst.hasNext()) {
            oldestFirst.next();
            oldestFirst.remove();
        }
    }

    /** The kept board, or null when there is none or it has expired. */
    public synchronized Board get(String sessionId, long now) {
        Board board = sessionId == null ? null : boards.get(sessionId);
        return board != null && board.expiresAt() > now ? board : null;
    }

    /** Drops expired boards (run by the hourly sweep). */
    public synchronized void expire(long now) {
        boards.values().removeIf(board -> board.expiresAt() <= now);
    }

    public synchronized int size() {
        return boards.size();
    }
}
