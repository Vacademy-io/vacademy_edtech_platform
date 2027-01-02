package vacademy.io.auth_service.feature.user.service;

import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;
import vacademy.io.auth_service.feature.user.dto.WordpressWebhookDTO;
import vacademy.io.common.auth.entity.User;
import vacademy.io.common.auth.repository.UserRepository;
import vacademy.io.common.exceptions.VacademyException;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.Date;

@Service
public class WordPressWebhookService {

    /** Shared with the WordPress site. Not set: every call is refused. */
    @Value("${wordpress.webhook.secret:}")
    private String expectedSecret;

    @Autowired
    private UserRepository userRepository;

    public void processUserLoginWebhook(WordpressWebhookDTO webhookDTO, String instituteId, String webhookSecret) {
        verifyWebhookSecret(webhookSecret);

        User user = userRepository.findFirstByEmailOrderByCreatedAtDesc(webhookDTO.getEmail())
            .orElseThrow(() -> new VacademyException("User not found!!!"));

        Date now = new Date();
        Date lastLoginTime = user.getLastLoginTime();

        if (lastLoginTime == null || now.after(lastLoginTime)) {
            user.setLastLoginTime(now);
            userRepository.save(user);
        }
    }

    private void verifyWebhookSecret(String webhookSecret) {
        if (expectedSecret == null || expectedSecret.isBlank() || webhookSecret == null
                || !MessageDigest.isEqual(expectedSecret.getBytes(StandardCharsets.UTF_8),
                        webhookSecret.getBytes(StandardCharsets.UTF_8))) {
            throw new VacademyException("Invalid webhook secret token!");
        }
    }
}
