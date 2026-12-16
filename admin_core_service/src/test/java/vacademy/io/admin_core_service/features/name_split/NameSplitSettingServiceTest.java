package vacademy.io.admin_core_service.features.name_split;

import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import vacademy.io.admin_core_service.features.common.entity.CustomFields;
import vacademy.io.admin_core_service.features.common.entity.InstituteCustomField;
import vacademy.io.admin_core_service.features.common.repository.CustomFieldRepository;
import vacademy.io.admin_core_service.features.common.repository.InstituteCustomFieldRepository;
import vacademy.io.admin_core_service.features.common.util.CustomFieldKeyGenerator;
import vacademy.io.admin_core_service.features.institute.repository.InstituteRepository;
import vacademy.io.admin_core_service.features.institute.setting_history.InstituteSettingWriter;
import vacademy.io.common.institute.entity.Institute;

import java.util.*;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

/**
 * Replays the staging case: an invite with an older "name" field at 0 and the institute's
 * name field at 1, and an institute field list where every entry sits at 999.
 */
class NameSplitSettingServiceTest {

    static final String INST = "inst-1";
    static final String FIRST = "11111111-1111-1111-1111-111111111111";
    static final String OLD_NAME = "22222222-2222-2222-2222-222222222222";
    static final String EMAIL = "33333333-3333-3333-3333-333333333333";
    static final String LAST = "44444444-4444-4444-4444-444444444444";

    InstituteRepository instituteRepository = mock(InstituteRepository.class);
    CustomFieldRepository customFieldRepository = mock(CustomFieldRepository.class);
    InstituteCustomFieldRepository icfRepository = mock(InstituteCustomFieldRepository.class);
    InstituteSettingWriter writer = mock(InstituteSettingWriter.class);
    NameSplitSettingService service;

    Map<String, CustomFields> fields = new HashMap<>();
    List<InstituteCustomField> invite = new ArrayList<>();
    List<InstituteCustomField> defaults = new ArrayList<>();
    Institute institute = new Institute();
    int ids = 0;

    @BeforeEach
    void setUp() {
        service = new NameSplitSettingService(instituteRepository, customFieldRepository, icfRepository,
                new CustomFieldKeyGenerator(), writer, new ObjectMapper());
        field(FIRST, "full_name_inst_" + INST, "Full Name", "{\"placeholder\":\"Enter First Name and Last Name\"}");
        field(OLD_NAME, "name", "name", "{}");
        field(EMAIL, "email", "email", "{}");
        field(LAST, "last_name_inst_" + INST, "LAST NAME", "{\"isRequired\":false}");

        invite.add(mapping("ENROLL_INVITE", "inv-1", EMAIL, 0, false));
        invite.add(mapping("ENROLL_INVITE", "inv-1", OLD_NAME, 1, false));
        invite.add(mapping("ENROLL_INVITE", "inv-1", FIRST, 2, false));
        defaults.add(mapping("DEFAULT_CUSTOM_FIELD", null, EMAIL, 999, false));
        defaults.add(mapping("DEFAULT_CUSTOM_FIELD", null, OLD_NAME, 999, false));
        defaults.add(mapping("DEFAULT_CUSTOM_FIELD", null, FIRST, 999, true));

        institute.setId(INST);
        institute.setSetting("{\"setting\":{}}");
        when(instituteRepository.findById(INST)).thenReturn(Optional.of(institute));
        when(customFieldRepository.findAllById(any())).thenAnswer(inv -> {
            List<CustomFields> out = new ArrayList<>();
            ((Iterable<String>) inv.getArgument(0)).forEach(id -> {
                if (fields.containsKey(id)) out.add(fields.get(id));
            });
            return out;
        });
        when(customFieldRepository.findByFieldKeyAnyStatusWithLock("last_name_inst_" + INST))
                .thenReturn(List.of(fields.get(LAST)));
        when(customFieldRepository.save(any())).thenAnswer(inv -> inv.getArgument(0));
        when(icfRepository.findByInstituteIdAndTypeAndTypeIdAndStatusIn(eq(INST), eq("DEFAULT_CUSTOM_FIELD"),
                isNull(), any())).thenReturn(defaults);
        when(icfRepository.findByInstituteIdAndTypeAndStatus(INST, "ENROLL_INVITE", "ACTIVE")).thenReturn(invite);
        when(icfRepository.findByInstituteIdAndTypeAndStatus(INST, "AUDIENCE_FORM", "ACTIVE")).thenReturn(List.of());
        when(icfRepository.findTopByInstituteIdAndCustomFieldIdAndTypeAndTypeIdAndStatusOrderByCreatedAtDesc(
                any(), any(), any(), any(), any())).thenReturn(Optional.empty());
        when(icfRepository.save(any())).thenAnswer(inv -> {
            InstituteCustomField m = inv.getArgument(0);
            if (m.getId() == null) m.setId("new-" + (++ids));
            if ("ENROLL_INVITE".equals(m.getType()) && !invite.contains(m)) invite.add(m);
            if ("DEFAULT_CUSTOM_FIELD".equals(m.getType()) && !defaults.contains(m)) defaults.add(m);
            return m;
        });
        when(icfRepository.saveAll(any())).thenAnswer(inv -> {
            List<InstituteCustomField> out = new ArrayList<>();
            ((Iterable<InstituteCustomField>) inv.getArgument(0)).forEach(out::add);
            return out;
        });
    }

