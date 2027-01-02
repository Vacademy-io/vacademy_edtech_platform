package vacademy.io.auth_service.feature.login_link.service;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.http.HttpStatus;
import org.springframework.transaction.PlatformTransactionManager;
import vacademy.io.auth_service.feature.auth.dto.AuthRequestDto;
import vacademy.io.auth_service.feature.auth.dto.JwtResponseDto;
import vacademy.io.auth_service.feature.auth.dto.WhatsAppOTPVerifyRequest;
import vacademy.io.auth_service.feature.auth.manager.AuthManager;
import vacademy.io.auth_service.feature.auth.manager.LearnerAuthManager;
import vacademy.io.auth_service.feature.login_link.dto.LinkOtpRequest;
import vacademy.io.auth_service.feature.notification.service.NotificationService;
import vacademy.io.auth_service.feature.user.service.InstitutePeople;
import vacademy.io.auth_service.feature.user.service.MembershipRuleModes.Mode;
import vacademy.io.common.auth.entity.Role;
import vacademy.io.common.auth.entity.User;
import vacademy.io.common.auth.entity.UserRole;
import vacademy.io.common.auth.repository.UserRepository;
import vacademy.io.common.exceptions.VacademyException;
import vacademy.io.common.notification.dto.EmailOTPRequest;

import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.*;

class LinkOtpLoginServiceTest {

    private static final String IP = "192.0.2.1";

    private final UserRepository users = mock(UserRepository.class);
    private final NotificationService notifications = mock(NotificationService.class);
    private final LearnerAuthManager learnerAuth = mock(LearnerAuthManager.class);
    private final AuthManager auth = mock(AuthManager.class);
    private final List<Runnable> afterTheAnswer = new ArrayList<>();
    private final LinkOtpLoginService service = service("log", 5, 200);
    private final User asha = user("asha", "STUDENT", "asha@example.co.in");
    private final JwtResponseDto tokens = JwtResponseDto.builder().accessToken("access").refreshToken("refresh").build();

    private LinkOtpLoginService service(String mode, int perUsername, int perIp) {
        return new LinkOtpLoginService(users, notifications, learnerAuth, auth, new LinkOtpLimiter(mode, perUsername, perIp),
                InstitutePeople.accessGuardOff(), mock(PlatformTransactionManager.class), afterTheAnswer::add);
    }

    private static User user(String username, String roleName, String email) {
        Role role = new Role();
        role.setName(roleName);
        UserRole userRole = new UserRole();
        userRole.setRole(role);
        userRole.setInstituteId("inst-1");
        User u = new User();
        u.setId("id-" + username);
        u.setUsername(username);
        u.setEmail(email);
        u.setRoles(Set.of(userRole));
        return u;
    }

    @BeforeEach
    void setUp() {
        for (User u : List.of(asha, user("boss", "ADMIN", "boss@example.com"), user("nomail", "STUDENT", null),
                user("blank", "STUDENT", " "))) {
            when(users.findUserByUsernameAndInstituteId(u.getUsername(), "inst-1")).thenReturn(Optional.of(u));
            when(users.findByUsername(u.getUsername())).thenReturn(Optional.of(u));
        }
        when(learnerAuth.issueTrustedLoginTokens(any(), any())).thenReturn(tokens);
    }

    private JwtResponseDto login(String username, String otp) {
        return service.login(new LinkOtpRequest(username, "inst-1", otp));
    }

    private VacademyException refused(String username, String otp) {
        return assertThrows(VacademyException.class, () -> login(username, otp));
    }

    @Test
    void theCodeGoesToTheLearnerAfterTheAnswer() {
        service.sendCode("asha", "inst-1", IP);
        verifyNoInteractions(users, notifications);
        afterTheAnswer.forEach(Runnable::run);
        ArgumentCaptor<EmailOTPRequest> sent = ArgumentCaptor.forClass(EmailOTPRequest.class);
        verify(notifications).sendOtp(sent.capture(), eq("inst-1"));
        assertEquals("asha@example.co.in", sent.getValue().getTo());
    }

