package vacademy.io.auth_service.feature.admin_core_service.service;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import lombok.RequiredArgsConstructor;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.HttpMethod;
import org.springframework.http.ResponseEntity;
import org.springframework.stereotype.Component;
import org.springframework.web.util.UriUtils;
import vacademy.io.common.core.internal_api_wrapper.InternalClientUtils;

import java.nio.charset.StandardCharsets;
import java.util.HashMap;
import java.util.HashSet;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.function.LongSupplier;

/**
 * What an institute's Display Settings let its roles do with learners' logins, asked of admin-core
 * and kept for a minute. When admin-core does not answer, the last answer is used for at most ten
 * minutes; after that, or without one, nothing is allowed.
 */
@Component
@RequiredArgsConstructor
public class LearnerLoginGrantClient {

    private static final Logger log = LoggerFactory.getLogger(LearnerLoginGrantClient.class);
    private static final long KEPT_MS = 60_000L;
    private static final long ASK_AGAIN_MS = 10_000L;
    private static final long LAST_ANSWER_MS = 600_000L;
    private static final int MAX_INSTITUTES = 5_000;
    /** A request waits this long for an answer; the question goes on and its answer serves the next one. */
    private static final long WAIT_MS = 2_000L;

    /**
     * @param teacher the words of the Teacher card
     * @param roles   by role id, the words of every custom role with a card of its own
     */
    public record Grants(Set<String> teacher, Map<String, Set<String>> roles) {
        public static final Grants NONE = new Grants(Set.of(), Map.of());

        /** A role with a card of its own follows that card, every other one the Teacher card. */
        public boolean allow(String roleId, String word) {
            Set<String> own = roleId == null ? null : roles.get(roleId);
            return (own == null ? teacher : own).contains(word);
        }
    }

    private record Kept(Grants grants, long answeredAt, long askAgainAt) {
    }

    private final InternalClientUtils internalClientUtils;

    @Value("${spring.application.name}")
    private String applicationName;

    @Value("${admin.core.service.base_url}")
    private String adminCoreServiceBaseUrl;

    private final Map<String, Kept> kept = new ConcurrentHashMap<>();
    /** The questions on their way, one for an institute however many requests need it. */
    private final Map<String, CompletableFuture<Grants>> asked = new ConcurrentHashMap<>();
    private final ExecutorService asking = Executors.newFixedThreadPool(4, work -> {
        Thread thread = new Thread(work, "learner-login-grants");
        thread.setDaemon(true);
        return thread;
    });

    /** The time source; replaced in tests. */
    private LongSupplier clock = System::currentTimeMillis;

    public Grants of(String instituteId) {
        long now = clock.getAsLong();
        Kept last = kept.get(instituteId);
        if (last != null && now < last.askAgainAt()) {
            return last.grants();
        }
        if (kept.size() > MAX_INSTITUTES) {
            kept.clear();
        }
        try {
            return askOnce(instituteId).get(WAIT_MS, TimeUnit.MILLISECONDS);
        } catch (Exception e) {
            if (e instanceof InterruptedException) {
                Thread.currentThread().interrupt();
            }
            boolean usable = last != null && now - last.answeredAt() < LAST_ANSWER_MS;
            log.warn("LEARNER_LOGIN_GRANTS_UNREAD institute={} last_answer={} error={}", instituteId,
                    usable ? "used" : "none",
                    (e instanceof ExecutionException && e.getCause() != null ? e.getCause() : e).getClass().getSimpleName());
            Grants grants = usable ? last.grants() : Grants.NONE;
            // An answer that came in meanwhile stays.
            Kept noAnswer = new Kept(grants, usable ? last.answeredAt() : now - LAST_ANSWER_MS, now + ASK_AGAIN_MS);
            kept.compute(instituteId, (id, present) -> present == last || present == null ? noAnswer : present);
            return grants;
        }
    }

    private CompletableFuture<Grants> askOnce(String instituteId) {
        CompletableFuture<Grants> mine = new CompletableFuture<>();
        CompletableFuture<Grants> under = asked.putIfAbsent(instituteId, mine);
        if (under != null) {
            return under;
        }
        try {
            asking.execute(() -> {
                try {
                    Grants grants = ask(instituteId);
                    long now = clock.getAsLong();
                    kept.put(instituteId, new Kept(grants, now, now + KEPT_MS));
                    mine.complete(grants);
                } catch (Throwable e) {
                    mine.completeExceptionally(e);
                } finally {
                    asked.remove(instituteId, mine);
                }
            });
        } catch (RuntimeException e) {
            asked.remove(instituteId, mine);
            mine.completeExceptionally(e);
        }
        return mine;
    }

    private Grants ask(String instituteId) throws Exception {
        ResponseEntity<String> answer = internalClientUtils.makeHmacRequest(applicationName, HttpMethod.GET.name(),
                adminCoreServiceBaseUrl, "/admin-core-service/internal/learner-login-grants/v1/"
                        + UriUtils.encodePathSegment(instituteId, StandardCharsets.UTF_8), null);
        if (answer == null || answer.getBody() == null) {
            throw new IllegalStateException("no answer");
        }
        JsonNode body = new ObjectMapper().readTree(answer.getBody());
        if (!body.path("teacher").isArray() || !body.path("roles").isObject()) {
            throw new IllegalStateException("not the expected answer");
        }
        Map<String, Set<String>> roles = new HashMap<>();
        body.path("roles").fields().forEachRemaining(role -> roles.put(role.getKey(), words(role.getValue())));
        return new Grants(words(body.path("teacher")), roles);
    }

    private static Set<String> words(JsonNode list) {
        Set<String> words = new HashSet<>();
        list.forEach(word -> words.add(word.asText()));
        return words;
    }
}
