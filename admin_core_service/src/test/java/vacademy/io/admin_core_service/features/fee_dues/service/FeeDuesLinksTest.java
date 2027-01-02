package vacademy.io.admin_core_service.features.fee_dues.service;

import org.junit.jupiter.api.Test;
import vacademy.io.common.exceptions.VacademyException;

import java.nio.charset.StandardCharsets;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;

import static org.junit.jupiter.api.Assertions.*;

class FeeDuesLinksTest {

    private static final String USER = "1b91a6d1-0000-4000-8000-000000000001";
    private static final byte[] KEY = "test-key".getBytes(StandardCharsets.UTF_8);

    private static FeeDuesLinks at(Instant now) {
        return new FeeDuesLinks(KEY, "https://learner.vacademy.io", Clock.fixed(now, ZoneOffset.UTC));
    }

    @Test
    void signedLinkOpensToTheLearnerAndBuildsTheUrl() {
        FeeDuesLinks links = at(Instant.parse("2026-12-21T00:00:00Z"));
        String ref = links.sign(USER);
        assertEquals(USER, links.open(ref));
        assertTrue(links.payAllLink("nrithya.example.com/", USER, "inst")
                .startsWith("https://nrithya.example.com/pay/dues/" + USER + "-"));
        assertTrue(links.payAllLink(null, USER, "inst").endsWith("?instituteId=inst"));
    }

    @Test
    void changedOrForeignOrExpiredReferencesAreRefused() {
        FeeDuesLinks links = at(Instant.parse("2026-12-21T00:00:00Z"));
        String ref = links.sign(USER);
        String other = "2b91a6d1-0000-4000-8000-000000000002" + ref.substring(USER.length());
        assertThrows(VacademyException.class, () -> links.open(other));
        assertThrows(VacademyException.class, () -> links.open(USER));
        FeeDuesLinks otherKey = new FeeDuesLinks("x".getBytes(StandardCharsets.UTF_8), "", Clock.systemUTC());
        assertThrows(VacademyException.class, () -> otherKey.open(ref));
        FeeDuesLinks later = at(Instant.parse("2027-03-01T00:00:00Z"));
        assertThrows(VacademyException.class, () -> later.open(ref));
    }
}