    @Test
    void otherAccountsAreAnsweredTheSameAndGetNoMail() {
        for (String username : List.of("nobody", "boss", "nomail", "blank")) {
            service.sendCode(username, "inst-1", IP);
            service.sendCode(username, null, IP);
        }
        assertEquals(8, afterTheAnswer.size());
        afterTheAnswer.forEach(Runnable::run);
        verifyNoInteractions(notifications);
    }

    @Test
    void withoutAnEmailTheCodeGoesByWhatsApp() {
        asha.setEmail(" ");
        asha.setMobileNumber("+91 98765 43210");
        service.sendCode("asha", "inst-1", IP);
        service.sendCode("asha", null, IP);
        afterTheAnswer.forEach(Runnable::run);
        ArgumentCaptor<AuthRequestDto> sent = ArgumentCaptor.forClass(AuthRequestDto.class);
        // Not for the link that names no institute: there is no number to send from.
        verify(auth).requestGenericWhatsAppOtp(sent.capture());
        assertEquals("919876543210", sent.getValue().getPhoneNumber());
        assertEquals("inst-1", sent.getValue().getInstituteId());

        when(notifications.verifyOTP(any())).thenReturn(true);
        assertEquals("Invalid OTP!", refused("asha", "123456").getMessage());
        when(notifications.verifyWhatsAppOTP(any())).thenReturn(true);
        assertSame(tokens, login("asha", "123456"));
    }

    /** Someone who joined another institute first gets the code from that one, whose codes open the account. */
    @Test
    void theWhatsAppCodeComesFromTheInstituteTheyJoinedFirst() {
        try (InstitutePeople people = new InstitutePeople()) {
            people.role("id-asha", "inst-0", "STUDENT");
            people.role("id-asha", "inst-1", "STUDENT");
            LinkOtpLoginService shared = new LinkOtpLoginService(users, notifications, learnerAuth, auth,
                    new LinkOtpLimiter("log", 5, 200), people.accessGuard(Mode.LOG, Mode.LOG, Mode.ENFORCE),
                    mock(PlatformTransactionManager.class), afterTheAnswer::add);
            asha.setEmail(null);
            asha.setMobileNumber("919876543210");
            asha.setRoles(Set.of(studentOf("inst-0"), studentOf("inst-1")));

            shared.sendCode("asha", "inst-1", IP);
            afterTheAnswer.forEach(Runnable::run);
            verify(auth).requestGenericWhatsAppOtp(argThat((AuthRequestDto sent) -> "inst-0".equals(sent.getInstituteId())));

            when(notifications.verifyWhatsAppOTP(any())).thenAnswer(call -> List.of("inst-0")
                    .equals(call.getArgument(0, WhatsAppOTPVerifyRequest.class).getCarriers()));
            assertSame(tokens, shared.login(new LinkOtpRequest("asha", "inst-1", "123456")));
        }
    }

    @Test
    void noWhatsAppCodeIsSentWhenNoInstitutesCodeWouldOpenTheAccount() {
        try (InstitutePeople people = new InstitutePeople()) {
            people.role("id-asha", "inst-0", "STUDENT", "DISABLED");
            people.role("id-asha", "inst-1", "STUDENT");
            people.role("id-asha", "inst-2", "STUDENT");
            LinkOtpLoginService shared = new LinkOtpLoginService(users, notifications, learnerAuth, auth,
                    new LinkOtpLimiter("log", 5, 200), people.accessGuard(Mode.LOG, Mode.LOG, Mode.ENFORCE),
                    mock(PlatformTransactionManager.class), afterTheAnswer::add);
            asha.setEmail(null);
            asha.setMobileNumber("919876543210");
            asha.setRoles(Set.of(studentOf("inst-1"), studentOf("inst-2")));

            shared.sendCode("asha", "inst-1", IP);
            afterTheAnswer.forEach(Runnable::run);
            verifyNoInteractions(auth);
        }
    }

    private static UserRole studentOf(String instituteId) {
        UserRole held = user("asha", "STUDENT", null).getRoles().iterator().next();
        held.setId("row-" + instituteId);
        held.setInstituteId(instituteId);
        held.setStatus("ACTIVE");
        return held;
    }

