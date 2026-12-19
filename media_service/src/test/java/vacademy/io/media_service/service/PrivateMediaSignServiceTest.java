package vacademy.io.media_service.service;

import org.junit.jupiter.api.Test;
import vacademy.io.common.exceptions.VacademyException;
import vacademy.io.media_service.dto.PrivateMediaSignResponse.Item;
import vacademy.io.media_service.entity.PrivateMediaAccess;
import vacademy.io.media_service.security.PrivateMediaAccessPolicy.Caller;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.atomic.AtomicInteger;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class PrivateMediaSignServiceTest {

    private static final String BUCKET = "main-media";
    private static final String HOST = "https://main-media.s3.amazonaws.com/";
    private static final String A = "11111111-1111-1111-1111-111111111111";
    private static final String B = "22222222-2222-2222-2222-222222222222";

    private final AtomicInteger signed = new AtomicInteger();
    private final List<PrivateMediaAccess> grants = new ArrayList<>();

    private PrivateMediaSignService service(String mode) {
        return new PrivateMediaSignService(mode, 60, BUCKET,
                keys -> grants.stream().filter(g -> keys.contains(g.getObjectKey())).toList(),
                (key, until) -> {
                    signed.incrementAndGet();
                    return "https://signed.example/" + key + "?sig=1";
                });
    }

    private static Caller staffOf(String institute) {
        return new Caller("staff", false, Map.of(institute, Set.of("ADMIN")));
    }

    @Test
    void signsAllowedKeysAndPassesOtherLinksThrough() {
        grants.add(new PrivateMediaAccess("g1", "CUSTOM_FIELD/PUBLIC_UPLOAD/a (1).pdf", A, "learner", "STAFF", "CUSTOM_FIELD"));
        List<Item> items = service("enforce").sign(List.of(
                HOST + A + "/STUDENTS/x.png",
                HOST + "CUSTOM_FIELD/PUBLIC_UPLOAD/a%20%281%29.pdf",
                "https://cdn.example/x.png"), staffOf(A));
        assertEquals("SIGNED", items.get(0).getStatus());
        assertEquals("https://signed.example/" + A + "/STUDENTS/x.png?sig=1", items.get(0).getSignedUrl());
        assertTrue(items.get(0).getExpiresAt() > System.currentTimeMillis());
        assertEquals("SIGNED", items.get(1).getStatus());
        assertEquals("NOT_PRIVATE", items.get(2).getStatus());
        assertNull(items.get(2).getSignedUrl());
        assertEquals(2, signed.get());
    }

    @Test
    void enforceRefusesOtherInstitutesAndUngrantedKeys() {
        List<Item> items = service("enforce").sign(List.of(
                HOST + B + "/STUDENTS/x.png",
                HOST + "CHATBOT_IMAGES/LEARNER/x.png"), staffOf(A));
        assertEquals("REFUSED", items.get(0).getStatus());
        assertEquals("REFUSED", items.get(1).getStatus());
        assertNull(items.get(0).getSignedUrl());
        assertEquals(0, signed.get());
    }

    @Test
    void logModeSignsWhatEnforceWouldRefuseButNeverReservedFolders() {
        List<Item> items = service("log").sign(List.of(
                HOST + B + "/STUDENTS/x.png",
                HOST + "eval-api/k/x.pdf"), staffOf(A));
        assertEquals("SIGNED", items.get(0).getStatus());
        assertEquals("REFUSED", items.get(1).getStatus());
        assertEquals(1, signed.get());
    }

    @Test
    void offSignsNothing() {
        List<Item> items = service("off").sign(List.of(HOST + A + "/STUDENTS/x.png"), staffOf(A));
        assertEquals("DISABLED", items.get(0).getStatus());
        assertEquals(0, signed.get());
    }

    @Test
    void unparsableBucketLinkIsInvalid() {
        List<Item> items = service("enforce").sign(List.of(HOST + "a/../b.png"), staffOf(A));
        assertEquals("INVALID", items.get(0).getStatus());
    }

    @Test
    void capsTheBatch() {
        List<String> many = Collections.nCopies(PrivateMediaSignService.MAX_ITEMS + 1, HOST + A + "/x/y.png");
        assertThrows(VacademyException.class, () -> service("enforce").sign(many, staffOf(A)));
        assertEquals(PrivateMediaSignService.MAX_ITEMS,
                service("enforce").sign(many.subList(0, PrivateMediaSignService.MAX_ITEMS), staffOf(A)).size());
    }

    @Test
    void signerFailureIsAnErrorItem() {
        PrivateMediaSignService s = new PrivateMediaSignService("enforce", 60, BUCKET, keys -> List.of(),
                (key, until) -> { throw new IllegalStateException("boom"); });
        assertEquals("ERROR", s.sign(List.of(HOST + A + "/x/y.png"), staffOf(A)).get(0).getStatus());
    }

    @Test
    void unknownModeLogs() {
        assertEquals(PrivateMediaSignService.Mode.LOG, PrivateMediaSignService.parseMode("strict"));
        assertEquals(PrivateMediaSignService.Mode.ENFORCE, PrivateMediaSignService.parseMode(" Enforce "));
        assertEquals(PrivateMediaSignService.Mode.OFF, PrivateMediaSignService.parseMode("off"));
    }
}
