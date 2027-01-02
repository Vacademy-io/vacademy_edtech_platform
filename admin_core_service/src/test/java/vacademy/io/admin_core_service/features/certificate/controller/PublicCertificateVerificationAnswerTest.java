package vacademy.io.admin_core_service.features.certificate.controller;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.http.ResponseEntity;
import org.springframework.mock.web.MockHttpServletResponse;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import vacademy.io.admin_core_service.core.security.OpenExtraFieldsAnswer;
import vacademy.io.admin_core_service.core.security.OpenExtraFieldsReaders;
import vacademy.io.admin_core_service.features.auth_service.service.AuthService;
import vacademy.io.admin_core_service.features.certificate.dto.CertificateVerificationDto;
import vacademy.io.admin_core_service.features.certificate.entity.IssuedCertificate;
import vacademy.io.admin_core_service.features.certificate.repository.IssuedCertificateRepository;
import vacademy.io.admin_core_service.features.certificate.service.CertificateVerificationService;
import vacademy.io.admin_core_service.features.institute.repository.InstituteRepository;
import vacademy.io.common.auth.dto.UserDTO;
import vacademy.io.common.institute.entity.Institute;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.Date;
import java.util.List;
import java.util.Optional;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;

/**
 * What the two certificate verification answers and the verification document carry, for each
 * value of {@code open.extra-fields.answer}.
 */
class PublicCertificateVerificationAnswerTest {

    private static final ObjectMapper JSON = new ObjectMapper();

    private static final String NUMBER = "EDU2026001";
    private static final String TOKEN = "Ab3xY9kLmN0pQrStUvWxYz";
    private static final String SHORT_CODE = "K7M2P9QX";

    /** The learner's record on the answers, which the verification page does not read. */
    private static final List<String> NOT_READ =
            List.of("learner_username", "learner_first_name", "learner_last_name", "learner_email");

    private static final String DOCUMENT = "<p>{{STUDENT_NAME}}|{{USERNAME}}|{{FIRST_NAME}}|"
            + "{{LAST_NAME}}|{{EMAIL}}|{{COURSE_NAME}}</p>";

    /** The switch the routes are given; a test sets its value. */
    private final OpenExtraFieldsAnswer extraFields = new OpenExtraFieldsAnswer();

    private InstituteRepository institutes;
    /** The service the routes call; it is the same code with either value. */
    private CertificateVerificationService service;
    private PublicCertificateVerificationController controller;

    @BeforeEach
    void setUp() {
        IssuedCertificateRepository certificates = mock(IssuedCertificateRepository.class);
        institutes = mock(InstituteRepository.class);
        AuthService authService = mock(AuthService.class);
        when(authService.getUsersFromAuthServiceByUserIds(any())).thenReturn(List.of(UserDTO.builder()
                .id("user-1")
                .fullName("Alex Quinn Sample")
                .username("2025/04/001")
                .email("alex.sample@example.com")
                .build()));
        IssuedCertificate certificate = IssuedCertificate.builder()
                .id(NUMBER)
                .certificateId(NUMBER)
                .instituteId("inst-1")
                .userId("user-1")
                .courseName("Sample Course")
                .issuedAt(new Date(1767607200000L))
                .completionPercentage(100)
                .verificationToken(TOKEN)
                .shortCode(SHORT_CODE)
                .build();
        when(certificates.findByCertificateIdAndVerificationToken(anyString(), anyString()))
                .thenReturn(Optional.empty());
        when(certificates.findByCertificateIdAndShortCode(anyString(), anyString())).thenReturn(Optional.empty());
        when(certificates.findByShortCode(anyString())).thenReturn(Optional.empty());
        when(certificates.findByCertificateIdAndVerificationToken(NUMBER, TOKEN)).thenReturn(Optional.of(certificate));
        when(certificates.findByCertificateIdAndShortCode(NUMBER, SHORT_CODE)).thenReturn(Optional.of(certificate));
        when(certificates.findByShortCode(SHORT_CODE)).thenReturn(Optional.of(certificate));

        service = new CertificateVerificationService(certificates, institutes, authService);
        controller = OpenExtraFieldsReaders.built(PublicCertificateVerificationController.class, extraFields,
                service);

        settings("\"verificationShowFullDetails\":true");
    }

