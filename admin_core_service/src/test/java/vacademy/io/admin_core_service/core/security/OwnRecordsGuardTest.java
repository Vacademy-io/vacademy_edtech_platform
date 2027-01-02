package vacademy.io.admin_core_service.core.security;

import ch.qos.logback.classic.Level;
import ch.qos.logback.classic.Logger;
import ch.qos.logback.classic.spi.ILoggingEvent;
import ch.qos.logback.core.read.ListAppender;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.mockito.Mockito;
import org.slf4j.LoggerFactory;
import org.springframework.dao.DataAccessResourceFailureException;
import org.springframework.dao.QueryTimeoutException;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.web.context.request.RequestContextHolder;
import org.springframework.web.context.request.ServletRequestAttributes;
import org.springframework.web.servlet.HandlerMapping;
import vacademy.io.admin_core_service.features.audience.dto.combined.CombinedUserAudienceRequestDTO;
import vacademy.io.admin_core_service.features.faculty.dto.AddUserAccessDTO;
import vacademy.io.common.auth.model.CustomUserDetails;
import vacademy.io.common.exceptions.ForbiddenException;

import java.util.Collection;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.stream.IntStream;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyCollection;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/** Someone who works in institute a, and requests that name records of a, of b, and of nobody. */
class OwnRecordsGuardTest {

    private static final String CHAPTER_ROUTE = "/admin-core-service/chapter/v1/update-chapter";
    private static final String DELETE_CHAPTERS = "/admin-core-service/chapter/v1/delete-chapters";
    private static final String ATTACHED = "/admin-core-service/lms/v1/package-attached-workflow";
    private static final String CONTACTS = "/admin-core-service/v1/audience/distinct-institute-users-and-audience";

    private final InstituteAccessValidator validator = mock(InstituteAccessValidator.class);
    private final RecordInstituteResolver records = mock(RecordInstituteResolver.class);
    private final CallerRouteRules rules = Mockito.spy(
            new CallerRouteRules(validator, records, mock(GuardianAccessGuard.class), "enforce"));
    private final CustomUserDetails user = mock(CustomUserDetails.class);
    private final Map<String, Set<String>> owners = new HashMap<>();
    private final ListAppender<ILoggingEvent> lines = new ListAppender<>();
    private Logger logger;
    private Level level;

    @BeforeEach
    void setUp() {
        when(user.getUserId()).thenReturn("user-1");
        owners.put("of-a", Set.of("a"));
        owners.put("of-b", Set.of("b"));
        owners.put("of-both", Set.of("a", "b"));
        owners.put("of-nobody", Set.of());
        when(records.institutesOf(any(), anyCollection())).thenAnswer(call -> {
            Map<String, Set<String>> answer = new HashMap<>();
            for (String id : call.<Collection<String>>getArgument(1)) {
                if (owners.containsKey(id)) {
                    answer.put(id, owners.get(id));
                }
            }
            return answer;
        });
        Mockito.doReturn(false).when(rules).worksIn(any(), any(), anyString());
        Mockito.doReturn(true).when(rules).worksIn(any(), any(), eq("a"));
        logger = (Logger) LoggerFactory.getLogger(OwnRecordsGuard.class);
        level = logger.getLevel();
        logger.setLevel(Level.INFO);
        lines.start();
        logger.addAppender(lines);
    }

    @AfterEach
    void tearDown() {
        logger.detachAppender(lines);
        logger.setLevel(level);
        RequestContextHolder.resetRequestAttributes();
    }

    private OwnRecordsGuard guard(String mode) {
        return new OwnRecordsGuard(validator, rules, records, mode);
    }

    private MockHttpServletRequest request(String method, String uri, String... nameAndValue) {
        MockHttpServletRequest request = new MockHttpServletRequest(method, uri);
        for (int i = 0; i < nameAndValue.length; i += 2) {
            request.addParameter(nameAndValue[i], nameAndValue[i + 1]);
        }
        request.setAttribute("user", user);
        request.setAttribute(HandlerMapping.BEST_MATCHING_PATTERN_ATTRIBUTE, uri);
        return request;
    }

    private static void open(OwnRecordsGuard guard, MockHttpServletRequest request) {
        assertTrue(guard.preHandle(request, null, new Object()));
    }

