package vacademy.io.common.core.exception;

import jakarta.servlet.http.HttpServletRequest;
import org.junit.jupiter.api.Test;
import org.springframework.http.ResponseEntity;
import org.springframework.http.converter.HttpMessageNotReadableException;
import vacademy.io.common.exceptions.VacademyException;

import java.lang.reflect.Proxy;
import java.sql.SQLException;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;

class ClientErrorTextTest {

    @Test
    void ourOwnMessagesPassThrough() {
        for (String message : new String[]{"User not found", "Bad credentials",
                "Could not extract text from this PDF", "Could not prepare the invoice. Try again",
                "Cannot load from Google Drive", "The given id must not be null", "Invoice not found: INV-1",
                "Visit learner.vacademy.io to sign in", "Could not execute the workflow: no trigger"}) {
            assertEquals(message, ClientErrorText.of(message));
        }
        assertNull(ClientErrorText.of(null));
    }

    @Test
    void databaseAndJvmTextIsReplaced() {
        for (String message : new String[]{
                "could not prepare statement [PreparedStatement can have at most 65,535 parameters] [select a from b]",
                "JDBC exception executing SQL [SELECT a.id] [ERROR: could not determine data type of parameter $7]",
                "could not execute batch [Batch entry 0 insert into users (email) values (NULL)]",
                "Cannot invoke \"String.trim()\" because the return value of \"vacademy.io.admin_core_service.X.getCode()\" is null",
                "null value in column \"email\" of relation \"users\" violates not-null constraint"}) {
            assertEquals(ClientErrorText.GENERIC, ClientErrorText.of(message), message);
        }
    }

    @Test
    void aRepeatStillSaysAlreadyExists() {
        String driver = "ERROR: duplicate key value violates unique constraint \"ux_enrolment\"";
        assertEquals(ClientErrorText.DUPLICATE, ClientErrorText.of("could not execute statement [" + driver + "]"));
        assertEquals(ClientErrorText.DUPLICATE,
                ClientErrorText.ofUnexpected(new RuntimeException("save failed", new SQLException(driver))));
    }

    @Test
    void aSqlCauseIsNeverEchoed() {
        assertEquals(ClientErrorText.GENERIC,
                ClientErrorText.ofUnexpected(new RuntimeException("anything", new SQLException("column x missing"))));
    }

    @Test
    @SuppressWarnings("deprecation")
    void anUnreadableBodyDoesNotNameClasses() {
        assertEquals(ClientErrorText.UNREADABLE, ClientErrorText.ofUnexpected(
                new HttpMessageNotReadableException("JSON parse error: `vacademy.io.auth_service.UserRoleFilterDTO`")));
    }

    @Test
    void handlerKeepsStatusAndCleansBothFields() {
        HttpServletRequest request = (HttpServletRequest) Proxy.newProxyInstance(getClass().getClassLoader(),
                new Class<?>[]{HttpServletRequest.class}, (proxy, method, args) ->
                        "getRequestURL".equals(method.getName()) ? new StringBuffer("http://localhost/x") : null);
        GlobalExceptionHandler handler = new GlobalExceptionHandler();
        ResponseEntity<ErrorInfo> unexpected = handler.handleRuntimeExceptionForOthers(request,
                new RuntimeException("could not execute statement [insert into t]"));
        assertEquals(511, unexpected.getStatusCode().value());
        assertEquals(ClientErrorText.GENERIC, unexpected.getBody().ex());
        assertEquals(ClientErrorText.GENERIC, unexpected.getBody().responseCode());
        assertEquals("Seats are full",
                handler.handleExceptionForOthers(request, new VacademyException("Seats are full")).getBody().ex());
    }

    @Test
    void serverFilePathsAreReplaced() {
        for (String message : new String[]{
                "Failed to generate API doc embeddings: Could not find admin_apis.md file at: /app/docs/admin_apis.md",
                "Embeddings file not found: /tmp/embeddings/api.json",
                "java.nio.file.NoSuchFileException: x.json",
                "open failed: No such file or directory"}) {
            assertEquals(ClientErrorText.GENERIC, ClientErrorText.of(message), message);
        }
        for (String message : new String[]{"See https://help.example.com/app/guide", "Use the /data page",
                "Invite expired on 01/02/2026"}) {
            assertEquals(message, ClientErrorText.of(message), message);
        }
    }
}

