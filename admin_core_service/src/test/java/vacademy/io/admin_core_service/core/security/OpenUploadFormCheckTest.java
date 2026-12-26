package vacademy.io.admin_core_service.core.security;

import ch.qos.logback.classic.Logger;
import ch.qos.logback.classic.spi.ILoggingEvent;
import ch.qos.logback.core.read.ListAppender;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.slf4j.LoggerFactory;
import org.springframework.http.HttpStatus;
import vacademy.io.common.exceptions.VacademyException;

import java.util.Arrays;
import java.util.List;

import static org.junit.jupiter.api.Assertions.*;

class OpenUploadFormCheckTest {

    private static final String BUCKET = "https://media-bucket.s3.amazonaws.com";
    private static final String ROUTE = "/open/v1/audience/lead/submit";

    private ListAppender<ILoggingEvent> logs;
    private Logger logger;

    @BeforeEach
    void captureLogs() {
        logger = (Logger) LoggerFactory.getLogger(OpenUploadFormCheck.class);
        logs = new ListAppender<>();
        logs.start();
        logger.addAppender(logs);
    }

    @AfterEach
    void releaseLogs() {
        logger.detachAppender(logs);
    }

    private static String upload(String formFolder, String name) {
        return BUCKET + "/CUSTOM_FIELD/PUBLIC_UPLOAD/" + (formFolder == null ? "" : "form-" + formFolder + "/")
                + "0f8c-" + name;
    }

    private List<String> lines() {
        return logs.list.stream().map(ILoggingEvent::getFormattedMessage).toList();
    }

    @Test
    void fileUploadedForTheSameFormPasses() {
        OpenUploadFormCheck check = new OpenUploadFormCheck("enforce");
        check.check(ROUTE, "aud1", List.of(upload("aud1", "cv.pdf"), "plain answer"));
        assertTrue(lines().isEmpty());
    }

    @Test
    void fileUploadedForAnotherFormIsLoggedAndAllowedInLogMode() {
        OpenUploadFormCheck check = new OpenUploadFormCheck("log");
        check.check(ROUTE, "aud1", List.of(upload("aud2", "cv.pdf")));
        assertEquals(List.of("OPEN_UPLOAD_FORM_WOULD_REFUSE route=" + ROUTE + " reason=other_form form=aud1 files=1"),
                lines());
        assertFalse(lines().get(0).contains("cv.pdf"));
    }

    @Test
    void fileUploadedForAnotherFormIsRefusedWhenEnforcing() {
        OpenUploadFormCheck check = new OpenUploadFormCheck("enforce");
        VacademyException e = assertThrows(VacademyException.class,
                () -> check.check(ROUTE, "aud1", List.of(upload("aud1", "a.pdf"), upload("aud2", "b.pdf"))));
        assertEquals(HttpStatus.BAD_REQUEST, e.getStatus());
        assertEquals(1, lines().size());
    }

    @Test
    void fileUploadedWithNoFormNamedIsOnlyLoggedEvenWhenEnforcing() {
        OpenUploadFormCheck check = new OpenUploadFormCheck("enforce");
        check.check(ROUTE, "aud1", List.of(upload(null, "cv.pdf"), upload(null, "id.png")));
        assertEquals(List.of("OPEN_UPLOAD_FORM_WOULD_REFUSE route=" + ROUTE + " reason=no_form_id form=aud1 files=2"),
                lines());
    }

    @Test
    void answersWithoutPublicFormUploadsAreIgnored() {
        OpenUploadFormCheck check = new OpenUploadFormCheck("enforce");
        check.check(ROUTE, "aud1", Arrays.asList(null, "", "someone@example.com",
                BUCKET + "/CUSTOM_FIELD/CUSTOM_FIELD_VALUE/0f8c-cv.pdf", "https://cdn.example.com/inst/LOGO/x.png"));
        assertTrue(lines().isEmpty());
    }

    @Test
    void nothingIsCheckedWithoutAFormId() {
        OpenUploadFormCheck check = new OpenUploadFormCheck("enforce");
        check.check(ROUTE, null, List.of(upload("aud2", "cv.pdf")));
        check.check(ROUTE, " ", List.of(upload("aud2", "cv.pdf")));
        check.check(ROUTE, "aud1", null);
        assertTrue(lines().isEmpty());
    }

    @Test
    void unexpectedModeMeansLogOnly() {
        OpenUploadFormCheck check = new OpenUploadFormCheck(null);
        check.check(ROUTE, "aud1", List.of(upload("aud2", "cv.pdf")));
        assertEquals(1, lines().size());
    }

    @Test
    void uploadsIssuedForKeepsOnlyThisFormsFiles() {
        String mine = upload("aud1", "birth.pdf");
        String mineUpper = upload("AUD1", "photo.png");
        List<String> uploads = OpenUploadFormCheck.uploadsIssuedFor("aud1", Arrays.asList(
                mine, mineUpper, upload("aud2", "other.pdf"), upload(null, "no_form.pdf"),
                "plain answer", "", null));
        assertEquals(List.of(mine, mineUpper), uploads);
    }

    @Test
    void uploadsIssuedForWithoutFormOrAnswersIsEmpty() {
        assertTrue(OpenUploadFormCheck.uploadsIssuedFor(null, List.of(upload("aud1", "a.pdf"))).isEmpty());
        assertTrue(OpenUploadFormCheck.uploadsIssuedFor(" ", List.of(upload("aud1", "a.pdf"))).isEmpty());
        assertTrue(OpenUploadFormCheck.uploadsIssuedFor("aud1", null).isEmpty());
    }
}
