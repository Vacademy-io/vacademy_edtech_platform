package vacademy.io.auth_service.feature.auth.service;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;
import org.springframework.http.ResponseEntity;
import org.springframework.http.converter.json.Jackson2ObjectMapperBuilder;
import org.springframework.test.util.ReflectionTestUtils;
import vacademy.io.auth_service.feature.admin_core_service.service.InstitutePolicyService;
import vacademy.io.auth_service.feature.auth.manager.LearnerAuthManager;
import vacademy.io.auth_service.feature.institute.InstituteInfoDTO;
import vacademy.io.auth_service.feature.institute.InstituteInternalService;
import vacademy.io.auth_service.feature.notification.constants.NotificationConstant;
import vacademy.io.auth_service.feature.notification.service.NotificationService;
import vacademy.io.auth_service.feature.user.service.InstitutePeople;
import vacademy.io.auth_service.feature.user.service.UserOperationService;
import vacademy.io.common.auth.entity.Role;
import vacademy.io.common.auth.entity.User;
import vacademy.io.common.auth.entity.UserRole;
import vacademy.io.common.auth.repository.UserRepository;
import vacademy.io.common.core.internal_api_wrapper.InternalClientUtils;
import vacademy.io.common.institute.OriginInstituteResolver;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyCollection;
import static org.mockito.ArgumentMatchers.anyList;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/** The services that mail a person's login, and what each of them asks notification-service to send. */
final class LoginMailSenders {

    static final String INSTITUTE = "inst-1";
    static final String PASSWORD = "kestrel-42";
    /** Stands in the requests below for the text of the mail, which is in {@link #texts}. */
    private static final String TEXT = "(the text)";

    /** As the client that calls notification-service writes a request. */
    private static final ObjectMapper JSON = Jackson2ObjectMapperBuilder.json().build();

    /** The nine places, by what the person is told. */
    enum Mail {
        SIGNED_UP("Welcome to Example Institute", "auth-service"),
        FORGOTTEN_PASSWORD("Your Account Credentials for Accessing the App", "auth-service"),
        WELCOME("Welcome to Example Institute", "auth-service"),
        WELCOME_WITH_THE_SAME_LOGIN("Welcome to Example Institute", "auth-service"),
        ENROLLED("Course Enrollment - Example Institute", "LEARNER_ENROLL"),
        ENROLLED_WITH_THE_SAME_LOGIN("Course Enrollment - Example Institute", "LEARNER_ENROLL"),
        SHARED("Your login details - Example Institute", "USER_CREDENTIALS"),
        SENT_AGAIN("Your login details - Example Institute", "USER_CREDENTIALS"),
        CHANGED_PASSWORD("Your Updated Account Credentials for Accessing the App", "auth-service");

        private final String subject;
        private final String source;

        Mail(String subject, String source) {
            this.subject = subject;
            this.source = source;
        }

        /** The request for one person's mail; {@code marks} is what it says beside "confidential". */
        JsonNode request(String id, String marks) throws Exception {
            boolean filledInLater = this == SHARED;
            return JSON.readTree("""
                    {"instituteId":"inst-1","channel":"EMAIL","templateName":null,"languageCode":null,
                     "recipients":[{"phone":null,"email":"%s@example.com","userId":%s,"name":null,"variables":%s}],
                     "options":{"emailSubject":"%s","emailBody":"%s","emailType":"UTILITY_EMAIL","billingClass":"FREE",
                                "confidential":%s,"source":"%s","sourceId":%s,"fromEmail":null,"fromName":null}}"""
                    .formatted(id, filledInLater ? '"' + id + '"' : null,
                            filledInLater ? """
                                    {"greeting":"Dear Person One,","username":"%s","password":"kestrel-42",
                                     "login_url":"https://learn.example.com/login"}""".formatted(id) : null,
                            subject, TEXT, marks, source, filledInLater ? "\"caller-1\"" : null));
        }
    }

    final NotificationService notifications = new NotificationService();
    final AuthService accounts = new AuthService();
    /** The texts of the mails asked for, in order. */
    final List<String> texts = new ArrayList<>();

    private final List<JsonNode> requests = new ArrayList<>();
    private final UserRepository users = mock(UserRepository.class);
    private final LearnerAuthManager learners = new LearnerAuthManager();
    private final UserOperationService operations = new UserOperationService();
    private final PasswordResetManager resets;

