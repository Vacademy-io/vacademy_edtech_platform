package vacademy.io.auth_service.feature.auth.manager;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.mockito.junit.jupiter.MockitoSettings;
import org.mockito.quality.Strictness;
import vacademy.io.auth_service.feature.user.service.UserSessionService;
import vacademy.io.common.auth.dto.RefreshTokenRequestDTO;
import vacademy.io.common.auth.entity.RefreshToken;
import vacademy.io.common.auth.entity.Role;
import vacademy.io.common.auth.entity.User;
import vacademy.io.common.auth.entity.UserRole;
import vacademy.io.common.auth.repository.UserPermissionRepository;
import vacademy.io.common.auth.repository.UserRoleRepository;
import vacademy.io.common.auth.service.UserRoleService;
import vacademy.io.common.auth.service.JwtService;
import vacademy.io.common.auth.service.RefreshTokenService;
import vacademy.io.common.exceptions.ExpiredTokenException;

import java.util.HashSet;
import java.util.List;
import java.util.Optional;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyList;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/** The learner app's sign-in renews only while a role of its owner still grants access somewhere. */
@ExtendWith(MockitoExtension.class)
@MockitoSettings(strictness = Strictness.LENIENT)
class LearnerRenewalAccessTest {

    @Mock RefreshTokenService refreshTokenService;
    @Mock UserPermissionRepository userPermissionRepository;
    @Mock UserSessionService userSessionService;
    @Mock UserRoleRepository userRoleRepository;
    @Mock JwtService jwtService;

    @InjectMocks LearnerAuthManager manager;

    private final User user = new User();
    private final RefreshToken token = new RefreshToken();

    @BeforeEach
    void setUp() {
        user.setId("u1");
        user.setUsername("priya");
        token.setUserInfo(user);
        token.setToken("rt");
        when(refreshTokenService.findByToken("rt")).thenReturn(Optional.of(token));
        when(refreshTokenService.verifyExpiration(token)).thenReturn(token);
        when(refreshTokenService.renew(token, "rt")).thenReturn(token);
        when(refreshTokenService.branch(token)).thenReturn(token);
        when(userPermissionRepository.findByUserId("u1")).thenReturn(List.of());
        when(jwtService.generateToken(any(User.class), anyList(), anyList(), (String) any())).thenReturn("new-access");
    }

    private static UserRole role(String name, String institute, String status) {
        Role role = new Role();
        role.setName(name);
        UserRole row = new UserRole();
        row.setId(name + institute);
        row.setRole(role);
        row.setInstituteId(institute);
        row.setStatus(status);
        return row;
    }

    private RefreshTokenRequestDTO requestOf(UserRole... rows) {
        when(userRoleRepository.findByUser(user)).thenReturn(List.of(rows));
        // The entity's own set holds only the rows that still grant access.
        user.setRoles(new HashSet<>(List.of(rows).stream().filter(UserRoleService::grantsAccess).toList()));
        RefreshTokenRequestDTO request = new RefreshTokenRequestDTO();
        request.setToken("rt");
        return request;
    }

    @ParameterizedTest
    @ValueSource(strings = {"DELETE", "DELETED", "DISABLED", "CANCEL", "INACTIVE"})
    void nothingIsRenewedOnceEveryRoleHasEnded(String ended) {
        RefreshTokenRequestDTO request = requestOf(role("TEACHER", "a", ended), role("STUDENT", "b", ended));

        assertThrows(ExpiredTokenException.class, () -> manager.refreshToken(request));
        verify(refreshTokenService, never()).renew(any(), anyString());
        verify(refreshTokenService, never()).branch(any());
    }

    @ParameterizedTest
    @ValueSource(strings = {"ACTIVE", "INVITED"})
    void oneLiveRoleAnywhereKeepsRenewing(String live) {
        RefreshTokenRequestDTO request = requestOf(role("TEACHER", "a", "DELETE"), role("STUDENT", "b", live));

        assertEquals("new-access", manager.refreshToken(request).getAccessToken());
    }

    @Test
    void anAccountWithoutRoleRowsKeepsRenewing() {
        assertEquals("new-access", manager.refreshToken(requestOf()).getAccessToken());
    }
}
