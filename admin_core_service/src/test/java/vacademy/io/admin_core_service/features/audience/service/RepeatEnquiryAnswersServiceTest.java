package vacademy.io.admin_core_service.features.audience.service;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import vacademy.io.admin_core_service.features.audience.entity.AudienceResponse;
import vacademy.io.admin_core_service.features.common.entity.CustomFieldValues;
import vacademy.io.admin_core_service.features.common.entity.CustomFields;
import vacademy.io.admin_core_service.features.common.repository.CustomFieldRepository;
import vacademy.io.admin_core_service.features.common.repository.CustomFieldValuesRepository;
import vacademy.io.admin_core_service.features.timeline.enums.LeadJourneyActionType;
import vacademy.io.admin_core_service.features.timeline.service.TimelineEventService;

import java.util.List;
import java.util.Map;
import java.util.stream.Stream;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyIterable;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

/** The website form filled again by someone who is already a lead: what goes on the lead, what is only noted. */
class RepeatEnquiryAnswersServiceTest {

    private final CustomFieldValuesRepository values = mock(CustomFieldValuesRepository.class);
    private final CustomFieldRepository fields = mock(CustomFieldRepository.class);
    private final TimelineEventService timeline = mock(TimelineEventService.class);
    private final RepeatEnquiryAnswersService service = new RepeatEnquiryAnswersService(values, fields, timeline);
    private final AudienceResponse lead = AudienceResponse.builder().id("lead-1").userId("user-1").build();

    @BeforeEach
    void fields() {
        when(fields.findAllById(any())).thenReturn(Stream.of(
                field("program", "which_program_inst_1", "Which program?", "DROPDOWN"),
                field("city", "city_inst_1", "City", "TEXT"),
                field("name", "full_name_inst_1", "Full Name", "TEXT"),
                field("phone", "phone_number_inst_1", "Phone Number", "PHONE"),
                field("email", "email_inst_1", "Email", "EMAIL")).toList());
    }

    @Test
    void newAnswersReplaceTheOldOnesAndTheOldOnesStayInTheJourney() {
        CustomFieldValues program = saved("program", "IPM");
        onLead(program);

        service.apply(lead, Map.of("program", "Not sure"), "AUDIENCE_CAMPAIGN");

        assertEquals("Not sure", program.getValue());
        verify(values).saveAll(List.of(program));
        assertEquals("Which program?: IPM → Not sure", journey());
    }

    @Test
    void aQuestionAnsweredForTheFirstTimeIsAdded() {
        onLead();
        service.apply(lead, Map.of("city", "Sikar"), "AUDIENCE_CAMPAIGN");

        CustomFieldValues added = savedNow().get(0);
        assertEquals(List.of("lead-1", "city", "Sikar"), List.of(added.getSourceId(), added.getCustomFieldId(), added.getValue()));
        assertEquals("City: Sikar", journey());
    }

    @Test
    void theSameAnswersAndEmptyOnesLeaveNoTrace() {
        onLead(saved("program", "IPM"), saved("city", "Sikar"), saved("phone", "919000000001"));
        service.apply(lead, Map.of("program", " IPM ", "city", "", "phone", "+91 90000 00001"), null);

        verify(values, never()).saveAll(anyIterable());
        verifyNoInteractions(timeline);
    }

    @Test
    void anotherNamePhoneOrEmailIsNotedButNotPutOnTheLead() {
        for (List<String> c : List.of(List.of("name", "Asha", "Ravi", "Full Name"),
                List.of("phone", "+919000000001", "+919000000002", "Phone Number"),
                List.of("email", "a@x.in", "b@x.in", "Email"))) {
            org.mockito.Mockito.clearInvocations(values, timeline);
            CustomFieldValues contact = saved(c.get(0), c.get(1));
            onLead(contact);

            service.apply(lead, Map.of(c.get(0), c.get(2)), "AUDIENCE_CAMPAIGN");

            assertEquals(c.get(1), contact.getValue());
            verify(values, never()).saveAll(anyIterable());
            assertEquals(c.get(3) + ": " + c.get(2) + " given this time, " + c.get(1) + " kept", journey());
        }
    }

    @Test
    void aMissingEmailIsFilledIn() {
        onLead();
        service.apply(lead, Map.of("email", "a@x.in"), "AUDIENCE_CAMPAIGN");
        assertEquals("a@x.in", savedNow().get(0).getValue());
    }

    private void onLead(CustomFieldValues... rows) {
        when(values.findBySourceTypeAndSourceId("AUDIENCE_RESPONSE", "lead-1")).thenReturn(List.of(rows));
    }

    private static CustomFieldValues saved(String fieldId, String value) {
        return CustomFieldValues.builder().sourceType("AUDIENCE_RESPONSE").sourceId("lead-1").customFieldId(fieldId).value(value).build();
    }

    private static CustomFields field(String id, String key, String name, String type) {
        return CustomFields.builder().id(id).fieldKey(key).fieldName(name).fieldType(type).build();
    }

    @SuppressWarnings("unchecked")
    private List<CustomFieldValues> savedNow() {
        ArgumentCaptor<Iterable<CustomFieldValues>> rows = ArgumentCaptor.forClass(Iterable.class);
        verify(values).saveAll(rows.capture());
        return (List<CustomFieldValues>) rows.getValue();
    }

    private String journey() {
        ArgumentCaptor<String> text = ArgumentCaptor.forClass(String.class);
        verify(timeline).logJourneyEvent(eq("AUDIENCE_RESPONSE"), eq("lead-1"), eq(LeadJourneyActionType.ANSWERS_UPDATED),
                eq("SYSTEM"), any(), any(), any(), text.capture(), any(), eq("user-1"));
        return text.getValue();
    }
}
