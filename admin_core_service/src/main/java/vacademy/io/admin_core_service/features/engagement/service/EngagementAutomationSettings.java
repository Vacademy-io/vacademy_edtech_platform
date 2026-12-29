package vacademy.io.admin_core_service.features.engagement.service;

import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.MissingNode;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.context.annotation.Lazy;
import org.springframework.stereotype.Service;
import vacademy.io.admin_core_service.features.auth_service.service.AuthService;
import vacademy.io.admin_core_service.features.engagement.entity.EngagementEngine;

import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;

/**
 * Per-engine switches for the automations that message people on their own (the engine's
 * "Automations" section, saved as channels.automations). Every one is OFF unless the engine turns it
 * on, and it only reaches the people the engine chose: the institute's admins and/or the engine's own
 * contacts (its "Team" list), plus the lead's counsellor where that is offered.
 *
 * <pre>
 * automations: {
 *   dailyEmail:    {on, hour (0..23, default 9), admins, contacts},
 *   alerts:        {on, kinds: [DECIDING, SENDING, AI_CALLS, WHATSAPP_FAILING, REPLY_WAITING], admins, contacts, counsellor},
 *   demoReminders: {on, notify: HOST | COUNSELLOR, escalateDays (default 3, 0 = never), escalateAdmins, escalateContacts},
 *   reassign:      {on},
 *   sweep:         {on}
 * }
 * </pre>
 */
@Service
@Slf4j
public class EngagementAutomationSettings {

    public static final String DAILY_EMAIL = "dailyEmail";
    public static final String ALERTS = "alerts";
    public static final String DEMO_REMINDERS = "demoReminders";
    public static final String REASSIGN = "reassign";
    public static final String SWEEP = "sweep";

    private static final ObjectMapper JSON = new ObjectMapper();

    @Autowired @Lazy private AuthService authService;

    /** The engine's setting for this automation, or a missing node. */
    public static JsonNode setting(EngagementEngine engine, String key) {
        if (engine == null || engine.getChannels() == null) return MissingNode.getInstance();
        try {
            return JSON.readTree(engine.getChannels()).path("automations").path(key);
        } catch (Exception e) {
            return MissingNode.getInstance();
        }
    }

    /** Whether the engine switched this automation on. Off when unset or unreadable. */
    public static boolean on(EngagementEngine engine, String key) {
        return setting(engine, key).path("on").asBoolean(false);
    }

    /** For alerts: whether this kind of alert is ticked (all kinds when none is listed). */
    public static boolean alertKindOn(EngagementEngine engine, String kind) {
        JsonNode s = setting(engine, ALERTS);
        if (!s.path("on").asBoolean(false)) return false;
        JsonNode kinds = s.path("kinds");
        if (!kinds.isArray() || kinds.isEmpty()) return true;
        for (JsonNode k : kinds) if (kind.equalsIgnoreCase(k.asText())) return true;
        return false;
    }

    /** The engine's own contacts (its Team list). */
    public static List<String> engineContacts(EngagementEngine engine) {
        try {
            return JSON.readValue(engine.getNotifyUserIds() == null ? "[]" : engine.getNotifyUserIds(),
                    new TypeReference<List<String>>() {});
        } catch (Exception e) {
            return List.of();
        }
    }

    /**
     * The people this engine chose for an automation: admins when {adminsField} is true, its contacts when
     * {contactsField} is true. Empty when it chose nobody: then nothing is sent.
     */
    public List<String> recipients(EngagementEngine engine, String key, String adminsField, String contactsField) {
        JsonNode s = setting(engine, key);
        Set<String> out = new LinkedHashSet<>();
        if (s.path(contactsField).asBoolean(false)) out.addAll(engineContacts(engine));
        if (s.path(adminsField).asBoolean(false)) {
            try {
                out.addAll(authService.getActiveUserIdsByRoles(engine.getInstituteId(), List.of("ADMIN")));
            } catch (Exception e) {
                log.warn("Automation {} of engine {}: admins not read: {}", key, engine.getId(), e.getMessage());
            }
        }
        out.removeIf(id -> id == null || id.isBlank());
        return new ArrayList<>(out);
    }

    public List<String> recipients(EngagementEngine engine, String key) {
        return recipients(engine, key, "admins", "contacts");
    }

    /** Engines of this list that switched the automation on. */
    public static List<EngagementEngine> withOn(List<EngagementEngine> engines, String key) {
        List<EngagementEngine> out = new ArrayList<>();
        for (EngagementEngine e : engines) {
            if (e == null || "ARCHIVED".equals(e.getStatus()) || e.isSystemManaged()) continue;
            if (on(e, key)) out.add(e);
        }
        return out;
    }
}
