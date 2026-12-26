package vacademy.io.notification_service.features.announcements;

import io.jsonwebtoken.Jwts;
import io.jsonwebtoken.SignatureAlgorithm;
import io.jsonwebtoken.io.Decoders;
import io.jsonwebtoken.security.Keys;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.mock.mockito.MockBean;
import org.springframework.http.MediaType;
import org.springframework.mock.web.MockHttpServletResponse;
import org.springframework.security.core.userdetails.UsernameNotFoundException;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;
import vacademy.io.common.auth.dto.UserServiceDTO;
import vacademy.io.common.auth.entity.User;
import vacademy.io.common.auth.model.CustomUserDetails;
import vacademy.io.common.auth.service.JwtService;
import vacademy.io.notification_service.config.UserDetailsRestServiceImpl;
import vacademy.io.notification_service.features.announcements.client.AdminCoreServiceClient;
import vacademy.io.notification_service.features.announcements.client.AuthServiceClient;
import vacademy.io.notification_service.features.announcements.repository.UserAnnouncementSettingsRepository;

import java.util.Date;
import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;

/**
 * Message preferences with {@code announcement.preferences.mode=enforce}, through the service's own
 * filter chain with signed tokens, and stored. The route needs no sign-in in WebSecurityConfig; the
 * token filter still reads the token of a caller who sends one. The two lookups that ask another
 * service, the account of a token and the account of a username, are replaced.
 */
@SpringBootTest(properties = "announcement.preferences.mode=enforce")
@AutoConfigureMockMvc
@ActiveProfiles("test")
class AnnouncementPreferencesRuleApiTest {

    private static final String INSTITUTE = "INST_PREFERENCES";
    private static final String JANE = "jane@example.com";
    private static final String ROUTE = "/notification-service/public/v1/user-announcement-preferences/" + JANE;
    private static final String OTHER_KEY = "00112233445566778899aabbccddeeff00112233445566778899aabbccddeeff";

    @Autowired private MockMvc mockMvc;
    @Autowired private UserAnnouncementSettingsRepository stored;
    @MockBean private UserDetailsRestServiceImpl accountsOfTokens;
    @MockBean private AuthServiceClient accountsOfUsernames;
    @MockBean private AdminCoreServiceClient adminCore;

    @BeforeEach
    void setUp() {
        stored.deleteAll();
        User jane = new User();
        jane.setId("jane-1");
        when(accountsOfUsernames.getUserByUsername(JANE, INSTITUTE)).thenReturn(jane);
        // The filter looks an account up as "<clientId header>@<token subject>", with its roles there.
        when(accountsOfTokens.loadUserByUsername(anyString())).thenAnswer(inv -> switch ((String) inv.getArgument(0)) {
            case INSTITUTE + "@" + JANE -> account("jane-1", JANE, "STUDENT");
            case INSTITUTE + "@john@example.com" -> account("john-1", "john@example.com", "STUDENT");
            case INSTITUTE + "@teacher@example.com" -> account("teacher-1", "teacher@example.com", "TEACHER");
            default -> throw new UsernameNotFoundException("no such account");
        });
    }

    private static CustomUserDetails account(String userId, String username, String... roles) {
        UserServiceDTO dto = new UserServiceDTO();
        dto.setUserId(userId);
        dto.setUsername(username);
        dto.setAuthorities(List.of(roles));
        return new CustomUserDetails(dto);
    }

    private static String token(String userId, String username, String key) {
        long now = System.currentTimeMillis();
        return Jwts.builder().setClaims(Map.of("user", userId)).setSubject(username)
                .setIssuedAt(new Date(now)).setExpiration(new Date(now + 600_000))
                .signWith(Keys.hmacShaKeyFor(Decoders.BASE64.decode(key)), SignatureAlgorithm.HS256).compact();
    }

    private MockHttpServletResponse answer(MockHttpServletRequestBuilder request, String token) throws Exception {
        request.queryParam("instituteId", INSTITUTE);
        if (token != null) {
            request.header("Authorization", "Bearer " + token).header("clientId", INSTITUTE);
        }
        return mockMvc.perform(request).andReturn().getResponse();
    }

    private MockHttpServletResponse read(String token) throws Exception {
        return answer(get(ROUTE), token);
    }

    private MockHttpServletResponse leaveWhatsApp(String token) throws Exception {
        return answer(put(ROUTE).contentType(MediaType.APPLICATION_JSON)
                .content("{\"username\":\"" + JANE + "\",\"preferences\":{\"whatsappUnsubscribed\":true}}"), token);
    }

    @Test
    @DisplayName("the person and staff of the institute are known by their token on this open route")
    void thePersonAndStaff() throws Exception {
        for (String token : List.of(token("jane-1", JANE, JwtService.secretKey),
                token("teacher-1", "teacher@example.com", JwtService.secretKey))) {
            stored.deleteAll();
            assertThat(read(token).getStatus()).isEqualTo(200);
            assertThat(leaveWhatsApp(token).getStatus()).isEqualTo(200);
            assertThat(stored.findByUserIdAndInstituteId("jane-1", INSTITUTE)).hasSize(1);
        }
    }

    @Test
    @DisplayName("without a token, with one that is not accepted and with the token of another learner nothing is read or stored")
    void everyoneElse() throws Exception {
        for (String token : new String[]{null, "undefined", token("jane-1", JANE, OTHER_KEY),
                token("john-1", "john@example.com", JwtService.secretKey)}) {
            for (MockHttpServletResponse refused : List.of(read(token), leaveWhatsApp(token))) {
                assertThat(refused.getStatus()).isEqualTo(403);
                // The answer of the rule: the security configuration let the request through.
                assertThat(refused.getContentAsString()).contains("SELF_OR_STAFF_REQUIRED");
            }
        }
        assertThat(stored.findAll()).isEmpty();
    }
}
