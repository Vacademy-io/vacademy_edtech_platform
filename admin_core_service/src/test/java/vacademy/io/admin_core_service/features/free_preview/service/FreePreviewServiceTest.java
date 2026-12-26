package vacademy.io.admin_core_service.features.free_preview.service;

import com.itextpdf.kernel.pdf.PdfDocument;
import com.itextpdf.kernel.pdf.PdfReader;
import com.itextpdf.kernel.pdf.PdfWriter;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.mockito.ArgumentCaptor;
import vacademy.io.admin_core_service.features.audience.dto.CatalogueLeadRequestDTO;
import vacademy.io.admin_core_service.features.audience.service.AudienceService;
import vacademy.io.admin_core_service.features.free_preview.dto.FreePreviewDTOs.LeadRequest;
import vacademy.io.admin_core_service.features.free_preview.dto.FreePreviewDTOs.LessonContent;
import vacademy.io.admin_core_service.features.free_preview.dto.FreePreviewDTOs.Mark;
import vacademy.io.admin_core_service.features.free_preview.dto.FreePreviewDTOs.SaveRequest;
import vacademy.io.admin_core_service.features.free_preview.entity.CourseFreePreview;
import vacademy.io.admin_core_service.features.free_preview.repository.CourseFreePreviewRepository;
import vacademy.io.admin_core_service.features.free_preview.repository.FreePreviewLessonQuery;
import vacademy.io.admin_core_service.features.free_preview.repository.FreePreviewLessonQuery.Lesson;
import vacademy.io.admin_core_service.features.media_service.service.MediaService;
import vacademy.io.admin_core_service.features.packages.repository.PackageInstituteRepository;
import vacademy.io.common.exceptions.VacademyException;

