package vacademy.io.auth_service.feature.login_sessions.service;

import com.maxmind.db.Reader;
import jakarta.annotation.PreDestroy;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;
import vacademy.io.auth_service.feature.login_sessions.util.ClientDevice;

import java.io.IOException;
import java.io.InputStream;
import java.net.HttpURLConnection;
import java.net.InetAddress;
import java.net.URI;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.time.Duration;
import java.time.Instant;
import java.time.YearMonth;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.zip.GZIPInputStream;

/**
 * City, state and country of an IP, from the free DB-IP "IP to City Lite" database (MaxMind DB
 * format, CC BY 4.0, https://db-ip.com). The same approach as admin-core's regional-pricing
 * country lookup: nothing is called per lookup, and no learner IP leaves our servers.
 *
 * <p>Used only when staff open a learner's Login Sessions tab, never on sign-in or on a request.
 * The database is fetched lazily in the background on the first lookup; until it is ready the
 * tab shows the IP without a place. Each pod keeps its own copy and refreshes it once it is older
 * than {@code max-age-days}.
 */
@Slf4j
@Component
public class IpLocationLookup {

    public enum Status { READY, LOADING, UNAVAILABLE }

    public record Location(String city, String region, String country, String countryCode) {
    }

    /** Off switch (env LOGIN_SESSIONS_GEOIP_ENABLED=false): the tab then shows IPs without places. */
    @Value("${login-sessions.geoip.enabled:true}")
    private boolean enabled = true;

    @Value("${login-sessions.geoip.url:https://download.db-ip.com/free/dbip-city-lite-%s.mmdb.gz}")
    private String urlTemplate;

    @Value("${login-sessions.geoip.path:${java.io.tmpdir}/vacademy-geoip/dbip-city-lite.mmdb}")
    private String path;

    @Value("${login-sessions.geoip.max-age-days:35}")
    private int maxAgeDays;

    /** After a failed download, wait this long before trying again (it is a large file). */
    private static final Duration RETRY_AFTER_FAILURE = Duration.ofHours(1);

    private volatile Reader reader;
    private volatile boolean failed;
    private volatile Instant failedAt;
    private final AtomicBoolean loading = new AtomicBoolean(false);
    private final ExecutorService loader = Executors.newSingleThreadExecutor(r -> {
        Thread t = new Thread(r, "geoip-city-loader");
        t.setDaemon(true);
        return t;
    });

    /** Whether places can be shown now; asking starts the background load when it has not run yet. */
    public Status status() {
        if (!enabled) {
            return Status.UNAVAILABLE;
        }
        if (reader != null) {
            return Status.READY;
        }
        loadInBackground();
        return failed && !loading.get() ? Status.UNAVAILABLE : Status.LOADING;
    }

    /** Place of a public IP, or empty (private IP, unknown, or database not ready). */
    public Optional<Location> locate(String ip) {
        InetAddress address = ClientDevice.publicAddress(ip);
        Reader current = reader;
        if (address == null || current == null) {
            return Optional.empty();
        }
        try {
            @SuppressWarnings("unchecked")
            Map<String, Object> record = current.get(address, Map.class);
            if (record == null) {
                return Optional.empty();
            }
            String city = englishName(record.get("city"));
            String region = record.get("subdivisions") instanceof List<?> subs && !subs.isEmpty()
                    ? englishName(subs.get(0)) : null;
            Object country = record.get("country");
            String countryName = englishName(country);
            String iso = country instanceof Map<?, ?> m && m.get("iso_code") instanceof String s ? s : null;
            if (city == null && region == null && countryName == null) {
                return Optional.empty();
            }
            return Optional.of(new Location(city, region, countryName, iso));
        } catch (Exception e) {
            log.debug("[GeoIP-city] lookup failed for an address: {}", e.getMessage());
            return Optional.empty();
        }
    }

    private static String englishName(Object node) {
        if (node instanceof Map<?, ?> map && map.get("names") instanceof Map<?, ?> names
                && names.get("en") instanceof String en && !en.isBlank()) {
            return en;
        }
        return null;
    }

    /** Starts loading the database once; callers never wait for it. */
    void loadInBackground() {
        Instant lastFailure = failedAt;
        if (lastFailure != null && Instant.now().isBefore(lastFailure.plus(RETRY_AFTER_FAILURE))) {
            return;
        }
        if (loading.compareAndSet(false, true)) {
            loader.submit(() -> {
                try {
                    openOrDownload();
                    failed = false;
                    failedAt = null;
                } catch (Exception e) {
                    failed = true;
                    failedAt = Instant.now();
                    log.warn("[GeoIP-city] city database unavailable, login sessions show IPs without a place: {}",
                            e.getMessage());
                } finally {
                    loading.set(false);
                }
            });
        }
    }

    /** Once a day per pod: refresh a database that is in use and has gone stale. */
    @Scheduled(cron = "${login-sessions.geoip.refresh-cron:0 50 2 * * ?}")
    void refreshIfStale() {
        if (reader != null && isStale(Path.of(path))) {
            loadInBackground();
        }
    }

    private void openOrDownload() throws IOException {
        Path file = Path.of(path);
        if (!Files.exists(file) || isStale(file)) {
            download(file);
        }
        Reader fresh = new Reader(file.toFile());
        Reader old = reader;
        reader = fresh;
        if (old != null) {
            try {
                old.close();
            } catch (IOException ignored) {
                // the old reader is no longer used
            }
        }
        log.info("[GeoIP-city] city database loaded from {}", file);
    }

    private boolean isStale(Path file) {
        try {
            Instant modified = Files.getLastModifiedTime(file).toInstant();
            return modified.isBefore(Instant.now().minus(Duration.ofDays(maxAgeDays)));
        } catch (IOException e) {
            return true;
        }
    }

    /** This month's file, or last month's while this month's is not published yet. */
    private void download(Path file) throws IOException {
        Files.createDirectories(file.getParent());
        IOException last = null;
        for (YearMonth month : new YearMonth[]{YearMonth.now(), YearMonth.now().minusMonths(1)}) {
            String url = String.format(urlTemplate, month);
            Path tmp = Files.createTempFile(file.getParent(), "dbip-city-", ".tmp");
            try {
                HttpURLConnection conn = (HttpURLConnection) URI.create(url).toURL().openConnection();
                conn.setConnectTimeout(15_000);
                conn.setReadTimeout(300_000);
                if (conn.getResponseCode() != 200) {
                    throw new IOException("HTTP " + conn.getResponseCode() + " for " + url);
                }
                try (InputStream in = new GZIPInputStream(conn.getInputStream())) {
                    Files.copy(in, tmp, StandardCopyOption.REPLACE_EXISTING);
                }
                Files.move(tmp, file, StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE);
                log.info("[GeoIP-city] downloaded {} ({} bytes)", url, Files.size(file));
                return;
            } catch (IOException e) {
                last = e;
                Files.deleteIfExists(tmp);
            }
        }
        throw last != null ? last : new IOException("city database download failed");
    }

    @PreDestroy
    void close() {
        loader.shutdownNow();
        Reader current = reader;
        if (current != null) {
            try {
                current.close();
            } catch (IOException ignored) {
                // shutting down
            }
        }
    }
}
