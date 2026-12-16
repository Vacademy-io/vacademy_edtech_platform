package vacademy.io.common.auth.crypto;

import org.springframework.util.StringUtils;

import javax.crypto.Cipher;
import javax.crypto.spec.GCMParameterSpec;
import javax.crypto.spec.SecretKeySpec;
import java.nio.charset.StandardCharsets;
import java.security.SecureRandom;
import java.util.Base64;

/**
 * AES-256-GCM for the login credential column of {@code users}. The key comes from the
 * environment, never from the database, so a copy of the table alone gives no usable logins.
 *
 * <p>Stored form: {@code pw1:} + base64 of [12-byte IV][ciphertext + 16-byte tag]. A value without
 * the prefix is an older row and is read as it is; it is converted on its next write or by
 * the conversion job.
 *
 * <p>Reading and writing are separate switches. Turn writing on only when every running copy of
 * the service can read the new form; turning it off again keeps existing rows readable.
 *
 * <p>The instance is held statically because JPA converters may be created outside Spring. A
 * service that never installs one (it has no {@code users} table) stores and reads values as is.
 */
public final class StoredPasswordCipher {

    public static final String PREFIX = "pw1:";

    private static final String ALGORITHM = "AES/GCM/NoPadding";
    private static final int IV_LENGTH_BYTES = 12;
    private static final int GCM_TAG_LENGTH_BITS = 128;
    private static final SecureRandom RANDOM = new SecureRandom();

    private static volatile StoredPasswordCipher instance = new StoredPasswordCipher(null, false);

    private final SecretKeySpec key;
    private final boolean writeEncrypted;

    private StoredPasswordCipher(SecretKeySpec key, boolean writeEncrypted) {
        this.key = key;
        this.writeEncrypted = writeEncrypted;
    }

    /**
     * @param base64Key      base64 of 32 random bytes; blank = no key
     * @param writeEncrypted whether new values are stored encrypted
     * @throws IllegalStateException for an unusable key, or writing without one, so the service
     *                               stops at start-up instead of failing at sign-in
     */
    public static StoredPasswordCipher of(String base64Key, boolean writeEncrypted) {
        if (!StringUtils.hasText(base64Key)) {
            if (writeEncrypted) {
                throw new IllegalStateException("Credential encryption is on but no key is configured");
            }
            return new StoredPasswordCipher(null, false);
        }
        byte[] bytes;
        try {
            bytes = Base64.getDecoder().decode(base64Key.trim());
        } catch (IllegalArgumentException e) {
            throw new IllegalStateException("The credential encryption key is not valid base64");
        }
        if (bytes.length != 32) {
            throw new IllegalStateException("The credential encryption key must be 32 bytes");
        }
        return new StoredPasswordCipher(new SecretKeySpec(bytes, "AES"), writeEncrypted);
    }

    public static void install(StoredPasswordCipher cipher) {
        instance = cipher;
    }

    public static StoredPasswordCipher current() {
        return instance;
    }

    public boolean hasKey() {
        return key != null;
    }

    public boolean writesEncrypted() {
        return writeEncrypted;
    }

    public static boolean isEncrypted(String stored) {
        return stored != null && stored.startsWith(PREFIX);
    }

    /** What goes into the column for this value, following the write switch. */
    public String toStored(String plain) {
        // A typed value that happens to start with the prefix must not be read back as ciphertext.
        return writeEncrypted || (key != null && isEncrypted(plain)) ? encrypt(plain) : plain;
    }

    public String encrypt(String plain) {
        if (plain == null) {
            return null;
        }
        if (key == null) {
            throw new IllegalStateException("No credential encryption key is configured");
        }
        try {
            byte[] iv = new byte[IV_LENGTH_BYTES];
            RANDOM.nextBytes(iv);
            Cipher cipher = Cipher.getInstance(ALGORITHM);
            cipher.init(Cipher.ENCRYPT_MODE, key, new GCMParameterSpec(GCM_TAG_LENGTH_BITS, iv));
            byte[] encrypted = cipher.doFinal(plain.getBytes(StandardCharsets.UTF_8));
            byte[] all = new byte[iv.length + encrypted.length];
            System.arraycopy(iv, 0, all, 0, iv.length);
            System.arraycopy(encrypted, 0, all, iv.length, encrypted.length);
            return PREFIX + Base64.getEncoder().encodeToString(all);
        } catch (Exception e) {
            // No cause attached: nothing about the value may reach a log.
            throw new IllegalStateException("Could not encrypt a stored credential");
        }
    }

    /**
     * The plain value. Throws when an encrypted row cannot be read: handing the stored form on
     * would let it be used, shown or saved again as if it were the credential.
     */
    public String fromStored(String stored) {
        if (!isEncrypted(stored)) {
            return stored;
        }
        if (key == null) {
            throw new IllegalStateException("No credential encryption key is configured");
        }
        try {
            byte[] all = Base64.getDecoder().decode(stored.substring(PREFIX.length()));
            Cipher cipher = Cipher.getInstance(ALGORITHM);
            cipher.init(Cipher.DECRYPT_MODE, key, new GCMParameterSpec(GCM_TAG_LENGTH_BITS, all, 0, IV_LENGTH_BYTES));
            return new String(cipher.doFinal(all, IV_LENGTH_BYTES, all.length - IV_LENGTH_BYTES), StandardCharsets.UTF_8);
        } catch (Exception e) {
            throw new IllegalStateException("Could not read a stored credential");
        }
    }
}
