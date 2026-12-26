package vacademy.io.admin_core_service.features.learner_study_library.util;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.SerializationFeature;
import com.fasterxml.jackson.databind.node.ArrayNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import org.springframework.context.annotation.AnnotationConfigApplicationContext;
import org.springframework.context.support.PropertySourcesPlaceholderConfigurer;
import org.springframework.core.env.MapPropertySource;
import org.springframework.core.env.MutablePropertySources;
import org.springframework.core.env.PropertiesPropertySource;
import org.springframework.core.env.StandardEnvironment;
import org.springframework.http.converter.json.Jackson2ObjectMapperBuilder;
import org.springframework.http.converter.json.MappingJackson2HttpMessageConverter;
import org.springframework.mock.web.MockHttpServletResponse;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.RequestBuilder;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import vacademy.io.admin_core_service.config.cache.ClientCacheResponseAdvice;
import vacademy.io.common.auth.dto.UserDTO;
import vacademy.io.common.core.exception.GlobalExceptionHandler;

import java.io.IOException;
import java.io.InputStream;
import java.io.UncheckedIOException;
import java.nio.charset.StandardCharsets;
import java.util.Arrays;
import java.util.Iterator;
import java.util.List;
import java.util.Map;
import java.util.Properties;
import java.util.Set;
import java.util.TreeMap;

/**
 * Test support for the open routes that answer with people. A small application context that is
 * wired the way the service is: the service's own application.properties, OPEN_PEOPLE_ANSWER set
 * or not set, the real {@link OpenPeopleAnswer} and the controllers under test as Spring beans.
 * Services are handed in ready-made, so that a test decides what stands behind them.
 */
public final class OpenPeopleDeployment implements AutoCloseable {

    /** Writes JSON with Spring Boot's defaults (dates as text), as the service does. */
    public static final ObjectMapper JSON = Jackson2ObjectMapperBuilder.json()
            .featuresToDisable(SerializationFeature.WRITE_DATES_AS_TIMESTAMPS,
                    SerializationFeature.WRITE_DURATIONS_AS_TIMESTAMPS)
            .build();

    /** The keys of a person that the open course pages show. */
    public static final Set<String> PROFILE = Set.of("id", "full_name", "profile_pic_file_id",
            "author_subtitle", "author_description", "role_label");

    /** Keys of a person that the JSON carries only when they hold a value. */
    private static final Set<String> WRITTEN_ONLY_WHEN_SET =
            Set.of("role_label", "username_explicit", "username_field_values");

    private final AnnotationConfigApplicationContext context = new AnnotationConfigApplicationContext();
    private int collaborators;

    private OpenPeopleDeployment(String openPeopleAnswer) {
        MutablePropertySources sources = context.getEnvironment().getPropertySources();
        // Only what a test sets counts, not the machine the test runs on.
        sources.remove(StandardEnvironment.SYSTEM_ENVIRONMENT_PROPERTY_SOURCE_NAME);
        sources.remove(StandardEnvironment.SYSTEM_PROPERTIES_PROPERTY_SOURCE_NAME);
        sources.addLast(new PropertiesPropertySource("application", applicationProperties()));
        if (openPeopleAnswer != null) {
            sources.addFirst(new MapPropertySource("deployment", Map.of("OPEN_PEOPLE_ANSWER", openPeopleAnswer)));
        }
        context.register(PropertySourcesPlaceholderConfigurer.class, OpenPeopleAnswer.class);
    }

    /** @param openPeopleAnswer the value of OPEN_PEOPLE_ANSWER; null when the deployment does not set it */
    public static OpenPeopleDeployment with(String openPeopleAnswer) {
        return new OpenPeopleDeployment(openPeopleAnswer);
    }

    /** A ready-made service or a mock that the controllers get injected. */
    public OpenPeopleDeployment collaborator(Object bean) {
        context.getBeanFactory().registerSingleton("collaborator" + collaborators++, bean);
        return this;
    }

    /**
     * Starts the context with these controllers and serves them, with the service's cache advice
     * and its answers for errors.
     */
    public MockMvc serve(Class<?>... controllers) {
        context.register(controllers);
        context.refresh();
        return MockMvcBuilders.standaloneSetup(Arrays.stream(controllers).map(context::getBean).toArray())
                .setControllerAdvice(new ClientCacheResponseAdvice(), new GlobalExceptionHandler())
                .setMessageConverters(new MappingJackson2HttpMessageConverter(JSON))
                .build();
    }

    /** One answer as a client receives it. */
    public record Answered(int status, Map<String, List<String>> headers, String body) {

        public JsonNode json() {
            return parse(body);
        }

        /** The values of one header, joined; null when the answer does not carry the header. */
        public String header(String name) {
            List<String> values = headers.get(name);
            return values == null ? null : String.join(", ", values);
        }
    }

