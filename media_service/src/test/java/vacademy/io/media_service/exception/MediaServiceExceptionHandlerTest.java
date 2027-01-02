package vacademy.io.media_service.exception;

import ch.qos.logback.classic.Level;
import ch.qos.logback.classic.Logger;
import ch.qos.logback.classic.spi.ILoggingEvent;
import ch.qos.logback.core.read.ListAppender;
import com.amazonaws.services.s3.model.AmazonS3Exception;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.slf4j.LoggerFactory;
import org.springframework.core.MethodParameter;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.test.util.ReflectionTestUtils;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.validation.BeanPropertyBindingResult;
import org.springframework.validation.FieldError;
import org.springframework.web.bind.MethodArgumentNotValidException;
import org.springframework.web.bind.MissingServletRequestParameterException;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.multipart.MaxUploadSizeExceededException;
import vacademy.io.common.exceptions.DatabaseException;
import vacademy.io.common.exceptions.VacademyException;
import vacademy.io.media_service.dto.ApiErrorResponse;
import vacademy.io.media_service.exceptions.FileDownloadException;

import java.sql.SQLException;
import java.util.List;

import static org.hamcrest.Matchers.containsString;
import static org.hamcrest.Matchers.not;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * Error answers of the file service. A message the platform wrote for the user reaches the caller;
 * text from the database, the storage client or the framework stays in the log with the request
 * path, and the caller gets a plain message. Status codes and field names are the same either way.
 */
class MediaServiceExceptionHandlerTest {

    private static final String PATH = "/media-service/get-details/ids";
    private static final String PLAIN = "Something went wrong. Please try again.";
    private static final String UNEXPECTED = "An unexpected error occurred. Please try again later.";

    /** Names a table and a column. */
    private static final String DATABASE_TEXT = "JDBC exception executing SQL [select fm1_0.id,fm1_0.file_key"
            + " from file_metadata fm1_0 where fm1_0.id=?] [ERROR: column fm1_0.file_key does not exist]";
    /** Names a class. */
    private static final String CLASS_TEXT = "Cannot invoke \"String.length()\" because the return value of"
            + " \"vacademy.io.media_service.dto.QuestionDTO.getText()\" is null";
    /** Names a storage key. */
    private static final String STORAGE_TEXT = "https://example-bucket.s3.ap-south-1.amazonaws.com"
            + "/PPT_TO_PDF/inst-1/9f1c-deck.pptx?X-Amz-Signature=abc";

    private final MediaServiceExceptionHandler handler = new MediaServiceExceptionHandler();
    private final MockHttpServletRequest request = new MockHttpServletRequest("GET", PATH);
    private final ObjectMapper json = new ObjectMapper().findAndRegisterModules();
    private final Logger logger = (Logger) LoggerFactory.getLogger(MediaServiceExceptionHandler.class);
    private final ListAppender<ILoggingEvent> logs = new ListAppender<>();

    @BeforeEach
    void capture() {
        logs.start();
        logger.addAppender(logs);
    }

    @AfterEach
    void release() {
        logger.detachAppender(logs);
    }

    @Test
    void aMessageWrittenForTheUserReachesTheCaller() {
        ResponseEntity<ApiErrorResponse> answer = handler.handleVacademyException(
                new VacademyException(HttpStatus.FORBIDDEN, "You do not have access to this file"), request);

        assertEquals(HttpStatus.FORBIDDEN, answer.getStatusCode());
        ApiErrorResponse body = answer.getBody();
        assertEquals("VACADEMY_ERROR", body.getErrorCode());
        assertEquals("You do not have access to this file", body.getMessage());
        assertNull(body.getDetails());
        assertEquals(403, body.getStatus());
        assertNotNull(body.getTimestamp());
        assertEquals(PATH, body.getPath());
        assertEquals(8, body.getTraceId().length());
        assertEquals(Boolean.TRUE, body.getRetryable());
    }

    /** What the apps and the other services rely on: the status, and a message that is still there. */
    @Test
    void theMessagesCallersReadStayAsTheyAre() {
        // Other services read 510 for a file id as "no such file".
        assertPassedOn(new DatabaseException("File Not Found"), HttpStatus.NOT_EXTENDED);
        // A caller that makes its own short codes tries another one on "already exists".
        assertPassedOn(new VacademyException("Short code already exists: k7m2px"), HttpStatus.NOT_EXTENDED);
        // The staff app keeps the session when a 401 carries a message.
        assertPassedOn(new VacademyException(HttpStatus.UNAUTHORIZED, "Please sign in to upload or convert files"),
                HttpStatus.UNAUTHORIZED);
        assertPassedOn(new VacademyException(HttpStatus.BAD_REQUEST, "This source is reserved"),
                HttpStatus.BAD_REQUEST);
        assertPassedOn(new VacademyException(HttpStatus.TOO_MANY_REQUESTS,
                "Too many uploads from this network. Please try again later."), HttpStatus.TOO_MANY_REQUESTS);
        assertPassedOn(new VacademyException(HttpStatus.NOT_FOUND,
                "File not found: 33333333-3333-3333-3333-333333333333"), HttpStatus.NOT_FOUND);
        assertPassedOn(new VacademyException(HttpStatus.CONFLICT,
                "File metadata is still referenced by other records and cannot be deleted"), HttpStatus.CONFLICT);
    }

