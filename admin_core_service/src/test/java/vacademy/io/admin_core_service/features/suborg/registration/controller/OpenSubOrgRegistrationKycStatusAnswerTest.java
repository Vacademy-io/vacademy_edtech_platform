package vacademy.io.admin_core_service.features.suborg.registration.controller;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import vacademy.io.admin_core_service.core.security.OpenExtraFieldsAnswer;
import vacademy.io.admin_core_service.core.security.OpenExtraFieldsReaders;
import vacademy.io.admin_core_service.features.enroll_invite.repository.EnrollInviteRepository;
import vacademy.io.admin_core_service.features.suborg.registration.dto.SubOrgRegistrationFlowDTOs.RegistrationStatusResponseDTO;
import vacademy.io.admin_core_service.features.suborg.registration.entity.SubOrgRegistration;
import vacademy.io.admin_core_service.features.suborg.registration.repository.SubOrgRegistrationRepository;
import vacademy.io.admin_core_service.features.suborg.registration.service.CashfreeSecureIdClient;
import vacademy.io.admin_core_service.features.suborg.registration.service.SubOrgRegistrationKycService;
import vacademy.io.admin_core_service.features.suborg.registration.service.SubOrgRegistrationService;
import vacademy.io.common.exceptions.VacademyException;

import java.util.Arrays;
import java.util.List;
import java.util.Map;
import java.util.Optional;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * What the identity check status of a registration answers, for each value of
 * {@code open.extra-fields.answer}.
 */
class OpenSubOrgRegistrationKycStatusAnswerTest {

    private static final ObjectMapper JSON = new ObjectMapper();

    private static final String REGISTRATION = "reg-1";

    /** The documents of a completed check, as they are stored on the registration. */
    private static final String DOCUMENTS = "{"
            + "\"AADHAAR\":{\"name\":\"Alex Sample\",\"dob\":\"01-02-1990\",\"uid\":\"xxxxxxxx1234\"},"
            + "\"PAN\":{\"pan\":\"ABCDE1234F\",\"name_pan_card\":\"ALEX Q SAMPLE\"}}";
    /** The same check for documents that never carried a date of birth or a name on the second one. */
    private static final String DOCUMENTS_WITHOUT_THE_TWO = "{"
            + "\"AADHAAR\":{\"name\":\"Alex Sample\",\"uid\":\"xxxxxxxx1234\"},"
            + "\"PAN\":{\"pan\":\"ABCDE1234F\"}}";
    /** Documents that carried those two entries and nothing else. */
    private static final String DOCUMENTS_WITH_ONLY_THE_TWO = "{"
            + "\"AADHAAR\":{\"dob\":\"01-02-1990\"},"
            + "\"PAN\":{\"name_pan_card\":\"ALEX Q SAMPLE\"}}";
    /** Documents that carried nothing the summary shows. */
    private static final String DOCUMENTS_WITH_NOTHING = "{\"AADHAAR\":{},\"PAN\":{}}";

    private static final String FULL = "{\"registration_id\":\"reg-1\",\"kyc_status\":\"VERIFIED\",\"summary\":{"
            + "\"name\":\"Alex Sample\",\"dob\":\"01-02-1990\",\"masked_aadhaar\":\"xxxxxxxx1234\","
            + "\"pan_number\":\"ABCDE1234F\",\"pan_name\":\"ALEX Q SAMPLE\"}}";
    private static final String MINIMAL = "{\"registration_id\":\"reg-1\",\"kyc_status\":\"VERIFIED\",\"summary\":{"
            + "\"name\":\"Alex Sample\",\"masked_aadhaar\":\"xxxxxxxx1234\",\"pan_number\":\"ABCDE1234F\"}}";
    private static final String NO_SUMMARY =
            "{\"registration_id\":\"reg-1\",\"kyc_status\":\"VERIFIED\",\"summary\":null}";

    /** The switch the route is given; a test sets its value. */
    private final OpenExtraFieldsAnswer extraFields = new OpenExtraFieldsAnswer();

    private SubOrgRegistrationRepository registrations;
    private CashfreeSecureIdClient checks;
    private SubOrgRegistrationService registrationService;
    /** The service the route calls; it is the same code with either value. */
    private SubOrgRegistrationKycService kycService;
    private OpenSubOrgRegistrationController controller;

    @BeforeEach
    void setUp() {
        registrations = mock(SubOrgRegistrationRepository.class);
        checks = mock(CashfreeSecureIdClient.class);
        registrationService = mock(SubOrgRegistrationService.class);
        kycService = new SubOrgRegistrationKycService(registrations, mock(EnrollInviteRepository.class),
                checks, new ObjectMapper());
        controller = OpenExtraFieldsReaders.built(OpenSubOrgRegistrationController.class, extraFields,
                registrationService, kycService);
    }

