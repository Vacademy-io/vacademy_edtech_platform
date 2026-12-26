package vacademy.io.auth_service.feature.auth.service;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.http.HttpStatus;
import vacademy.io.auth_service.feature.auth.dto.RegisterRequest;
import vacademy.io.common.auth.entity.User;
import vacademy.io.common.auth.repository.UserRepository;
import vacademy.io.common.exceptions.VacademyException;

import java.lang.reflect.Method;
import java.util.Arrays;
import java.util.HashSet;
import java.util.List;
import java.util.Optional;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/** The first account of a new institute is always a new account; an existing one is never reused. */
@ExtendWith(MockitoExtension.class)
class NewInstituteAccountTest {

    @Mock UserRepository userRepository;

    @InjectMocks AuthService authService;

    private static RegisterRequest signUp(String email) {
        RegisterRequest request = new RegisterRequest();
        request.setEmail(email);
        request.setFullName("New Owner");
        request.setUserName("new-owner");
        request.setPassword("chosen");
        return request;
    }

    @Test
    void anAddressWithAnAccountIsRefusedHoweverItIsTyped() {
        User existing = User.builder().id("u-1").username("asha").email("asha@example.com").build();
        when(userRepository.findFirstByEmailOrderByCreatedAtDesc("asha@example.com")).thenReturn(Optional.of(existing));

        for (String typed : List.of("asha@example.com", " Asha@Example.com ", "as ha@example.com",
                "asha@exam\u200Bple.com", "\uFEFFasha@example.com")) {
            VacademyException refused = assertThrows(VacademyException.class,
                    () -> authService.createUser(signUp(typed), new HashSet<>()), typed);
            assertEquals(HttpStatus.CONFLICT, refused.getStatus());
        }
        verify(userRepository, never()).save(any());
        assertNull(existing.getRoles());
    }

    @Test
    void withoutAnAddressNoExistingAccountIsLookedUp() {
        when(userRepository.save(any())).thenThrow(new IllegalStateException("reached the insert"));

        for (String missing : new String[] { null, "", "  ", "\u200B" }) {
            assertThrows(IllegalStateException.class,
                    () -> authService.createUser(signUp(missing), new HashSet<>()));
        }
        verify(userRepository, never()).findFirstByEmailOrderByCreatedAtDesc(any());
    }

    @Test
    void theFormLookedUpIsTheFormStored() throws Exception {
        Method clean = Arrays.stream(User.class.getDeclaredMethods())
                .filter(m -> m.getName().equals("normalizeIdentifiers")).findFirst().orElseThrow();
        clean.setAccessible(true);
        for (String typed : List.of("  Asha@Example.com ", "as ha@example.com", "\uFEFFasha@example.com",
                "asha@example.com\u2060", "asha\u00A0@example.com")) {
            User stored = User.builder().email(typed).build();
            clean.invoke(stored);
            assertEquals(stored.getEmail(), AccountEmail.normalize(typed), typed);
        }
        for (String nothing : new String[] { null, "", "  ", "\u200B" }) {
            assertNull(AccountEmail.normalize(nothing));
        }
    }
}