    private void assertPassedOn(VacademyException ex, HttpStatus status) {
        ResponseEntity<ApiErrorResponse> answer = handler.handleVacademyException(ex, request);
        assertEquals(status, answer.getStatusCode());
        assertEquals(status.value(), answer.getBody().getStatus());
        assertEquals(ex.getMessage(), answer.getBody().getMessage());
    }

    @Test
    void textFromTheDatabaseStaysInTheLog() throws Exception {
        ResponseEntity<ApiErrorResponse> answer =
                handler.handleVacademyException(new VacademyException(DATABASE_TEXT), request);

        assertEquals(HttpStatus.NOT_EXTENDED, answer.getStatusCode());
        assertEquals("VACADEMY_ERROR", answer.getBody().getErrorCode());
        assertEquals(PLAIN, answer.getBody().getMessage());
        assertEquals(510, answer.getBody().getStatus());
        assertEquals(PATH, answer.getBody().getPath());
        assertKeptOutOf(answer, "file_metadata", "file_key", "JDBC");
        assertLoggedWithThePath(Level.ERROR, DATABASE_TEXT);
    }

    @Test
    void textNamingAClassStaysInTheLog() throws Exception {
        ResponseEntity<ApiErrorResponse> answer = handler.handleVacademyException(new VacademyException(
                HttpStatus.BAD_REQUEST, "Failed to process question settings " + CLASS_TEXT), request);

        assertEquals(HttpStatus.BAD_REQUEST, answer.getStatusCode());
        assertEquals(PLAIN, answer.getBody().getMessage());
        assertKeptOutOf(answer, "QuestionDTO", "vacademy.io");
        assertLoggedWithThePath(Level.ERROR, CLASS_TEXT);
    }

    @Test
    void textFromTheStorageClientStaysInTheLog() throws Exception {
        ResponseEntity<ApiErrorResponse> answer = handler.handleVacademyException(new VacademyException(
                HttpStatus.INTERNAL_SERVER_ERROR, "PPT to PDF conversion failed: " + STORAGE_TEXT), request);

        assertEquals(HttpStatus.INTERNAL_SERVER_ERROR, answer.getStatusCode());
        assertEquals(PLAIN, answer.getBody().getMessage());
        assertKeptOutOf(answer, "9f1c-deck.pptx", "example-bucket", "X-Amz-Signature");
        assertLoggedWithThePath(Level.ERROR, STORAGE_TEXT);
    }

    @Test
    void aRepeatStillSaysAlreadyExists() {
        ResponseEntity<ApiErrorResponse> answer = handler.handleVacademyException(new VacademyException(
                "could not execute statement [ERROR: duplicate key value violates unique constraint"
                        + " \"short_link_short_name_key\"]"), request);

        assertEquals(HttpStatus.NOT_EXTENDED, answer.getStatusCode());
        assertEquals("This record already exists.", answer.getBody().getMessage());
    }

    @Test
    void noStatusAndNoMessageAreAnsweredAsBefore() {
        ResponseEntity<ApiErrorResponse> answer =
                handler.handleVacademyException(new VacademyException((HttpStatus) null, null), request);

        assertEquals(HttpStatus.INTERNAL_SERVER_ERROR, answer.getStatusCode());
        assertEquals("VACADEMY_ERROR", answer.getBody().getErrorCode());
        assertNull(answer.getBody().getMessage());
    }

    @Test
    void anUnexpectedErrorGetsThePlainMessage() throws Exception {
        for (Exception unexpected : unexpectedErrors()) {
            logs.list.clear();
            ResponseEntity<ApiErrorResponse> answer = handler.handleGenericException(unexpected, request);

            assertEquals(HttpStatus.INTERNAL_SERVER_ERROR, answer.getStatusCode());
            ApiErrorResponse body = answer.getBody();
            assertEquals("INTERNAL_ERROR", body.getErrorCode());
            assertEquals(UNEXPECTED, body.getMessage());
            assertNull(body.getDetails());
            assertEquals(500, body.getStatus());
            assertEquals(PATH, body.getPath());
            assertEquals(Boolean.TRUE, body.getRetryable());
            assertEquals("If the problem persists, please contact support.", body.getSuggestion());
            assertKeptOutOf(answer, "file_metadata", "file_key", "QuestionDTO", "9f1c-deck.pptx", "NoSuchKey");
            assertLoggedWithThePath(Level.ERROR, unexpected.getMessage());
        }
    }