    /** A registration whose identity check is completed, with these stored documents. */
    private void completedCheck(String documentsJson) {
        SubOrgRegistration registration = new SubOrgRegistration();
        registration.setId(REGISTRATION);
        registration.setKycStatus("VERIFIED");
        registration.setKycVerificationId("sor_1");
        registration.setKycDocumentsJson(documentsJson);
        when(registrations.findById(REGISTRATION)).thenReturn(Optional.of(registration));
    }

    private void value(String value) {
        OpenExtraFieldsReaders.set(extraFields, value);
    }

    /** The answer of the route as it is written out, with the switch on {@code value}. */
    private String answer(String value) throws Exception {
        value(value);
        return JSON.writeValueAsString(controller.kycStatus(REGISTRATION).getBody());
    }

    /** The answer as the service builds it. */
    private String builtByTheService() throws Exception {
        return JSON.writeValueAsString(kycService.getKycStatus(REGISTRATION));
    }

    private static JsonNode json(String text) throws Exception {
        return JSON.readTree(text);
    }

    @Test
    @DisplayName("with no value set, a completed check is answered as the service builds it")
    void answerIsUnchangedWithNoValueSet() throws Exception {
        completedCheck(DOCUMENTS);

        String answer = JSON.writeValueAsString(controller.kycStatus(REGISTRATION).getBody());

        assertEquals(builtByTheService(), answer);
        assertEquals(json(FULL), json(answer));

        // The same for a controller that is built with nothing handed to it but its services.
        OpenSubOrgRegistrationController direct =
                new OpenSubOrgRegistrationController(registrationService, kycService);
        assertEquals(builtByTheService(), JSON.writeValueAsString(direct.kycStatus(REGISTRATION).getBody()));
    }

    @Test
    @DisplayName("full: a completed check is answered with every summary entry, as the service builds it")
    void fullAnswer() throws Exception {
        completedCheck(DOCUMENTS);

        String answer = answer("full");

        assertEquals(builtByTheService(), answer);
        assertEquals(json(FULL), json(answer));
        assertEquals("01-02-1990", json(answer).get("summary").get("dob").asText());
        assertEquals("ALEX Q SAMPLE", json(answer).get("summary").get("pan_name").asText());
    }

    @Test
    @DisplayName("minimal: the summary keeps name, masked_aadhaar and pan_number; dob and pan_name are not in it")
    void minimalAnswer() throws Exception {
        completedCheck(DOCUMENTS);
        // The same registration carries both entries when the value is full.
        assertTrue(json(answer("full")).get("summary").has("dob"));
        assertTrue(json(answer("full")).get("summary").has("pan_name"));

        String answer = answer("minimal");

        assertEquals(json(MINIMAL), json(answer));
        JsonNode summary = json(answer).get("summary");
        assertFalse(summary.has("dob"));
        assertFalse(summary.has("pan_name"));
        assertFalse(answer.contains("01-02-1990"), answer);
        assertFalse(answer.contains("ALEX Q SAMPLE"), answer);
        // What the page prints is the same.
        JsonNode full = json(answer("full")).get("summary");
        for (String printed : List.of("name", "masked_aadhaar", "pan_number")) {
            assertEquals(full.get(printed), summary.get(printed), printed);
        }
    }

    @Test
    @DisplayName("minimal: the answer is, character for character, the one a check without those two entries gets")
    void minimalLooksLikeACheckThatNeverReturnedTheTwoEntries() throws Exception {
        completedCheck(DOCUMENTS);
        String minimal = answer("minimal");

        completedCheck(DOCUMENTS_WITHOUT_THE_TWO);
        String neverReturned = builtByTheService();

        assertEquals(neverReturned, minimal);
        // For that check the two values of the switch answer the same.
        assertEquals(neverReturned, answer("full"));
        assertEquals(neverReturned, answer("minimal"));
    }

    @Test
    @DisplayName("minimal: a summary that held only those two entries is answered as no summary")
    void summaryWithOnlyTheTwoEntries() throws Exception {
        completedCheck(DOCUMENTS_WITH_ONLY_THE_TWO);
        JsonNode full = json(answer("full"));
        assertEquals(builtByTheService(), answer("full"));
        assertEquals(Map.of("dob", "01-02-1990", "pan_name", "ALEX Q SAMPLE"),
                JSON.convertValue(full.get("summary"), Map.class));

        String minimal = answer("minimal");

        assertEquals(json(NO_SUMMARY), json(minimal));
        assertTrue(json(minimal).has("summary"));
        assertTrue(json(minimal).get("summary").isNull());
        // The same as for documents that carried nothing the summary shows.
        completedCheck(DOCUMENTS_WITH_NOTHING);
        assertEquals(builtByTheService(), minimal);
    }

