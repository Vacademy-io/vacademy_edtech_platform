package vacademy.io.media_service.service;

import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import vacademy.io.media_service.entity.PrivateMediaAccess;
import vacademy.io.media_service.repository.PrivateMediaAccessRepository;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyCollection;
import static org.mockito.Mockito.*;

class FormUploadGrantServiceTest {

    private static final String BUCKET = "media-bucket";
    private static final String HOST = "https://" + BUCKET + ".s3.amazonaws.com/";
    private static final String FORM = "11111111-2222-3333-4444-555555555555";
    private static final String INSTITUTE = "AAAAAAAA-BBBB-CCCC-DDDD-EEEEEEEEEEEE";

    private static String formFile(String form, String name) {
        return HOST + "CUSTOM_FIELD/PUBLIC_UPLOAD/form-" + form + "/0f0f0f0f-aaaa-bbbb-cccc-dddddddddddd-" + name;
    }

    @Test
    void keepsOnlyThisFormsUploadFolder() {
        Set<String> keys = FormUploadGrantService.formUploadKeys(FORM, Arrays.asList(
                formFile(FORM, "birth.pdf"),
                formFile("99999999-2222-3333-4444-555555555555", "other_form.pdf"),
                HOST + "CUSTOM_FIELD/PUBLIC_UPLOAD/0f0f0f0f-no-form-folder.pdf",
                "https://elsewhere.example.com/CUSTOM_FIELD/PUBLIC_UPLOAD/form-" + FORM + "/x.pdf",
                "CUSTOM_FIELD/PUBLIC_UPLOAD/form-" + FORM + "/bare-key.pdf",
                "plain answer",
                null), BUCKET);

        assertEquals(Set.of("CUSTOM_FIELD/PUBLIC_UPLOAD/form-" + FORM
                + "/0f0f0f0f-aaaa-bbbb-cccc-dddddddddddd-birth.pdf"), keys);
    }

    @Test
    void formFolderMustBeTheThirdSegment() {
        assertTrue(FormUploadGrantService.inFormFolder("CUSTOM_FIELD/PUBLIC_UPLOAD/form-" + FORM + "/a.pdf", FORM));
        assertTrue(FormUploadGrantService.inFormFolder("CUSTOM_FIELD/PUBLIC_UPLOAD/FORM-" + FORM + "/a.pdf", FORM));
        assertFalse(FormUploadGrantService.inFormFolder("CUSTOM_FIELD/form-" + FORM + "/a.pdf", FORM));
        assertFalse(FormUploadGrantService.inFormFolder("CUSTOM_FIELD/PUBLIC_UPLOAD/form-" + FORM + "/", FORM));
        assertFalse(FormUploadGrantService.inFormFolder("CUSTOM_FIELD/PUBLIC_UPLOAD/form-" + FORM + "x/a.pdf", FORM));
    }

    @Test
    void capsTheNumberOfLinks() {
        List<String> links = new ArrayList<>();
        for (int i = 0; i < FormUploadGrantService.MAX_LINKS + 10; i++) {
            links.add(formFile(FORM, "f" + i + ".pdf"));
        }
        assertEquals(FormUploadGrantService.MAX_LINKS,
                FormUploadGrantService.formUploadKeys(FORM, links, BUCKET).size());
    }

    @Test
    @SuppressWarnings("unchecked")
    void writesStaffRowsForTheInstituteAndSkipsExistingOnes() {
        PrivateMediaAccessRepository repo = mock(PrivateMediaAccessRepository.class);
        String already = "CUSTOM_FIELD/PUBLIC_UPLOAD/form-" + FORM + "/0f0f0f0f-aaaa-bbbb-cccc-dddddddddddd-photo.png";
        when(repo.findByObjectKeyIn(anyCollection())).thenReturn(List.of(
                new PrivateMediaAccess("g1", already, INSTITUTE.toLowerCase(), null, "STAFF", "FORM_SUBMIT")));
        FormUploadGrantService service = new FormUploadGrantService(repo, BUCKET);

        int granted = service.grant(INSTITUTE, FORM, List.of(formFile(FORM, "birth.pdf"), formFile(FORM, "photo.png")));

        assertEquals(1, granted);
        ArgumentCaptor<List<PrivateMediaAccess>> saved = ArgumentCaptor.forClass(List.class);
        verify(repo).saveAll(saved.capture());
        PrivateMediaAccess row = saved.getValue().get(0);
        assertTrue(row.getObjectKey().endsWith("-birth.pdf"));
        assertEquals(INSTITUTE.toLowerCase(), row.getInstituteId());
        assertNull(row.getOwnerUserId());
        assertEquals(PrivateMediaAccess.AUDIENCE_STAFF, row.getAudience());
        assertEquals(FormUploadGrantService.SOURCE, row.getSource());
    }

    @Test
    void refusesUnsafeIdsAndEmptyInput() {
        PrivateMediaAccessRepository repo = mock(PrivateMediaAccessRepository.class);
        FormUploadGrantService service = new FormUploadGrantService(repo, BUCKET);

        assertEquals(0, service.grant("../x", FORM, List.of(formFile(FORM, "a.pdf"))));
        assertEquals(0, service.grant(INSTITUTE, "form/../x", List.of(formFile(FORM, "a.pdf"))));
        assertEquals(0, service.grant(INSTITUTE, FORM, List.of()));
        assertEquals(0, service.grant(INSTITUTE, FORM, null));
        assertEquals(0, service.grant(INSTITUTE, FORM, List.of("plain answer")));
        verify(repo, never()).saveAll(any());
    }
}
