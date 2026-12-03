package vacademy.io.common.core.exception;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import ch.qos.logback.classic.Level;
import ch.qos.logback.classic.Logger;
import ch.qos.logback.classic.spi.ILoggingEvent;
import ch.qos.logback.core.read.ListAppender;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.slf4j.LoggerFactory;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.security.authentication.BadCredentialsException;
import org.springframework.security.core.userdetails.UsernameNotFoundException;
import vacademy.io.common.exceptions.VacademyException;
import vacademy.io.common.testsupport.ServletFakes;

/** ERROR logs become Sentry issues, so a VacademyException reaches one only when it is a real failure. */
class GlobalExceptionHandlerLoggingTest {

    private final Logger logger = (Logger) LoggerFactory.getLogger(GlobalExceptionHandler.class);
    private final ListAppender<ILoggingEvent> logs = new ListAppender<>();
    private final GlobalExceptionHandler handler = new GlobalExceptionHandler();

    @BeforeEach
    void capture() {
        logs.start();
        logger.addAppender(logs);
    }

    @AfterEach
    void release() {
        logger.detachAppender(logs);
    }

    private void assertLoggedOnceAt(Level level) {
        assertEquals(1, logs.list.size());
        assertEquals(level, logs.list.get(0).getLevel());
    }

    private ResponseEntity<?> handle(VacademyException ex) {
        return handler.handleExceptionForOthers(new ServletFakes.FakeRequest("GET", "/x").proxy(), ex);
    }

    @Test
    void aClientErrorIsNotLoggedAsAnError() {
        ResponseEntity<?> response = handle(new VacademyException(HttpStatus.FORBIDDEN, "Result has not been released yet"));

        assertEquals(HttpStatus.FORBIDDEN, response.getStatusCode());
        assertLoggedOnceAt(Level.INFO);
        String message = logs.list.get(0).getFormattedMessage();
        assertTrue(message.contains("403") && message.contains("Result has not been released yet"), message);
    }

    @Test
    void aServerErrorIsStillLoggedAsAnError() {
        ResponseEntity<?> response = handle(new VacademyException(HttpStatus.INTERNAL_SERVER_ERROR, "boom"));

        assertEquals(HttpStatus.INTERNAL_SERVER_ERROR, response.getStatusCode());
        assertLoggedOnceAt(Level.ERROR);
    }

    @Test
    void theDefaultStatusStaysAnError() {
        // Most throw sites pass no status: 510 reaches clients and Sentry exactly as before.
        ResponseEntity<?> response = handle(new VacademyException("boom"));

        assertEquals(HttpStatus.NOT_EXTENDED, response.getStatusCode());
        assertLoggedOnceAt(Level.ERROR);
    }

    @Test
    void aLoginTypoKeepsTheSameResponseButIsNotAnError() {
        var req = new ServletFakes.FakeRequest("POST", "/auth-service/learner/v1/login").proxy();
        ResponseEntity<?> viaAuth = handler.handleAuthenticationRefused(req, new BadCredentialsException("Bad credentials"));
        ResponseEntity<?> viaCatchAll = handler.handleRuntimeExceptionForOthers(req, new BadCredentialsException("Bad credentials"));

        // Clients match on 511 and the message: identical to what the catch-all sent before.
        assertEquals(HttpStatus.NETWORK_AUTHENTICATION_REQUIRED, viaAuth.getStatusCode());
        assertEquals(viaCatchAll.getStatusCode(), viaAuth.getStatusCode());
        assertEquals(((ErrorInfo) viaCatchAll.getBody()).ex(), ((ErrorInfo) viaAuth.getBody()).ex());
        assertEquals(((ErrorInfo) viaCatchAll.getBody()).responseCode(), ((ErrorInfo) viaAuth.getBody()).responseCode());
        assertEquals(Level.INFO, logs.list.get(0).getLevel());
    }

    @Test
    void anUnknownUsernameIsNotAnError() {
        handler.handleAuthenticationRefused(new ServletFakes.FakeRequest("POST", "/x").proxy(), new UsernameNotFoundException("Invalid OTP!"));
        assertLoggedOnceAt(Level.INFO);
    }
}
