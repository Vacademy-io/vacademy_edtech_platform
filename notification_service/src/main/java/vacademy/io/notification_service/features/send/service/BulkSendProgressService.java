package vacademy.io.notification_service.features.send.service;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;
import vacademy.io.notification_service.features.send.dto.SendProgressDTO;
import vacademy.io.notification_service.features.send.repository.SendBatchRepository;
import vacademy.io.notification_service.features.send.repository.SendBatchRepository.ProgressRow;

import java.time.Duration;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.function.LongSupplier;

/**
 * Progress and time left for an institute's bulk email sends, as the admin sees them.
 *
 * <p>The estimate follows how {@link BulkEmailLanes} actually sends. An institute's speed is its own
 * limit, or an equal share of the platform budget when more institutes are sending than that budget
 * covers. The institute's unfinished sends split that speed equally, so a small send finishes first and
 * the rest then speed up. A send that has not started waits for one of its lane's slots to free up.
 */
@Service
public class BulkSendProgressService {

    static final List<String> UNFINISHED = List.of("QUEUED", "PROCESSING", BatchProcessorService.STATUS_WAITING);
    /** Unfinished and not paused: what is using the platform budget now. */
    static final List<String> SENDING_NOW = List.of("QUEUED", "PROCESSING");
    private static final int CHUNK = 25;
    private static final Duration LOOKBACK = Duration.ofDays(7);
    /** A finished send stays in the list this long, so the admin sees it complete. */
    private static final Duration SHOW_FINISHED_FOR = Duration.ofMinutes(30);

    private final SendBatchRepository repository;
    private final BulkEmailDailyBudget dailyBudget;
    private final double perInstitutePerMinute;
    private final double platformPerMinute;
    private final int slotsPerLane;

    public BulkSendProgressService(
            SendBatchRepository repository,
            BulkEmailDailyBudget dailyBudget,
            @Value("${notification.bulk-email.per-minute:500}") int perMinute,
            @Value("${notification.bulk-email.global-per-minute:2000}") int globalPerMinute,
            @Value("${notification.bulk-email.batches-per-source:3}") int batchesPerSource) {
        this.repository = repository;
        this.dailyBudget = dailyBudget;
        this.perInstitutePerMinute = Math.max(1, perMinute);
        this.platformPerMinute = Math.max(1, globalPerMinute);
        this.slotsPerLane = Math.max(1, batchesPerSource);
    }

    /** The institute's unfinished bulk sends, and those that finished in the last half hour; newest first. */
    public List<SendProgressDTO> recentSends(String instituteId) {
        LocalDateTime now = LocalDateTime.now();
        Platform platform = platform(now);
        Map<String, List<ProgressRow>> bySend = bySend(repository.findRecentEmailBatches(instituteId,
                BulkEmailLanes.BLAST_SOURCES, UNFINISHED, now.minus(LOOKBACK), now.minus(SHOW_FINISHED_FOR)));
        List<SendProgressDTO> sends = new ArrayList<>();
        bySend.forEach((sendId, parts) -> sends.add(summarise(sendId, parts, platform)));
        sends.sort(Comparator.comparing(SendProgressDTO::getCreatedAt,
                Comparator.nullsLast(Comparator.reverseOrder())));
        return sends;
    }

    /** One send of the institute, or null when it has no such send. */
    public SendProgressDTO send(String instituteId, String sendId) {
        List<ProgressRow> parts = repository.findSendParts(instituteId, sendId);
        if (parts.isEmpty()) {
            return null;
        }
        return summarise(sendKey(parts.get(0)), parts, platform(LocalDateTime.now()));
    }

    private Platform platform(LocalDateTime now) {
        return new Platform(repository.findUnfinishedEmailBatches(BulkEmailLanes.BLAST_SOURCES, SENDING_NOW,
                now.minus(LOOKBACK)), perInstitutePerMinute, platformPerMinute, slotsPerLane,
                () -> dailyBudget.timeUntilRoomFor(CHUNK).toSeconds());
    }

