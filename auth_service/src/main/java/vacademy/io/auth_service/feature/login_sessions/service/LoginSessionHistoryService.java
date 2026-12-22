package vacademy.io.auth_service.feature.login_sessions.service;

import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import vacademy.io.auth_service.feature.login_sessions.dto.LoginSessionsResponse;
import vacademy.io.auth_service.feature.login_sessions.repository.LoginSessionHistoryRepository;
import vacademy.io.auth_service.feature.login_sessions.util.ClientDevice;
import vacademy.io.common.auth.entity.UserSession;

import java.time.Duration;
import java.time.Instant;
import java.time.LocalDateTime;
import java.time.ZoneId;
import java.util.HashSet;
import java.util.List;
import java.util.Optional;
import java.util.Set;

/**
 * Builds the Login Sessions tab: which IPs and devices a member logged in from, where, and when
 * they were last active. Reads user_session only; access is checked by the controller.
 */
@Service
public class LoginSessionHistoryService {

    /** A login counts as "online now" when it was used this recently (activity is written once a minute). */
    static final Duration ONLINE_WINDOW = Duration.ofMinutes(5);
    /**
     * A login still counts as open only if it was used this recently. Old logins are rarely
     * closed in user_session (is_active stays true), so is_active alone would list months-old
     * devices as "logged in now".
     */
    static final Duration OPEN_WINDOW = Duration.ofHours(24);
    static final Duration DEFAULT_RANGE = Duration.ofDays(30);
    static final Duration MAX_RANGE = Duration.ofDays(366);
    static final int MAX_PAGE_SIZE = 50;
    static final int MAX_PAGE = 10_000;

    private final LoginSessionHistoryRepository repository;
    private final IpLocationLookup locations;

    public LoginSessionHistoryService(LoginSessionHistoryRepository repository, IpLocationLookup locations) {
        this.repository = repository;
        this.locations = locations;
    }

    @Transactional(readOnly = true)
    public LoginSessionsResponse sessionsOf(String userId, String instituteId, Long fromMillis, Long toMillis,
                                            int page, int size) {
        Instant now = Instant.now();
        Instant to = toMillis != null ? Instant.ofEpochMilli(toMillis) : now;
        Instant from = fromMillis != null ? Instant.ofEpochMilli(fromMillis) : to.minus(DEFAULT_RANGE);
        if (from.isAfter(to)) {
            Instant swap = from;
            from = to;
            to = swap;
        }
        if (Duration.between(from, to).compareTo(MAX_RANGE) > 0) {
            from = to.minus(MAX_RANGE);
        }
        int pageSize = Math.max(1, Math.min(size, MAX_PAGE_SIZE));
        int pageNo = Math.max(0, Math.min(page, MAX_PAGE));

        LocalDateTime fromTime = toLocal(from);
        LocalDateTime toTime = toLocal(to);

        IpLocationLookup.Status locationStatus = locations.status();

        List<UserSession> active = repository.findActive(userId, instituteId, toLocal(now.minus(OPEN_WINDOW)));
        List<UserSession> pageRows = repository.findPage(userId, instituteId, fromTime, toTime, pageSize,
                pageNo * pageSize);
        long total = repository.countInRange(userId, instituteId, fromTime, toTime);
        LocalDateTime lastActivity = repository.findLastActivity(userId, instituteId);
        LocalDateTime lastLogin = repository.findLastLogin(userId, instituteId);

        // Every row of the member counts here, the relayed-token ones included: they are the
        // member's own activity, even though they are not listed as logins.
        boolean online = lastActivity != null && !toInstant(lastActivity).isBefore(now.minus(ONLINE_WINDOW));

        Set<String> devices = new HashSet<>();
        Set<String> places = new HashSet<>();
        Set<String> ips = new HashSet<>();
        for (Object[] row : repository.findDistinctClients(userId, instituteId, fromTime, toTime)) {
            String ip = row[0] instanceof String s ? s : null;
            String userAgent = row[1] instanceof String s ? s : null;
            if (!ClientDevice.isLearnerDevice(ip, userAgent)) {
                continue;
            }
            ips.add(ip);
            ClientDevice.Parsed device = ClientDevice.parse(userAgent);
            devices.add(device.type() + "|" + device.name() + "|" + device.os() + "|" + device.browser());
            locations.locate(ip).ifPresent(l -> places.add(l.city() + "|" + l.region() + "|" + l.countryCode()));
        }

        return LoginSessionsResponse.builder()
                .summary(LoginSessionsResponse.Summary.builder()
                        .online(online)
                        .lastActiveTime(iso(lastActivity))
                        .lastLoginTime(iso(lastLogin))
                        .sessionsInRange(total)
                        .devicesInRange(devices.size())
                        .locationsInRange(places.size())
                        .ipsInRange(ips.size())
                        .build())
                .activeSessions(active.stream().map(this::toDto).toList())
                .sessions(pageRows.stream().map(this::toDto).toList())
                .page(pageNo)
                .size(pageSize)
                .total(total)
                .locationStatus(locationStatus.name())
                .build();
    }