    /** The institute's certificate settings. */
    private void settings(String certificateConfigJson) {
        Institute institute = new Institute();
        institute.setInstituteName("Sample Institute");
        institute.setSetting("{\"setting\":{\"CERTIFICATE_SETTING\":{\"data\":{\"data\":[{"
                + "\"key\":\"COURSE_COMPLETION\"," + certificateConfigJson + "}]}}}}");
        when(institutes.findById("inst-1")).thenReturn(Optional.of(institute));
    }

    private void value(String value) {
        OpenExtraFieldsReaders.set(extraFields, value);
    }

    /** The answer to a scanned link as the route writes it out, with the switch on {@code value}. */
    private String verified(String value) throws Exception {
        value(value);
        ResponseEntity<CertificateVerificationDto> answer = controller.verify(NUMBER, TOKEN, null);
        assertEquals(200, answer.getStatusCode().value());
        return JSON.writeValueAsString(answer.getBody());
    }

    /** The answer to a scanned or typed text as the route writes it out, with the switch on {@code value}. */
    private String verifiedFromText(String value, String text) throws Exception {
        value(value);
        ResponseEntity<CertificateVerificationDto> answer = controller.verifyScanned(text);
        assertEquals(200, answer.getStatusCode().value());
        return JSON.writeValueAsString(answer.getBody());
    }

    /** The answer as the service builds it. */
    private String builtByTheService() throws Exception {
        return JSON.writeValueAsString(service.verify(NUMBER, TOKEN).orElseThrow());
    }

    private static JsonNode json(String text) throws Exception {
        return JSON.readTree(text);
    }

    /** {@code answer} with the learner's record empty, every other field as it is. */
    private static JsonNode withoutTheRecord(JsonNode answer) {
        ObjectNode copy = answer.deepCopy();
        NOT_READ.forEach(copy::putNull);
        return copy;
    }

    @Test
    @DisplayName("with no value set, an institute showing full details is answered as the service builds it")
    void answerIsUnchangedWithNoValueSet() throws Exception {
        assertEquals(builtByTheService(), JSON.writeValueAsString(controller.verify(NUMBER, TOKEN, null).getBody()));
        assertEquals(builtByTheService(),
                JSON.writeValueAsString(controller.verifyScanned(NUMBER + "*" + SHORT_CODE).getBody()));

        // The same for a controller that is built with nothing handed to it but its service.
        PublicCertificateVerificationController direct = new PublicCertificateVerificationController(service);
        assertEquals(builtByTheService(), JSON.writeValueAsString(direct.verify(NUMBER, TOKEN, null).getBody()));
        assertEquals(builtByTheService(),
                JSON.writeValueAsString(direct.verifyScanned(NUMBER + "*" + SHORT_CODE).getBody()));
    }

    @Test
    @DisplayName("full: an institute showing full details is answered with the learner's record, as the service builds it")
    void fullAnswer() throws Exception {
        String answer = verified("full");

        assertEquals(builtByTheService(), answer);
        JsonNode read = json(answer);
        assertTrue(read.get("valid").asBoolean());
        assertEquals("Alex Quinn Sample", read.get("learner_name").asText());
        assertEquals("2025/04/001", read.get("learner_username").asText());
        assertEquals("Alex", read.get("learner_first_name").asText());
        assertEquals("Sample", read.get("learner_last_name").asText());
        assertEquals("alex.sample@example.com", read.get("learner_email").asText());
        // The short code and a scanned text get the same answer.
        value("full");
        assertEquals(answer, JSON.writeValueAsString(controller.verify(NUMBER, null, SHORT_CODE).getBody()));
        assertEquals(answer, verifiedFromText("full", NUMBER + "*" + SHORT_CODE));
        assertEquals(answer, verifiedFromText("full", SHORT_CODE));
        assertEquals(answer, verifiedFromText("full", "https://learn.example.com/verify/" + NUMBER + "?t=" + TOKEN));
    }

