package vacademy.io.notification_service.features.firebase_notifications.rules;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;

import java.time.DateTimeException;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalTime;
import java.time.ZoneId;
import java.time.ZonedDateTime;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Whether a push may go out now, later or not at all. Every push passes here
 * (PushNotificationService). An institute that never saved Settings -> Push notifications has no
 * rules: its pushes go out as they always did.
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class PushRules {

    /** Exactly one meaning: {@code off}, or wait until {@code holdUntil}, or (both empty) send now. */
    public record Decision(boolean off, Instant holdUntil) {
        static final Decision SEND = new Decision(false, null);
        static final Decision OFF = new Decision(true, null);
    }

    private record Cached(Optional<PushInstituteSettings> settings, Instant readAt) {
    }

    /** A bulk send asks once per person; a change reaches other servers within this time. */
    private static final Duration CACHE = Duration.ofSeconds(30);

    private final PushInstituteSettingsRepository repository;
    private final ObjectMapper objectMapper;
    private final Map<String, Cached> cache = new ConcurrentHashMap<>();

    public Decision decide(String instituteId, PushUseCase useCase, Instant now) {
        PushInstituteSettings s = settings(instituteId, now).orElse(null);
        if (s == null) {
            return Decision.SEND;
        }
        if (!s.isEnabled() || (useCase != null && !isOn(s, useCase))) {
            return Decision.OFF;
        }
        Instant until = useCase != null && useCase.ignoresQuietHours ? null : quietUntil(s, now);
        if (until == null && useCase != null && useCase.groupMinutes > 0) {
            until = now.plus(Duration.ofMinutes(useCase.groupMinutes));
        }
        return until == null ? Decision.SEND : new Decision(false, until);
    }

    /** Still allowed when its waiting time is over? Quiet hours and grouping are behind it. */
    public boolean isOff(String instituteId, PushUseCase useCase, Instant now) {
        return decide(instituteId, useCase, now).off();
    }

    public Optional<PushInstituteSettings> find(String instituteId) {
        return repository.findById(instituteId);
    }

    public PushInstituteSettings save(PushInstituteSettings s) {
        PushInstituteSettings saved = repository.save(s);
        cache.remove(s.getInstituteId());
        return saved;
    }

    public boolean isOn(PushInstituteSettings s, PushUseCase useCase) {
        return switches(s).getOrDefault(useCase.name(), useCase.defaultOn);
    }

    public Map<String, Boolean> switches(PushInstituteSettings s) {
        try {
            return objectMapper.readValue(s.getSwitches(), new TypeReference<LinkedHashMap<String, Boolean>>() {
            });
        } catch (JsonProcessingException | IllegalArgumentException e) {
            log.error("Unreadable push switches for institute {}: using the defaults", s.getInstituteId());
            return Map.of();
        }
    }

    private Optional<PushInstituteSettings> settings(String instituteId, Instant now) {
        if (instituteId == null || instituteId.isBlank()) {
            return Optional.empty();
        }
        Cached c = cache.get(instituteId);
        if (c == null || c.readAt().plus(CACHE).isBefore(now)) {
            c = new Cached(repository.findById(instituteId), now);
            cache.put(instituteId, c);
        }
        return c.settings();
    }

    /** When the quiet hours covering {@code now} end, or null outside them. */
    static Instant quietUntil(PushInstituteSettings s, Instant now) {
        if (!s.isQuietEnabled()) {
            return null;
        }
        try {
            LocalTime start = LocalTime.parse(s.getQuietStart());
            LocalTime end = LocalTime.parse(s.getQuietEnd());
            ZonedDateTime local = now.atZone(ZoneId.of(s.getTimezone()));
            LocalTime t = local.toLocalTime();
            boolean overnight = start.isAfter(end);
            boolean quiet = overnight ? !t.isBefore(start) || t.isBefore(end) : !t.isBefore(start) && t.isBefore(end);
            if (!quiet) {
                return null;
            }
            ZonedDateTime until = local.toLocalDate().atTime(end).atZone(local.getZone());
            return (until.isAfter(local) ? until : until.plusDays(1)).toInstant();
        } catch (DateTimeException e) {
            log.error("Bad quiet hours for institute {}: {}", s.getInstituteId(), e.getMessage());
            return null;
        }
    }
}