    /** The details field is filled only on a developer's machine, and follows the same rule there. */
    @Test
    void detailsFollowTheSameRule() throws Exception {
        ReflectionTestUtils.setField(handler, "activeProfile", "stage");
        assertNull(handler.handleVacademyException(new VacademyException(DATABASE_TEXT), request)
                .getBody().getDetails());
        assertNull(handler.handleGenericException(new IllegalStateException(DATABASE_TEXT), request)
                .getBody().getDetails());

        ReflectionTestUtils.setField(handler, "activeProfile", "dev");
        assertEquals("File Not Found", handler.handleVacademyException(new DatabaseException("File Not Found"),
                request).getBody().getDetails());
        ResponseEntity<ApiErrorResponse> ours =
                handler.handleVacademyException(new VacademyException(DATABASE_TEXT), request);
        assertEquals(PLAIN, ours.getBody().getDetails());
        assertKeptOutOf(ours, "file_metadata", "file_key");

        List<Exception> unexpected = unexpectedErrors();
        for (Exception failure : unexpected.subList(0, unexpected.size() - 1)) {
            ResponseEntity<ApiErrorResponse> answer = handler.handleGenericException(failure, request);
            assertEquals(UNEXPECTED, answer.getBody().getMessage());
            assertEquals(PLAIN, answer.getBody().getDetails(), String.valueOf(failure));
            assertKeptOutOf(answer, "file_metadata", "file_key", "QuestionDTO", "9f1c-deck.pptx", "NoSuchKey");
        }
        // The last one carries a message of our own.
        assertEquals("File Not Found", handler.handleGenericException(unexpected.get(unexpected.size() - 1),
                request).getBody().getDetails());
    }

    private static List<Exception> unexpectedErrors() {
        AmazonS3Exception storage = new AmazonS3Exception("The specified key does not exist.");
        storage.setServiceName("S3");
        storage.setStatusCode(404);
        storage.setErrorCode("NoSuchKey");
        storage.setRequestId("4C1BEXAMPLE");
        return List.of(
                new IllegalStateException(DATABASE_TEXT),
                new RuntimeException("save failed", new SQLException("ERROR: column fm.file_key does not exist")),
                new NullPointerException(CLASS_TEXT),
                new RuntimeException(STORAGE_TEXT),
                storage,
                new FileDownloadException("File Not Found"));
    }

    @Test
    void aValidationMessageWrittenForTheUserReachesTheCaller() throws Exception {
        ResponseEntity<ApiErrorResponse> answer =
                handler.handleValidationException(invalid("fileName", "must not be blank"), request);

        assertEquals(HttpStatus.BAD_REQUEST, answer.getStatusCode());
        ApiErrorResponse body = answer.getBody();
        assertEquals("VALIDATION_ERROR", body.getErrorCode());
        assertEquals("Validation failed: fileName - must not be blank; ", body.getMessage());
        assertEquals(400, body.getStatus());
        assertEquals(PATH, body.getPath());
        assertEquals(Boolean.FALSE, body.getRetryable());
        assertEquals("Please check your input and try again.", body.getSuggestion());
    }

    @Test
    void frameworkTextInAValidationAnswerStaysInTheLog() throws Exception {
        String text = "Failed to convert property value of type 'java.lang.String' to required type"
                + " 'java.lang.Integer' for property 'expiryDays'";
        ResponseEntity<ApiErrorResponse> answer =
                handler.handleValidationException(invalid("expiryDays", text), request);

        assertEquals(HttpStatus.BAD_REQUEST, answer.getStatusCode());
        assertEquals("VALIDATION_ERROR", answer.getBody().getErrorCode());
        assertEquals(PLAIN, answer.getBody().getMessage());
        assertEquals("Please check your input and try again.", answer.getBody().getSuggestion());
        assertKeptOutOf(answer, "java.lang");
        assertLoggedWithThePath(Level.WARN, text);
    }

    @Test
    void aMissingParameterAndATooLargeFileKeepTheirFixedText() {
        ResponseEntity<ApiErrorResponse> missing = handler.handleMissingParameter(
                new MissingServletRequestParameterException("fileId", "String"), request);
        assertEquals(HttpStatus.BAD_REQUEST, missing.getStatusCode());
        assertEquals("MISSING_PARAMETER", missing.getBody().getErrorCode());
        assertEquals("Required parameter 'fileId' is missing.", missing.getBody().getMessage());

        ResponseEntity<ApiErrorResponse> tooLarge =
                handler.handleMaxUploadSize(new MaxUploadSizeExceededException(1L), request);
        assertEquals(HttpStatus.PAYLOAD_TOO_LARGE, tooLarge.getStatusCode());
        assertEquals("FILE_TOO_LARGE", tooLarge.getBody().getErrorCode());
        assertEquals("The uploaded file exceeds the maximum allowed size.", tooLarge.getBody().getMessage());
    }