    @Test
    @DisplayName("minimal: the answer keeps its keys, the learner's record is empty, the name and the rest are as with full")
    void minimalAnswer() throws Exception {
        JsonNode full = json(verified("full"));
        // The same certificate carries the record when the value is full.
        for (String field : NOT_READ) {
            assertFalse(full.get(field).isNull(), field);
        }

        String text = verified("minimal");
        JsonNode minimal = json(text);

        for (String field : NOT_READ) {
            assertTrue(minimal.has(field), field);
            assertTrue(minimal.get(field).isNull(), field);
        }
        assertEquals(withoutTheRecord(full), minimal);
        // The name is shown the way the institute set it.
        assertEquals("Alex Quinn Sample", minimal.get("learner_name").asText());
        assertEquals("Sample Course", minimal.get("course_name").asText());
        assertFalse(text.contains("2025/04/001"), text);
        assertFalse(text.contains("alex.sample@example.com"), text);
        // The short code and a scanned text get the same answer.
        value("minimal");
        assertEquals(text, JSON.writeValueAsString(controller.verify(NUMBER, null, SHORT_CODE).getBody()));
        assertEquals(text, verifiedFromText("minimal", NUMBER + "*" + SHORT_CODE));
        assertEquals(text, verifiedFromText("minimal", SHORT_CODE));
        assertEquals(text, verifiedFromText("minimal", "https://learn.example.com/verify/" + NUMBER + "?t=" + TOKEN));
    }

    @Test
    @DisplayName("minimal: the answer is, character for character, the one an institute showing the full name only gets")
    void minimalLooksLikeAnInstituteThatNeverTurnedFullDetailsOn() throws Exception {
        String minimal = verified("minimal");

        settings("\"verificationShowFullName\":true");

        assertEquals(builtByTheService(), minimal);
        // For that institute the two values of the switch answer the same.
        assertEquals(builtByTheService(), verified("full"));
        assertEquals(builtByTheService(), verified("minimal"));
    }

    @Test
    @DisplayName("an institute that masks the name is answered the same with either value")
    void instituteThatMasksTheName() throws Exception {
        settings("\"verificationMode\":\"PAGE\"");

        String answer = builtByTheService();

        assertEquals("A··· Q···· S·····", json(answer).get("learner_name").asText());
        for (String field : NOT_READ) {
            assertTrue(json(answer).get(field).isNull(), field);
        }
        assertEquals(answer, verified("full"));
        assertEquals(answer, verified("minimal"));
    }

    @Test
    @DisplayName("a certificate that cannot be verified is answered 404 with the same body, with either value")
    void certificateThatCannotBeVerified() throws Exception {
        String notValid = JSON.writeValueAsString(CertificateVerificationDto.builder().valid(false).build());

        for (String value : List.of("full", "minimal")) {
            value(value);
            ResponseEntity<CertificateVerificationDto> wrongToken = controller.verify(NUMBER, "wrong", null);
            assertEquals(404, wrongToken.getStatusCode().value(), value);
            assertEquals(notValid, JSON.writeValueAsString(wrongToken.getBody()), value);
            ResponseEntity<CertificateVerificationDto> numberAlone = controller.verifyScanned(NUMBER);
            assertEquals(404, numberAlone.getStatusCode().value(), value);
            assertEquals(notValid, JSON.writeValueAsString(numberAlone.getBody()), value);
        }
    }