    LoginSessionsResponse.Session toDto(UserSession s) {
        // Rows written before the capture fix may hold a cluster IP and "Java/17": those are not
        // the member's device, so they show as not recorded rather than as a desktop in 10.42.x.x.
        boolean recorded = ClientDevice.isLearnerDevice(s.getIpAddress(), s.getUserAgent());
        boolean open = Boolean.TRUE.equals(s.getIsActive()) && s.getLastActivityTime() != null
                && !toInstant(s.getLastActivityTime()).isBefore(Instant.now().minus(OPEN_WINDOW));
        ClientDevice.Parsed device = recorded ? ClientDevice.parse(s.getUserAgent())
                : new ClientDevice.Parsed(ClientDevice.UNKNOWN, null, null, null, false);
        Optional<IpLocationLookup.Location> place = recorded ? locations.locate(s.getIpAddress()) : Optional.empty();

        Long duration = s.getSessionDurationMinutes();
        if (duration == null && s.getLoginTime() != null) {
            LocalDateTime end = Boolean.TRUE.equals(s.getIsActive()) || s.getLogoutTime() == null
                    ? s.getLastActivityTime() : s.getLogoutTime();
            if (end != null && !end.isBefore(s.getLoginTime())) {
                duration = Duration.between(s.getLoginTime(), end).toMinutes();
            }
        }

        return LoginSessionsResponse.Session.builder()
                .id(s.getId())
                .deviceType(device.type())
                .deviceName(device.name())
                .os(device.os())
                .browser(device.browser())
                .app(device.app())
                .ipAddress(recorded ? s.getIpAddress() : null)
                .city(place.map(IpLocationLookup.Location::city).orElse(null))
                .region(place.map(IpLocationLookup.Location::region).orElse(null))
                .country(place.map(IpLocationLookup.Location::country).orElse(null))
                .countryCode(place.map(IpLocationLookup.Location::countryCode).orElse(null))
                .latitude(place.map(IpLocationLookup.Location::latitude).orElse(null))
                .longitude(place.map(IpLocationLookup.Location::longitude).orElse(null))
                .network(place.map(IpLocationLookup.Location::network).orElse(null))
                .asn(place.map(IpLocationLookup.Location::asn).orElse(null))
                .ipVersion(recorded ? (s.getIpAddress().contains(":") ? "IPv6" : "IPv4") : null)
                .userAgent(recorded ? s.getUserAgent() : null)
                .loginTime(iso(s.getLoginTime()))
                .lastActivityTime(iso(s.getLastActivityTime()))
                .logoutTime(iso(s.getLogoutTime()))
                .active(open)
                .durationMinutes(duration)
                .build();
    }

    /** user_session times are LocalDateTime in the service's own zone. */
    private static Instant toInstant(LocalDateTime t) {
        return t.atZone(ZoneId.systemDefault()).toInstant();
    }

    private static LocalDateTime toLocal(Instant t) {
        return LocalDateTime.ofInstant(t, ZoneId.systemDefault());
    }

    private static String iso(LocalDateTime t) {
        return t == null ? null : toInstant(t).toString();
    }
}