    LoginMailSenders() {
        InternalClientUtils client = mock(InternalClientUtils.class);
        when(client.makeHmacRequest(any(), eq("POST"), any(), eq(NotificationConstant.UNIFIED_SEND), any()))
                .thenAnswer(call -> {
                    ObjectNode request = JSON.valueToTree(call.getArgument(4));
                    ObjectNode options = (ObjectNode) request.get("options");
                    texts.add(options.get("emailBody").asText());
                    options.put("emailBody", TEXT);
                    requests.add(request);
                    return ResponseEntity.ok("{\"accepted\":" + request.get("recipients").size() + "}");
                });
        set(notifications, "internalClientUtils", client);

        InstituteInfoDTO institute = new InstituteInfoDTO();
        institute.setInstituteName("Example Institute");
        institute.setLearnerPortalUrl("https://learn.example.com");
        institute.setAdminPortalUrl("https://admin.example.com");
        InstituteInternalService institutes = mock(InstituteInternalService.class);
        when(institutes.getInstituteByInstituteId(INSTITUTE)).thenReturn(institute);
        OriginInstituteResolver origin = mock(OriginInstituteResolver.class);
        when(origin.chooseInstituteIdFor(anyCollection())).thenReturn(INSTITUTE);
        InstitutePolicyService policies = mock(InstitutePolicyService.class);
        when(policies.fetchLmsLoginUrls(any(), any())).thenReturn(Map.of());

        resets = new PasswordResetManager(users, notifications, origin);
        set(resets, "instituteInternalService", institutes);
        for (Object sender : List.of(learners, accounts, operations)) {
            set(sender, "notificationService", notifications);
            set(sender, "instituteInternalService", institutes);
        }
        set(accounts, "accountAccessGuard", InstitutePeople.accessGuardOff());
        set(learners, "originInstituteResolver", origin);
        set(operations, "originInstituteResolver", origin);
        set(operations, "institutePolicyService", policies);
        set(operations, "userRepository", users);
    }

    private static void set(Object target, String field, Object value) {
        ReflectionTestUtils.setField(target, field, value);
    }

    static User person(String id, String roleName) {
        Role name = new Role();
        name.setName(roleName);
        UserRole role = new UserRole();
        role.setRole(name);
        role.setInstituteId(INSTITUTE);
        role.setStatus("ACTIVE");
        User user = new User();
        user.setId(id);
        user.setFullName("Person One");
        user.setUsername(id);
        user.setEmail(id + "@example.com");
        user.setPassword(PASSWORD);
        user.setRoles(Set.of(role));
        return user;
    }

    /** Has {@code mail} sent to these people; the requests it took. */
    List<JsonNode> send(Mail mail, User... people) {
        User person = people[0];
        when(users.findUserDetailsByIds(any())).thenReturn(List.of(people));
        when(users.findById(person.getId())).thenReturn(Optional.of(person));
        when(users.findMostRecentUserByEmailAndRoleStatusAndRoleNames(anyString(), anyList(), anyList()))
                .thenReturn(Optional.of(person));
        return requestsOf(() -> {
            switch (mail) {
                case SIGNED_UP -> learners.sendWelcomeMailToUser(person);
                case FORGOTTEN_PASSWORD -> resets.sendPasswordToUser(person.getEmail(), "LEARNER");
                case WELCOME -> accounts.sendWelcomeMailToUser(person, INSTITUTE, person.getRoles());
                case WELCOME_WITH_THE_SAME_LOGIN ->
                        accounts.sendKeepingCredentialsWelcomeMailToUser(person, INSTITUTE, person.getRoles());
                case ENROLLED -> accounts.sendLearnerEnrollmentNewUserEmail(person, INSTITUTE, person.getRoles());
                case ENROLLED_WITH_THE_SAME_LOGIN ->
                        accounts.sendLearnerEnrollmentExistingUserEmail(person, INSTITUTE, person.getRoles());
                case SHARED -> operations.shareUserPasswords(List.of(people).stream().map(User::getId).toList(), "caller-1");
                case SENT_AGAIN -> operations.resendLoginDetails(person.getId(), INSTITUTE, null);
                case CHANGED_PASSWORD -> operations.sendPasswordToUser(person);
            }
            // Each of them tells the password, or leaves its place to notification-service.
            String text = texts.get(0);
            assertTrue(text.contains(mail == Mail.SHARED ? "{{password}}" : PASSWORD), text);
        });
    }

    List<JsonNode> requestsOf(Runnable sending) {
        requests.clear();
        texts.clear();
        sending.run();
        return List.copyOf(requests);
    }
}
