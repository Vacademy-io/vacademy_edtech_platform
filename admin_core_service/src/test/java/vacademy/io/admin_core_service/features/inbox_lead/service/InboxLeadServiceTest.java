package vacademy.io.admin_core_service.features.inbox_lead.service;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import vacademy.io.admin_core_service.features.audience.dto.LeadVisibility;
import vacademy.io.admin_core_service.features.audience.service.LeadVisibilityResolver;
import vacademy.io.admin_core_service.features.auth_service.service.AuthService;
import vacademy.io.admin_core_service.features.inbox_lead.client.UserMobileClient;
import vacademy.io.admin_core_service.features.inbox_lead.client.UserMobileClient.UserMobile;
import vacademy.io.admin_core_service.features.inbox_lead.dto.InboxLeadByPhonesRequest;
import vacademy.io.admin_core_service.features.inbox_lead.dto.InboxLeadDTO;
import vacademy.io.admin_core_service.features.inbox_lead.dto.InboxLeadFilterDTO;
import vacademy.io.admin_core_service.features.inbox_lead.dto.InboxLeadPhonesDTO;
import vacademy.io.admin_core_service.features.inbox_lead.repository.InboxLeadDao;
import vacademy.io.admin_core_service.features.inbox_lead.repository.InboxLeadDao.LeadRow;
import vacademy.io.admin_core_service.features.inbox_lead.repository.InboxLeadDao.PhoneQuery;
import vacademy.io.admin_core_service.features.inbox_lead.repository.InboxLeadDao.PhoneRow;
import vacademy.io.common.auth.model.CustomUserDetails;
import vacademy.io.common.exceptions.VacademyException;

import java.sql.Timestamp;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyCollection;
import static org.mockito.ArgumentMatchers.anyList;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/** Who learns what about the lead behind a chat, and which way round a filter is asked. */
class InboxLeadServiceTest {

    private static final String INSTITUTE = "inst-1";
    private static final String PHONE = "919876543210";
    private static final String LAST10 = "9876543210";

    private InboxLeadDao dao;
    private UserMobileClient mobiles;
    private LeadVisibilityResolver resolver;
    private AuthService auth;
    private InboxLeadService service;
    private final CustomUserDetails user = mock(CustomUserDetails.class);

    @BeforeEach
    void setUp() {
        dao = mock(InboxLeadDao.class);
        mobiles = mock(UserMobileClient.class);
        resolver = mock(LeadVisibilityResolver.class);
        auth = mock(AuthService.class);
        service = new InboxLeadService(dao, mobiles, resolver, auth);
        sees(null, true, null);
    }

    private void sees(List<String> owners, boolean unassigned, List<String> lists) {
        when(resolver.resolve(any(), anyString())).thenReturn(new LeadVisibility(
                LeadVisibility.Mode.DEFAULT, owners, null, unassigned, lists, List.of(), owners == null && lists == null));
    }

    private LeadRow row(String userId, String list, String counsellor, String counsellorName) {
        return new LeadRow(LAST10, true, "resp-" + list, userId, list, "List " + list, "Parent", null, 10,
                "NEW", "New", "#111111", null, counsellor, counsellorName, false, new Timestamp(0));
    }

    private void found(LeadRow... rows) {
        when(dao.findByNumbers(anyString(), anyCollection(), anyList())).thenReturn(List.of(rows));
    }

    private InboxLeadDTO ask() {
        return service.byPhones(new InboxLeadByPhonesRequest(INSTITUTE, List.of(PHONE), false), user).get(0);
    }

    @Test
    @DisplayName("an admin sees the lead, under the person's own name rather than the parent's")
    void adminSeesTheLead() {
        when(mobiles.byLast10(anyList())).thenReturn(List.of(new UserMobile("u1", LAST10, "Riya Jain")));
        found(row("u1", "A", "c1", "Asha"), row("u1", "B", "c1", "Asha"));

        InboxLeadDTO lead = ask();

        assertEquals(InboxLeadDTO.State.LEAD, lead.state());
        assertEquals(List.of("A", "B"), lead.entries().stream().map(InboxLeadDTO.Entry::audienceId).toList());
        assertEquals("Riya Jain", lead.entries().get(0).leadName());
        assertEquals("Asha", lead.entries().get(0).counsellorName());
    }

