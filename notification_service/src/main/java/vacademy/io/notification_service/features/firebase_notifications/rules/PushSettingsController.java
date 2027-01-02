package vacademy.io.notification_service.features.firebase_notifications.rules;

import com.fasterxml.jackson.annotation.JsonProperty;
import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import lombok.RequiredArgsConstructor;
import org.springframework.http.HttpStatus;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.server.ResponseStatusException;
import vacademy.io.common.auth.model.CustomUserDetails;
import vacademy.io.notification_service.features.chat.security.ChatIdentity;
import vacademy.io.notification_service.features.firebase_notifications.service.MultiTenantFirebaseManager;
import vacademy.io.notification_service.features.firebase_notifications.service.PushNotificationService;

import java.time.DateTimeException;
import java.time.Instant;
import java.time.LocalTime;
import java.time.ZoneId;
import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/** Settings -> Push notifications. Only an admin of the institute reads or changes it. */
@RestController
@RequestMapping("/notification-service/v1/push-settings")
@RequiredArgsConstructor
public class PushSettingsController {

    public record UseCase(String key, String audience, String group, boolean on,
                          @JsonProperty("default_on") boolean defaultOn,
                          @JsonProperty("ignores_quiet_hours") boolean ignoresQuietHours) {
    }

    public record Settings(
            /* false = never saved: pushes go out without rules and the values here are our suggestion */
            boolean saved,
            /* whether this institute has a push key at all */
            boolean ready,
            boolean enabled,
            @JsonProperty("quiet_enabled") boolean quietEnabled,
            @JsonProperty("quiet_start") String quietStart,
            @JsonProperty("quiet_end") String quietEnd,
            String timezone,
            @JsonProperty("use_cases") List<UseCase> useCases) {
    }

    public record SaveRequest(
            Boolean enabled,
            @JsonProperty("quiet_enabled") Boolean quietEnabled,
            @JsonProperty("quiet_start") String quietStart,
            @JsonProperty("quiet_end") String quietEnd,
            String timezone,
            Map<String, Boolean> switches) {
    }

    private final PushRules rules;
    private final MultiTenantFirebaseManager firebase;
    private final PushNotificationService push;
    private final ObjectMapper objectMapper;

    @GetMapping("/institute/{instituteId}")
    public Settings get(@AuthenticationPrincipal CustomUserDetails user,
                        @RequestHeader(value = "clientId", required = false) String clientId,
                        @PathVariable String instituteId) {
        requireAdmin(user, clientId, instituteId);
        return rules.find(instituteId).map(s -> view(s, true)).orElseGet(() -> view(fresh(instituteId), false));
    }

    @PostMapping("/institute/{instituteId}")
    public Settings save(@AuthenticationPrincipal CustomUserDetails user,
                         @RequestHeader(value = "clientId", required = false) String clientId,
                         @PathVariable String instituteId,
                         @RequestBody SaveRequest request) {
        requireAdmin(user, clientId, instituteId);
        PushInstituteSettings s = rules.find(instituteId).orElseGet(() -> fresh(instituteId));
        if (request.enabled() != null) {
            s.setEnabled(request.enabled());
        }
        if (request.quietEnabled() != null) {
            s.setQuietEnabled(request.quietEnabled());
        }
        if (request.quietStart() != null) {
            s.setQuietStart(time(request.quietStart()));
        }
        if (request.quietEnd() != null) {
            s.setQuietEnd(time(request.quietEnd()));
        }
        if (s.isQuietEnabled() && s.getQuietStart().equals(s.getQuietEnd())) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "QUIET_HOURS_EMPTY");
        }
        if (request.timezone() != null) {
            s.setTimezone(zone(request.timezone()));
        }
        // Every switch is written, so a later change of our defaults never changes a saved institute.
        Map<String, Boolean> switches = new LinkedHashMap<>();
        for (PushUseCase u : PushUseCase.values()) {
            switches.put(u.name(), rules.isOn(s, u));
        }
        if (request.switches() != null) {
            request.switches().forEach((key, on) -> {
                if (PushUseCase.byName(key) == null || on == null) {
                    throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "UNKNOWN_PUSH");
                }
                switches.put(key, on);
            });
        }
        try {
            s.setSwitches(objectMapper.writeValueAsString(switches));
        } catch (JsonProcessingException e) {
            throw new IllegalStateException(e);
        }
        s.setUpdatedBy(user.getUserId());
        s.setUpdatedAt(Instant.now());
        return view(rules.save(s), true);
    }

    /** Whether turning notifications on makes sense here; any member may ask (the bell menu does). */
    @GetMapping("/institute/{instituteId}/ready")
    public Map<String, Boolean> ready(@AuthenticationPrincipal CustomUserDetails user,
                                      @RequestHeader(value = "clientId", required = false) String clientId,
                                      @PathVariable String instituteId) {
        requireMember(user, clientId, instituteId);
        return Map.of("ready", firebase.getMessagingForInstitute(instituteId).isPresent());
    }

    /** A test push to the caller's own devices, whatever the switches say. Answers what happened to it. */
    @PostMapping("/institute/{instituteId}/test")
    public Map<String, String> test(@AuthenticationPrincipal CustomUserDetails user,
                                    @RequestHeader(value = "clientId", required = false) String clientId,
                                    @PathVariable String instituteId) {
        ChatIdentity id = requireMember(user, clientId, instituteId);
        PushOutcome outcome = push.sendNow(instituteId, id.userId(), "Notifications are working",
                "This is a test. You will get updates on this device.", Map.of("type", "test"));
        return Map.of("outcome", outcome.name());
    }

    private Settings view(PushInstituteSettings s, boolean saved) {
        return new Settings(saved, firebase.getMessagingForInstitute(s.getInstituteId()).isPresent(), s.isEnabled(),
                s.isQuietEnabled(), s.getQuietStart(), s.getQuietEnd(), s.getTimezone(),
                Arrays.stream(PushUseCase.values()).map(u -> new UseCase(u.name(), u.audience.name(), u.group,
                        rules.isOn(s, u), u.defaultOn, u.ignoresQuietHours)).toList());
    }

    private static PushInstituteSettings fresh(String instituteId) {
        PushInstituteSettings s = new PushInstituteSettings();
        s.setInstituteId(instituteId);
        return s;
    }

    private static String time(String value) {
        try {
            return LocalTime.parse(value).withSecond(0).withNano(0).toString();
        } catch (DateTimeException e) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "BAD_TIME");
        }
    }

    private static String zone(String value) {
        try {
            return ZoneId.of(value).getId();
        } catch (DateTimeException e) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "BAD_TIMEZONE");
        }
    }

    private static ChatIdentity requireMember(CustomUserDetails user, String clientId, String instituteId) {
        ChatIdentity id = ChatIdentity.from(user, clientId);
        if (!instituteId.equals(id.instituteId())) {
            throw new ResponseStatusException(HttpStatus.FORBIDDEN, "INSTITUTE_MISMATCH");
        }
        return id;
    }

    private static void requireAdmin(CustomUserDetails user, String clientId, String instituteId) {
        if (!requireMember(user, clientId, instituteId).isAdmin()) {
            throw new ResponseStatusException(HttpStatus.FORBIDDEN, "ADMIN_REQUIRED");
        }
    }
}
