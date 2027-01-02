package vacademy.io.auth_service.feature.user.service;

import org.junit.jupiter.api.Test;
import org.springframework.test.util.ReflectionTestUtils;
import vacademy.io.auth_service.feature.user.dto.WordpressWebhookDTO;
import vacademy.io.common.auth.entity.User;
import vacademy.io.common.auth.repository.UserRepository;
import vacademy.io.common.exceptions.VacademyException;

import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

class WordPressWebhookSecretTest {

    private final UserRepository users = mock(UserRepository.class);

    private WordPressWebhookService withSecret(String secret) {
        WordPressWebhookService service = new WordPressWebhookService();
        ReflectionTestUtils.setField(service, "userRepository", users);
        ReflectionTestUtils.setField(service, "expectedSecret", secret);
        return service;
    }

    @Test
    void withoutASecretInTheSettingsEveryCallIsRefused() {
        for (String sent : new String[] {null, "", " ", "anything"}) {
            assertThatThrownBy(() -> withSecret("").processUserLoginWebhook(new WordpressWebhookDTO(), "i1", sent))
                    .isInstanceOf(VacademyException.class);
        }
        verifyNoInteractions(users);
    }

    @Test
    void anotherSecretIsRefused() {
        assertThatThrownBy(() -> withSecret("one").processUserLoginWebhook(new WordpressWebhookDTO(), "i1", "two"))
                .isInstanceOf(VacademyException.class);
        verifyNoInteractions(users);
    }

    @Test
    void theRightSecretRecordsTheSignIn() {
        User user = new User();
        WordpressWebhookDTO signIn = new WordpressWebhookDTO();
        signIn.setEmail("learner@example.com");
        when(users.findFirstByEmailOrderByCreatedAtDesc("learner@example.com")).thenReturn(Optional.of(user));

        withSecret("one").processUserLoginWebhook(signIn, "i1", "one");

        verify(users).save(user);
    }
}