    /** Sends one request and reads the answer. The length of the body is not kept as a header. */
    public static Answered send(MockMvc routes, RequestBuilder request) throws Exception {
        MockHttpServletResponse response = routes.perform(request).andReturn().getResponse();
        Map<String, List<String>> headers = new TreeMap<>(String.CASE_INSENSITIVE_ORDER);
        for (String name : response.getHeaderNames()) {
            if (!"Content-Length".equalsIgnoreCase(name)) {
                headers.put(name, response.getHeaders(name));
            }
        }
        return new Answered(response.getStatus(), headers, response.getContentAsString(StandardCharsets.UTF_8));
    }

    /** Starts the context without controllers. */
    public OpenPeopleDeployment start() {
        context.refresh();
        return this;
    }

    public <T> T bean(Class<T> type) {
        return context.getBean(type);
    }

    @Override
    public void close() {
        context.close();
    }

    /** The service's application.properties, as declared (placeholders not resolved). */
    public static Properties applicationProperties() {
        Properties declared = new Properties();
        try (InputStream in = OpenPeopleDeployment.class.getResourceAsStream("/application.properties")) {
            declared.load(in);
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
        return declared;
    }

    // ------------------------------------------------------------------ accounts

    /**
     * One account as auth-service sends it and as AuthService reads it: every profile column
     * filled, the password key present and empty. The login name, the e-mail address and the
     * phone number are derived from the id, so that a test can look for them in an answer.
     */
    public static UserDTO account(String id, String fullName) {
        ObjectNode sent = new ObjectMapper().createObjectNode();
        sent.put("id", id);
        sent.put("username", loginOf(id));
        sent.put("email", emailOf(id));
        sent.put("full_name", fullName);
        sent.put("address_line", "12 Lake Road, flat of " + id);
        sent.put("city", "city-of-" + id);
        sent.putNull("region");
        sent.put("pin_code", "411001");
        sent.put("mobile_number", phoneOf(id));
        sent.put("date_of_birth", "1988-04-12T00:00:00.000+00:00");
        sent.put("gender", "FEMALE");
        sent.putNull("password");
        sent.put("profile_pic_file_id", "picture-of-" + id);
        sent.putArray("roles").add("TEACHER").add("ADMIN");
        sent.put("last_login_time", "2026-12-01T09:30:00.000+00:00");
        sent.put("is_parent", false);
        sent.put("linked_parent_id", "parent-of-" + id);
        sent.put("preferred_locale", "hi");
        sent.put("author_subtitle", "subtitle of " + id);
        sent.put("author_description", "<p>about " + id + "</p>");
        sent.put("root_user", true);
        try {
            return new ObjectMapper().readValue(sent.toString(), UserDTO.class);
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }

    public static String loginOf(String id) {
        return id + ".login";
    }

    public static String emailOf(String id) {
        return id + "@example.com";
    }

    public static String phoneOf(String id) {
        return "919800" + String.format("%06d", Math.floorMod(id.hashCode(), 1_000_000));
    }

    /**
     * What of an account none of the reduced answers carries, as it stands in the JSON: login
     * name, e-mail address, phone number, address, date of birth, gender, roles, last login and
     * the linked account.
     */
    public static List<String> withheldTextOf(String id) {
        return List.of(loginOf(id), emailOf(id), phoneOf(id), "12 Lake Road, flat of " + id, "city-of-" + id,
                "411001", "1988-04-12", "FEMALE", "TEACHER", "ADMIN", "2026-12-01", "parent-of-" + id);
    }

    // ------------------------------------------------------------------ JSON

    /** The JSON of a value as a client reads it: written as text and read back. */
    public static JsonNode tree(Object value) {
        try {
            return parse(JSON.writeValueAsString(value));
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }

    public static JsonNode parse(String json) {
        try {
            return JSON.readTree(json);
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }

    /**
     * The rule for a reduced person, written on the JSON of the whole person: the keys in
     * {@code kept} keep their values, a blank name becomes {@code wordForNoName}, and
     * every other key reads as in an object in which it was never set: null, false for root_user,
     * and no key at all for the keys that are only written when they hold a value. No key is added.
     */
    public static ObjectNode reduced(JsonNode person, Set<String> kept, String wordForNoName) {
        ObjectNode expected = JSON.createObjectNode();
        Iterator<Map.Entry<String, JsonNode>> fields = person.fields();
        while (fields.hasNext()) {
            Map.Entry<String, JsonNode> field = fields.next();
            if (kept.contains(field.getKey())) {
                expected.set(field.getKey(), field.getValue());
            } else if (field.getKey().equals("root_user")) {
                expected.put(field.getKey(), false);
            } else if (!WRITTEN_ONLY_WHEN_SET.contains(field.getKey())) {
                expected.putNull(field.getKey());
            }
        }
        JsonNode name = expected.get("full_name");
        if (name == null || name.isNull() || name.asText().isBlank()) {
            expected.put("full_name", wordForNoName);
        }
        return expected;
    }

    /** {@link #reduced} for every person of a list; a missing person stays missing. */
    public static ArrayNode reducedList(JsonNode people, Set<String> kept, String wordForNoName) {
        ArrayNode expected = JSON.createArrayNode();
        people.forEach(person -> expected.add(person.isNull() ? person : reduced(person, kept, wordForNoName)));
        return expected;
    }
}