    private static Object send(OwnRecordsGuard guard, MockHttpServletRequest request, Object body) {
        RequestContextHolder.setRequestAttributes(new ServletRequestAttributes(request));
        return guard.afterBodyRead(body, null, null, null, null);
    }

    private List<String> lines(String marker) {
        return lines.list.stream().map(ILoggingEvent::getFormattedMessage).filter(line -> line.startsWith(marker + " ")).toList();
    }

    @Test
    @DisplayName("a record of one's own institute is changed, one of another is not, in the address and in the body")
    void ownAndOther() {
        OwnRecordsGuard guard = guard("enforce");
        open(guard, request("PUT", CHAPTER_ROUTE, "chapterId", "of-a"));
        List<String> body = List.of("of-a");
        assertSame(body, send(guard, request("POST", DELETE_CHAPTERS), body));

        assertThrows(ForbiddenException.class, () -> open(guard, request("PUT", CHAPTER_ROUTE, "chapterId", "of-b")));
        assertThrows(ForbiddenException.class, () -> send(guard, request("POST", DELETE_CHAPTERS), List.of("of-a", "of-b")));
        assertEquals(1, lines("OWN_RECORD_REFUSED").stream().filter(line -> line.contains("in=address")).count());
        assertEquals(1, lines("OWN_RECORD_REFUSED").stream().filter(line -> line.contains("in=body")).count());
        assertTrue(lines("OWN_RECORD_WOULD_REFUSE").isEmpty());
    }

    @Test
    @DisplayName("a record several institutes use, one with no institute on file and an id that is new all pass")
    void theOthersPass() {
        OwnRecordsGuard guard = guard("enforce");
        for (String id : List.of("of-both", "of-nobody", "made-by-the-page")) {
            open(guard, request("PUT", CHAPTER_ROUTE, "chapterId", id));
        }
        assertTrue(lines("OWN_RECORD_REFUSED").isEmpty());
    }

    @Test
    @DisplayName("log is the default: the request goes on and one line is written, once per caller, route and kind")
    void log() {
        for (String mode : new String[]{null, "", "log", "anything"}) {
            lines.list.clear();
            OwnRecordsGuard guard = guard(mode);
            open(guard, request("PUT", CHAPTER_ROUTE, "chapterId", "of-b"));
            open(guard, request("PUT", CHAPTER_ROUTE, "chapterId", "of-b"));
            open(guard, request("PUT", CHAPTER_ROUTE, "moduleId", "of-b"));
            List<String> written = lines("OWN_RECORD_WOULD_REFUSE");
            assertEquals(2, written.size(), String.valueOf(mode));
            assertTrue(written.get(0).contains("route=PUT:" + CHAPTER_ROUTE + " kind=CHAPTER "), written.get(0));
            assertTrue(written.get(0).endsWith("records=1 in=address"), written.get(0));
            assertTrue(written.get(1).contains("kind=MODULE"), written.get(1));
        }
    }

    @Test
    @DisplayName("off asks nothing")
    void off() {
        OwnRecordsGuard guard = guard("off");
        open(guard, request("PUT", CHAPTER_ROUTE, "chapterId", "of-b"));
        send(guard, request("POST", DELETE_CHAPTERS), List.of("of-b"));
        assertTrue(guard.supports(null, null, null), "the other part is on");
        guard.setScreensMode("off");
        open(guard, request("GET", ATTACHED, "packageId", "of-b"));
        send(guard, request("POST", CONTACTS), Map.of("instituteId", "of-b"));
        assertFalse(guard.supports(null, null, null));
        verify(records, never()).institutesOf(any(), anyCollection());
    }

    /** A guard whose part for dashboard screens is in this mode, and the other one off. */
    private OwnRecordsGuard screens(String mode) {
        OwnRecordsGuard guard = guard("off");
        guard.setScreensMode(mode);
        return guard;
    }

