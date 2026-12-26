package vacademy.io.notification_service.features.combot.service;

import jakarta.annotation.PostConstruct;
import jakarta.annotation.PreDestroy;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Component;
import org.springframework.util.StringUtils;
import org.springframework.web.server.ResponseStatusException;
import vacademy.io.notification_service.features.combot.entity.ChannelToInstituteMapping;
import vacademy.io.notification_service.features.combot.repository.ChannelToInstituteMappingRepository;

import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.concurrent.Executor;
import java.util.concurrent.SynchronousQueue;
import java.util.concurrent.ThreadPoolExecutor;
import java.util.concurrent.TimeUnit;
import java.util.function.Function;
import java.util.function.Supplier;

/**
 * {@code filter-inactive-users} and {@code filter-users-by-messages} of {@code /v1/combot} read the message
 * history of the sender channel named in the body. A caller that asks for one institute names it in the
 * query parameter {@code instituteId}; the channel is then one of that institute's channels
 * ({@code channel_to_institute_mapping}, read by its key).
 *
 * <p>{@code message-filters.own-channel.mode} (env MESSAGE_FILTERS_OWN_CHANNEL_MODE), read at startup:
 * {@code off} looks at nothing. {@code log} (default) answers every request and writes
 * {@code MESSAGE_FILTER_OTHER_CHANNEL instituteId=... route=... mode=log} for a channel that is not one
 * of the institute's, or that no institute has. {@code enforce} writes the same line with
 * {@code mode=enforce} and answers 403. Any other value means log. Without the parameter nothing is
 * looked at, and neither is a body without a channel: the filters answer it with an empty list.
 *
 * <p>{@code filter-adjacent-sequence} names no channel in its body and reads the messages of every channel.
 * With the parameter, {@code enforce} answers it from the messages stored for that institute
 * ({@code notification_log.institute_id}) and refuses nothing. {@code log} answers it from all messages, and
 * writes the line when those stored for the institute would name other people. A message that came in, or
 * went out through {@code /v1/combot}, is stored with the institute its business channel belonged to at that
 * moment; the inbox and the chatbot flows store the institute they send for. One that is stored without an
 * institute counts for none.
 *
 * <p>{@code enforce} reads on the thread of the request, before the filter answers. {@code log} reads nothing
 * there: once the filter has answered, the channel, or the messages stored for the institute, are read on a
 * thread of this component, so the request waits neither for the reading nor for its database connection.
 * That thread reads for one request at a time and keeps none waiting.
 *
 * <p>When the channel, or the messages stored for the institute, cannot be read,
 * {@code MESSAGE_FILTER_LOOKUP_FAILED instituteId=... route=... error=... mode=...} is written, {@code error}
 * being the class name of the failure: {@code log} answers the request, {@code enforce} fails it. In log mode
 * the line is also written for a request that comes while the thread reads for another one
 * ({@code error=RejectedExecutionException}); nothing is read for it. Reading the messages stored for an
 * institute is given up after 10 seconds: {@code log} writes the line, and {@code enforce} fails the request
 * then, although a workflow would wait 30 seconds for the answer.
 */
@Slf4j
@Component
public class MessageFilterChannelGuard {

    static final String OFF = "off";
    static final String LOG = "log";
    static final String ENFORCE = "enforce";

    static final String REFUSAL = "Access denied: this sender channel is not one of the institute's channels";

    private final ChannelToInstituteMappingRepository channels;
    private final String mode;

    /**
     * The thread log mode reads on. It starts with a request that has something to read, ends after a minute
     * without one, and takes one request at a time: a second one is turned away, not kept.
     */
    private final ThreadPoolExecutor ownThread = new ThreadPoolExecutor(0, 1, 1, TimeUnit.MINUTES,
            new SynchronousQueue<>(), reading -> {
                Thread thread = new Thread(reading, "message-filter-own-channel");
                thread.setDaemon(true);
                return thread;
            });
    /** Where log mode reads. */
    Executor afterTheAnswer = ownThread;

    public MessageFilterChannelGuard(ChannelToInstituteMappingRepository channels,
                                     @Value("${message-filters.own-channel.mode:log}") String mode) {
        this.channels = channels;
        String value = mode == null ? "" : mode.trim().toLowerCase(Locale.ROOT);
        this.mode = OFF.equals(value) || ENFORCE.equals(value) ? value : LOG;
    }

