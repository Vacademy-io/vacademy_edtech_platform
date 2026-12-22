package vacademy.io.auth_service.feature.login_sessions.service;

import org.junit.jupiter.api.Test;
import vacademy.io.auth_service.feature.login_sessions.dto.LoginSessionsResponse;
import vacademy.io.auth_service.feature.login_sessions.repository.LoginSessionHistoryRepository;
import vacademy.io.common.auth.entity.UserSession;

import java.time.LocalDateTime;
import java.util.List;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class LoginSessionHistoryServiceTest {

    private static final String CHROME_MAC = "Mozilla/5.0 (Macintosh; Intel Mac OS X 10_15_7) AppleWebKit/537.36 "
            + "(KHTML, like Gecko) Chrome/131.0.0.0 Safari/537.36";

    private final LoginSessionHistoryRepository repo = mock(LoginSessionHistoryRepository.class);
    private final IpLocationLookup lookup = mock(IpLocationLookup.class);
    private final LoginSessionHistoryService service = new LoginSessionHistoryService(repo, lookup);

    private static UserSession session(String id, String ip, String ua, boolean active, LocalDateTime lastActivity) {
        return UserSession.builder().id(id).userId("u1").instituteId("i1").sessionToken("t-" + id)
                .ipAddress(ip).userAgent(ua).isActive(active)
                .loginTime(lastActivity.minusMinutes(30)).lastActivityTime(lastActivity)
                .build();
    }

    @Test
    void aLearnersLoginShowsIpDevicePlaceAndOnline() {
        LocalDateTime now = LocalDateTime.now();
        UserSession live = session("s1", "49.36.112.4", CHROME_MAC, true, now.minusMinutes(1));
        when(lookup.status()).thenReturn(IpLocationLookup.Status.READY);
        when(lookup.locate("49.36.112.4"))
                .thenReturn(Optional.of(new IpLocationLookup.Location("Indore", "Madhya Pradesh", "India", "IN",
                        22.72, 75.86, "Reliance Jio", 55836L)));
        when(repo.findActive(eq("u1"), eq("i1"), any())).thenReturn(List.of(live));
        when(repo.findPage(eq("u1"), eq("i1"), any(), any(), anyInt(), anyInt())).thenReturn(List.of(live));
        when(repo.countInRange(eq("u1"), eq("i1"), any(), any())).thenReturn(1L);
        when(repo.findLastActivity("u1", "i1")).thenReturn(live.getLastActivityTime());
        when(repo.findDistinctClients(eq("u1"), eq("i1"), any(), any()))
                .thenReturn(List.<Object[]>of(new Object[]{"49.36.112.4", CHROME_MAC}));

        LoginSessionsResponse r = service.sessionsOf("u1", "i1", null, null, 0, 20);

        assertThat(r.getSummary().isOnline()).isTrue();
        assertThat(r.getSummary().getDevicesInRange()).isEqualTo(1);
        assertThat(r.getSummary().getLocationsInRange()).isEqualTo(1);
        assertThat(r.getLocationStatus()).isEqualTo("READY");
        LoginSessionsResponse.Session s = r.getSessions().get(0);
        assertThat(s.getIpAddress()).isEqualTo("49.36.112.4");
        assertThat(s.getDeviceName()).isEqualTo("Mac");
        assertThat(s.getBrowser()).isEqualTo("Chrome 131");
        assertThat(s.getCity()).isEqualTo("Indore");
        assertThat(s.getRegion()).isEqualTo("Madhya Pradesh");
        assertThat(s.getNetwork()).isEqualTo("Reliance Jio");
        assertThat(s.getAsn()).isEqualTo(55836L);
        assertThat(s.getIpVersion()).isEqualTo("IPv4");
        assertThat(s.getUserAgent()).isEqualTo(CHROME_MAC);
        assertThat(r.getSummary().getIpsInRange()).isEqualTo(1);
        assertThat(s.getLatitude()).isEqualTo(22.72);
        assertThat(s.isActive()).isTrue();
        assertThat(s.getDurationMinutes()).isEqualTo(30L);
        assertThat(s.getLoginTime()).endsWith("Z");
    }

    @Test
    void aClusterCallIsNotShownAsTheLearnersDevice() {
        LocalDateTime now = LocalDateTime.now();
        UserSession relayed = session("s2", "10.42.3.17", "Java/17.0.21.1", false, now.minusHours(3));

        LoginSessionsResponse.Session s = service.toDto(relayed);

        assertThat(s.getIpAddress()).isNull();
        assertThat(s.getUserAgent()).isNull();
        assertThat(s.getIpVersion()).isNull();
        assertThat(s.getDeviceName()).isNull();
        assertThat(s.getDeviceType()).isEqualTo("unknown");
        assertThat(s.getCity()).isNull();
        assertThat(s.isActive()).isFalse();
    }

    @Test
    void anOldLoginThatWasNeverClosedIsNotShownAsLoggedIn() {
        LocalDateTime now = LocalDateTime.now();
        UserSession stale = session("s4", "49.36.112.4", CHROME_MAC, true, now.minusDays(40));

        assertThat(service.toDto(stale).isActive()).isFalse();
        assertThat(service.toDto(session("s5", "49.36.112.4", CHROME_MAC, true, now.minusHours(2))).isActive())
                .isTrue();
    }

    @Test
    void onlineFollowsActivityThroughTheRelayedTokenToo() {
        // The relayed-token row is not listed as a login, but its activity is the learner's.
        when(lookup.status()).thenReturn(IpLocationLookup.Status.READY);
        when(repo.findActive(eq("u1"), eq("i1"), any())).thenReturn(List.of());
        when(repo.findPage(eq("u1"), eq("i1"), any(), any(), anyInt(), anyInt())).thenReturn(List.of());
        when(repo.findDistinctClients(eq("u1"), eq("i1"), any(), any())).thenReturn(List.of());
        when(repo.findLastActivity("u1", "i1")).thenReturn(LocalDateTime.now().minusMinutes(2));

        assertThat(service.sessionsOf("u1", "i1", null, null, 0, 20).getSummary().isOnline()).isTrue();
    }

    @Test
    void notOnlineWhenTheOpenLoginWentQuiet() {
        LocalDateTime now = LocalDateTime.now();
        UserSession quiet = session("s3", "49.36.112.4", CHROME_MAC, true, now.minusMinutes(20));
        when(lookup.status()).thenReturn(IpLocationLookup.Status.LOADING);
        when(repo.findActive(eq("u1"), eq("i1"), any())).thenReturn(List.of(quiet));
        when(repo.findPage(eq("u1"), eq("i1"), any(), any(), anyInt(), anyInt())).thenReturn(List.of());
        when(repo.findDistinctClients(eq("u1"), eq("i1"), any(), any())).thenReturn(List.of());

        LoginSessionsResponse r = service.sessionsOf("u1", "i1", null, null, 0, 20);

        assertThat(r.getSummary().isOnline()).isFalse();
        assertThat(r.getLocationStatus()).isEqualTo("LOADING");
    }

    @Test
    void pageSizeIsCappedAndRangeIsBounded() {
        when(lookup.status()).thenReturn(IpLocationLookup.Status.READY);
        long to = System.currentTimeMillis();
        long fiveYearsAgo = to - 5L * 365 * 24 * 3600 * 1000;

        LoginSessionsResponse r = service.sessionsOf("u1", "i1", fiveYearsAgo, to, -3, 10_000);

        assertThat(r.getSize()).isEqualTo(LoginSessionHistoryService.MAX_PAGE_SIZE);
        assertThat(r.getPage()).isZero();
        verify(repo).findPage(eq("u1"), eq("i1"),
                org.mockito.ArgumentMatchers.argThat(from -> from.isAfter(LocalDateTime.now().minusDays(367))),
                any(), eq(LoginSessionHistoryService.MAX_PAGE_SIZE), eq(0));
    }
}