    @Test
    @DisplayName("a dashboard screen: records named in the address, for reading too, and an institute named in the body")
    void dashboardScreens() {
        OwnRecordsGuard guard = screens("enforce");
        open(guard, request("GET", ATTACHED, "packageId", "of-a"));
        open(guard, request("GET", ATTACHED, "packageId", "of-both"));
        open(guard, request("GET", ATTACHED, "packageId", "made-by-the-page"));
        CombinedUserAudienceRequestDTO contacts = new CombinedUserAudienceRequestDTO();
        contacts.setInstituteId("of-a");
        assertSame(contacts, send(guard, request("POST", CONTACTS), contacts));
        assertTrue(lines("STAFF_RECORD_REFUSED").isEmpty());

        assertThrows(ForbiddenException.class, () -> open(guard, request("GET", ATTACHED, "packageId", "of-b")));
        contacts.setInstituteId("of-b");
        assertEquals("Access denied: this record belongs to another institute", assertThrows(ForbiddenException.class,
                () -> send(guard, request("POST", CONTACTS), contacts)).getMessage());
        assertThrows(ForbiddenException.class, () -> open(guard, request("GET", CONTACTS, "audienceId", "of-b")));
        List<String> written = lines("STAFF_RECORD_REFUSED");
        assertEquals(3, written.size());
        assertTrue(written.get(0).contains("route=GET:" + ATTACHED + " kind=COURSE "), written.get(0));
        assertTrue(written.get(1).contains("kind=INSTITUTE ") && written.get(1).endsWith("in=body"), written.get(1));
        assertTrue(written.get(2).contains("kind=LEAD_LIST "), written.get(2));
        assertTrue(lines("OWN_RECORD_REFUSED").isEmpty());
    }

    @Test
    @DisplayName("a row that gives someone access: neither the sub-organisation nor what it opens may be another institute's")
    void accessRows() {
        String route = "/admin-core-service/institute/v1/faculty/user-access";
        for (String[] ofAndOpens : new String[][]{{"of-a", "of-a", ""}, {"of-both", "of-a", ""},
                {"of-b", "of-a", "SUB_ORGANISATION"}, {"of-a", "of-b", "BATCH"}}) {
            lines.list.clear();
            AddUserAccessDTO row = AddUserAccessDTO.builder().userId("someone").linkageType("SUB_ORG").suborgId(ofAndOpens[0])
                    .accessType("PACKAGE_SESSION").accessId(ofAndOpens[1]).build();
            if (ofAndOpens[2].isEmpty()) {
                assertSame(row, send(screens("enforce"), request("POST", route), row));
                assertTrue(lines("STAFF_RECORD_REFUSED").isEmpty());
            } else {
                assertThrows(ForbiddenException.class, () -> send(screens("enforce"), request("POST", route), row));
                assertTrue(lines("STAFF_RECORD_REFUSED").get(0).contains("kind=" + ofAndOpens[2] + " "), ofAndOpens[2]);
                assertSame(row, send(screens("log"), request("POST", route), row));
                assertEquals(1, lines("STAFF_RECORD_WOULD_REFUSE").size());
            }
        }
    }

    @Test
    @DisplayName("each part has a switch of its own; log is the default of both")
    void twoSwitches() {
        for (String mode : new String[]{null, "", "log", "anything"}) {
            lines.list.clear();
            OwnRecordsGuard guard = guard("enforce");
            if (mode != null) {
                guard.setScreensMode(mode);
            }
            open(guard, request("GET", ATTACHED, "packageId", "of-b"));
            send(guard, request("POST", CONTACTS), Map.of("instituteId", "of-b"));
            assertEquals(2, lines("STAFF_RECORD_WOULD_REFUSE").size(), String.valueOf(mode));
            assertThrows(ForbiddenException.class, () -> open(guard, request("PUT", CHAPTER_ROUTE, "chapterId", "of-b")));
        }
        OwnRecordsGuard other = guard("log");
        other.setScreensMode(" Enforce ");
        open(other, request("PUT", CHAPTER_ROUTE, "chapterId", "of-b"));
        assertThrows(ForbiddenException.class, () -> open(other, request("GET", ATTACHED, "packageId", "of-b")));
    }

