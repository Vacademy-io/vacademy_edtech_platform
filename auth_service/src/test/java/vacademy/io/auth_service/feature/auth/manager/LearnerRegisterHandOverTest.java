package vacademy.io.auth_service.feature.auth.manager;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.mockito.junit.jupiter.MockitoSettings;
import org.mockito.quality.Strictness;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.test.util.ReflectionTestUtils;
import vacademy.io.auth_service.feature.admin_core_service.service.InstitutePolicyService;
import vacademy.io.auth_service.feature.auth.constants.AuthConstants;
import vacademy.io.auth_service.feature.auth.dto.JwtResponseDto;
import vacademy.io.auth_service.feature.auth.service.AuthService;
import vacademy.io.auth_service.feature.auth.service.AuthService.AccountResult;
import vacademy.io.auth_service.feature.auth.service.TrustedLoginEligibility;
import vacademy.io.common.auth.dto.UserDTO;
import vacademy.io.common.auth.dto.learner.LearnerEnrollRequestDTO;
import vacademy.io.common.auth.dto.learner.LearnerPackageSessionsEnrollDTO;
import vacademy.io.common.auth.entity.RefreshToken;
import vacademy.io.common.auth.entity.User;
import vacademy.io.common.auth.service.RefreshTokenService;
import vacademy.io.common.core.internal_api_wrapper.InternalClientUtils;
import vacademy.io.common.exceptions.VacademyException;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyBoolean;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.when;

/**
 * What the public learner register hands on to admin-core, to the enrol route or to the add-learner
 * route: the id of the account this call found or created, or none. The bodies are read as they are
 * when the call leaves, in the form admin-core receives them.
 */
@ExtendWith(MockitoExtension.class)
@MockitoSettings(strictness = Strictness.LENIENT)
class LearnerRegisterHandOverTest {

    private static final ObjectMapper JSON = new ObjectMapper();
    private static final String TYPED_ID = "typed-id";
    /** With an institute, and the two forms of a request without one. */
    private static final List<String> INSTITUTES = Arrays.asList("inst-1", null, " ");

    @Mock AuthService authService;
    @Mock InstitutePolicyService institutePolicyService;
    @Mock InternalClientUtils internalClientUtils;
    @Mock RefreshTokenService refreshTokenService;
    @Mock TrustedLoginEligibility eligibility;

    @InjectMocks LearnerAuthManager manager;

    private record Sent(String route, JsonNode body) {
    }

    private final List<Sent> sent = new ArrayList<>();

    @BeforeEach
    void setUp() {
        ReflectionTestUtils.setField(manager, "applicationName", "auth_service");
        ReflectionTestUtils.setField(manager, "trustedLoginEligibility", eligibility);
        ReflectionTestUtils.setField(manager, "registerExistingLearnerMode", "log");
        when(eligibility.nonLearnerAccess(any())).thenReturn(List.of());
        when(refreshTokenService.createRefreshToken(any(), any())).thenReturn(new RefreshToken());
        when(authService.generateJwtTokenForUser(any(), any(), any()))
                .thenReturn(JwtResponseDto.builder().accessToken("access").build());
        when(internalClientUtils.makeHmacRequest(eq("auth_service"), eq("POST"), any(), any(), any()))
                .thenAnswer(call -> {
                    sent.add(new Sent(call.getArgument(3), JSON.valueToTree(call.getArgument(4))));
                    return ResponseEntity.ok("{}");
                });
    }

    /** What the account step of the register answers. */
    private void accountStepAnswers(AccountResult answer) {
        when(authService.createOrGetLearnerForSelfSignup(any(UserDTO.class), any(), anyBoolean())).thenReturn(answer);
    }

    private static User account(String id) {
        return User.builder().id(id).username("asha").email("asha@example.com").fullName("Asha").build();
    }