    @Test
    void whatsAppCodesAreAlwaysLimited() {
        asha.setEmail(null);
        asha.setMobileNumber("919876543210");
        for (int i = 0; i < 7; i++) service.sendCode("asha", "inst-1", IP);
        afterTheAnswer.forEach(Runnable::run);
        verify(auth, times(5)).requestGenericWhatsAppOtp(any());
    }

    @Test
    void aFailedMailIsNotSeenByTheCaller() {
        when(notifications.sendOtp(any(), any())).thenThrow(new VacademyException("mail is down"));
        service.sendCode("asha", " ", IP);
        assertDoesNotThrow(() -> afterTheAnswer.get(0).run());
        verify(notifications).sendOtp(any(), isNull());
    }

    @Test
    void theRightCodeSignsInThatLearnerAsTheLinkWould() {
        when(notifications.verifyOTP(any())).thenReturn(true);
        assertSame(tokens, login("asha", " 123456 "));
        ArgumentCaptor<EmailOTPRequest> checked = ArgumentCaptor.forClass(EmailOTPRequest.class);
        verify(notifications).verifyOTP(checked.capture());
        assertEquals("asha@example.co.in", checked.getValue().getTo());
        assertEquals("123456", checked.getValue().getOtp());
        verify(learnerAuth).issueTrustedLoginTokens(org.mockito.ArgumentMatchers.eq(asha), any());
    }

    @Test
    void everyOtherSignInGetsTheSameRefusal() {
        when(notifications.verifyOTP(any())).thenReturn(false);
        for (String username : List.of("asha", "nobody", "boss", "nomail", "blank")) {
            for (String otp : new String[]{"000000", "", null}) {
                VacademyException e = refused(username, otp);
                assertEquals(HttpStatus.UNAUTHORIZED, e.getStatus());
                assertEquals("Invalid OTP!", e.getMessage());
            }
        }
        // One check each, known or not.
        verify(notifications, times(5)).verifyOTP(any());

        // Even if the check said yes, or the code has expired.
        doReturn(true).when(notifications).verifyOTP(any());
        assertEquals("Invalid OTP!", refused("nobody", "123456").getMessage());
        assertEquals("Invalid OTP!", refused("boss", "123456").getMessage());
        doThrow(new VacademyException("OTP has expired. Please request a new one.")).when(notifications).verifyOTP(any());
        VacademyException expired = refused("asha", "123456");
        assertEquals(HttpStatus.UNAUTHORIZED, expired.getStatus());
        assertEquals("Invalid OTP!", expired.getMessage());
        verifyNoInteractions(learnerAuth);
    }

    @Test
    void requestsAreLimitedPerUsernameWhetherOrNotItExists() {
        LinkOtpLoginService enforced = service("enforce", 2, 100);
        for (String username : List.of("asha", "nobody")) {
            enforced.sendCode(username, "inst-1", IP);
            enforced.sendCode(username.toUpperCase(), null, "192.0.2.2");
            assertEquals(HttpStatus.TOO_MANY_REQUESTS, assertThrows(VacademyException.class,
                    () -> enforced.sendCode(username, "inst-1", "192.0.2.3")).getStatus());
        }
        assertEquals(4, afterTheAnswer.size());
    }

    @Test
    void requestsAreLimitedPerNetwork() {
        LinkOtpLoginService enforced = service("enforce", 5, 2);
        enforced.sendCode("a", "inst-1", IP);
        enforced.sendCode("b", "inst-1", IP);
        assertThrows(VacademyException.class, () -> enforced.sendCode("c", "inst-1", IP));
        enforced.sendCode("c", "inst-1", "192.0.2.2");
        assertEquals(3, afterTheAnswer.size());
    }

    @Test
    void theLimitsOnlyCountUnlessEnforced() {
        for (String mode : new String[]{"log", "off", "", null}) {
            LinkOtpLoginService counted = service(mode, 1, 1);
            for (int i = 0; i < 3; i++) {
                counted.sendCode("asha", "inst-1", IP);
            }
        }
        assertEquals(12, afterTheAnswer.size());
    }
}
