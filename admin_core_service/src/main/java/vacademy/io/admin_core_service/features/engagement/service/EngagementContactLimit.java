package vacademy.io.admin_core_service.features.engagement.service;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;

/**
 * B5 / S1, set per engine: how many messages one person may get in the contact window before this engine
 * waits, and what counts. Read from the engine's channels JSON:
 * <ul>
 *   <li>{@code touchesPerWeek}: the limit (1 to 50); unset = the institute-wide default (4).</li>
 *   <li>{@code touchCount}: {@code ALL} (default) counts what every system sent them (engines, workflows,
 *   campaigns, AI calls), so a person in several systems is not flooded; {@code ENGINE} counts only this
 *   engine's own messages and calls (a test or demo engine).</li>
 *   <li>{@code firstTouchAlways}: true (default) sends a new lead's first message whatever other systems
 *   sent them: a new enquiry is never held. The limit applies from the second message.</li>
 * </ul>
 */
public record EngagementContactLimit(int perWeek, boolean engineOnly, boolean firstAlways) {

    public static final String PER_WEEK = "touchesPerWeek";
    public static final String COUNT = "touchCount";
    public static final String FIRST_ALWAYS = "firstTouchAlways";
    static final int MAX_PER_WEEK = 50;

    private static final ObjectMapper JSON = new ObjectMapper();

    public static EngagementContactLimit of(String channelsJson, int defaultPerWeek) {
        int perWeek = defaultPerWeek;
        boolean engineOnly = false;
        boolean firstAlways = true;
        if (channelsJson != null && !channelsJson.isBlank()) {
            try {
                JsonNode c = JSON.readTree(channelsJson);
                JsonNode n = c.path(PER_WEEK);
                if (n.canConvertToInt() && n.asInt() >= 1 && n.asInt() <= MAX_PER_WEEK) perWeek = n.asInt();
                else if (n.isTextual()) {
                    try {
                        int v = Integer.parseInt(n.asText().trim());
                        if (v >= 1 && v <= MAX_PER_WEEK) perWeek = v;
                    } catch (NumberFormatException ignored) {
                        // keep the default
                    }
                }
                engineOnly = "ENGINE".equalsIgnoreCase(c.path(COUNT).asText(""));
                if (c.path(FIRST_ALWAYS).isBoolean()) firstAlways = c.path(FIRST_ALWAYS).asBoolean();
            } catch (Exception ignored) {
                // a garbled JSON keeps the safe defaults
            }
        }
        return new EngagementContactLimit(Math.max(perWeek, 1), engineOnly, firstAlways);
    }

    /**
     * The floor of the cross-engine backstop cap for this engine: its own weekly limit, or 0 (no backstop) when
     * it counts only its own messages.
     */
    public static int backstopFloor(String channelsJson, int defaultPerWeek) {
        EngagementContactLimit limit = of(channelsJson, defaultPerWeek);
        return limit.engineOnly() ? 0 : limit.perWeek();
    }
}
