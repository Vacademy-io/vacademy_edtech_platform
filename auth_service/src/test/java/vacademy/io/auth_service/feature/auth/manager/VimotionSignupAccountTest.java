package vacademy.io.auth_service.feature.auth.manager;

import io.jsonwebtoken.Claims;
import io.jsonwebtoken.Jwts;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.mockito.junit.jupiter.MockitoSettings;
import org.mockito.quality.Strictness;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import vacademy.io.auth_service.feature.auth.dto.JwtResponseDto;
import vacademy.io.auth_service.feature.auth.dto.VimotionSignupRequest;
import vacademy.io.auth_service.feature.auth.dto.VimotionVerifyOtpRequest;
import vacademy.io.auth_service.feature.auth.service.AuthService;
import vacademy.io.auth_service.feature.auth.service.VimotionSignupTokenService;
import vacademy.io.auth_service.feature.notification.service.NotificationService;
import vacademy.io.auth_service.feature.vimotion.entity.InviteCode;
import vacademy.io.auth_service.feature.vimotion.service.InviteCodeService;
import vacademy.io.auth_service.feature.vimotion.service.WaitlistService;
import vacademy.io.common.auth.entity.RefreshToken;
import vacademy.io.common.auth.entity.Role;
import vacademy.io.common.auth.entity.User;
import vacademy.io.common.auth.repository.RoleRepository;
import vacademy.io.common.auth.repository.UserRepository;
import vacademy.io.common.auth.service.RefreshTokenService;
import vacademy.io.common.core.internal_api_wrapper.InternalClientUtils;
import vacademy.io.common.exceptions.VacademyException;

import java.util.HashSet;
import java.util.Optional;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

/**
 * Vimotion sign-up confirms the phone number only, so an e-mail address that already has an
 * account is told to log in: nothing is created and no session is given for that account.
 */
@ExtendWith(MockitoExtension.class)
@MockitoSettings(strictness = Strictness.LENIENT)
class VimotionSignupAccountTest {

    private static final String PHONE = "+91 90000 00001";

    @Mock
    private UserRepository userRepository;
    @Mock
    private RoleRepository roleRepository;
    @Mock
    private RefreshTokenService refreshTokenService;
    @Mock
    private AuthService authService;
    @Mock
    private InternalClientUtils internalClientUtils;
    @Mock
    private VimotionSignupTokenService signupTokenService;
    @Mock
    private InviteCodeService inviteCodeService;
    @Mock
    private WaitlistService waitlistService;
    @Mock
    private NotificationService notificationService;

    @InjectMocks
    private VimotionAuthManager manager;

    @BeforeEach
    void setUp() {
        when(userRepository.findFirstByEmailOrderByCreatedAtDesc(anyString())).thenReturn(Optional.empty());
        when(userRepository.save(any(User.class))).thenAnswer(inv -> inv.getArgument(0));
        when(roleRepository.findByName("ADMIN")).thenReturn(Optional.of(new Role()));
        when(internalClientUtils.makeHmacRequest(any(), any(), any(), any(), any()))
                .thenReturn(ResponseEntity.ok("{\"instituteId\":\"inst-1\",\"instituteName\":\"Studio\"}"));
        when(refreshTokenService.createRefreshToken(any(), any())).thenReturn(new RefreshToken());
        when(authService.generateJwtTokenForUser(any(), any(), any())).thenReturn(new JwtResponseDto());
        signupToken("");
    }

    private void signupToken(String inviteCodeId) {
        Claims claims = Jwts.claims();
        claims.put("email", "");
        claims.put("invite_code_id", inviteCodeId);
        when(signupTokenService.verify(any(), any())).thenReturn(claims);
    }

    private static VimotionSignupRequest signup(String email) {
        return VimotionSignupRequest.builder()
                .signupToken("signup-token")
                .email(email)
                .phoneNumber(PHONE)
                .fullName("Typed Name")
                .password("chosen-pass")
                .accountType("individual")
                .build();
    }

    private static InviteCode invite(String kind, String lockedEmail) {
        return InviteCode.builder().id("code-1").code("VIM-ABC234").kind(kind).lockedEmail(lockedEmail).build();
    }