    @Test
    @DisplayName("another counsellor learns who has the lead and nothing else")
    void otherCounsellorLearnsOnlyWho() {
        sees(List.of("c2"), true, null);
        found(row("u1", "A", "c1", "Asha"));

        InboxLeadDTO lead = ask();

        assertEquals(InboxLeadDTO.State.ASSIGNED_ELSEWHERE, lead.state());
        assertEquals("Asha", lead.counsellorName());
        assertNull(lead.entries());
    }

    @Test
    @DisplayName("an unassigned lead follows the caller's unassigned rule")
    void unassignedFollowsTheRule() {
        found(row("u1", "A", null, null));
        sees(List.of("c2"), true, null);
        assertEquals(InboxLeadDTO.State.LEAD, ask().state());
        sees(List.of("c2"), false, null);
        assertEquals(InboxLeadDTO.State.ASSIGNED_ELSEWHERE, ask().state());
        assertNull(ask().counsellorName());
    }

    @Test
    @DisplayName("only the entries in lists the caller may read are shown")
    void listsOutsideTheCallersAreLeftOut() {
        sees(null, true, List.of("B"));
        found(row("u1", "A", null, null), row("u1", "B", null, null));
        assertEquals(List.of("B"), ask().entries().stream().map(InboxLeadDTO.Entry::audienceId).toList());
    }

    @Test
    @DisplayName("a number with no lead says so; an accounts outage does not")
    void outageIsNotNoLead() {
        found();
        assertEquals(InboxLeadDTO.State.NONE, ask().state());
        when(mobiles.byLast10(anyList())).thenThrow(new VacademyException("down"));
        assertThrows(VacademyException.class, this::ask);
    }

    @Test
    @DisplayName("not marked alone is asked as every chat but the marked leads'")
    void notMarkedIsAskedTheOtherWayRound() {
        when(dao.findPhones(any())).thenReturn(List.of(new PhoneRow(LAST10, "u1")));
        when(mobiles.byUserIds(anyList())).thenReturn(List.of(new UserMobile("u1", "9000000001", null)));

        InboxLeadPhonesDTO answer = service.phones(filter(null, true, null, null), user);

        assertEquals(InboxLeadPhonesDTO.Mode.EXCLUDE, answer.mode());
        assertEquals(java.util.Set.of(LAST10, "9000000001"), answer.last10s());
        assertTrue(query().anyMark());
    }

    @Test
    @DisplayName("a counsellor's not marked is their own unmarked leads, not everyone's chats")
    void notMarkedForACounsellorStaysInScope() {
        sees(List.of("c2"), false, null);
        when(dao.findPhones(any())).thenReturn(List.of());

        InboxLeadPhonesDTO answer = service.phones(filter(null, true, null, null), user);

        assertEquals(InboxLeadPhonesDTO.Mode.INCLUDE, answer.mode());
        PhoneQuery asked = query();
        assertTrue(asked.notMarked());
        assertEquals(List.of("c2"), asked.visibleOwnerIds());
    }

    @Test
    @DisplayName("not marked inside a list keeps only that list's leads")
    void notMarkedInAList() {
        when(dao.findPhones(any())).thenReturn(List.of());
        assertEquals(InboxLeadPhonesDTO.Mode.INCLUDE,
                service.phones(filter(null, true, List.of("A"), null), user).mode());
    }

    @Test
    @DisplayName("a name is looked for on accounts as well")
    void nameAsksAccounts() {
        when(auth.searchUserIdsByQuery("riya", null)).thenReturn(List.of("u1"));
        when(dao.findPhones(any())).thenReturn(List.of());
        service.phones(filter(null, false, null, " riya "), user);
        assertEquals(List.of("u1"), query().nameUserIds());
    }

    @Test
    @DisplayName("more leads than a filter looks at is said, not hidden")
    void truncationIsSaid() {
        when(dao.findPhones(any())).thenReturn(
                java.util.Collections.nCopies(InboxLeadService.MAX_FILTER_LEADS + 1, new PhoneRow(LAST10, null)));
        assertTrue(service.phones(filter(List.of("hot"), false, null, null), user).truncated());
        assertEquals(List.of("HOT"), query().tiers());
        verify(mobiles, never()).byLast10(anyList());
    }

    private static InboxLeadFilterDTO filter(List<String> tiers, boolean notMarked, List<String> lists, String name) {
        return new InboxLeadFilterDTO(INSTITUTE, tiers, notMarked, lists, null, null, false, name);
    }

    private PhoneQuery query() {
        ArgumentCaptor<PhoneQuery> asked = ArgumentCaptor.forClass(PhoneQuery.class);
        verify(dao).findPhones(asked.capture());
        return asked.getValue();
    }
}