    @Test
    void turningOnPutsLastNameRightAfterFirstNameAndHidesTheDuplicate() {
        NameSplitSetting setting = service.update(INST, true);

        List<InstituteCustomField> active = active(invite);
        assertEquals(List.of(FIRST, LAST, EMAIL), active.stream().map(InstituteCustomField::getCustomFieldId).toList());
        assertTrue(active.get(0).getIsMandatory(), "First Name required on the form");
        assertTrue(active.get(1).getIsMandatory(), "Last Name required on the form");
        assertEquals(List.of(0, 1, 2), active.stream().map(InstituteCustomField::getIndividualOrder).toList());

        List<InstituteCustomField> defaultList = active(defaults);
        List<String> defaultIds = defaultList.stream().map(InstituteCustomField::getCustomFieldId).toList();
        assertFalse(defaultIds.contains(OLD_NAME), "older name field no longer offered to new forms");
        assertEquals(List.of(FIRST, LAST, EMAIL), defaultIds,
                "an unordered field list (all at 999) starts with First Name, Last Name");

        assertEquals("First Name", fields.get(FIRST).getFieldName());
        assertTrue(fields.get(FIRST).getConfig().contains("Enter your first name"));
        assertFalse(fields.get(LAST).getConfig().contains("isRequired"));
        assertEquals("Enter First Name and Last Name", setting.getFirstNamePreviousPlaceholder());
        assertEquals(2, setting.getHiddenMappingIds().size());
    }

    @Test
    void turningOffPutsEveryFormBack() {
        NameSplitSetting on = service.update(INST, true);
        institute.setSetting("{\"setting\":{\"NAME_SPLIT_SETTING\":{\"data\":"
                + new ObjectMapper().valueToTree(on) + "}}}");
        List<InstituteCustomField> all = new ArrayList<>(invite);
        all.addAll(defaults);
        when(icfRepository.findAllById(any())).thenAnswer(inv -> {
            List<InstituteCustomField> out = new ArrayList<>();
            ((Iterable<String>) inv.getArgument(0)).forEach(id -> all.stream()
                    .filter(m -> id.equals(m.getId())).forEach(out::add));
            return out;
        });

        service.update(INST, false);

        // The same fields as before (Last Name gone, the older name field back); the
        // name stays at the top - field positions are not restored.
        assertEquals(Set.of(EMAIL, OLD_NAME, FIRST), active(invite).stream()
                .map(InstituteCustomField::getCustomFieldId).collect(java.util.stream.Collectors.toSet()));
        assertEquals("Full Name", fields.get(FIRST).getFieldName());
        assertTrue(fields.get(FIRST).getConfig().contains("Enter First Name and Last Name"));
    }

