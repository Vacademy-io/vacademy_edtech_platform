package vacademy.io.assessment_service.features.assessment.service.aireport;

import org.mockito.invocation.InvocationOnMock;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.dao.QueryTimeoutException;
import org.springframework.jdbc.core.JdbcTemplate;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import static org.mockito.Mockito.mock;

/**
 * The stored report settings of one test, behind the {@link JdbcTemplate} of a real
 * {@link ReportProfileService}: whether its solutions are held, its own options, the profile it is
 * linked to, and the default profile of each institute. Like the database it refuses a text with a
 * zero byte; any one of its reads can be made to fail.
 */
public final class ReportSettingsRows {

    /** The reads of the settings, each known by a part of its statement. */
    public enum Read {
        HOLD("bound_end_time - bound_start_time"),
        OWN_OPTIONS("SELECT report_options::text FROM assessment "),
        LINK("FROM assessment_report_profile_link"),
        DEFAULT_PROFILE("AND is_institute_default AND status"),
        PROFILE_VERSION("SELECT updated_at FROM assessment_report_profile"),
        PROFILE("config_json");

        private final String part;

        Read(String part) {
            this.part = part;
        }

        private static Read of(String sql) {
            for (Read read : values()) {
                if (sql.contains(read.part)) {
                    return read;
                }
            }
            throw new IllegalStateException("not a read of the report settings: " + sql);
        }
    }

    public final JdbcTemplate jdbc = mock(JdbcTemplate.class, this::answer);

    public boolean held;
    /** assessment.report_options; null = none. */
    public String ownOptions;
    /** The profile the test is linked to; null = no link. */
    public String linked;
    /** Set to make this read fail. */
    public Read fails;
    /** Profile id to its institute and its config. */
    private final Map<String, String[]> profiles = new LinkedHashMap<>();
    private final Map<String, String> defaults = new LinkedHashMap<>();
    private final List<Read> reads = new ArrayList<>();

    /** An active profile of this institute; its config is stored as it is given. */
    public ReportSettingsRows profile(String id, String institute, String config, boolean instituteDefault) {
        profiles.put(id, new String[] {institute, config});
        if (instituteDefault) {
            defaults.put(institute, id);
        }
        return this;
    }

    /** The default profile of this institute, or null. */
    public String defaultOf(String institute) {
        return defaults.get(institute);
    }

    /** The reads so far, in their order; they are then forgotten. */
    public List<Read> takeReads() {
        List<Read> taken = List.copyOf(reads);
        reads.clear();
        return taken;
    }

    private Object answer(InvocationOnMock call) {
        if (!"queryForList".equals(call.getMethod().getName())) {
            throw new IllegalStateException("not used for the report settings: " + call.getMethod().getName());
        }
        Read read = Read.of(call.getArgument(0));
        reads.add(read);
        List<Object> given = new ArrayList<>();
        for (Object argument : List.of(call.getRawArguments()).subList(1, call.getRawArguments().length)) {
            given.addAll(argument instanceof Object[] many ? List.of(many) : argument instanceof Class ? List.of() : List.of(argument));
        }
        if (given.stream().anyMatch(value -> value instanceof String text && text.indexOf('\0') >= 0)) {
            throw new DataIntegrityViolationException("invalid byte sequence for encoding \"UTF8\": 0x00");
        }
        if (read == fails) {
            throw new QueryTimeoutException("timeout");
        }
        return switch (read) {
            case HOLD -> held ? List.of("as-1") : List.of();
            case OWN_OPTIONS -> ownOptions == null ? List.of() : List.of(ownOptions);
            case LINK -> linked == null ? List.of() : List.of(linked);
            case DEFAULT_PROFILE -> defaults.containsKey((String) given.get(0))
                    ? List.of(Map.of("id", defaults.get((String) given.get(0)))) : List.of();
            case PROFILE_VERSION -> of(given) == null ? List.of() : List.of(Map.of("updated_at", "v1"));
            case PROFILE -> of(given) == null ? List.of() : List.of(Map.of("id", given.get(0), "institute_id", given.get(1),
                    "name", "Reports", "config_json", of(given)[1], "is_institute_default", false, "updated_at", "v1"));
        };
    }

    /** The profile asked for by its id and institute, or null. */
    private String[] of(List<Object> given) {
        String[] profile = profiles.get((String) given.get(0));
        return profile != null && profile[0].equals(given.get(1)) ? profile : null;
    }
}
