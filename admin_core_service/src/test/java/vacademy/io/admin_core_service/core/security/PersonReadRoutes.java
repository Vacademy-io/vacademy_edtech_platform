package vacademy.io.admin_core_service.core.security;

import org.mockito.MockedStatic;
import org.mockito.Mockito;
import org.springframework.mock.web.MockHttpServletResponse;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;
import vacademy.io.admin_core_service.core.LogLines;
import vacademy.io.common.auth.util.SuperAdminAuthUtil;

import java.util.Arrays;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.stream.Stream;

import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mockStatic;

/**
 * Test support for routes that answer about one person and go through {@link ReadRule}: the classes
 * of a route, started as the service starts them once for each value of security.reads.mode, and a
 * request sent to them as a signed-in person's app sends it. The real rule and the real institute
 * check run; what auth_service says of a caller comes from the test, and everything else the classes
 * cannot start without is a mock ({@link Collaborators}).
 */
public final class PersonReadRoutes implements AutoCloseable {

    public static final List<String> MODES = List.of("off", "log", "enforce");
    /** The two modes in which the rule looks at the caller. */
    public static final List<String> CHECKING = List.of("log", "enforce");

    public record Answer(int status, String body) {
    }

    private final ValidatorWithRoleLookup validator;
    private final Collaborators collaborators;
    private final Class<?>[] started;
    private final LogLines log = LogLines.of(ReadRule.class);
    private final Map<String, RuleDeployment> services = new LinkedHashMap<>();
    private final Map<String, MockMvc> routes = new HashMap<>();

    /**
     * @param collaborators what the classes are wired with; the validator takes the place of its mock
     * @param started       the classes of the route; the rule itself is started with them
     */
    public PersonReadRoutes(ValidatorWithRoleLookup validator, Collaborators collaborators, Class<?>... started) {
        this.validator = validator;
        this.collaborators = collaborators.with(InstituteAccessValidator.class, validator)
                .without(ReadRule.class).without(started);
        this.started = started;
    }

    /** The service with this mode; {@code null} for a service where the switch is not set. */
    public RuleDeployment service(String mode) {
        return services.computeIfAbsent(String.valueOf(mode), key -> collaborators
                .giveTo(RuleDeployment.readingIn(mode))
                .start(Stream.concat(Stream.of(ReadRule.class), Arrays.stream(started)).toArray(Class<?>[]::new)));
    }

    /**
     * {@code request} as this caller's app sends it, to a service with this mode. What the rule writes
     * for it is in {@link #lines()}, and the mocks have seen nothing but this request.
     */
    public Answer send(String mode, SignedInCaller caller, Class<?> controller, MockHttpServletRequestBuilder request)
            throws Exception {
        validator.knows(caller);
        MockMvc service = routes.computeIfAbsent(mode + controller.getName(), key -> service(mode).routes(controller));
        log.clear();
        Mockito.clearInvocations(collaborators.mocks());
        MockHttpServletResponse response = service.perform(caller.send(request)).andReturn().getResponse();
        return new Answer(response.getStatus(), response.getContentAsString());
    }

    /** What the rule wrote for the last request, each line with its level. */
    public List<String> lines() {
        return log.all();
    }

    /** The line of the rule for this caller, without its level and its first word. */
    public static String line(String route, String reason, SignedInCaller caller, String mode) {
        return "route=" + route + " reason=" + reason + " user=" + caller.userId() + " institute="
                + (caller.selected() == null ? "-" : caller.selected()) + " mode=" + mode;
    }

    /** {@code WARN READ_WOULD_REFUSE ...} in log mode, {@code WARN READ_REFUSED ...} in enforce mode. */
    public static String refusal(String route, String reason, SignedInCaller caller, String mode) {
        return "WARN " + ("enforce".equals(mode) ? "READ_REFUSED " : "READ_WOULD_REFUSE ")
                + line(route, reason, caller, mode);
    }

    /** While open, this user id is on the list of platform super admins. */
    public static MockedStatic<SuperAdminAuthUtil> allowlist(String userId) {
        MockedStatic<SuperAdminAuthUtil> allowlist = mockStatic(SuperAdminAuthUtil.class);
        allowlist.when(() -> SuperAdminAuthUtil.isSuperAdminUserId(anyString()))
                .thenAnswer(call -> userId.equals(call.getArgument(0)));
        return allowlist;
    }

    @Override
    public void close() {
        services.values().forEach(RuleDeployment::close);
        log.close();
    }
}
