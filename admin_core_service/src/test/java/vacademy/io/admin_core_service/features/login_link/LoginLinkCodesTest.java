package vacademy.io.admin_core_service.features.login_link;

import org.junit.jupiter.api.Test;
import org.springframework.http.ResponseEntity;
import vacademy.io.common.core.internal_api_wrapper.InternalClientUtils;

import java.util.List;
import java.util.Map;
import java.util.stream.IntStream;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

class LoginLinkCodesTest {

    private static final String LINK = "learn.example.com/study-library/live-class/asha";

    private final InternalClientUtils client = mock(InternalClientUtils.class);

    private LoginLinkCodes codes(String institutes) {
        return new LoginLinkCodes(client, "admin_core_service", "http://auth", institutes);
    }

    private void answers(String body) {
        when(client.makeHmacRequest(any(), any(), any(), eq(LoginLinkCodes.ROUTE), any())).thenReturn(ResponseEntity.ok(body));
    }

    @Test
    void otherInstitutesKeepTheirLinksAndNothingIsAsked() {
        for (LoginLinkCodes c : List.of(codes(""), codes("inst-b, inst-c"))) {
            c.prepare("inst-a", List.of("u-1"));
            assertEquals(LINK, c.onLink(LINK, "inst-a", "u-1"));
        }
        verifyNoInteractions(client);
    }

    @Test
    void preparedCodesGoOnTheLinksWithOneRequest() {
        answers("{\"codes\":{\"u-1\":\"AAA\",\"u-2\":\"BBB\"}}");
        LoginLinkCodes c = codes(" inst-a ");
        c.prepare("inst-a", List.of("u-1", "u-2", "u-1"));
        assertEquals(LINK + "?lc=AAA", c.onLink(LINK, "inst-a", "u-1"));
        assertEquals(LINK + "?x=1&lc=BBB", c.onLink(LINK + "?x=1", "inst-a", "u-2"));
        verify(client, times(1)).makeHmacRequest(any(), any(), any(), any(),
                eq(Map.of("institute_id", "inst-a", "user_ids", List.of("u-1", "u-2"), "expires_in_days", 30)));
    }

    @Test
    void someoneWithoutACodeGetsTheirPlainLink() {
        answers("{\"codes\":{}}");
        assertEquals(LINK, codes("*").onLink(LINK, "inst-a", "teacher"));
    }

    @Test
    void aFailureNeverStopsTheMessage() {
        when(client.makeHmacRequest(any(), any(), any(), any(), any())).thenThrow(new IllegalStateException("down"));
        LoginLinkCodes c = codes("inst-a");
        c.prepare("inst-a", List.of("u-1"));
        assertEquals(LINK, c.onLink(LINK, "inst-a", "u-1"));
    }

    @Test
    void largeGroupsAreAskedInParts() {
        answers("{\"codes\":{}}");
        codes("inst-a").prepare("inst-a", IntStream.range(0, 1200).mapToObj(i -> "u-" + i).toList());
        verify(client, times(3)).makeHmacRequest(any(), any(), any(), any(), any());
    }

    @Test
    void aLinkAloneIsEnoughToFindTheLearnersCode() {
        answers("{\"codes\":{\"ravi+1@x.com\":\"CCC\"}}");
        LoginLinkCodes c = codes("*");
        assertEquals("CCC", c.codeForLink("https://learn.example.com/go/ravi+1@x.com", "inst-a"));
        assertEquals("CCC", c.codeForLink("https://learn.example.com/go/ravi%2B1%40x.com?x=1", "inst-a"));
        verify(client, times(1)).makeHmacRequest(any(), any(), any(), any(),
                eq(Map.of("institute_id", "inst-a", "usernames", List.of("ravi+1@x.com"), "expires_in_days", 30)));
    }

    @Test
    void noCodeIsAskedForOtherLinks() {
        LoginLinkCodes c = codes("inst-a");
        for (String link : List.of("https://learn.example.com/go/asha?lc=OLD", "https://learn.example.com/dashboard",
                "https://learn.example.com/study-library/live-class/embed?sessionId=1", "https://golang.org/go/doc/install")) {
            assertNull(c.codeForLink(link, "inst-a"));
        }
        assertNull(c.codeForLink("https://learn.example.com/go/asha", "inst-b"));
        assertNull(c.codeForLink(null, "inst-a"));
        verifyNoInteractions(client);
    }
}
