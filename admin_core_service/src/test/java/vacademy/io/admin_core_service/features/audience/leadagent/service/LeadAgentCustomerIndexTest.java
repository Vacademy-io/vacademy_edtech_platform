package vacademy.io.admin_core_service.features.audience.leadagent.service;

import org.junit.jupiter.api.Test;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;
import org.springframework.test.util.ReflectionTestUtils;

import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verifyNoInteractions;

class LeadAgentCustomerIndexTest {

    @Test
    void hostIsNormalised() {
        assertEquals("abcacademy.in", LeadAgentCustomerIndex.host("https://www.ABCAcademy.in/login?x=1"));
        assertEquals("learn.abcacademy.in", LeadAgentCustomerIndex.host("learn.abcacademy.in:8080/"));
        assertEquals("practice.ithinkersolympiad.com", LeadAgentCustomerIndex.host("practice.ithinkersolympiad.com/"));
        assertNull(LeadAgentCustomerIndex.host("localhost"));
        assertNull(LeadAgentCustomerIndex.host("  "));
        assertNull(LeadAgentCustomerIndex.host(null));
    }

    @Test
    void portalHostsIndexTheirOwnDomainButNeverASharedOne() {
        // The portal is the only URL many customers have: its parent is their domain.
        assertEquals(List.of("learn.abcacademy.in", "abcacademy.in"),
                LeadAgentCustomerIndex.domainKeys("https://learn.abcacademy.in"));
        assertEquals(List.of("abcacademy.co.in"), LeadAgentCustomerIndex.domainKeys("abcacademy.co.in"));
        // One customer on Wix must not make every Wix site a customer.
        assertEquals(List.of("foo.wixsite.com"), LeadAgentCustomerIndex.domainKeys("https://foo.wixsite.com/home"));
        // The default portal is ours, not the customer's.
        assertEquals(List.of(), LeadAgentCustomerIndex.domainKeys("https://learner.vacademy.io"));
        assertEquals(List.of(), LeadAgentCustomerIndex.domainKeys(null));
    }

    @Test
    void matchesSkipTheSellerItself() {
        LeadAgentCustomerIndex index = new LeadAgentCustomerIndex(mock(NamedParameterJdbcTemplate.class));
        LeadAgentCustomerIndex.Owner seller = new LeadAgentCustomerIndex.Owner("seller", "Vacademy Admin");
        LeadAgentCustomerIndex.Owner customer = new LeadAgentCustomerIndex.Owner("c1", "WiNNERS Institute");
        ReflectionTestUtils.setField(index, "snapshot", new LeadAgentCustomerIndex.Snapshot(Instant.now(),
                Map.of("9876512345", List.of(customer), "9000000000", List.of(seller)),
                Map.of("info@winners.in", List.of(customer)),
                Map.of("winners.in", List.of(customer))));

        LeadAgentCustomerIndex.Matches m = index.match("seller", Set.of("9876512345", "9000000000", "9111111111"),
                Set.of("info@winners.in"), Set.of("winners.in", "other.in"));
        assertEquals(Set.of("9876512345"), m.phones());
        assertEquals(Set.of("info@winners.in"), m.emails());
        assertEquals(Set.of("winners.in"), m.domains());
        assertEquals(Set.of("WiNNERS Institute"), m.names());

        assertTrue(index.match("seller", Set.of("9000000000"), Set.of(), Set.of()).isEmpty());
    }

    @Test
    void anIntakeServiceForAnotherInstituteNeverReadsTheIndex() {
        LeadAgentCustomerIndex index = mock(LeadAgentCustomerIndex.class);
        LeadAgentIntakeService service = new LeadAgentIntakeService(null, null, null, null, null, null,
                mock(org.springframework.transaction.PlatformTransactionManager.class));
        service.setCustomerIndex(index);
        service.setPlatformSellerIds("seller-1, seller-2");
        assertTrue(service.platformCustomers("someone-else", Set.of("9876512345"), Set.of(), List.of("x.in")).isEmpty());
        verifyNoInteractions(index);
    }
}