    static SendProgressDTO summarise(String sendId, List<? extends ProgressRow> parts, Platform platform) {
        int total = 0;
        int sent = 0;
        int failed = 0;
        boolean unfinished = false;
        boolean running = false;
        boolean waiting = false;
        boolean stopped = false;
        boolean errored = false;
        String message = null;
        LocalDateTime createdAt = null;
        LocalDateTime completedAt = null;
        for (ProgressRow part : parts) {
            total += part.getTotalRecipients();
            sent += part.getSentCount();
            failed += part.getFailedCount();
            String status = part.getStatus();
            unfinished |= UNFINISHED.contains(status);
            running |= "PROCESSING".equals(status);
            waiting |= BatchProcessorService.STATUS_WAITING.equals(status);
            stopped |= BatchProcessorService.STATUS_STOPPED.equals(status);
            errored |= "FAILED".equals(status);
            if (message == null && part.getErrorMessage() != null && !part.getErrorMessage().isBlank()) {
                message = part.getErrorMessage();
            }
            createdAt = earliest(createdAt, part.getCreatedAt());
            completedAt = latest(completedAt, part.getCompletedAt());
        }

        String status;
        if (unfinished) {
            status = running ? "SENDING" : waiting ? "PAUSED" : sent + failed > 0 ? "SENDING" : "QUEUED";
        } else if (stopped) {
            status = BatchProcessorService.STATUS_STOPPED;
        } else if (errored && sent == 0) {
            status = "FAILED";
        } else if (errored || failed > 0) {
            status = "PARTIAL";
        } else {
            status = "COMPLETED";
        }

        SendProgressDTO.SendProgressDTOBuilder dto = SendProgressDTO.builder()
                .sendId(sendId).source(parts.get(0).getSource()).status(status)
                .total(total).sent(sent).failed(failed).parts(parts.size())
                .message(message).createdAt(createdAt).completedAt(unfinished ? null : completedAt);
        if (unfinished) {
            String instituteId = parts.get(0).getInstituteId();
            Estimate estimate = platform.estimate(instituteId, sendId, parts.get(0).getSource(),
                    remaining(parts), "QUEUED".equals(status));
            long finishIn = estimate.finishInSeconds();
            if ("PAUSED".equals(status)) {
                long resumesIn = platform.resumesInSeconds();
                dto.resumesInSeconds(resumesIn);
                finishIn += resumesIn;
            }
            dto.startsInSeconds(estimate.startsInSeconds())
                    .finishInSeconds(finishIn)
                    .ratePerMinute(estimate.ratePerMinute())
                    .otherInstitutesSending(platform.otherInstitutes(instituteId))
                    .platformBusy(platform.busy());
        }
        return dto.build();
    }

    record Estimate(Long startsInSeconds, long finishInSeconds, int ratePerMinute) {
    }

    /** Every unfinished bulk batch on the platform, and the speeds that follow from it. */
    static final class Platform {
        private final List<ProgressRow> unfinished;
        private final double perInstitutePerMinute;
        private final double platformPerMinute;
        private final int slotsPerLane;
        private final int sendingInstitutes;
        private final LongSupplier resumesIn;
        private Long resumesInSeconds;

        Platform(List<ProgressRow> unfinished, double perInstitutePerMinute, double platformPerMinute,
                 int slotsPerLane, LongSupplier resumesIn) {
            this.unfinished = unfinished;
            this.perInstitutePerMinute = perInstitutePerMinute;
            this.platformPerMinute = platformPerMinute;
            this.slotsPerLane = slotsPerLane;
            this.resumesIn = resumesIn;
            this.sendingInstitutes = (int) unfinished.stream().map(ProgressRow::getInstituteId)
                    .filter(Objects::nonNull).distinct().count();
        }

        /** How long until paused blasts carry on; looked up once, and only when a send is paused. */
        long resumesInSeconds() {
            if (resumesInSeconds == null) {
                resumesInSeconds = Math.max(0, resumesIn.getAsLong());
            }
            return resumesInSeconds;
        }

        boolean busy() {
            return sendingInstitutes * perInstitutePerMinute > platformPerMinute;
        }

        int otherInstitutes(String instituteId) {
            boolean self = unfinished.stream().anyMatch(r -> Objects.equals(r.getInstituteId(), instituteId));
            return Math.max(0, sendingInstitutes - (self ? 1 : 0));
        }

