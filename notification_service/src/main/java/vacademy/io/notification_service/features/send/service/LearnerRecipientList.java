package vacademy.io.notification_service.features.send.service;

import com.fasterxml.jackson.databind.JsonNode;
import lombok.extern.slf4j.Slf4j;
import vacademy.io.notification_service.features.send.dto.UnifiedSendRequest;

import java.util.AbstractList;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;

/**
 * The recipients of a send given as learner ids, built a block at a time from the learners' rows in
 * admin-core. A block is read only when the send reaches it, so the rows are read about as fast as
 * the mail goes out (one block of 500 a minute at 500 emails a minute) rather than all at once, and
 * the stored send holds the ids alone instead of every recipient's variables.
 *
 * <p>Read-only, and not thread-safe: one batch reads it from one thread.
 */
@Slf4j
final class LearnerRecipientList extends AbstractList<UnifiedSendRequest.Recipient> {

    /** Learners per admin-core read; admin-core answers at most 500 at a time. */
    static final int BLOCK = 500;
    /** Blocks kept, so a chunk that straddles two blocks does not read them over and over. */
    private static final int BLOCKS_KEPT = 2;
    static final long[] RETRY_WAIT_MS = {2_000, 10_000, 30_000};

    /** Reads learner rows from admin-core; throws when it cannot answer. */
    @FunctionalInterface
    interface LearnerRows {
        List<JsonNode> read(String instituteId, List<String> userIds) throws Exception;
    }

    /** admin-core could not give the learners' rows, even after retrying. Nothing was sent for them. */
    static final class RowsUnavailableException extends RuntimeException {
        RowsUnavailableException(String message, Throwable cause) {
            super(message, cause);
        }
    }

    private final String instituteId;
    private final List<String> userIds;
    private final UnifiedSendRequest.LearnerRecipients learners;
    private final LearnerRows rows;
    private final long[] retryWaitMs;
    private final Map<Integer, List<UnifiedSendRequest.Recipient>> blocks =
            new LinkedHashMap<>(4, 0.75f, true) {
                @Override
                protected boolean removeEldestEntry(Map.Entry<Integer, List<UnifiedSendRequest.Recipient>> eldest) {
                    return size() > BLOCKS_KEPT;
                }
            };

    LearnerRecipientList(String instituteId, UnifiedSendRequest.LearnerRecipients learners, LearnerRows rows) {
        this(instituteId, learners, rows, RETRY_WAIT_MS);
    }

    LearnerRecipientList(String instituteId, UnifiedSendRequest.LearnerRecipients learners, LearnerRows rows,
                         long[] retryWaitMs) {
        this.instituteId = instituteId;
        this.learners = learners;
        this.userIds = learners.getUserIds() == null ? List.of() : learners.getUserIds();
        this.rows = rows;
        this.retryWaitMs = retryWaitMs;
    }

    @Override
    public UnifiedSendRequest.Recipient get(int index) {
        Objects.checkIndex(index, size());
        int start = index - index % BLOCK;
        List<UnifiedSendRequest.Recipient> block = blocks.get(start);
        if (block == null) {
            block = load(start);
            blocks.put(start, block);
        }
        return block.get(index - start);
    }

    @Override
    public int size() {
        return userIds.size();
    }

    private List<UnifiedSendRequest.Recipient> load(int start) {
        List<String> ids = userIds.subList(start, Math.min(start + BLOCK, userIds.size()));
        List<JsonNode> found = readWithRetry(ids);
        Map<String, JsonNode> byUser = new HashMap<>();
        for (JsonNode row : found) {
            JsonNode userId = row.get("user_id");
            if (userId != null && !userId.isNull()) byUser.putIfAbsent(userId.asText(), row);
        }
        List<UnifiedSendRequest.Recipient> block = new ArrayList<>(ids.size());
        for (String id : ids) {
            block.add(LearnerEmailVariables.recipient(id, byUser.get(id), learners));
        }
        return block;
    }

    private List<JsonNode> readWithRetry(List<String> ids) {
        Exception last = null;
        for (int attempt = 0; attempt <= retryWaitMs.length; attempt++) {
            try {
                return rows.read(instituteId, ids);
            } catch (Exception e) {
                last = e;
                if (attempt == retryWaitMs.length) break;
                log.warn("Could not read {} learner rows for institute {} (attempt {}): {}",
                        ids.size(), instituteId, attempt + 1, e.getMessage());
                try {
                    Thread.sleep(retryWaitMs[attempt]);
                } catch (InterruptedException ie) {
                    Thread.currentThread().interrupt();
                    break;
                }
            }
        }
        throw new RowsUnavailableException("Could not read the learners to email from admin-core: "
                + (last != null ? last.getMessage() : "interrupted"), last);
    }
}