    @Test
    @DisplayName("a route, a kind or a kind on one route may stay on its line while the others are refused")
    void watched() {
        for (String names : List.of("GET:" + ATTACHED, " COURSE , LEVEL", "x,GET:" + ATTACHED + ":COURSE,")) {
            lines.list.clear();
            OwnRecordsGuard guard = screens("enforce");
            guard.setScreensWatched(names);
            open(guard, request("GET", ATTACHED, "packageId", "of-b"));
            assertEquals(1, lines("STAFF_RECORD_WOULD_REFUSE").size(), names);
            assertThrows(ForbiddenException.class, () -> open(guard, request("GET", CONTACTS, "packageSessionId", "of-b")), names);
            assertEquals(1, lines("STAFF_RECORD_REFUSED").size(), names);
        }
        for (String names : new String[]{null, "", " , ", "GET:" + ATTACHED + ":BATCH", "POST:" + ATTACHED}) {
            OwnRecordsGuard guard = screens("enforce");
            guard.setScreensWatched(names);
            assertThrows(ForbiddenException.class, () -> open(guard, request("GET", ATTACHED, "packageId", "of-b")), names);
        }
    }

    @Test
    @DisplayName("what learners call too, other routes and a platform super admin are left alone; so is a conversation's id")
    void notAScreen() {
        OwnRecordsGuard guard = screens("enforce");
        open(guard, request("POST", "/admin-core-service/v1/invoices/i-1/initiate-payment", "packageSessionId", "of-b"));
        open(guard, request("OPTIONS", ATTACHED, "packageId", "of-b"));
        open(guard, request("GET", "/admin-core-service/slide/v1/get-slides", "chapterId", "of-b"));
        open(guard, request("GET", "/admin-core-service/v1/agent/session/x/status", "sessionId", "of-b"));
        when(validator.isPlatformSuperAdmin(user)).thenReturn(true);
        open(guard, request("GET", ATTACHED, "packageId", "of-b"));
        verify(records, never()).institutesOf(any(), anyCollection());
    }

    @Test
    @DisplayName("a failed lookup on a dashboard screen lets the request go on, with a line of that part")
    void failedLookupOnAScreen() {
        when(records.institutesOf(any(), anyCollection())).thenThrow(new IllegalStateException("one statement"));
        open(screens("enforce"), request("GET", ATTACHED, "packageId", "of-b"));
        assertEquals(1, lines("STAFF_RECORD_LOOKUP_FAILED").size());
    }

    @Test
    @DisplayName("reading, other routes, a request without a login and a platform super admin are left alone")
    void leftAlone() {
        OwnRecordsGuard guard = guard("enforce");
        open(guard, request("GET", CHAPTER_ROUTE, "chapterId", "of-b"));
        open(guard, request("POST", "/admin-core-service/learner-tracking/activity-log/v1/add", "slideId", "of-b"));
        open(guard, request("POST", "/admin-core-service/subject/v1/subjects-by-ids", "subjectId", "of-b"));
        MockHttpServletRequest nobody = request("PUT", CHAPTER_ROUTE, "chapterId", "of-b");
        nobody.removeAttribute("user");
        open(guard, nobody);
        when(validator.isPlatformSuperAdmin(user)).thenReturn(true);
        open(guard, request("PUT", CHAPTER_ROUTE, "chapterId", "of-b"));
        verify(records, never()).institutesOf(any(), anyCollection());
    }

    @Test
    @DisplayName("a path written in another way is the same route")
    void pathForms() {
        assertThrows(ForbiddenException.class, () -> open(guard("enforce"),
                request("PUT", "/admin-core-service/chapter/v1/%75pdate-chapter", "chapterId", "of-b")));
    }

    @Test
    @DisplayName("a lookup that fails says nothing about the caller")
    void lookupFails() {
        when(records.institutesOf(any(), anyCollection())).thenThrow(new IllegalStateException("no connection"));
        open(guard("enforce"), request("PUT", CHAPTER_ROUTE, "chapterId", "of-b"));
        assertEquals(1, lines("OWN_RECORD_LOOKUP_FAILED").size());
    }

    @Test
    @DisplayName("when the database gives no answer in time nothing more is asked, for the address or for the body")
    void noAnswerInTime() {
        for (RuntimeException slow : List.of(new DataAccessResourceFailureException("no connection"), new QueryTimeoutException("slow"))) {
            lines.list.clear();
            Mockito.clearInvocations(records);
            Mockito.doThrow(slow).when(records).institutesOf(any(), anyCollection());
            for (String mode : List.of("log", "enforce")) {
                OwnRecordsGuard guard = guard(mode);
                MockHttpServletRequest request = request("PUT", CHAPTER_ROUTE,
                        "chapterId", "of-b", "moduleId", "of-b", "subjectId", "of-b", "packageSessionId", "of-b");
                open(guard, request);
                send(guard, request, Map.of("slideId", "of-b", "courseId", "of-b"));
                verify(records, times(1)).institutesOf(any(), anyCollection());
                // The next request asks again.
                open(guard, request("PUT", CHAPTER_ROUTE, "chapterId", "of-b"));
                verify(records, times(2)).institutesOf(any(), anyCollection());
                Mockito.clearInvocations(records);
            }
        }
    }