    @Test
    @DisplayName("the verification document prints the learner's record with either value")
    void documentIsNotTouched() {
        settings("\"verificationMode\":\"DOCUMENT\",\"verificationDocumentHtml\":\"" + DOCUMENT + "\","
                + "\"verificationShowFullDetails\":true");
        String expected = "<p>Alex Quinn Sample|2025/04/001|Alex|Sample|alex.sample@example.com|Sample Course</p>";
        assertEquals(expected, service.renderVerificationDocument(NUMBER, TOKEN).orElseThrow());

        for (String value : List.of("full", "minimal")) {
            value(value);
            ResponseEntity<String> document = controller.verificationDocument(NUMBER, TOKEN, null);

            assertEquals(200, document.getStatusCode().value(), value);
            assertEquals(expected, document.getBody(), value);
            assertEquals("private, max-age=0, no-store", document.getHeaders().getFirst("Cache-Control"), value);
            assertEquals("nosniff", document.getHeaders().getFirst("X-Content-Type-Options"), value);
            assertTrue(document.getHeaders().getFirst("Content-Security-Policy").startsWith("default-src 'none'"),
                    value);
        }
    }

    /** The answer to a request of the verification page. */
    private MockHttpServletResponse answerToThePage(String value, String path, String param, String paramValue)
            throws Exception {
        value(value);
        MockMvc page = MockMvcBuilders.standaloneSetup(controller).build();
        return page.perform(get("/admin-core-service/open/v1/certificate" + path).param(param, paramValue))
                .andReturn().getResponse();
    }

    @Test
    @DisplayName("the requests the verification page sends, with no login, get the same two answers")
    void requestsOfTheVerificationPage() throws Exception {
        JsonNode built = json(builtByTheService());

        for (String[] request : List.of(
                new String[]{"/verify/" + NUMBER, "t", TOKEN},
                new String[]{"/verify/" + NUMBER, "c", SHORT_CODE},
                new String[]{"/verify", "q", NUMBER + "*" + SHORT_CODE})) {
            MockHttpServletResponse full = answerToThePage("full", request[0], request[1], request[2]);
            MockHttpServletResponse minimal = answerToThePage("minimal", request[0], request[1], request[2]);

            assertEquals(200, full.getStatus());
            assertEquals(200, minimal.getStatus());
            assertEquals(built, json(full.getContentAsString()));
            assertEquals(withoutTheRecord(built), json(minimal.getContentAsString()));
            assertTrue(full.getContentAsString().contains("\"learner_email\":\"alex.sample@example.com\""),
                    full.getContentAsString());
            assertTrue(minimal.getContentAsString().contains("\"learner_email\":null"), minimal.getContentAsString());
            assertFalse(minimal.getContentAsString().contains("alex.sample@example.com"), minimal.getContentAsString());
            assertEquals(full.getContentType(), minimal.getContentType());
            assertEquals(new ArrayList<>(full.getHeaderNames()), new ArrayList<>(minimal.getHeaderNames()));
        }

        MockHttpServletResponse fullRefused = answerToThePage("full", "/verify/" + NUMBER, "t", "wrong");
        MockHttpServletResponse minimalRefused = answerToThePage("minimal", "/verify/" + NUMBER, "t", "wrong");
        assertEquals(404, fullRefused.getStatus());
        assertEquals(404, minimalRefused.getStatus());
        assertEquals(fullRefused.getContentAsString(), minimalRefused.getContentAsString());
        assertFalse(json(fullRefused.getContentAsString()).get("valid").asBoolean());
    }

    @Test
    @DisplayName("only the value minimal changes the answer; any other value is read as full")
    void otherValuesAreReadAsFull() throws Exception {
        String full = builtByTheService();
        String minimal = verified("minimal");
        assertFalse(full.equals(minimal));

        for (String value : Arrays.asList(null, "", " ", "FULL", "min", "log", "enforce", "true")) {
            assertEquals(full, verified(value), "value: " + value);
        }
        for (String value : List.of("minimal", "MINIMAL", " minimal ")) {
            assertEquals(minimal, verified(value), "value: " + value);
        }
    }
}