    @Test
    void turningOffAlsoRemovesLastNameFromInvitesCreatedWhileOn() {
        List<InstituteCustomField> all = new ArrayList<>(invite);
        all.addAll(defaults);
        when(icfRepository.findByInstituteIdAndCustomFieldIdInAndStatusIn(eq(INST), any(), any()))
                .thenAnswer(inv -> {
                    List<String> ids = inv.getArgument(1);
                    return all.stream().filter(m -> ids.contains(m.getCustomFieldId())
                            && "ACTIVE".equals(m.getStatus())).toList();
                });
        when(icfRepository.findAllById(any())).thenAnswer(inv -> {
            List<InstituteCustomField> out = new ArrayList<>();
            ((Iterable<String>) inv.getArgument(0)).forEach(id -> all.stream()
                    .filter(m -> id.equals(m.getId())).forEach(out::add));
            return out;
        });
        NameSplitSetting on = service.update(INST, true);
        all.clear();
        all.addAll(invite);
        all.addAll(defaults);
        // A course created while the switch is on copies the default list, Last Name included,
        // into its new invite - the switch never recorded that entry.
        List<InstituteCustomField> copied = new ArrayList<>(List.of(
                mapping("ENROLL_INVITE", "inv-2", FIRST, 0, true),
                mapping("ENROLL_INVITE", "inv-2", LAST, 1, true)));
        all.addAll(copied);
        institute.setSetting("{\"setting\":{\"NAME_SPLIT_SETTING\":{\"data\":"
                + new ObjectMapper().valueToTree(on) + "}}}");

        service.update(INST, false);

        assertEquals(List.of(FIRST), active(copied).stream().map(InstituteCustomField::getCustomFieldId).toList(),
                "no required Last Name left behind once the switch is off");
        assertFalse(active(invite).stream().anyMatch(m -> LAST.equals(m.getCustomFieldId())));
        assertFalse(active(defaults).stream().anyMatch(m -> LAST.equals(m.getCustomFieldId())));
    }

    private void splitOn() {
        institute.setSetting("{\"setting\":{\"NAME_SPLIT_SETTING\":{\"data\":{\"enabled\":true,"
                + "\"first_name_field_id\":\"" + FIRST + "\",\"last_name_field_id\":\"" + LAST + "\"}}}}");
    }

    @Test
    void anOrdinarySaveKeepsTheAdminsOrder() {
        splitOn();
        invite.clear();
        invite.add(mapping("ENROLL_INVITE", "inv-1", FIRST, 0, true));
        invite.add(mapping("ENROLL_INVITE", "inv-1", EMAIL, 1, false));
        invite.add(mapping("ENROLL_INVITE", "inv-1", LAST, 2, true));
        when(icfRepository.findByInstituteIdAndTypeAndTypeIdAndStatusIn(eq(INST), eq("ENROLL_INVITE"), eq("inv-1"),
                any())).thenReturn(invite);

        service.tidySavedForm(INST, "ENROLL_INVITE", "inv-1");

        assertEquals(List.of(FIRST, EMAIL, LAST), active(invite).stream()
                .map(InstituteCustomField::getCustomFieldId).toList());
    }

    @Test
    void aSaveWithoutLastNameAddsItRightAfterFirstNameAndKeepsNamesRequired() {
        splitOn();
        invite.clear();
        invite.add(mapping("ENROLL_INVITE", "inv-1", EMAIL, 0, false));
        invite.add(mapping("ENROLL_INVITE", "inv-1", FIRST, 1, false));
        invite.add(mapping("ENROLL_INVITE", "inv-1", OLD_NAME, 2, false));
        when(icfRepository.findByInstituteIdAndTypeAndTypeIdAndStatusIn(eq(INST), eq("ENROLL_INVITE"), eq("inv-1"),
                any())).thenReturn(invite);

        service.tidySavedForm(INST, "ENROLL_INVITE", "inv-1");

        List<InstituteCustomField> active = active(invite);
        assertEquals(List.of(EMAIL, FIRST, LAST, OLD_NAME), active.stream()
                .map(InstituteCustomField::getCustomFieldId).toList(), "admin-added name field is kept");
        assertTrue(active.get(1).getIsMandatory());
        assertTrue(active.get(2).getIsMandatory());
    }

    private List<InstituteCustomField> active(List<InstituteCustomField> list) {
        return list.stream().filter(m -> "ACTIVE".equals(m.getStatus()))
                .sorted(Comparator.comparingInt(m -> m.getIndividualOrder() == null ? Integer.MAX_VALUE
                        : m.getIndividualOrder()))
                .toList();
    }

    private void field(String id, String key, String name, String config) {
        CustomFields f = CustomFields.builder().fieldKey(key).fieldName(name).fieldType("TEXT").config(config)
                .status("ACTIVE").build();
        f.setId(id);
        fields.put(id, f);
    }

    private InstituteCustomField mapping(String type, String typeId, String fieldId, int order, boolean mandatory) {
        InstituteCustomField m = InstituteCustomField.builder().instituteId(INST).type(type).typeId(typeId)
                .customFieldId(fieldId).individualOrder(order).isMandatory(mandatory).status("ACTIVE")
                .createdAt(new java.sql.Date(order)).build();
        m.setId("m-" + (++ids));
        return m;
    }
}
