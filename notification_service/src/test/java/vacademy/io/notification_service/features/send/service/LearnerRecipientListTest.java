package vacademy.io.notification_service.features.send.service;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;
import org.junit.jupiter.api.Test;
import vacademy.io.notification_service.features.send.dto.UnifiedSendRequest;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.stream.IntStream;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/** Recipients of a send given as learner ids: read a block of 500 at a time, only when reached. */
class LearnerRecipientListTest {

    private static final ObjectMapper MAPPER = new ObjectMapper();
    private static final long[] NO_WAIT = {0, 0, 0};

    private final List<List<String>> reads = new ArrayList<>();

    private static List<String> ids(int count) {
        return IntStream.range(0, count).mapToObj(i -> "u" + i).toList();
    }

    private static UnifiedSendRequest.LearnerRecipients learners(List<String> ids) {
        return UnifiedSendRequest.LearnerRecipients.builder().userIds(ids).sharedVariables(Map.of()).build();
    }

    /** admin-core: every learner but "u3" (left the institute), in a different order than asked. */
    private List<JsonNode> rows(String institute, List<String> asked) {
        reads.add(List.copyOf(asked));
        List<JsonNode> found = new ArrayList<>();
        for (String id : asked) {
            if (id.equals("u3")) continue;
            ObjectNode row = MAPPER.createObjectNode();
            row.put("user_id", id);
            row.put("email", id + "@example.com");
            row.put("full_name", "Learner " + id);
            found.add(0, row);
        }
        return found;
    }

    @Test
    void readsOneBlockAtATimeAndKeepsTheOrderGiven() {
        LearnerRecipientList list = new LearnerRecipientList("inst", learners(ids(1_200)), this::rows, NO_WAIT);

        assertThat(list).hasSize(1_200);
        assertThat(reads).isEmpty();

        List<UnifiedSendRequest.Recipient> first = list.subList(0, 25);
        assertThat(first).extracting(UnifiedSendRequest.Recipient::getUserId).containsExactlyElementsOf(ids(25));
        assertThat(first.get(0).getEmail()).isEqualTo("u0@example.com");
        assertThat(first.get(0).getVariables()).containsEntry("name", "Learner u0");
        assertThat(reads).hasSize(1);
        assertThat(reads.get(0)).hasSize(LearnerRecipientList.BLOCK);

        list.subList(25, 500).forEach(r -> { });
        assertThat(reads).hasSize(1);

        list.subList(500, 1_200).forEach(r -> { });
        assertThat(reads).hasSize(3);
        assertThat(reads.get(2)).hasSize(200).startsWith("u1000");
    }

    @Test
    void aLearnerNoLongerInTheInstituteHasNoAddress() {
        LearnerRecipientList list = new LearnerRecipientList("inst", learners(ids(10)), this::rows, NO_WAIT);
        assertThat(list.get(3).getEmail()).isNull();
        assertThat(list.get(3).getUserId()).isEqualTo("u3");
        assertThat(list.get(4).getEmail()).isEqualTo("u4@example.com");
    }

    @Test
    void aResumedSendReadsOnlyFromWhereItStopped() {
        LearnerRecipientList list = new LearnerRecipientList("inst", learners(ids(1_200)), this::rows, NO_WAIT);
        list.subList(520, 545).forEach(r -> { });
        assertThat(reads).hasSize(1);
        assertThat(reads.get(0).get(0)).isEqualTo("u500");
    }

    @Test
    void aChunkAcrossTwoBlocksDoesNotReReadThem() {
        LearnerRecipientList list = new LearnerRecipientList("inst", learners(ids(1_000)), this::rows, NO_WAIT);
        List<UnifiedSendRequest.Recipient> chunk = list.subList(490, 515);
        chunk.forEach(r -> { });
        chunk.forEach(r -> { });
        assertThat(reads).hasSize(2);
    }

    @Test
    void retriesAFailedReadBeforeGivingUp() {
        int[] calls = {0};
        LearnerRecipientList.LearnerRows flaky = (institute, asked) -> {
            if (calls[0]++ < 2) throw new IllegalStateException("admin-core busy");
            return rows(institute, asked);
        };
        LearnerRecipientList list = new LearnerRecipientList("inst", learners(ids(5)), flaky, NO_WAIT);
        assertThat(list.get(0).getEmail()).isEqualTo("u0@example.com");
        assertThat(calls[0]).isEqualTo(3);

        LearnerRecipientList.LearnerRows down = (institute, asked) -> {
            throw new IllegalStateException("admin-core down");
        };
        LearnerRecipientList failing = new LearnerRecipientList("inst", learners(ids(5)), down, NO_WAIT);
        assertThatThrownBy(() -> failing.get(0)).hasMessageContaining("admin-core down");
    }
}