    /** The answer as it goes out: the same field names, whichever text it carries. */
    @Test
    void theAnswerKeepsItsFieldNames() throws Exception {
        MockMvc mvc = MockMvcBuilders.standaloneSetup(new FailingRoutes()).setControllerAdvice(handler).build();

        mvc.perform(get("/media-service/test/refused"))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.errorCode").value("VACADEMY_ERROR"))
                .andExpect(jsonPath("$.message").value("You do not have access to this file"))
                .andExpect(jsonPath("$.status").value(403))
                .andExpect(jsonPath("$.timestamp").exists())
                .andExpect(jsonPath("$.path").value("/media-service/test/refused"))
                .andExpect(jsonPath("$.traceId").isNotEmpty())
                .andExpect(jsonPath("$.retryable").value(true))
                .andExpect(jsonPath("$.details").doesNotExist());

        mvc.perform(get("/media-service/test/failed"))
                .andExpect(status().is(510))
                .andExpect(jsonPath("$.errorCode").value("VACADEMY_ERROR"))
                .andExpect(jsonPath("$.message").value(PLAIN))
                .andExpect(jsonPath("$.status").value(510))
                .andExpect(jsonPath("$.timestamp").exists())
                .andExpect(jsonPath("$.path").value("/media-service/test/failed"))
                .andExpect(jsonPath("$.traceId").isNotEmpty())
                .andExpect(jsonPath("$.retryable").value(true))
                .andExpect(jsonPath("$.details").doesNotExist())
                .andExpect(content().string(not(containsString("file_metadata"))));

        mvc.perform(get("/media-service/test/broken"))
                .andExpect(status().isInternalServerError())
                .andExpect(jsonPath("$.errorCode").value("INTERNAL_ERROR"))
                .andExpect(jsonPath("$.message").value(UNEXPECTED))
                .andExpect(jsonPath("$.status").value(500))
                .andExpect(jsonPath("$.path").value("/media-service/test/broken"))
                .andExpect(jsonPath("$.traceId").isNotEmpty())
                .andExpect(jsonPath("$.retryable").value(true))
                .andExpect(jsonPath("$.suggestion").value("If the problem persists, please contact support."))
                .andExpect(jsonPath("$.details").doesNotExist())
                .andExpect(content().string(not(containsString("file_metadata"))));

        mvc.perform(get("/media-service/test/needs-file"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.errorCode").value("MISSING_PARAMETER"))
                .andExpect(jsonPath("$.message").value("Required parameter 'fileId' is missing."))
                .andExpect(jsonPath("$.retryable").value(false));
    }

    @RestController
    static class FailingRoutes {

        @GetMapping("/media-service/test/refused")
        public String refused() {
            throw new VacademyException(HttpStatus.FORBIDDEN, "You do not have access to this file");
        }

        @GetMapping("/media-service/test/failed")
        public String failed() {
            throw new VacademyException(DATABASE_TEXT);
        }

        @GetMapping("/media-service/test/broken")
        public String broken() {
            throw new IllegalStateException(DATABASE_TEXT);
        }

        @GetMapping("/media-service/test/needs-file")
        public String needsFile(@RequestParam("fileId") String fileId) {
            return fileId;
        }
    }

    private void assertKeptOutOf(ResponseEntity<ApiErrorResponse> answer, String... fragments) throws Exception {
        String sent = json.writeValueAsString(answer.getBody());
        for (String fragment : fragments) {
            assertFalse(sent.contains(fragment), sent);
        }
    }

    private void assertLoggedWithThePath(Level level, String text) {
        assertEquals(1, logs.list.size());
        ILoggingEvent line = logs.list.get(0);
        assertEquals(level, line.getLevel());
        String message = line.getFormattedMessage();
        assertTrue(message.contains(PATH) && message.contains(text), message);
    }

    private static MethodArgumentNotValidException invalid(String field, String text) throws Exception {
        BeanPropertyBindingResult result = new BeanPropertyBindingResult(new Object(), "request");
        result.addError(new FieldError("request", field, text));
        MethodParameter parameter = new MethodParameter(
                FailingRoutes.class.getDeclaredMethod("needsFile", String.class), 0);
        return new MethodArgumentNotValidException(parameter, result);
    }
}
