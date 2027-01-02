package vacademy.io.media_service.security;

import org.junit.jupiter.api.Test;
import vacademy.io.common.exceptions.VacademyException;

import java.util.Optional;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

class ShortLinkDestinationGuardTest {

    private final InstituteLinkHosts hosts = mock(InstituteLinkHosts.class);

    private ShortLinkDestinationGuard guard(String mode) {
        when(hosts.hostsOf("inst-1")).thenReturn(Optional.of(Set.of("learn.example-school.com", "example-school.org")));
        when(hosts.hostsOf("inst-down")).thenReturn(Optional.empty());
        return new ShortLinkDestinationGuard(mode, "vacademy.io", hosts);
    }

    @Test
    void nonWebSchemesAreAlwaysRefused() {
        for (String mode : new String[]{"log", "enforce"}) {
            ShortLinkDestinationGuard g = guard(mode);
            for (String bad : new String[]{"javascript:alert(1)", " JavaScript:alert(1)", "java\tscript:alert(1)",
                    "data:text/html,<b>x</b>", "file:///etc/hosts", "vbscript:x"}) {
                assertThrows(VacademyException.class, () -> g.check(bad, "inst-1", false), bad);
                assertThrows(VacademyException.class, () -> g.check(bad, "inst-1", true), bad + " internal");
            }
        }
    }

    @Test
    void blankDestinationIsRefused() {
        assertThrows(VacademyException.class, () -> guard("log").check("  ", "inst-1", false));
    }

    @Test
    void platformAndInstituteHostsPassInEnforceMode() {
        ShortLinkDestinationGuard g = guard("enforce");
        assertDoesNotThrow(() -> g.check("https://vacademy.io/x", null, false));
        assertDoesNotThrow(() -> g.check("https://learner.vacademy.io/courses?id=1", "inst-1", false));
        assertDoesNotThrow(() -> g.check("https://learn.example-school.com/c/abc", "inst-1", false));
        assertDoesNotThrow(() -> g.check("https://www.example-school.org/", "inst-1", false));
        assertDoesNotThrow(() -> g.check("https://LEARN.Example-School.com./x y", "inst-1", false));
    }

    @Test
    void foreignHostIsLoggedOnlyInLogMode() {
        ShortLinkDestinationGuard g = guard("log");
        assertFalse(g.isEnforcing());
        assertDoesNotThrow(() -> g.check("https://evil.test/phish", "inst-1", false));
        assertDoesNotThrow(() -> g.check("https://evil.test/phish", null, false));
        assertDoesNotThrow(() -> g.check("//evil.test/phish", "inst-1", false));
    }

    @Test
    void foreignHostIsRefusedWhenEnforcing() {
        ShortLinkDestinationGuard g = guard("enforce");
        assertThrows(VacademyException.class, () -> g.check("https://evil.test/phish", "inst-1", false));
        assertThrows(VacademyException.class, () -> g.check("https://vacademy.io.evil.test/", "inst-1", false));
        assertThrows(VacademyException.class, () -> g.check("https://user@evil.test/", "inst-1", false));
        assertThrows(VacademyException.class, () -> g.check("https://evil.test/", null, false));
        assertThrows(VacademyException.class, () -> g.check("//evil.test/phish", "inst-1", false));
    }

    @Test
    void internalCallersSkipTheHostCheck() {
        assertDoesNotThrow(() -> guard("enforce").check("https://forms.example.net/f", "inst-1", true));
    }

    @Test
    void unknownInstituteHostsNeverRefuse() {
        assertDoesNotThrow(() -> guard("enforce").check("https://elsewhere.test/", "inst-down", false));
    }

    @Test
    void hostParsing() {
        assertEquals("a.b.com", ShortLinkDestinationGuard.hostOf("https://A.b.com:8443/x?y#z"));
        assertEquals("a.b.com", ShortLinkDestinationGuard.hostOf("https://a.b.com/path with space"));
        assertEquals("evil.test", ShortLinkDestinationGuard.hostOf("https://good.com@evil.test/"));
        assertNull(ShortLinkDestinationGuard.hostOf("no-scheme.com/x"));
    }

    @Test
    void platformFileHostsPassInEnforceModeWithoutInstitute() {
        ShortLinkDestinationGuard g = new ShortLinkDestinationGuard("enforce", "vacademy.io",
                "https://cdn-files.example.net, public-files.s3.amazonaws.com, .s3.amazonaws.com", hosts);
        assertDoesNotThrow(() -> g.check("https://cdn-files.example.net/TRAINING/v.mp4", null, false));
        assertDoesNotThrow(() -> g.check("https://public-files.s3.amazonaws.com/a.pdf", null, false));
        // An unset bucket name must not let every bucket through.
        assertThrows(VacademyException.class, () -> g.check("https://other.s3.amazonaws.com/a", null, false));
        assertThrows(VacademyException.class, () -> g.check("https://other-cdn.example.net/a", null, false));
    }
}
