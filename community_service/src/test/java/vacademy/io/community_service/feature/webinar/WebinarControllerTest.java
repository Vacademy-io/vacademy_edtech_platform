package vacademy.io.community_service.feature.webinar;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.security.core.GrantedAuthority;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.web.server.ResponseStatusException;
import vacademy.io.common.auth.model.CustomUserDetails;
import vacademy.io.community_service.feature.webinar.controller.WebinarController;
import vacademy.io.community_service.feature.webinar.service.WebinarService;

import java.util.Collection;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.Mockito.lenient;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;

@ExtendWith(MockitoExtension.class)
class WebinarControllerTest {

    @Mock
    private WebinarService service;
    @InjectMocks
    private WebinarController controller;

    private static CustomUserDetails userWith(String... authorities) {
        CustomUserDetails user = mock(CustomUserDetails.class);
        List<GrantedAuthority> auths = java.util.Arrays.stream(authorities)
                .<GrantedAuthority>map(SimpleGrantedAuthority::new).toList();
        lenient().when(user.getAuthorities()).thenAnswer(inv -> (Collection<? extends GrantedAuthority>) auths);
        return user;
    }

    @Test
    @DisplayName("every admin gets the one-click live class, whatever their institute is tagged")
    void everyAdmin() {
        controller.list(userWith("ADMIN"));
        controller.list(userWith("TEACHER", "ADMIN"));
        verify(service, times(2)).listPublished(true);
    }

    @Test
    @DisplayName("other roles get the public link only")
    void nonAdmins() {
        controller.list(userWith("TEACHER", "COUNSELLOR"));
        controller.list(userWith());
        verify(service, times(2)).listPublished(false);
    }

    @Test
    @DisplayName("the admin role is matched case-insensitively (custom roles named 'Admin')")
    void adminCaseInsensitive() {
        controller.list(userWith("admin"));
        verify(service).listPublished(true);
    }

    @Test
    @DisplayName("no user is refused")
    void noUser() {
        assertThrows(ResponseStatusException.class, () -> controller.list(null));
    }
}
