package vacademy.io.admin_core_service.features.live_session.service;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import vacademy.io.admin_core_service.features.common.entity.InstituteCustomField;
import vacademy.io.admin_core_service.features.common.repository.CustomFieldRepository;
import vacademy.io.admin_core_service.features.common.repository.InstituteCustomFieldRepository;
import vacademy.io.admin_core_service.features.live_session.dto.LiveSessionStep2RequestDTO;

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyList;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

/**
 * A field the admin removes from a live session's registration form must leave the learner
 * form — by soft-deleting only this session's mapping, never the shared master row.
 */
@ExtendWith(MockitoExtension.class)
class Step2ServiceRemovedFieldsTest {

    private static final String SESSION_ID = "session-1";

    @Mock
    private InstituteCustomFieldRepository instituteCustomFieldRepository;
    @Mock
    private CustomFieldRepository customFieldRepository;

    @InjectMocks
    private Step2Service service;

    private static InstituteCustomField mapping(String customFieldId) {
        InstituteCustomField m = new InstituteCustomField();
        m.setId("map-" + customFieldId);
        m.setCustomFieldId(customFieldId);
        m.setType("SESSION");
        m.setTypeId(SESSION_ID);
        m.setStatus("ACTIVE");
        return m;
    }

    private static LiveSessionStep2RequestDTO.CustomFieldDTO kept(String id) {
        LiveSessionStep2RequestDTO.CustomFieldDTO dto = new LiveSessionStep2RequestDTO.CustomFieldDTO();
        dto.setId(id);
        return dto;
    }

    @Test
    @DisplayName("removed fields have this session's mapping soft-deleted; the master row is left alone")
    @SuppressWarnings("unchecked")
    void removedFieldsAreSoftDeleted() {
        InstituteCustomField designation = mapping("cf-designation");
        InstituteCustomField instituteName = mapping("cf-institute-name");
        when(instituteCustomFieldRepository.findByTypeAndTypeIdAndCustomFieldIdInAndStatus(
                eq("SESSION"), eq(SESSION_ID), anyList(), eq("ACTIVE")))
                .thenReturn(List.of(designation, instituteName));

        service.removeSessionFields(SESSION_ID,
                List.of("cf-designation", "cf-institute-name"),
                List.of(kept("cf-full-name"), kept("cf-email")));

        assertEquals("DELETED", designation.getStatus());
        assertEquals("DELETED", instituteName.getStatus());
        ArgumentCaptor<List<InstituteCustomField>> saved = ArgumentCaptor.forClass(List.class);
        verify(instituteCustomFieldRepository).saveAll(saved.capture());
        assertEquals(2, saved.getValue().size());
        verify(instituteCustomFieldRepository, never()).deleteByCustomFieldId(anyString());
        verifyNoInteractions(customFieldRepository);
    }

    @Test
    @DisplayName("an id the request still lists as a field is never removed")
    @SuppressWarnings("unchecked")
    void keptFieldWinsOverRemoval() {
        when(instituteCustomFieldRepository.findByTypeAndTypeIdAndCustomFieldIdInAndStatus(
                eq("SESSION"), eq(SESSION_ID), anyList(), eq("ACTIVE")))
                .thenReturn(List.of(mapping("cf-class")));

        service.removeSessionFields(SESSION_ID,
                List.of("cf-email", "cf-class", "cf-class", ""),
                List.of(kept("cf-email")));

        ArgumentCaptor<List<String>> asked = ArgumentCaptor.forClass(List.class);
        verify(instituteCustomFieldRepository).findByTypeAndTypeIdAndCustomFieldIdInAndStatus(
                eq("SESSION"), eq(SESSION_ID), asked.capture(), eq("ACTIVE"));
        assertEquals(List.of("cf-class"), asked.getValue());
    }

    @Test
    @DisplayName("no removed ids (older clients, create flow) touches nothing")
    void nothingRemovedTouchesNothing() {
        service.removeSessionFields(SESSION_ID, null, List.of(kept("cf-email")));
        service.removeSessionFields(SESSION_ID, List.of(), null);
        service.removeSessionFields(SESSION_ID, List.of("cf-email"), List.of(kept("cf-email")));

        verify(instituteCustomFieldRepository, never())
                .findByTypeAndTypeIdAndCustomFieldIdInAndStatus(anyString(), anyString(), anyList(), anyString());
        verify(instituteCustomFieldRepository, never()).saveAll(any());
    }
}
