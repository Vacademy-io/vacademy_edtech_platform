package vacademy.io.admin_core_service.features.audience;

import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import vacademy.io.admin_core_service.features.audience.entity.Audience;
import vacademy.io.admin_core_service.features.audience.repository.AudienceRepository;
import vacademy.io.admin_core_service.features.audience.repository.AudienceResponseRepository;
import vacademy.io.admin_core_service.features.audience.service.LeadDedupSettingService;
import vacademy.io.admin_core_service.features.audience.service.LeadDedupSettingService.CentreSettings;
import vacademy.io.admin_core_service.features.audience.service.LeadDedupSettingService.DedupAction;
import vacademy.io.admin_core_service.features.audience.service.LeadDedupSettingService.DedupField;
import vacademy.io.admin_core_service.features.audience.service.LeadDedupSettingService.DedupScope;
import vacademy.io.admin_core_service.features.audience.service.LeadDedupSettingService.DedupSettings;
import vacademy.io.admin_core_service.features.audience.service.LeadDeduplicationService;
import vacademy.io.admin_core_service.features.institute.repository.InstituteRepository;
import vacademy.io.common.institute.entity.Institute;

import java.lang.reflect.Field;
import java.util.List;
import java.util.Optional;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

/**
 * The "same centre" duplicate scope: which lists and centres a check covers for a list set to a
 * centre and for a list with none, under each of its two switches, and that the other scopes
 * never read a list's centre.
 */
class LeadDeduplicationCentreScopeTest {

    private LeadDeduplicationService service;
    private AudienceResponseRepository responses;
    private AudienceRepository lists;
    private LeadDedupSettingService settings;

    @BeforeEach
    void setUp() throws Exception {
        service = new LeadDeduplicationService();
        for (Field f : LeadDeduplicationService.class.getDeclaredFields()) {
            if (f.isAnnotationPresent(Autowired.class)) {
                f.setAccessible(true);
                f.set(service, mock(f.getType()));
            }
        }
        responses = (AudienceResponseRepository) get("audienceResponseRepository");
        lists = (AudienceRepository) get("audienceRepository");
        settings = (LeadDedupSettingService) get("leadDedupSettingService");
        list("list-jaipur", "centre-jaipur");
        list("list-head-office", null);
    }

    private Object get(String field) throws Exception {
        Field f = LeadDeduplicationService.class.getDeclaredField(field);
        f.setAccessible(true);
        return f.get(service);
    }

    private void list(String id, String centre) {
        Audience audience = new Audience();
        audience.setId(id);
        audience.setSubOrgId(centre);
        when(lists.findByIdAndInstituteId(id, "inst-1")).thenReturn(Optional.of(audience));
    }

    private void centreScope(DedupField field, DedupAction action, boolean matchNoCentreLeads,
            boolean noCentreMatchesAll) {
        when(settings.get("inst-1")).thenReturn(new DedupSettings(true, field, DedupScope.CENTRE, List.of(),
                action, LeadDedupSettingService.DEFAULT_REPEAT_LEAD,
                new CentreSettings(matchNoCentreLeads, noCentreMatchesAll)));
    }

    @Test
    void aCentreListIsCheckedAgainstItsOwnCentreAndItself() {
        centreScope(DedupField.PHONE, DedupAction.REJECT, false, false);
        when(responses.existsInDedupScopeByPhoneLast10("inst-1", "list-jaipur", "centre-jaipur", "9876543210", null))
                .thenReturn(true);

        var match = service.checkDuplicate("inst-1", "list-jaipur", "p@x.com", "+91 98765 43210");

        assertEquals("A lead with this phone number already exists in this centre.",
                match.orElseThrow().rejectionMessage());
        verify(responses, never()).existsByInstituteIdAndPhoneLast10(any(), any(), any());
    }

    @Test
    void aCentreListAlsoSeesLeadsOfNoCentreWhenSwitchedOn() {
        centreScope(DedupField.EMAIL, DedupAction.REJECT, true, false);
        when(responses.existsInDedupScopeByEmail("inst-1", "list-jaipur", "centre-jaipur,NONE", "p@x.com", null))
                .thenReturn(true);

        assertTrue(service.checkDuplicate("inst-1", "list-jaipur", " p@x.com ", null).isPresent());
    }

    @Test
    void aListWithNoCentreIsCheckedAgainstLeadsOfNoCentre() {
        centreScope(DedupField.PHONE, DedupAction.REJECT, true, false);
        when(responses.existsInDedupScopeByPhoneLast10("inst-1", "list-head-office", "NONE", "9876543210", null))
                .thenReturn(true);

        assertEquals("A lead with this phone number already exists among the leads of no centre.",
                service.checkDuplicate("inst-1", "list-head-office", null, "9876543210")
                        .orElseThrow().rejectionMessage());
    }

