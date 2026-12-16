package vacademy.io.common.auth.crypto;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;

import java.util.Base64;

import static org.junit.jupiter.api.Assertions.*;

class StoredPasswordCipherTest {

    private static final String KEY = Base64.getEncoder().encodeToString("0123456789abcdef0123456789abcdef".getBytes());
    private static final String OTHER = Base64.getEncoder().encodeToString("fedcba9876543210fedcba9876543210".getBytes());

    @AfterEach
    void reset() {
        StoredPasswordCipher.install(StoredPasswordCipher.of("", false));
    }

    @Test
    void roundTripsIncludingNonLatinTextAndNeverRepeats() {
        StoredPasswordCipher c = StoredPasswordCipher.of(KEY, true);
        for (String p : new String[] { "abc123", "", " lead and trail ", "पासवर्ड🙂", "$2a$10$abc", "x".repeat(255) }) {
            String stored = c.toStored(p);
            assertTrue(StoredPasswordCipher.isEncrypted(stored));
            assertTrue(stored.length() <= 1024);
            assertNotEquals(stored, c.toStored(p));
            assertEquals(p, c.fromStored(stored));
        }
        assertNull(c.toStored(null));
        assertNull(c.fromStored(null));
    }

    @Test
    void olderRowsAreReadAsTheyAre() {
        assertEquals("plain", StoredPasswordCipher.of(KEY, true).fromStored("plain"));
        assertEquals("plain", StoredPasswordCipher.of("", false).fromStored("plain"));
    }

    @Test
    void withWritesOffStoresAsBeforeButStillReadsBothForms() {
        String stored = StoredPasswordCipher.of(KEY, true).toStored("abc");
        StoredPasswordCipher off = StoredPasswordCipher.of(KEY, false);
        assertEquals("abc", off.toStored("abc"));
        assertEquals("abc", off.fromStored(stored));
        assertEquals("pw1:typed", off.fromStored(off.toStored("pw1:typed")));
    }

    @Test
    void neverHandsOutAValueItCannotRead() {
        String stored = StoredPasswordCipher.of(KEY, true).toStored("abc");
        assertThrows(IllegalStateException.class, () -> StoredPasswordCipher.of(OTHER, true).fromStored(stored));
        assertThrows(IllegalStateException.class, () -> StoredPasswordCipher.of("", false).fromStored(stored));
        assertThrows(IllegalStateException.class, () -> StoredPasswordCipher.of(KEY, true).fromStored("pw1:AAAA"));
    }

    @Test
    void refusesToStartWithABadSetup() {
        assertThrows(IllegalStateException.class, () -> StoredPasswordCipher.of("", true));
        assertThrows(IllegalStateException.class, () -> StoredPasswordCipher.of("not base64!", false));
        assertThrows(IllegalStateException.class, () -> StoredPasswordCipher.of("YWJj", false));
    }

    @Test
    void converterFollowsTheInstalledCipher() {
        StoredPasswordConverter converter = new StoredPasswordConverter();
        assertEquals("abc", converter.convertToDatabaseColumn("abc"));
        StoredPasswordCipher.install(StoredPasswordCipher.of(KEY, true));
        String stored = converter.convertToDatabaseColumn("abc");
        assertTrue(StoredPasswordCipher.isEncrypted(stored));
        assertEquals("abc", converter.convertToEntityAttribute(stored));
    }
}