    @PostConstruct
    void logSetting() {
        log.info("Message filters asked for one institute: message-filters.own-channel.mode={}.", mode);
    }

    /** With the application, the thread of log mode ends. A request answered after that is turned away by it. */
    @PreDestroy
    void close() {
        ownThread.shutdownNow();
    }

    /**
     * For a filter whose body names the sender channel: the people it answers with.
     *
     * @param answer what the filter says. Enforce mode asks it only for a channel of the institute; log mode
     *               reads the channel when it has answered or failed
     * @throws ResponseStatusException (403) in enforce mode, for a channel that is not the institute's
     */
    public List<String> peopleOfChannel(String route, String instituteId, String channelId,
                                        Supplier<List<String>> answer) {
        if (OFF.equals(mode) || !StringUtils.hasText(instituteId) || !StringUtils.hasText(channelId)) {
            return answer.get();
        }
        if (ENFORCE.equals(mode)) {
            lookAtChannel(route, instituteId, channelId);
            return answer.get();
        }
        try {
            return answer.get();
        } finally {
            readAfterTheAnswer(route, instituteId, () -> lookAtChannel(route, instituteId, channelId));
        }
    }

    /** Reads the channel and writes the line for one that is not the institute's; enforce mode throws for it. */
    private void lookAtChannel(String route, String instituteId, String channelId) {
        boolean itsOwn;
        try {
            itsOwn = channels.findById(channelId).map(ChannelToInstituteMapping::getInstituteId)
                    .filter(instituteId.trim()::equals).isPresent();
        } catch (RuntimeException e) {
            writeLookupFailed(route, instituteId, e);
            if (ENFORCE.equals(mode)) {
                throw e;
            }
            return;
        }
        if (itsOwn) {
            return;
        }
        writeOtherChannel(route, instituteId);
        if (ENFORCE.equals(mode)) {
            throw new ResponseStatusException(HttpStatus.FORBIDDEN, REFUSAL);
        }
    }

    /**
     * For the filter whose body names no channel: the people it answers with.
     *
     * @param all what the messages of every channel say
     * @param own what the messages stored for the institute it is given say
     */
    public List<String> peopleOf(String route, String instituteId, Supplier<List<String>> all,
                                 Function<String, List<String>> own) {
        if (OFF.equals(mode) || !StringUtils.hasText(instituteId)) {
            return all.get();
        }
        if (ENFORCE.equals(mode)) {
            return own.apply(instituteId.trim());
        }
        List<String> answer = all.get();
        readAfterTheAnswer(route, instituteId, () -> compare(route, instituteId, answer, own));
        return answer;
    }

    /** Writes the line when the messages stored for the institute name other people than {@code answer}. */
    private void compare(String route, String instituteId, List<String> answer, Function<String, List<String>> own) {
        try {
            if (!new HashSet<>(answer).equals(new HashSet<>(own.apply(instituteId.trim())))) {
                writeOtherChannel(route, instituteId);
            }
        } catch (RuntimeException e) {
            writeLookupFailed(route, instituteId, e);
        }
    }

    /** Hands what log mode reads for a request to its thread. When the thread does not take it, nothing is read. */
    private void readAfterTheAnswer(String route, String instituteId, Runnable reading) {
        try {
            afterTheAnswer.execute(reading);
        } catch (RuntimeException e) {
            writeLookupFailed(route, instituteId, e);
        }
    }

    private void writeOtherChannel(String route, String instituteId) {
        log.warn("MESSAGE_FILTER_OTHER_CHANNEL instituteId={} route={} mode={}", logId(instituteId.trim()), route, mode);
    }

    private void writeLookupFailed(String route, String instituteId, Exception failure) {
        log.warn("MESSAGE_FILTER_LOOKUP_FAILED instituteId={} route={} error={} mode={}", logId(instituteId.trim()),
                route, failure.getClass().getSimpleName(), mode);
    }

    /** An id as the lines write it: letters, digits, {@code _} and {@code -}, else {@code invalid}. */
    private static String logId(String id) {
        return id.matches("[A-Za-z0-9_-]{1,64}") ? id : "invalid";
    }
}
