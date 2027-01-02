package vacademy.io.admin_core_service.features.audience.leadagent.service;

import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.jdbc.core.namedparam.MapSqlParameterSource;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;
import org.springframework.stereotype.Component;

import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Collection;
import java.util.HashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

/**
 * The institutes already on this platform, by phone, email and website/portal domain, so the
 * platform's own Lead Agent does not prospect its customers (a paying institute is not a lead in
 * the seller's CRM, so the existing-contacts check never saw them).
 *
 * <p>The whole {@code institutes} table is read at most once per {@link #TTL} and only when a
 * seller institute asks; every other Lead Agent never touches it.
 *
 * <p>Domains: every host of an institute's website and portal URLs is indexed with each parent
 * of two labels or more ({@code learn.abcacademy.in} indexes {@code abcacademy.in} too), so the
 * Lead Agent's registered domain finds a customer whose only stored URL is its portal. Parents
 * that are shared hosting or this platform's own domains are never indexed: one customer on
 * {@code foo.wixsite.com} must not make every Wix site a customer.
 */
@Component
@RequiredArgsConstructor
@Slf4j
public class LeadAgentCustomerIndex {

    static final Duration TTL = Duration.ofMinutes(10);

    /** This platform's own domains: a host on them (the default learner portal) is never a customer's. */
    static final Set<String> OWN_PLATFORM = Set.of("vacademy.io", "telleo.ai");

    /** Hosts many unrelated sites share. */
    static final Set<String> SHARED_HOSTS = Set.of(
            "wixsite.com", "wix.com", "blogspot.com", "blogspot.in", "wordpress.com", "weebly.com",
            "godaddysites.com", "business.site", "sites.google.com", "google.com", "github.io",
            "netlify.app", "vercel.app", "webflow.io", "myshopify.com", "squarespace.com",
            "web.app", "firebaseapp.com", "herokuapp.com", "azurewebsites.net", "cloudfront.net",
            "amazonaws.com", "co.in", "co.uk", "com.au", "org.in", "ac.in", "edu.in", "net.in",
            "classplusapp.com", "teachmint.com", "graphy.com", "learnyst.com", "edmingle.com",
            "exlyapp.com", "tagmango.com", "spayee.com", "mykajabi.com", "teachable.com",
            "thinkific.com", "mylearnworlds.com", "facebook.com", "instagram.com", "linktr.ee");

    private static final String SQL = """
            SELECT id, name, mobile_number, email, website_url, learner_portal_base_url,
                   teacher_portal_base_url, admin_portal_base_url
            FROM institutes
            """;

    private final NamedParameterJdbcTemplate jdbc;

    private volatile Snapshot snapshot;

    record Owner(String id, String name) {}

    record Snapshot(Instant builtAt,
                    Map<String, List<Owner>> phones,
                    Map<String, List<Owner>> emails,
                    Map<String, List<Owner>> domains) {}

    /** The asked-for keys that belong to an institute on the platform other than {@code sellerId}. */
    public record Matches(Set<String> phones, Set<String> emails, Set<String> domains, Set<String> names) {
        public boolean isEmpty() {
            return phones.isEmpty() && emails.isEmpty() && domains.isEmpty();
        }
    }

    public Matches match(String sellerId, Collection<String> last10Phones, Collection<String> lowerEmails,
                         Collection<String> domains) {
        Snapshot s = current();
        Set<String> names = new LinkedHashSet<>();
        Set<String> p = hits(s.phones(), last10Phones, sellerId, names);
        Set<String> e = hits(s.emails(), lowerEmails, sellerId, names);
        Set<String> d = hits(s.domains(), domains, sellerId, names);
        return new Matches(p, e, d, names);
    }

    private static Set<String> hits(Map<String, List<Owner>> index, Collection<String> keys, String sellerId,
                                    Set<String> names) {
        Set<String> out = new LinkedHashSet<>();
        if (keys == null) return out;
        for (String k : keys) {
            List<Owner> owners = k == null ? null : index.get(k);
            if (owners == null) continue;
            for (Owner o : owners) {
                if (o.id().equals(sellerId)) continue;
                out.add(k);
                if (o.name() != null && !o.name().isBlank()) names.add(o.name().trim());
            }
        }
        return out;
    }

    private Snapshot current() {
        Snapshot s = snapshot;
        if (s != null && s.builtAt().plus(TTL).isAfter(Instant.now())) return s;
        synchronized (this) {
            s = snapshot;
            if (s != null && s.builtAt().plus(TTL).isAfter(Instant.now())) return s;
            snapshot = s = build();
            return s;
        }
    }

    private Snapshot build() {
        Map<String, List<Owner>> phones = new HashMap<>();
        Map<String, List<Owner>> emails = new HashMap<>();
        Map<String, List<Owner>> domains = new HashMap<>();
        jdbc.query(SQL, new MapSqlParameterSource(), rs -> {
            Owner o = new Owner(rs.getString("id"), rs.getString("name"));
            add(phones, LeadAgentContactLookup.last10(rs.getString("mobile_number")), o);
            add(emails, LeadAgentContactLookup.normEmail(rs.getString("email")), o);
            for (String col : List.of("website_url", "learner_portal_base_url", "teacher_portal_base_url",
                    "admin_portal_base_url")) {
                for (String d : domainKeys(rs.getString(col))) add(domains, d, o);
            }
        });
        log.info("Lead Agent customer index built: {} phones, {} emails, {} domains",
                phones.size(), emails.size(), domains.size());
        return new Snapshot(Instant.now(), phones, emails, domains);
    }

    private static void add(Map<String, List<Owner>> index, String key, Owner o) {
        if (key == null || key.isEmpty()) return;
        index.computeIfAbsent(key, k -> new ArrayList<>(1)).add(o);
    }

    /** The URL's host and each parent of two labels or more, minus shared hosts. Empty when unusable. */
    static List<String> domainKeys(String url) {
        String host = host(url);
        List<String> out = new ArrayList<>();
        if (host == null) return out;
        for (String own : OWN_PLATFORM) {
            if (host.equals(own) || host.endsWith("." + own)) return out;
        }
        String h = host;
        while (h.indexOf('.') > 0) {
            if (SHARED_HOSTS.contains(h)) break; // never index a shared host or anything above it
            out.add(h);
            h = h.substring(h.indexOf('.') + 1);
        }
        return out;
    }

    /** Lower-case host without scheme, path, port or a leading www, or null. */
    static String host(String url) {
        if (url == null) return null;
        String s = url.trim().toLowerCase(Locale.ROOT);
        int scheme = s.indexOf("://");
        if (scheme >= 0) s = s.substring(scheme + 3);
        int end = s.length();
        for (char c : new char[]{'/', '?', '#', ':'}) {
            int i = s.indexOf(c);
            if (i >= 0 && i < end) end = i;
        }
        s = s.substring(0, end);
        if (s.startsWith("www.")) s = s.substring(4);
        return s.indexOf('.') > 0 && s.matches("[a-z0-9.-]+") ? s : null;
    }

    /** A prospect's domain as the index keys it (lower-case, no www), or null. */
    public static String normDomain(String domain) {
        return host(domain);
    }
}
