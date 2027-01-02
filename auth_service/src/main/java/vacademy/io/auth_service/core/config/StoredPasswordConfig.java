package vacademy.io.auth_service.core.config;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.config.BeanFactoryPostProcessor;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.core.env.Environment;
import org.springframework.util.StringUtils;
import vacademy.io.common.auth.crypto.StoredPasswordCipher;

/**
 * Installs the key for {@code users.password_hash} before any other bean exists, so nothing can
 * read a user without it. A bad key stops the start-up and the previous copy keeps serving.
 * With a key set, new values are encrypted unless {@code auth.stored-password.encrypt-writes} says no.
 */
@Configuration
public class StoredPasswordConfig {

    private static final Logger log = LoggerFactory.getLogger(StoredPasswordConfig.class);

    @Bean
    static BeanFactoryPostProcessor storedPasswordCipherInstaller(Environment env) {
        return beans -> {
            String key = env.getProperty("auth.stored-password.key", "");
            String encryptWrites = env.getProperty("auth.stored-password.encrypt-writes", "").trim();
            StoredPasswordCipher cipher = StoredPasswordCipher.of(key,
                    encryptWrites.isEmpty() ? StringUtils.hasText(key) : Boolean.parseBoolean(encryptWrites));
            StoredPasswordCipher.install(cipher);
            log.info("STORED_PASSWORD_CIPHER key={} encryptWrites={}", cipher.hasKey(), cipher.writesEncrypted());
        };
    }
}
