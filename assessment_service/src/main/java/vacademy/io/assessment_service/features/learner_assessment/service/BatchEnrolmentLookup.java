package vacademy.io.assessment_service.features.learner_assessment.service;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.github.benmanes.caffeine.cache.Cache;
import com.github.benmanes.caffeine.cache.Caffeine;
import com.github.benmanes.caffeine.cache.Ticker;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;
import org.springframework.util.StringUtils;
import vacademy.io.assessment_service.core.security.TimeLimitedInternalClient;
import vacademy.io.assessment_service.core.security.TimeLimitedInternalClient.NoAnswer;
import vacademy.io.assessment_service.features.learner_assessment.dto.UserEnrolmentRow;

import java.time.Duration;
import java.util.ArrayList;
import java.util.Collection;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.Semaphore;
import java.util.concurrent.TimeUnit;
import java.util.stream.Collectors;

/**
 * Asks admin_core which enrolment rows a learner has in the given batches. admin_core answers the
 * stored status of every row; active means ACTIVE, trimmed and in any letter case.
 *
 * <p>All calls of one lookup share one limit ({@code assessment.start-registration.lookup.limit-ms}),
 * and at most {@code lookup.max-concurrent} lookups are under way at once; one more waits
 * {@code lookup.place-wait-ms} for a place at most. A lookup without an answer is a
 * {@link NoAnswer}: {@code busy} (no place), {@code unreadable} (not a list of rows), or a reason
 * of {@link TimeLimitedInternalClient}. Exceptions of the exam database, which holds the service's
 * secret, pass through. No place is held while the secret is read.
 *
 * <p>An active enrolment is remembered for two minutes. Nothing else is, so a learner who was
 * enrolled a moment ago is asked about again. What is remembered is used from ten seconds on: a
 * second request sent close behind the first takes as long as the first did, and so does not catch
 * up with it while it stores the registration.
 */
@Component
public class BatchEnrolmentLookup {

    /** A batch as the test's batch registration stores it. */
    public record Batch(String instituteId, String batchId) {
    }

    private record Enrolment(String userId, Batch batch) {
    }

    static final String ROUTE = "/admin-core-service/internal/learner/v1/enrolments-of-user";
    /** admin_core answers at most this many batches in one call. */
    static final int BATCHES_PER_CALL = 200;

    static final Duration REMEMBERED_FOR = Duration.ofMinutes(2);
    static final Duration USED_AFTER = Duration.ofSeconds(10);

    private static final String ACTIVE = "ACTIVE";
    private static final ObjectMapper JSON = new ObjectMapper();

    private final TimeLimitedInternalClient client;
    private final String adminCoreBaseUrl;
    private final Duration limit;
    private final long placeWaitMs;
    private final Semaphore places;
    private final Ticker ticker;
    /** Active enrolments, with the time they were read. */
    private final Cache<Enrolment, Long> active;

    @Autowired
    public BatchEnrolmentLookup(TimeLimitedInternalClient client,
            @Value("${admin.core.service.baseurl:http://localhost:8072}") String adminCoreBaseUrl,
            @Value("${assessment.start-registration.lookup.limit-ms:2000}") long limitMs,
            @Value("${assessment.start-registration.lookup.max-concurrent:32}") int maxConcurrent,
            @Value("${assessment.start-registration.lookup.place-wait-ms:500}") long placeWaitMs) {
        this(client, adminCoreBaseUrl, limitMs, maxConcurrent, placeWaitMs, Ticker.systemTicker());
    }

    BatchEnrolmentLookup(TimeLimitedInternalClient client, String adminCoreBaseUrl, long limitMs, int maxConcurrent,
                         long placeWaitMs, Ticker ticker) {
        this.client = client;
        this.adminCoreBaseUrl = adminCoreBaseUrl;
        this.limit = Duration.ofMillis(limitMs);
        this.placeWaitMs = placeWaitMs;
        this.places = new Semaphore(maxConcurrent, true);
        this.ticker = ticker;
        this.active = Caffeine.newBuilder().maximumSize(20_000).expireAfterWrite(REMEMBERED_FOR).ticker(ticker).build();
    }

    static boolean isActive(List<String> statuses) {
        return statuses.stream().anyMatch(status -> status != null && ACTIVE.equalsIgnoreCase(status.trim()));
    }

    /** The stored statuses of the learner's rows in each of these batches; empty where there is no row. */
    public Map<Batch, List<String>> statuses(String userId, Collection<Batch> batches) {
        Map<Batch, List<String>> found = new LinkedHashMap<>();
        List<Batch> toAsk = new ArrayList<>();
        for (Batch batch : batches) {
            found.put(batch, new ArrayList<>());
            Long readAt = active.getIfPresent(new Enrolment(userId, batch));
            if (readAt != null && ticker.read() - readAt >= USED_AFTER.toNanos()) {
                found.get(batch).add(ACTIVE);
            } else if (StringUtils.hasText(userId) && StringUtils.hasText(batch.instituteId())
                    && StringUtils.hasText(batch.batchId())) {
                toAsk.add(batch);
            }
        }
        if (!toAsk.isEmpty()) {
            ask(userId, toAsk, found);
            toAsk.stream().filter(batch -> isActive(found.get(batch)))
                    .forEach(batch -> active.asMap().putIfAbsent(new Enrolment(userId, batch), ticker.read()));
        }
        return found;
    }

    private void ask(String userId, List<Batch> batches, Map<Batch, List<String>> found) {
        String secret = client.secret();
        takeAPlace();
        try {
            TimeLimitedInternalClient.Question question = client.question(secret, limit);
            batches.stream().collect(Collectors.groupingBy(Batch::instituteId)).forEach((instituteId, ofInstitute) -> {
                for (int from = 0; from < ofInstitute.size(); from += BATCHES_PER_CALL) {
                    List<Batch> part = ofInstitute.subList(from, Math.min(ofInstitute.size(), from + BATCHES_PER_CALL));
                    for (UserEnrolmentRow row : rows(question, userId, instituteId, part)) {
                        List<String> statuses = found.get(new Batch(instituteId, row.getPackageSessionId()));
                        if (statuses != null) {
                            statuses.add(row.getStatus());
                        }
                    }
                }
            });
        } finally {
            places.release();
        }
    }

    private void takeAPlace() {
        try {
            if (places.tryAcquire(placeWaitMs, TimeUnit.MILLISECONDS)) {
                return;
            }
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
        throw new NoAnswer("busy");
    }

    private List<UserEnrolmentRow> rows(TimeLimitedInternalClient.Question question, String userId,
                                        String instituteId, List<Batch> batches) {
        try {
            List<UserEnrolmentRow> rows = JSON.readValue(question.post(adminCoreBaseUrl, ROUTE,
                    JSON.writeValueAsString(Map.of("user_id", userId, "institute_id", instituteId,
                            "package_session_ids", batches.stream().map(Batch::batchId).toList()))),
                    new TypeReference<>() { });
            // A row without a batch id says nothing about any of them: such an answer is not usable.
            if (rows != null && rows.stream().allMatch(row -> row != null && StringUtils.hasText(row.getPackageSessionId()))) {
                return rows;
            }
        } catch (JsonProcessingException e) {
            // Not a list of rows.
        }
        throw new NoAnswer("unreadable");
    }
}