    @Test
    void aListWithNoCentreIsCheckedAgainstEveryCentreWhenSwitchedOn() {
        centreScope(DedupField.PHONE, DedupAction.REJECT, false, true);
        when(responses.existsByInstituteIdAndPhoneLast10("inst-1", "9876543210", null)).thenReturn(true);

        assertEquals("A lead with this phone number already exists in this institute.",
                service.checkDuplicate("inst-1", "list-head-office", null, "9876543210")
                        .orElseThrow().rejectionMessage());
        verify(responses, never()).existsInDedupScopeByPhoneLast10(any(), any(), any(), any(), any());

        // ...while a centre's own list keeps to its centre.
        assertFalse(service.checkDuplicate("inst-1", "list-jaipur", null, "9876543210").isPresent());
        verify(responses).existsInDedupScopeByPhoneLast10("inst-1", "list-jaipur", "centre-jaipur", "9876543210", null);
    }

    @Test
    void theRepeatLookupsUseTheSameCentreScope() {
        centreScope(DedupField.PHONE, DedupAction.ALLOW_REASSIGN, false, false);
        when(responses.findPreviousCounsellorIdByPhoneLast10("inst-1", "list-jaipur", "centre-jaipur",
                "9876543210", "resp-new")).thenReturn(List.of("counsellor-jaipur"));
        AudienceResponseRepository.PrimaryLeadRow primary = mock(AudienceResponseRepository.PrimaryLeadRow.class);
        when(responses.findPrimaryLeadByPhoneLast10("inst-1", "list-jaipur", "centre-jaipur",
                "9876543210", "resp-new")).thenReturn(List.of(primary));

        assertEquals(Optional.of("counsellor-jaipur"),
                service.findPreviousCounsellorId("inst-1", "list-jaipur", null, "9876543210", "resp-new"));
        assertEquals(Optional.of(primary),
                service.findPrimaryLead("inst-1", "list-jaipur", null, "9876543210", "resp-new"));
        // The lookups of the other scopes are never used for a centre.
        verify(responses, never()).findPreviousCounsellorIdByPhoneLast10(any(), any(), any(), any());
        verify(responses, never()).findPrimaryLeadByPhoneLast10(any(), any(), any(), any());
    }

    @Test
    void aListWhoseCentreCannotBeReadIsCheckedAloneAndAMissingListNotAtAll() {
        centreScope(DedupField.PHONE, DedupAction.REJECT, true, true);
        when(lists.findByIdAndInstituteId("list-broken", "inst-1")).thenThrow(new IllegalStateException("down"));
        when(responses.existsInDedupScopeByPhoneLast10("inst-1", "list-broken", null, "9876543210", null))
                .thenReturn(true);

        assertEquals("A lead with this phone number already exists in this lead list.",
                service.checkDuplicate("inst-1", "list-broken", null, "9876543210").orElseThrow().rejectionMessage());
        assertFalse(service.checkDuplicate("inst-1", null, null, "9876543210").isPresent());
        verify(responses, never()).existsByInstituteIdAndPhoneLast10(any(), any(), any());
    }

    @Test
    void theOtherScopesNeverReadAListsCentre() {
        when(settings.get("inst-1")).thenReturn(new DedupSettings(true, DedupField.PHONE, DedupScope.INSTITUTE,
                List.of(), DedupAction.ALLOW_REASSIGN, LeadDedupSettingService.DEFAULT_REPEAT_LEAD));

        service.checkDuplicate("inst-1", "list-jaipur", null, "9876543210");
        service.findPrimaryLead("inst-1", "list-jaipur", null, "9876543210", "resp-new");

        verifyNoInteractions(lists);
        verify(responses).findPrimaryLeadByPhoneLast10("inst-1", null, "9876543210", "resp-new");
    }

    @Test
    void theSettingIsReadWithBothSwitchesOffUnlessSaved() throws Exception {
        assertEquals(new CentreSettings(false, false), read("""
                {"enabled": true, "field": "PHONE", "scope": "CENTRE"}""").centre());
        DedupSettings saved = read("""
                {"enabled": true, "field": "PHONE", "scope": "centre",
                 "centre": {"matchNoCentreLeads": true, "noCentreMatchesAll": true}}""");
        assertEquals(DedupScope.CENTRE, saved.scope());
        assertEquals(new CentreSettings(true, true), saved.centre());
        // A scope this build does not know stays the narrowest one.
        assertEquals(DedupScope.CAMPAIGN, read("""
                {"enabled": true, "scope": "REGION"}""").scope());
    }

    private static DedupSettings read(String dedupJson) {
        InstituteRepository institutes = mock(InstituteRepository.class);
        Institute institute = new Institute();
        institute.setSetting("{\"setting\": {\"LEAD_SETTING\": {\"data\": {\"dedup\": " + dedupJson + "}}}}");
        when(institutes.findById("inst-1")).thenReturn(Optional.of(institute));
        return new LeadDedupSettingService(institutes, new ObjectMapper()).get("inst-1");
    }
}