        /** Emails a minute the institute gets: its own limit, or its equal share of the platform budget. */
        double instituteRate(String instituteId) {
            boolean self = unfinished.stream().anyMatch(r -> Objects.equals(r.getInstituteId(), instituteId));
            int institutes = Math.max(1, sendingInstitutes + (self ? 0 : 1));
            return Math.min(perInstitutePerMinute, platformPerMinute / institutes);
        }

        Estimate estimate(String instituteId, String sendId, String source, int ownRemaining, boolean queued) {
            double rate = instituteRate(instituteId);

            // The institute's unfinished sends share its speed equally; the smallest finishes first.
            Map<String, Integer> remainingBySend = new HashMap<>();
            for (ProgressRow row : unfinished) {
                if (Objects.equals(row.getInstituteId(), instituteId)) {
                    remainingBySend.merge(sendKey(row), remaining(row), Integer::sum);
                }
            }
            remainingBySend.put(sendId, ownRemaining);
            long finishSeconds = finishSeconds(new ArrayList<>(remainingBySend.values()), ownRemaining, rate);
            int share = (int) Math.max(1, Math.round(rate / remainingBySend.size()));

            Long startsIn = null;
            if (queued) {
                startsIn = startsInSeconds(instituteId, source, rate);
            }
            return new Estimate(startsIn, Math.max(finishSeconds, startsIn != null ? startsIn : 0), share);
        }

        /**
         * A queued send starts when one of its lane's slots is free. When all are taken, the first to
         * free up is the running part closest to done, moving at the institute's speed split over every
         * part it has running.
         */
        private long startsInSeconds(String instituteId, String source, double rate) {
            List<ProgressRow> runningInInstitute = unfinished.stream()
                    .filter(r -> Objects.equals(r.getInstituteId(), instituteId) && "PROCESSING".equals(r.getStatus()))
                    .toList();
            List<ProgressRow> runningInLane = runningInInstitute.stream()
                    .filter(r -> Objects.equals(r.getSource(), source)).toList();
            if (runningInLane.size() < slotsPerLane) {
                return 0;
            }
            int closest = runningInLane.stream().mapToInt(BulkSendProgressService::remaining).min().orElse(0);
            return Math.round(closest * (double) runningInInstitute.size() / rate * 60);
        }
    }

    /**
     * When the send with {@code own} emails left finishes, if every send's emails go out at an equal
     * share of {@code ratePerMinute}: while k sends are left each gets 1/k of it.
     */
    static long finishSeconds(List<Integer> remainingOfEverySend, int own, double ratePerMinute) {
        List<Integer> sorted = new ArrayList<>(remainingOfEverySend);
        sorted.sort(Integer::compare);
        double minutes = 0;
        int done = 0;
        for (int i = 0; i < sorted.size(); i++) {
            int left = sorted.get(i);
            minutes += (left - done) * (double) (sorted.size() - i) / ratePerMinute;
            done = left;
            if (left >= own) {
                break;
            }
        }
        return Math.round(minutes * 60);
    }

    private static Map<String, List<ProgressRow>> bySend(List<ProgressRow> rows) {
        Map<String, List<ProgressRow>> bySend = new LinkedHashMap<>();
        for (ProgressRow row : rows) {
            bySend.computeIfAbsent(sendKey(row), k -> new ArrayList<>()).add(row);
        }
        return bySend;
    }

    static String sendKey(ProgressRow row) {
        return row.getSourceId() != null && !row.getSourceId().isBlank() ? row.getSourceId() : row.getId();
    }

    private static int remaining(List<? extends ProgressRow> parts) {
        return parts.stream().filter(p -> UNFINISHED.contains(p.getStatus()))
                .mapToInt(BulkSendProgressService::remaining).sum();
    }

    private static int remaining(ProgressRow row) {
        return Math.max(0, row.getTotalRecipients() - row.getSentCount() - row.getFailedCount());
    }

    private static LocalDateTime earliest(LocalDateTime a, LocalDateTime b) {
        return a == null ? b : b == null || a.isBefore(b) ? a : b;
    }

    private static LocalDateTime latest(LocalDateTime a, LocalDateTime b) {
        return a == null ? b : b == null || a.isAfter(b) ? a : b;
    }
}
