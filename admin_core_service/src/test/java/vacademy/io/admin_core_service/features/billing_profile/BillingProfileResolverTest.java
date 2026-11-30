package vacademy.io.admin_core_service.features.billing_profile;

import org.junit.jupiter.api.Test;
import vacademy.io.admin_core_service.features.billing_profile.dto.BillingProfileSnapshot;
import vacademy.io.admin_core_service.features.billing_profile.entity.BillingProfile;
import vacademy.io.admin_core_service.features.billing_profile.repository.BillingProfileRepository;
import vacademy.io.admin_core_service.features.billing_profile.service.BillingProfileResolver;
import vacademy.io.common.institute.entity.Institute;

import java.util.Map;
import java.util.Optional;
import java.util.concurrent.atomic.AtomicInteger;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNotSame;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/** Which billing profile applies to a record: the centre's, else the institute default, else none. */
class BillingProfileResolverTest {

    private static final String INSTITUTE = "inst-1";

    private final BillingProfileRepository repository = mock(BillingProfileRepository.class);
    private final BillingProfileResolver resolver = new BillingProfileResolver(repository);

    private static BillingProfile profile(String id, String prefix) {
        BillingProfile p = new BillingProfile();
        p.setId(id);
        p.setInstituteId(INSTITUTE);
        p.setName("Profile " + id);
        p.setLegalName("Legal " + id);
        p.setNumberPrefix(prefix);
        p.setSeriesKey("key" + id);
        return p;
    }

    @Test
    void anInstituteWithNoProfileGetsNoneAndTheCentreIsNeverWorkedOut() {
        when(repository.countActive(INSTITUTE)).thenReturn(0L);
        AtomicInteger asked = new AtomicInteger();
        assertNull(resolver.resolve(INSTITUTE, () -> {
            asked.incrementAndGet();
            return "centre-a";
        }));
        assertEquals(0, asked.get());
        verify(repository, never()).findActiveForCentre(anyString(), anyString());
        verify(repository, never()).findActiveDefault(anyString());
        assertFalse(resolver.hasProfiles(INSTITUTE));
    }

    @Test
    void theCentresOwnProfileComesFirst() {
        when(repository.countActive(INSTITUTE)).thenReturn(2L);
        when(repository.findActiveForCentre(INSTITUTE, "centre-a")).thenReturn(Optional.of(profile("a", "A/")));
        when(repository.findActiveDefault(INSTITUTE)).thenReturn(Optional.of(profile("d", "HO/")));
        BillingProfileSnapshot found = resolver.resolve(INSTITUTE, () -> "centre-a");
        assertEquals("a", found.getProfileId());
        assertEquals("A/", found.getNumberPrefix());
        assertTrue(found.hasOwnSeries());
    }

    @Test
    void aCentreWithoutOneAndHeadOfficeUseTheDefault() {
        when(repository.countActive(INSTITUTE)).thenReturn(1L);
        when(repository.findActiveForCentre(INSTITUTE, "centre-b")).thenReturn(Optional.empty());
        when(repository.findActiveDefault(INSTITUTE)).thenReturn(Optional.of(profile("d", null)));
        assertEquals("d", resolver.resolve(INSTITUTE, "centre-b").getProfileId());
        assertEquals("d", resolver.resolve(INSTITUTE, (String) null).getProfileId());
        assertFalse(resolver.resolve(INSTITUTE, (String) null).hasOwnSeries(), "no prefix: the institute's series");
    }

    @Test
    void noCentreProfileAndNoDefaultMeansNone() {
        when(repository.countActive(INSTITUTE)).thenReturn(1L);
        when(repository.findActiveForCentre(any(), any())).thenReturn(Optional.empty());
        when(repository.findActiveDefault(INSTITUTE)).thenReturn(Optional.empty());
        assertNull(resolver.resolve(INSTITUTE, "centre-b"));
        assertNull(resolver.resolve(INSTITUTE, (String) null));
    }

    @Test
    void aFailedLookupAnswersNoneRatherThanFailingTheDocument() {
        when(repository.countActive(INSTITUTE)).thenThrow(new IllegalStateException("down"));
        assertNull(resolver.resolve(INSTITUTE, () -> "centre-a"));
        assertNull(resolver.resolve(null, "centre-a"));
    }

    @Test
    void theSnapshotSurvivesStorageAndCarriesTheIdentity() {
        BillingProfile p = profile("a", "A/");
        p.setTaxId("29ABCDE1234F1Z5");
        p.setTaxIdLabel("GSTIN");
        p.setTaxIdsJson("[{\"label\":\"PAN\",\"value\":\"ABCDE1234F\"}]");
        p.setOfflinePaymentModes("CASH, upi");
        BillingProfileSnapshot snapshot = BillingProfileResolver.snapshotOf(p);
        Map<String, Object> stored = BillingProfileResolver.toStored(snapshot);
        BillingProfileSnapshot back = BillingProfileResolver.fromStored(stored);
        assertEquals(snapshot.getProfileId(), back.getProfileId());
        assertEquals("Legal a", back.getLegalName());
        assertEquals(2, back.allTaxIds().size());
        assertEquals("GSTIN", back.allTaxIds().get(0).getLabel());
        assertTrue(back.acceptsOfflineMode("cash"));
        assertTrue(back.acceptsOfflineMode("UPI"));
        assertFalse(back.acceptsOfflineMode("CHEQUE"));
        assertNull(BillingProfileResolver.fromStored(null));
        assertNull(BillingProfileResolver.fromStored("not a map"));
    }

    @Test
    void theOverlayIsACopyAndBlankFieldsKeepTheInstitutesValues() {
        Institute institute = new Institute();
        institute.setId(INSTITUTE);
        institute.setInstituteName("Head Office");
        institute.setAddress("1 Main Road");
        institute.setCity("Delhi");
        institute.setEmail("ho@example.test");
        institute.setLogoFileId("logo-ho");

        BillingProfileSnapshot seller = BillingProfileSnapshot.builder()
                .legalName("Centre Legal Pvt Ltd").addressLine("9 Lake View").city("Pune").build();
        Institute shown = seller.overlayOn(institute);
        assertNotSame(institute, shown);
        assertEquals(INSTITUTE, shown.getId());
        assertEquals("Centre Legal Pvt Ltd", shown.getInstituteName());
        assertEquals("9 Lake View", shown.getAddress());
        assertEquals("Pune", shown.getCity());
        assertEquals("ho@example.test", shown.getEmail(), "blank contact: the institute's");
        assertEquals("logo-ho", shown.getLogoFileId(), "blank logo: the institute's");
        // the institute row itself is untouched
        assertEquals("Head Office", institute.getInstituteName());
        assertEquals("Delhi", institute.getCity());

        BillingProfileSnapshot identityOnly = BillingProfileSnapshot.builder().taxId("X").build();
        Institute same = identityOnly.overlayOn(institute);
        assertEquals("Head Office", same.getInstituteName());
        assertEquals("1 Main Road", same.getAddress());
        assertNotNull(same);
    }
}