    @Test
    @DisplayName("after any other failure the other kinds are still asked about")
    void oneKindFails() {
        Mockito.doThrow(new IllegalStateException("one statement")).when(records).institutesOf(eq(InstituteRecord.MODULE), anyCollection());
        OwnRecordsGuard guard = guard("enforce");
        assertThrows(ForbiddenException.class,
                () -> open(guard, request("PUT", CHAPTER_ROUTE, "chapterId", "of-b", "moduleId", "of-b")));
        assertEquals(1, lines("OWN_RECORD_LOOKUP_FAILED").size());
        assertTrue(lines("OWN_RECORD_REFUSED").get(0).contains("kind=CHAPTER"));
    }

    @Test
    @DisplayName("a failed lookup is one line per route and kind")
    void failedLookupsAreFewLines() {
        when(records.institutesOf(any(), anyCollection())).thenThrow(new IllegalStateException("one statement"));
        OwnRecordsGuard guard = guard("log");
        for (int i = 0; i < 3; i++) {
            open(guard, request("PUT", CHAPTER_ROUTE, "chapterId", "of-b", "moduleId", "of-b"));
        }
        open(guard, request("POST", "/admin-core-service/chapter/v1/add-chapter", "moduleId", "of-b"));
        assertEquals(List.of("CHAPTER", "MODULE", "MODULE"), lines("OWN_RECORD_LOOKUP_FAILED").stream()
                .map(line -> line.replaceAll(".* kind=(\\w+) .*", "$1")).sorted().toList());
        assertTrue(lines("OWN_RECORD_LOOKUP_FAILED").get(0).endsWith("error=IllegalStateException"));
    }

    @Test
    @DisplayName("a request whose ids cannot be read goes on in log mode and is refused like one not read to its end")
    void idsThatCannotBeRead() {
        MockHttpServletRequest unreadable = new MockHttpServletRequest("PUT", CHAPTER_ROUTE) {
            @Override
            public Map<String, String[]> getParameterMap() {
                throw new IllegalStateException("unreadable");
            }
        };
        unreadable.setAttribute("user", user);
        open(guard("log"), unreadable);
        assertTrue(lines("OWN_RECORD_WOULD_REFUSE").get(0).contains("kind=NOT_READ"));
        assertThrows(ForbiddenException.class, () -> open(guard("enforce"), unreadable));
        verify(records, never()).institutesOf(any(), anyCollection());
    }

    @Test
    @DisplayName("each refusal says which of the three it is")
    void theWords() {
        assertEquals("Access denied: this record belongs to another institute", assertThrows(ForbiddenException.class,
                () -> open(guard("enforce"), request("PUT", CHAPTER_ROUTE, "chapterId", "of-b"))).getMessage());
        MockHttpServletRequest shared = request("PUT", "/admin-core-service/level/v1/update-level/x", "levelId", "DEFAULT");
        assertEquals("Access denied: every institute uses this, so it cannot be changed", assertThrows(ForbiddenException.class,
                () -> open(guard("enforce"), shared)).getMessage());
        List<String> many = IntStream.rangeClosed(0, OwnRecordsGuard.REQUEST_IDS).mapToObj(i -> "new-" + i).toList();
        assertEquals("Access denied: this request names too many records, or one that cannot be read",
                assertThrows(ForbiddenException.class, () -> send(guard("enforce"), request("POST", DELETE_CHAPTERS), many)).getMessage());
    }