    /** A request as the register form sends it; {@code typedId} null: no id in it. */
    private static LearnerEnrollRequestDTO request(String typedId, String instituteId, boolean enrols) {
        UserDTO user = new UserDTO();
        user.setId(typedId);
        user.setEmail("asha@example.com");
        user.setFullName("Asha");
        LearnerEnrollRequestDTO request = new LearnerEnrollRequestDTO();
        request.setUser(user);
        request.setInstituteId(instituteId);
        if (enrols) {
            LearnerPackageSessionsEnrollDTO enrol = new LearnerPackageSessionsEnrollDTO();
            enrol.setEnrollInviteId("invite-1");
            enrol.setPackageSessionIds(List.of("ps-1"));
            request.setLearnerPackageSessionEnroll(enrol);
        }
        return request;
    }

    /** Registers and returns the user of the body that went to the enrol route, or to add-learner. */
    private JsonNode handedOn(LearnerEnrollRequestDTO request) {
        sent.clear();
        manager.registerLearner(request);
        Sent first = sent.get(0);
        boolean enrols = request.getLearnerPackageSessionEnroll() != null;
        assertEquals(enrols ? AuthConstants.LEARNER_ENROLL_PATH : AuthConstants.ADD_LEARNER, first.route());
        JsonNode user = enrols ? first.body().get("user") : first.body();
        assertEquals("Asha", user.get("full_name").asText());
        return user;
    }

    @Test
    @DisplayName("an id in the register request is replaced by the id of the account that was found or created")
    void theAccountsIdIsHandedOnWhateverIdWasTyped() {
        for (AccountResult resolved : List.of(new AccountResult(account("found-1"), false),
                new AccountResult(account("created-1"), true))) {
            accountStepAnswers(resolved);
            for (String instituteId : INSTITUTES) {
                for (boolean enrols : new boolean[] {true, false}) {
                    String what = resolved + ", institute " + instituteId + ", enrols " + enrols;
                    JsonNode withoutId = handedOn(request(null, instituteId, enrols));
                    assertEquals(resolved.user().getId(), withoutId.get("id").asText(), what);
                    // With an id typed, the body that leaves is the very same.
                    assertEquals(withoutId, handedOn(request(TYPED_ID, instituteId, enrols)), what);
                }
            }
        }
    }

    @Test
    @DisplayName("an id is replaced too in a request that names a sign-in provider")
    void theAccountsIdIsHandedOnForAProviderSignUp() {
        accountStepAnswers(new AccountResult(account("found-1"), false));
        for (boolean enrols : new boolean[] {true, false}) {
            LearnerEnrollRequestDTO request = request(TYPED_ID, "inst-1", enrols);
            request.setVendorId("google");
            request.setSubjectId("sub-1");
            assertEquals("found-1", handedOn(request).get("id").asText());
        }
    }

    @Test
    @DisplayName("without an account from this call the body that leaves carries no id, whatever id was typed")
    void withoutAnAccountNoIdIsHandedOn() {
        for (AccountResult nobody : Arrays.asList(null, new AccountResult(null, false), new AccountResult(null, true),
                new AccountResult(account(null), true))) {
            accountStepAnswers(nobody);
            for (String instituteId : INSTITUTES) {
                for (boolean enrols : new boolean[] {true, false}) {
                    LearnerEnrollRequestDTO request = request(TYPED_ID, instituteId, enrols);
                    assertEquals(TYPED_ID, JSON.<JsonNode>valueToTree(request).get("user").get("id").asText());
                    JsonNode user = handedOn(request);
                    assertTrue(user.has("id") && user.get("id").isNull(),
                            nobody + ", institute " + instituteId + ", enrols " + enrols + ": " + user.get("id"));
                }
            }
        }
    }

    @Test
    @DisplayName("when the account step refuses, nothing leaves")
    void nothingLeavesWhenTheAccountStepRefuses() {
        when(authService.createOrGetLearnerForSelfSignup(any(UserDTO.class), any(), anyBoolean()))
                .thenThrow(new VacademyException(HttpStatus.CONFLICT, "not this one"));
        for (String instituteId : INSTITUTES) {
            assertThrows(VacademyException.class,
                    () -> manager.registerLearner(request(TYPED_ID, instituteId, true)));
        }
        assertEquals(List.of(), sent);
    }
}
