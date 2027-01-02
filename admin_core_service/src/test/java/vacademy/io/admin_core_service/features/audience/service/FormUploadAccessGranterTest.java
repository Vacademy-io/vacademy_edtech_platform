package vacademy.io.admin_core_service.features.audience.service;

import org.junit.jupiter.api.Test;
import vacademy.io.admin_core_service.features.audience.entity.Audience;
import vacademy.io.admin_core_service.features.audience.repository.AudienceRepository;
import vacademy.io.common.core.internal_api_wrapper.InternalClientUtils;

import java.util.List;
import java.util.Map;
import java.util.Optional;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

class FormUploadAccessGranterTest {

    private static final String LINK = "https://media-bucket.s3.amazonaws.com/CUSTOM_FIELD/PUBLIC_UPLOAD/form-aud1/x-birth.pdf";

    private final AudienceRepository audiences = mock(AudienceRepository.class);
    private final InternalClientUtils client = mock(InternalClientUtils.class);
    private final FormUploadAccessGranter granter =
            new FormUploadAccessGranter(audiences, client, "admin_core_service", "http://media");

    private static Audience audienceOf(String instituteId) {
        Audience a = new Audience();
        a.setId("aud1");
        a.setInstituteId(instituteId);
        return a;
    }

    @Test
    @SuppressWarnings("unchecked")
    void sendsTheFormsInstituteAndTheUploads() {
        when(audiences.findById("aud1")).thenReturn(Optional.of(audienceOf("inst1")));

        granter.grantLeadFormUploads("aud1", List.of(LINK));

        verify(client).makeHmacRequest(eq("admin_core_service"), eq("POST"), eq("http://media"),
                eq(FormUploadAccessGranter.ROUTE), argThat(body -> {
                    Map<String, Object> m = (Map<String, Object>) body;
                    return "inst1".equals(m.get("institute_id")) && "aud1".equals(m.get("form_id"))
                            && List.of(LINK).equals(m.get("urls"));
                }));
    }

    @Test
    void doesNothingWithoutUploadsOrForm() {
        granter.grantLeadFormUploads("aud1", List.of());
        granter.grantLeadFormUploads(null, List.of(LINK));
        when(audiences.findById("gone")).thenReturn(Optional.empty());
        granter.grantLeadFormUploads("gone", List.of(LINK));

        verifyNoInteractions(client);
    }

    @Test
    void neverThrowsWhenTheMediaServiceFails() {
        when(audiences.findById("aud1")).thenReturn(Optional.of(audienceOf("inst1")));
        when(client.makeHmacRequest(anyString(), anyString(), anyString(), anyString(), any()))
                .thenThrow(new RuntimeException("down"));

        assertDoesNotThrow(() -> granter.grantLeadFormUploads("aud1", List.of(LINK)));
    }
}