    @Test
    @DisplayName("a booking type without an institute is every institute's; any other record without one is nobody's")
    void withoutAnInstitute() {
        String route = "/admin-core-service/booking/v1/types/x";
        for (String[] idAndAnswer : new String[][] {{"of-nobody", "refused"}, {"of-b", "refused"}, {"of-a", "passes"}}) {
            MockHttpServletRequest request = request("PUT", route);
            request.setAttribute(HandlerMapping.URI_TEMPLATE_VARIABLES_ATTRIBUTE, Map.of("id", idAndAnswer[0]));
            if ("passes".equals(idAndAnswer[1])) {
                open(guard("enforce"), request);
            } else {
                assertThrows(ForbiddenException.class, () -> open(guard("enforce"), request), idAndAnswer[0]);
            }
        }
        assertTrue(lines("OWN_RECORD_REFUSED").get(0).contains("kind=SHARED_ROW") && lines("OWN_RECORD_REFUSED").get(0).contains("owner=none"));
        assertTrue(lines("OWN_RECORD_REFUSED").get(1).contains("kind=BOOKING_TYPE"));
        open(guard("enforce"), request("PUT", CHAPTER_ROUTE, "chapterId", "of-nobody"));
    }

    @Test
    @DisplayName("an answer is kept for the next request, and asked for again before anyone is refused")
    void keptAnswers() {
        OwnRecordsGuard guard = guard("enforce");
        open(guard, request("PUT", CHAPTER_ROUTE, "chapterId", "of-a"));
        open(guard, request("PUT", CHAPTER_ROUTE, "chapterId", "of-a"));
        verify(records, times(1)).institutesOf(any(), anyCollection());

        assertThrows(ForbiddenException.class, () -> open(guard, request("PUT", CHAPTER_ROUTE, "chapterId", "of-b")));
        owners.put("of-b", Set.of("a", "b"));
        open(guard, request("PUT", CHAPTER_ROUTE, "chapterId", "of-b"));

        // The same id as another kind of record is another record.
        assertThrows(ForbiddenException.class, () -> {
            owners.put("of-a", Set.of("b"));
            open(guard, request("PUT", CHAPTER_ROUTE, "moduleId", "of-a"));
        });
    }

    @Test
    @DisplayName("many ids are asked for in parts, and each counts")
    void manyIds() {
        List<String> ids = new java.util.ArrayList<>(IntStream.range(0, 450).mapToObj(i -> "new-" + i).toList());
        ids.add("of-b");
        assertThrows(ForbiddenException.class, () -> send(guard("enforce"), request("POST", DELETE_CHAPTERS), ids));
        verify(records, times(3)).institutesOf(eq(InstituteRecord.CHAPTER), anyCollection());
    }

    @Test
    @DisplayName("a request with more ids than are looked at is refused like one for another institute's record")
    void tooMany() {
        List<String> ids = IntStream.rangeClosed(0, OwnRecordsGuard.REQUEST_IDS).mapToObj(i -> "new-" + i).toList();
        assertThrows(ForbiddenException.class, () -> send(guard("enforce"), request("POST", DELETE_CHAPTERS), ids));
        assertTrue(lines("OWN_RECORD_REFUSED").get(0).contains("kind=NOT_READ"));
        send(guard("log"), request("POST", DELETE_CHAPTERS), ids);
        assertTrue(lines("OWN_RECORD_WOULD_REFUSE").get(0).contains("kind=NOT_READ"));
    }

    @Test
    @DisplayName("the level, session and subject rows every institute uses are changed by none of them")
    void sharedRows() {
        MockHttpServletRequest request = request("PUT", "/admin-core-service/level/v1/update-level/DEFAULT");
        request.setAttribute(HandlerMapping.URI_TEMPLATE_VARIABLES_ATTRIBUTE, Map.of("levelId", "DEFAULT"));
        assertThrows(ForbiddenException.class, () -> open(guard("enforce"), request));
        assertTrue(lines("OWN_RECORD_REFUSED").get(0).contains("kind=SHARED_ROW"));
        open(guard("enforce"), request("POST", "/admin-core-service/level/v1/add-level", "sessionId", "DEFAULT", "packageId", "of-a"));

        assertThrows(ForbiddenException.class, () -> open(guard("enforce"),
                request("PUT", "/admin-core-service/subject/v1/update-subject", "subjectId", "DEFAULT")));
        assertThrows(ForbiddenException.class, () -> send(guard("enforce"),
                request("POST", "/admin-core-service/subject/v1/delete-subject"), List.of("DEFAULT")));
        // The batches of that session are what this route changes; the row stays as it is.
        open(guard("enforce"), request("PUT", "/admin-core-service/sessions/v1/edit", "sessionId", "DEFAULT"));
    }
}
