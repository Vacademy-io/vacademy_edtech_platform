package vacademy.io.admin_core_service.features.domain_routing.service;

import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;
import org.springframework.util.StringUtils;
import vacademy.io.admin_core_service.core.security.InstituteStaffCheck;
import vacademy.io.admin_core_service.features.domain_routing.entity.InstituteDomainRouting;
import vacademy.io.admin_core_service.features.domain_routing.repository.InstituteDomainRoutingRepository;
import vacademy.io.common.auth.model.CustomUserDetails;
import vacademy.io.common.exceptions.VacademyException;

import java.util.Arrays;
import java.util.Locale;
import java.util.Set;
import java.util.stream.Collectors;

/**
 * A portal's address answers for one institute. Whoever gives a routing row a new address, or moves a row to
 * another institute, is asked here first. Refused are
 * <ul>
 *   <li>an address another institute has, however its row is split into domain and subdomain;</li>
 *   <li>a whole domain ({@code *}) with an address of another institute on it, and an address on a domain that
 *       another institute has as a whole: either row would answer for the other one's portal. An admin of that
 *       institute may do it, as a group of institutes does on its own domain;</li>
 *   <li>a domain under which anybody can have a name ({@code co.in}) as a whole;</li>
 *   <li>the platform's own domain as a whole, and the names on it the platform answers at itself. Only a
 *       platform super admin may set those up.</li>
 * </ul>
 * {@code localhost} is every developer's own and is not looked at.
 */
@Slf4j
@Component
public class PortalAddressRule {

    static final String IN_USE = "This address is already in use. Please choose another one.";
    static final String WHOLE_DOMAIN = "*";
    static final String PLATFORM_NAMES = "www,dash,learner,teacher,admin,app,api,ai,auth,backend,backend-stage,demo,docs,"
            + "help,support,status,mail,meet,live,media,cdn,static,u,preview,stage,staging,dev";

    /** Suffixes under which registries give names to anybody, as far as institutes use them. */
    private static final Set<String> SHARED_SUFFIXES = Set.of("co.in", "org.in", "net.in", "gen.in", "firm.in", "ind.in",
            "ac.in", "edu.in", "res.in", "gov.in", "nic.in", "co.uk", "org.uk", "ac.uk", "sch.uk", "com.au", "edu.au",
            "org.au", "net.au", "com.np", "edu.np", "org.np", "com.bd", "edu.bd", "com.pk", "edu.pk", "co.za", "ac.za",
            "co.nz", "ac.nz", "com.sg", "edu.sg", "com.my", "edu.my", "co.ae", "ac.ae", "com.sa", "edu.sa", "com.ng",
            "edu.ng", "co.ke", "ac.ke", "com.br", "edu.br", "com.lk", "edu.lk", "pages.dev", "workers.dev",
            "web.app", "firebaseapp.com", "github.io", "netlify.app", "vercel.app", "herokuapp.com");

    private final InstituteDomainRoutingRepository rows;
    private final InstituteStaffCheck staff;
    private final String platformDomain;
    private final Set<String> platformNames;

    public PortalAddressRule(InstituteDomainRoutingRepository rows, InstituteStaffCheck staff,
                             @Value("${vacademy.base.domain:vacademy.io}") String platformDomain,
                             @Value("${portal.address.platform-names:" + PLATFORM_NAMES + "}") String platformNames) {
        this.rows = rows;
        this.staff = staff;
        this.platformDomain = plain(platformDomain);
        this.platformNames = Arrays.stream(platformNames.split(",")).map(PortalAddressRule::plain)
                .filter(name -> !name.isEmpty()).collect(Collectors.toUnmodifiableSet());
    }

    /**
     * Refuses an address that is not free for this institute.
     *
     * @param rowId the row that is to get the address; null for a new row
     */
    public void requireFree(CustomUserDetails user, String rowId, String instituteId, String domain, String subdomain) {
        String on = plain(domain);
        String name = plain(subdomain);
        if (on.isEmpty() || name.isEmpty() || on.equals("localhost") || on.endsWith(".localhost")) {
            return;
        }
        boolean whole = WHOLE_DOMAIN.equals(name);
        String host = hostOf(on, name);
        if (!staff.isPlatformSuperAdmin(user)) {
            if (host.equals(platformDomain) || on.equals(platformDomain) && platformNames.contains(name)) {
                refuse(user, instituteId, "platform_name");
            }
            if (whole && (SHARED_SUFFIXES.contains(on) || !on.contains("."))) {
                refuse(user, instituteId, "shared_suffix");
            }
        }
        // The domain a row may have this host, or a domain above it, stored under.
        for (String above = host; above.contains("."); above = above.substring(above.indexOf('.') + 1)) {
            for (InstituteDomainRouting row : rows.findByDomain(above)) {
                String owner = plainId(row.getInstituteId());
                if (owner.isEmpty() || owner.equals(plainId(instituteId)) || row.getId() != null && row.getId().equals(rowId)) {
                    continue;
                }
                String theirs = plain(row.getSubdomain());
                boolean sameHost = host.equals(hostOf(above, theirs));
                boolean covered = WHOLE_DOMAIN.equals(theirs);
                boolean covers = whole && above.equals(on);
                if ((sameHost || covered || covers) && !staff.isAdminIn(user, owner)) {
                    refuse(user, instituteId, sameHost ? "same_address" : covered ? "their_whole_domain" : "address_on_it");
                }
            }
        }
    }

    /** Whether the row already has this address and belongs to this institute; then there is nothing to ask. */
    public static boolean keepsAddress(InstituteDomainRouting row, String instituteId, String domain, String subdomain) {
        return plain(row.getDomain()).equals(plain(domain)) && plain(row.getSubdomain()).equals(plain(subdomain))
                && plainId(row.getInstituteId()).equals(plainId(instituteId));
    }

    private void refuse(CustomUserDetails user, String instituteId, String reason) {
        log.warn("PORTAL_ADDRESS_REFUSED reason={} user={} institute={}", reason,
                InstituteStaffCheck.logId(user == null ? null : user.getUserId()), InstituteStaffCheck.logId(instituteId));
        throw new VacademyException(IN_USE);
    }

    private static String hostOf(String domain, String subdomain) {
        return WHOLE_DOMAIN.equals(subdomain) ? domain : subdomain + "." + domain;
    }

    private static String plain(String part) {
        return StringUtils.hasText(part) ? part.trim().toLowerCase(Locale.ROOT) : "";
    }

    private static String plainId(String id) {
        return id == null ? "" : id.trim();
    }
}