import java.nio.file.Path;
import java.util.List;
import java.util.Optional;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyBoolean;
import static org.mockito.ArgumentMatchers.anyCollection;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class FreePreviewServiceTest {

    private final CourseFreePreviewRepository repository = mock(CourseFreePreviewRepository.class);
    private final FreePreviewLessonQuery query = mock(FreePreviewLessonQuery.class);
    private final PackageInstituteRepository links = mock(PackageInstituteRepository.class);
    private final PdfPreviewCutter cutter = mock(PdfPreviewCutter.class);
    private final MediaService media = mock(MediaService.class);
    private final AudienceService audience = mock(AudienceService.class);
    private final FreePreviewService service =
            new FreePreviewService(repository, query, links, cutter, media, audience);

    @BeforeEach
    void setUp() {
        when(links.existsLink("course", "inst")).thenReturn(true);
        when(query.isPublic("course")).thenReturn(true);
        when(query.funnel(anyString(), anyString(), any())).thenReturn(new long[]{9, 4, 2, 1});
        when(query.lockedAfter(anyString(), any(), anyInt())).thenReturn(List.of());
        when(media.getFilePublicUrlByIdWithoutExpiry(anyString())).thenAnswer(i -> "https://cdn/" + i.getArgument(0));
    }

    private static Lesson pdf(String fileId) {
        return new Lesson("s1", "Syllabus", "DOCUMENT", "PDF", "ch", "Chapter", 1, fileId, null, 84);
    }

    private static Lesson video(String url) {
        return new Lesson("s1", "Lecture 1", "VIDEO", null, "ch", "Chapter", 2, url, 4_671_000L, null);
    }

    private void lessonIs(Lesson lesson) {
        when(query.lessons(eq("course"), anyCollection(), anyBoolean())).thenReturn(List.of(lesson));
    }

    private CourseFreePreview marked(Integer limit) {
        CourseFreePreview m = new CourseFreePreview();
        m.setId("m1");
        m.setPackageId("course");
        m.setSlideId("s1");
        m.setLimitValue(limit);
        when(repository.findByPackageIdAndSlideId("course", "s1")).thenReturn(Optional.of(m));
        return m;
    }

    private static SaveRequest set(Integer limit) {
        SaveRequest r = new SaveRequest();
        r.setSet(List.of(new Mark("s1", limit)));
        return r;
    }

    @Test
    void aLessonThatIsNotMarkedIsNeverServed() {
        lessonIs(video("https://youtu.be/x"));
        when(repository.findByPackageIdAndSlideId("course", "s1")).thenReturn(Optional.empty());
        assertTrue(service.lesson("course", "s1").isEmpty());
    }

    @Test
    void aCourseOffTheCatalogueServesNothing() {
        CourseFreePreview m = marked(null);
        lessonIs(video("https://youtu.be/x"));
        when(query.isPublic("course")).thenReturn(false);
        assertTrue(service.lesson("course", "s1").isEmpty());
        when(repository.findByPackageId("course")).thenReturn(List.of(m));
        assertTrue(service.courseLessons("course").getLessons().isEmpty());
    }

    @Test
    void aLimitedPdfGivesTheShortFileAndNeverTheFullOne() {
        CourseFreePreview m = marked(10);
        m.setPreviewFileId("short");
        m.setPreviewSourceFileId("full");
        m.setPreviewPages(10);
        lessonIs(pdf("full"));
        LessonContent c = service.lesson("course", "s1").orElseThrow();
        assertEquals("https://cdn/short", c.getDocumentUrl());
        verify(cutter, never()).cut(anyString(), anyInt());
    }

    @Test
    void aReplacedPdfIsCutAgain() {
        CourseFreePreview m = marked(10);
        m.setPreviewFileId("short-old");
        m.setPreviewSourceFileId("full-old");
        m.setPreviewPages(10);
        lessonIs(pdf("full-new"));
        when(cutter.cut("full-new", 10)).thenReturn("short-new");
        assertEquals("https://cdn/short-new", service.lesson("course", "s1").orElseThrow().getDocumentUrl());
        verify(repository).save(m);
    }

    @Test
    void whenThePdfCannotBeCutTheFullFileIsNotGivenInstead() {
        marked(10);
        lessonIs(pdf("full"));
        when(cutter.cut("full", 10)).thenThrow(new VacademyException("damaged"));
        assertThrows(VacademyException.class, () -> service.lesson("course", "s1"));
        verify(media, never()).getFilePublicUrlByIdWithoutExpiry("full");
    }

    @Test
    void aVideoCarriesItsMinutesLimit() {
        marked(10);
        lessonIs(video("https://youtu.be/x"));
        LessonContent c = service.lesson("course", "s1").orElseThrow();
        assertEquals("https://youtu.be/x", c.getVideoUrl());
        assertEquals(10, c.getLesson().getLimitValue());
        assertNull(c.getDocumentUrl());
    }

    @Test
    void aScormLessonGivesItsPlayerAddress() {
        marked(null);
        lessonIs(new Lesson("s1", "Flip book", "SCORM", null, "ch", "Chapter", 3,
                "https://media/scorm/p/vacademy_player_v2.html", null, null));
        LessonContent c = service.lesson("course", "s1").orElseThrow();
        assertEquals("SCORM", c.getLesson().getKind());
        assertEquals("https://media/scorm/p/vacademy_player_v2.html", c.getScormUrl());
        assertNull(c.getHtml());
    }

    @Test
    @SuppressWarnings("unchecked")
    void anAudioLessonGivesItsFileAddressAndLengthAndHasNoLimit() {
        lessonIs(new Lesson("s1", "Podcast", "AUDIO", null, "ch", "Chapter", 4, "audio-file", 70_428L, null));
        service.save("inst", "course", null, set(5), "admin");
        ArgumentCaptor<List<CourseFreePreview>> saved = ArgumentCaptor.forClass(List.class);
        verify(repository).saveAll(saved.capture());
        assertNull(saved.getValue().get(0).getLimitValue());

        marked(null);
        LessonContent c = service.lesson("course", "s1").orElseThrow();
        assertEquals("https://cdn/audio-file", c.getAudioUrl());
        assertEquals(70_428L, c.getLesson().getDurationMillis());
        assertNull(c.getHtml());
    }

    @Test
    @SuppressWarnings("unchecked")
    void savingCutsThePdfAndStoresTheMark() {
        lessonIs(pdf("full"));
        when(cutter.cut("full", 10)).thenReturn("short");
        service.save("inst", "course", null, set(10), "admin");
        ArgumentCaptor<List<CourseFreePreview>> saved = ArgumentCaptor.forClass(List.class);
        verify(repository).saveAll(saved.capture());
        assertEquals("short", saved.getValue().get(0).getPreviewFileId());
        assertEquals(10, saved.getValue().get(0).getLimitValue());
    }

    @Test
    void aTestLessonOrAnotherCoursesLessonIsRefused() {
        lessonIs(new Lesson("s1", "Quiz", "QUIZ", null, "ch", "Chapter", 1, null, null, null));
        assertThrows(VacademyException.class, () -> service.save("inst", "course", null, set(null), "admin"));
        when(query.lessons(eq("course"), anyCollection(), anyBoolean())).thenReturn(List.of());
        assertThrows(VacademyException.class, () -> service.save("inst", "course", null, set(null), "admin"));
        assertThrows(VacademyException.class, () -> service.save("other", "course", null, set(null), "admin"));
        verify(repository, never()).saveAll(any());
    }

    @Test
    void aPhoneNumberIsEnoughForALead() {
        when(audience.catalogueAudienceId("inst")).thenReturn("list");
        LeadRequest r = new LeadRequest();
        r.setInstituteId("inst");
        r.setCourseId("course");
        r.setFullName(" Asha ");
        r.setMobileNumber("+91 98765-43210");
        assertEquals("list", service.captureLead(r).getAudienceId());
        ArgumentCaptor<CatalogueLeadRequestDTO> lead = ArgumentCaptor.forClass(CatalogueLeadRequestDTO.class);
        verify(audience).submitCatalogueLead(lead.capture(), eq(true));
        assertEquals("+919876543210", lead.getValue().getMobileNumber());
        assertEquals("FREE_PREVIEW", lead.getValue().getSourceType());
        r.setMobileNumber("123");
        assertThrows(VacademyException.class, () -> service.captureLead(r));
    }

    @Test
    void firstPagesKeepsOnlyThosePages(@TempDir Path dir) throws Exception {
        Path source = dir.resolve("a.pdf");
        try (PdfDocument d = new PdfDocument(new PdfWriter(source.toFile()))) {
            for (int i = 0; i < 84; i++) d.addNewPage();
        }
        Path ten = dir.resolve("b.pdf");
        PdfPreviewCutter.firstPages(source, ten, 10);
        try (PdfDocument d = new PdfDocument(new PdfReader(ten.toFile()))) {
            assertEquals(10, d.getNumberOfPages());
        }
        Path all = dir.resolve("c.pdf");
        PdfPreviewCutter.firstPages(source, all, 500);
        try (PdfDocument d = new PdfDocument(new PdfReader(all.toFile()))) {
            assertEquals(84, d.getNumberOfPages());
        }
    }
}