    @Test
    @DisplayName("a check that is not completed has no summary and is answered the same with either value")
    void checkThatIsNotCompleted() throws Exception {
        SubOrgRegistration notStarted = new SubOrgRegistration();
        notStarted.setId(REGISTRATION);
        when(registrations.findById(REGISTRATION)).thenReturn(Optional.of(notStarted));
        String expected = "{\"registration_id\":\"reg-1\",\"kyc_status\":\"NOT_STARTED\",\"summary\":null}";
        assertEquals(json(expected), json(answer("full")));
        assertEquals(builtByTheService(), answer("full"));
        assertEquals(builtByTheService(), answer("minimal"));

        SubOrgRegistration pending = new SubOrgRegistration();
        pending.setId(REGISTRATION);
        pending.setKycStatus("PENDING");
        pending.setKycVerificationId("sor_1");
        when(registrations.findById(REGISTRATION)).thenReturn(Optional.of(pending));
        when(checks.getStatus("sor_1")).thenReturn(Map.<String, Object>of("status", "PENDING"));
        expected = "{\"registration_id\":\"reg-1\",\"kyc_status\":\"PENDING\",\"summary\":null}";
        assertEquals(json(expected), json(answer("full")));
        assertEquals(builtByTheService(), answer("full"));
        assertEquals(builtByTheService(), answer("minimal"));
    }

    /** The body of the answer to the request the registration page sends. */
    private String answerToThePage(String value) throws Exception {
        value(value);
        return MockMvcBuilders.standaloneSetup(controller).build()
                .perform(get("/admin-core-service/open/v1/sub-org-registration/kyc/status")
                        .param("registrationId", REGISTRATION))
                .andExpect(status().isOk())
                .andReturn().getResponse().getContentAsString();
    }

    @Test
    @DisplayName("the request the registration page sends, with no login, gets the same two answers")
    void requestOfTheRegistrationPage() throws Exception {
        completedCheck(DOCUMENTS);

        assertEquals(json(FULL), json(answerToThePage("full")));

        String minimal = answerToThePage("minimal");
        assertEquals(json(MINIMAL), json(minimal));
        assertFalse(minimal.contains("dob"), minimal);
        assertFalse(minimal.contains("pan_name"), minimal);
    }

    @Test
    @DisplayName("only the value minimal changes the answer; any other value is read as full")
    void otherValuesAreReadAsFull() throws Exception {
        completedCheck(DOCUMENTS);
        String full = builtByTheService();

        for (String value : Arrays.asList(null, "", " ", "FULL", "min", "log", "enforce", "true")) {
            assertEquals(full, answer(value), "value: " + value);
        }
        for (String value : List.of("minimal", "MINIMAL", " minimal ")) {
            assertEquals(json(MINIMAL), json(answer(value)), "value: " + value);
        }
    }

    @Test
    @DisplayName("a registration that does not exist is refused the same way with either value")
    void registrationThatDoesNotExist() {
        when(registrations.findById("no-such")).thenReturn(Optional.empty());

        for (String value : List.of("full", "minimal")) {
            value(value);
            VacademyException refused =
                    assertThrows(VacademyException.class, () -> controller.kycStatus("no-such"));
            assertEquals("Registration not found: no-such", refused.getMessage(), value);
        }
    }

    @Test
    @DisplayName("the registration status route of the same page is answered the same with either value")
    void registrationStatusRouteIsNotTouched() throws Exception {
        RegistrationStatusResponseDTO stored = RegistrationStatusResponseDTO.builder()
                .registrationId(REGISTRATION)
                .status("COMPLETED")
                .orgName("Sample Centre")
                .adminEmail("alex.sample@example.com")
                .build();
        when(registrationService.getRegistrationStatus(REGISTRATION)).thenReturn(stored);
        String expected = JSON.writeValueAsString(stored);

        value("full");
        assertEquals(expected, JSON.writeValueAsString(controller.status(REGISTRATION).getBody()));
        value("minimal");
        assertEquals(expected, JSON.writeValueAsString(controller.status(REGISTRATION).getBody()));
        assertTrue(expected.contains("alex.sample@example.com"));
    }
}
