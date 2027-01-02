package vacademy.io.media_service.security;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.test.util.ReflectionTestUtils;
import vacademy.io.common.auth.model.CustomUserDetails;
import vacademy.io.common.auth.service.ClientAuthenticationService;
import vacademy.io.media_service.entity.FileMetadata;
import vacademy.io.media_service.entity.PrivateMediaAccess;
import vacademy.io.media_service.repository.PrivateMediaAccessRepository;
import vacademy.io.media_service.security.PrivateMediaAccessPolicy.Caller;

import java.util.List;
import java.util.Map;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.anyCollection;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

class MediaFileReadGuardTest {

    private static final String A = "11111111-1111-1111-1111-111111111111";
    private static final String B = "22222222-2222-2222-2222-222222222222";

    private final PrivateMediaAccessRepository repo = mock(PrivateMediaAccessRepository.class);
    private final Caller memberOfA = new Caller("u1", false, Map.of(A, Set.of("STUDENT")));

    @AfterEach
    void clear() {
        SecurityContextHolder.clearContext();
    }

    private MediaFileReadGuard guard(String mode, String unknown) {
        return new MediaFileReadGuard(mode, unknown, "training-videos", "PRIVATE_UPLOAD", repo);
    }

    private static FileMetadata file(String source, String folder) {
        FileMetadata f = new FileMetadata("a.pdf", "application/pdf", source + "/" + folder + "/x-a.pdf", source, folder);
        f.setId("f1");
        return f;
    }

    private static void signIn(String userId) {
        CustomUserDetails user = mock(CustomUserDetails.class);
        when(user.getUserId()).thenReturn(userId);
        SecurityContextHolder.getContext().setAuthentication(
                new UsernamePasswordAuthenticationToken(user, null, List.of()));
    }

    @Test
    void decidesByInstituteSourceAndRecordedOwner() {
        MediaFileReadGuard g = guard("enforce", "allow");
        assertNull(g.refusal(file(A, "EVALUATIONS"), memberOfA));
        assertEquals("other_institute", g.refusal(file(B, "EVALUATIONS"), memberOfA));
        assertEquals("anonymous", g.refusal(file(A, "EVALUATIONS"), null));
        assertNull(g.refusal(file("training-videos", "training-videos"), null));
        assertEquals("server_only", g.refusal(file("PRIVATE_UPLOAD", "PRIVATE_UPLOAD"), memberOfA));
        assertEquals("unknown_owner", g.refusal(file("PDF_DOCUMENTS", "STUDENTS"), memberOfA));

        assertNull(g.refusal(file("QUESTIONS", A), memberOfA));
        assertNull(g.refusal(file("COMMERCE_PRODUCT_MEDIA", A), memberOfA));
        assertEquals("other_institute", g.refusal(file("QUESTIONS", B), memberOfA));
        assertEquals("unknown_owner", g.refusal(file("COMMERCE_PRODUCT_MEDIA", B), memberOfA));

        FileMetadata recorded = file("PDF_DOCUMENTS", "STUDENTS");
        when(repo.findByObjectKeyIn(anyCollection())).thenReturn(List.of(
                new PrivateMediaAccess("1", recorded.getKey(), B, "u9", "MEMBERS", "UPLOAD")));
        assertEquals("other_institute", g.refusal(recorded, memberOfA));
        assertNull(g.refusal(recorded, new Caller("u9", false, Map.of())));
        assertNull(g.refusal(recorded, new Caller("u3", false, Map.of(B, Set.of("STUDENT")))));
    }

    @Test
    void modesAndUnknownOwnerSetting() {
        MockHttpServletRequest request = new MockHttpServletRequest();
        signIn("u1");
        FileMetadata foreign = file(B, "EVALUATIONS");
        FileMetadata unknown = file("PDF_DOCUMENTS", "STUDENTS");
        assertTrue(guard("off", "allow").allow("r", foreign, request, () -> false));
        assertTrue(guard("log", "allow").allow("r", foreign, request, () -> false));
        assertFalse(guard("enforce", "allow").allow("r", foreign, request, () -> false));
        assertTrue(guard("enforce", "allow").allow("r", foreign, request, () -> true), "already public");
        assertTrue(guard("enforce", "allow").allow("r", unknown, request, () -> false));
        assertFalse(guard("enforce", "refuse").allow("r", unknown, request, () -> false));
    }

    @Test
    void internalClientPasses() {
        MediaFileReadGuard g = guard("enforce", "refuse");
        ClientAuthenticationService clients = mock(ClientAuthenticationService.class);
        when(clients.validateClient(any(), any())).thenReturn(true);
        ReflectionTestUtils.setField(g, "clientAuthenticationService", clients);
        assertTrue(g.allow("r", file("PRIVATE_UPLOAD", "PRIVATE_UPLOAD"), new MockHttpServletRequest(), () -> false));
    }

    @Test
    void publishIsCheckedForSignedInCallersOnly() {
        MediaFileReadGuard g = guard("enforce", "allow");
        assertTrue(g.mayPublish("r", new MockHttpServletRequest()).test(file(B, "EVALUATIONS")));
        signIn("u1");
        assertFalse(g.mayPublish("r", new MockHttpServletRequest()).test(file(B, "EVALUATIONS")));
    }

    @Test
    void uploadRowsUseTheHeaderInstituteOnlyWhenTheCallerBelongsToIt() {
        Caller both = new Caller("u1", false, Map.of(A, Set.of("ADMIN"), B, Set.of("TEACHER")));
        assertEquals(List.of(A), UploadOwnerRecorder.rows("k", both, A).stream()
                .map(PrivateMediaAccess::getInstituteId).toList());
        assertEquals(Set.of(A, B), UploadOwnerRecorder.rows("k", both, "other").stream()
                .map(PrivateMediaAccess::getInstituteId).collect(java.util.stream.Collectors.toSet()));
        List<PrivateMediaAccess> none = UploadOwnerRecorder.rows("k", new Caller("u1", false, Map.of()), A);
        assertEquals(1, none.size());
        assertNull(none.get(0).getInstituteId());
        assertEquals("u1", none.get(0).getOwnerUserId());
    }
}
