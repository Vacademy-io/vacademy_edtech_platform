package vacademy.io.assessment_service.core.security;

import com.github.benmanes.caffeine.cache.Cache;
import com.github.benmanes.caffeine.cache.Caffeine;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;
import org.springframework.util.StringUtils;
import vacademy.io.common.core.internal_api_wrapper.HmacUtils;
import vacademy.io.common.tracing.RequestIds;

import java.io.IOException;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Duration;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;

/**
 * Calls to admin_core and auth-service for a request that can wait only so long. All calls of one
 * {@link Question} share one limit, from connecting to the last byte of the last answer, however
 * slowly an answer arrives; a call that reaches it is cancelled and its connection closed. (The
 * read timeout of {@code InternalClientUtils} starts anew with every piece of an answer.)
 */
@Component
public class TimeLimitedInternalClient {

    /** Why a question has no answer: a fixed word, {@code status_<http status>} or an exception class name. */
    public static final class NoAnswer extends RuntimeException {
        public NoAnswer(String reason) {
            super(reason);
        }
    }

    /** Made for the first call: a service that asks nothing has no client threads. */
    private static final class Http {
        private static final HttpClient CLIENT = HttpClient.newBuilder().version(HttpClient.Version.HTTP_1_1).build();
    }

    private final HmacUtils hmacUtils;
    private final String clientName;
    private final Cache<String, String> secrets = Caffeine.newBuilder().expireAfterWrite(Duration.ofSeconds(30)).build();

    public TimeLimitedInternalClient(HmacUtils hmacUtils,
                                     @Value("${spring.application.name:assessment_service}") String clientName) {
        this.hmacUtils = hmacUtils;
        this.clientName = clientName;
    }

    /**
     * The service's own secret for {@link #question}: from memory for 30 seconds, else from the
     * exam database, whose exceptions pass through. It is read before the limit of a question
     * begins, so that a wait for a database connection is never taken for a slow answer.
     */
    public String secret() {
        String known = secrets.getIfPresent(clientName);
        if (known == null) {
            known = hmacUtils.retrieveSecretKeyFromDatabase(clientName);
            if (known == null) {
                throw new NoAnswer("no_secret");
            }
            secrets.put(clientName, known);
        }
        return known;
    }

    public Question question(String secret, Duration limit) {
        return new Question(secret, System.nanoTime() + limit.toNanos());
    }

    public final class Question {

        private final String secret;
        private final long deadline;

        private Question(String secret, long deadline) {
            this.secret = secret;
            this.deadline = deadline;
        }

        /** The body of a 200 answer. Anything else is a {@link NoAnswer}. */
        public String get(String baseUrl, String route) {
            return call("GET", baseUrl + route, HttpRequest.BodyPublishers.noBody());
        }

        /** As {@link #get}, for a route that only reads: it is sent again when its connection breaks. */
        public String post(String baseUrl, String route, String json) {
            return call("POST", baseUrl + route, HttpRequest.BodyPublishers.ofString(json));
        }

        private String call(String method, String address, HttpRequest.BodyPublisher body) {
            HttpResponse<String> answer;
            try {
                HttpRequest.Builder request = HttpRequest.newBuilder(URI.create(address)).method(method, body)
                        .header("clientName", clientName).header("Signature", secret)
                        .header("Content-Type", "application/json");
                if (StringUtils.hasText(RequestIds.current())) {
                    request.header(RequestIds.HEADER, RequestIds.current());
                }
                answer = send(request.build(), true);
            } catch (TimeoutException e) {
                throw new NoAnswer("too_slow");
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                throw new NoAnswer("interrupted");
            } catch (ExecutionException e) {
                throw new NoAnswer(e.getCause().getClass().getSimpleName());
            } catch (RuntimeException e) {
                // The message can quote a header.
                throw new NoAnswer(e.getClass().getSimpleName());
            }
            if (answer.statusCode() == 401 || answer.statusCode() == 403) {
                secrets.invalidateAll();
            }
            if (answer.statusCode() != 200) {
                throw new NoAnswer("status_" + answer.statusCode());
            }
            return answer.body();
        }

        /** A kept connection can have been closed by the other side: then once more, within the same limit. */
        private HttpResponse<String> send(HttpRequest request, boolean onceMore)
                throws TimeoutException, InterruptedException, ExecutionException {
            CompletableFuture<HttpResponse<String>> answer =
                    Http.CLIENT.sendAsync(request, HttpResponse.BodyHandlers.ofString());
            try {
                return answer.get(deadline - System.nanoTime(), TimeUnit.NANOSECONDS);
            } catch (ExecutionException e) {
                if (onceMore && e.getCause() instanceof IOException) {
                    return send(request, false);
                }
                throw e;
            } finally {
                answer.cancel(true);
            }
        }
    }
}