    private void hasAccount(String email) {
        when(userRepository.findFirstByEmailOrderByCreatedAtDesc(email)).thenReturn(Optional.of(
                User.builder().id("acc-1").username("asha").email(email).build()));
    }

    @Test
    void anAddressIsComparedInTheFormItIsStored() {
        hasAccount("asha@example.com");

        for (String typed : new String[] { "  Asha@Example.com ", "as ha@example.com", "asha@exam\u200Bple.com",
                "asha\u00A0@example.com" }) {
            VacademyException refused = assertThrows(VacademyException.class, () -> manager.signup(signup(typed)));
            assertEquals(HttpStatus.CONFLICT, refused.getStatus());
        }
        verifyNoInteractions(refreshTokenService, authService, internalClientUtils);
        verify(userRepository, never()).save(any());
    }

    @Test
    void anAddressWithAnAccountIsToldToLogInAndGetsNoSession() {
        hasAccount("asha@example.com");

        VacademyException refused = assertThrows(VacademyException.class,
                () -> manager.signup(signup("asha@example.com")));

        assertEquals(HttpStatus.CONFLICT, refused.getStatus());
        assertTrue(refused.getMessage().contains("log in"));
        verifyNoInteractions(refreshTokenService, authService, internalClientUtils);
        verify(userRepository, never()).save(any());
    }

    @Test
    void theAddressIsComparedWithoutCaseOrSpaces() {
        hasAccount("asha@example.com");

        assertThrows(VacademyException.class, () -> manager.signup(signup("  Asha@Example.com ")));
        verifyNoInteractions(refreshTokenService, authService, internalClientUtils);
    }

    @Test
    void aNewAddressSignsUpAsBefore() {
        assertNotNull(manager.signup(signup("new@example.com")));

        verify(refreshTokenService).createRefreshToken(any(), eq("VIMOTION-WEB"));
    }

    @Test
    void aNewAccountTakesTheTypedDetails() {
        User user = manager.createVimotionUser(signup("New@Example.com"), new HashSet<>());

        assertEquals("919000000001", user.getMobileNumber());
        assertEquals("new@example.com", user.getEmail());
        assertEquals("Typed Name", user.getFullName());
        assertTrue(user.isRootUser());
    }

    @Test
    void anInviteSentToOneAddressIsRefusedForAnother() {
        signupToken("code-1");
        when(inviteCodeService.validateById("code-1")).thenReturn(invite(InviteCode.KIND_LOCKED, "asha@example.com"));

        VacademyException refused = assertThrows(VacademyException.class,
                () -> manager.signup(signup("new@example.com")));

        assertEquals(HttpStatus.BAD_REQUEST, refused.getStatus());
        verifyNoInteractions(refreshTokenService, authService, internalClientUtils);
    }

    @Test
    void anInviteWorksForTheAddressItWasSentTo() {
        signupToken("code-1");
        when(inviteCodeService.validateById("code-1")).thenReturn(invite(InviteCode.KIND_LOCKED, "Asha@example.com"));
        when(inviteCodeService.get("code-1")).thenReturn(invite(InviteCode.KIND_LOCKED, "Asha@example.com"));

        assertNotNull(manager.signup(signup("asha@example.com")));
    }

    @Test
    void anOpenInviteWorksForAnyNewAddress() {
        signupToken("code-1");
        when(inviteCodeService.validateById("code-1")).thenReturn(invite(InviteCode.KIND_OPEN, null));
        when(inviteCodeService.get("code-1")).thenReturn(invite(InviteCode.KIND_OPEN, null));

        assertNotNull(manager.signup(signup("new@example.com")));
    }

    @Test
    void theInviteIsAlsoCheckedWhenTheCodeIsVerified() {
        org.springframework.test.util.ReflectionTestUtils.setField(manager, "inviteOnlyEnabled", true);
        when(inviteCodeService.validateByCode("VIM-ABC234"))
                .thenReturn(invite(InviteCode.KIND_LOCKED, "asha@example.com"));

        assertThrows(VacademyException.class, () -> manager.verifySignupOtp(VimotionVerifyOtpRequest.builder()
                .phoneNumber(PHONE).otp("123456").email("new@example.com").inviteCode("VIM-ABC234").build()));
        verifyNoInteractions(notificationService);
    }
}
