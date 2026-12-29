package vacademy.io.admin_core_service.features.live_class_api;

import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.Test;
import vacademy.io.admin_core_service.features.live_class_api.ClassRecordingRepository.Batch;
import vacademy.io.admin_core_service.features.live_class_api.ClassRecordingRepository.ClassPage;
import vacademy.io.admin_core_service.features.live_class_api.ClassRecordingRepository.ClassRow;
import vacademy.io.admin_core_service.features.media_service.service.MediaService;

import java.util.List;
import java.util.Map;
import java.util.Optional;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.Mockito.*;

/** What the API says about a recording of each platform, from the shapes the platform code stores. */
class ClassRecordingServiceTest {

    private static final String BBB = """
            [{"recordingId":"r-content","bbbInternalId":"b1","fileId":"f1","durationSeconds":3600,
              "startTime":"2026-12-20T12:31:00Z","type":"content"},
             {"recordingId":"r-webcams","bbbInternalId":"b1","fileId":"f2","durationSeconds":0,
              "startTime":"2026-12-20T12:31:00Z","type":"webcams"}]""";
    private static final String ZOOM = """
            [{"recordingId":"z1","downloadUrl":"https://zoom.us/rec/download/secret","playbackUrl":"https://zoom.us/rec/play/1?pwd=x",
              "passcode":"p@ss","expiresAt":"%s","recordingStorage":"ZOOM_CLOUD","type":"shared_screen_with_speaker_view"}]""";
    private static final String MEET = """
            [{"recordingId":"conferenceRecords/abc/recordings/def","downloadUrl":"https://drive.google.com/file/d/1/view",
              "playbackUrl":"https://drive.google.com/file/d/1/view","recordingStorage":"GOOGLE_DRIVE","type":"MP4"}]""";

    private final ClassRecordingRepository repo = mock(ClassRecordingRepository.class);
    private final MediaService media = mock(MediaService.class);
    private final ClassRecordingService service = new ClassRecordingService(repo, media, new ObjectMapper());

    private void stored(String linkType, String json) {
        ClassRow row = new ClassRow("c1", "s1", "Physics", "Waves", "2026-12-20", "18:00:00", "19:00:00",
                "Asia/Kolkata", linkType, json);
        when(repo.findClass("inst-1", "c1")).thenReturn(Optional.of(row));
        when(repo.findWithRecordings(any(), any(), anyInt(), anyInt())).thenReturn(new ClassPage(List.of(row), 1));
        when(repo.findBatches(any())).thenReturn(Map.of("s1", List.of(new Batch("b1", "10 Physics 2026"))));
    }

    @SuppressWarnings("unchecked")
    private static List<Map<String, Object>> recordings(Map<String, Object> classView) {
        return (List<Map<String, Object>>) classView.get("recordings");
    }

    @SuppressWarnings("unchecked")
    private static Map<String, Object> link(Map<String, Object> recording) {
        return (Map<String, Object>) recording.get("link");
    }

    @Test
    void vacademyMeetGivesSignedLinksForEachPart() {
        stored("bbb", BBB);
        when(media.getFileUrlById("f1")).thenReturn("https://cdn/f1?sig");
        when(media.getFileUrlById("f2")).thenReturn("https://cdn/f2?sig");
        Map<String, Object> out = service.forClass("inst-1", "c1");
        assertEquals("vacademy_meet", out.get("provider"));
        assertEquals("2026-12-20T18:00:00+05:30", out.get("starts_at"));
        List<Map<String, Object>> recs = recordings(out);
        assertEquals(List.of("content", "webcams"), recs.stream().map(r -> r.get("part")).toList());
        assertEquals("https://cdn/f1?sig", link(recs.get(0)).get("url"));
        assertEquals("file", link(recs.get(0)).get("type"));
        assertNotNull(link(recs.get(0)).get("expires_at"));
        assertEquals("vacademy", recs.get(0).get("stored_on"));
        assertNull(recs.get(1).get("duration_seconds"));
        // The public getter can copy a private file to the public bucket.
        verify(media, never()).getFilePublicUrlByIdWithoutExpiry(any());
        verify(media, never()).getFilePublicUrlById(any());
    }

    @Test
    void theListHasNoLinksAndSignsNothing() {
        stored("bbb", BBB);
        Map<String, Object> out = service.list("inst-1", null, 0, 50);
        assertEquals(1L, out.get("total_classes"));
        assertEquals(false, out.get("has_more"));
        @SuppressWarnings("unchecked")
        Map<String, Object> c = ((List<Map<String, Object>>) out.get("classes")).get(0);
        assertEquals(2, recordings(c).size());
        assertFalse(recordings(c).get(0).containsKey("link"));
        verifyNoInteractions(media);
    }

    @Test
    void aListedIdOpensThatRecordingAndSurvivesTheCopyToOurStorage() {
        stored("google meet", MEET);
        String id = (String) recordings(service.forClass("inst-1", "c1")).get(0).get("recording_id");
        assertFalse(id.contains("/"));
        Map<String, Object> one = service.one("inst-1", id);
        assertEquals("provider", one.get("stored_on"));
        assertEquals("page", link(one).get("type"));

        stored("google meet", MEET.replace("\"type\"", "\"fileId\":\"f9\",\"type\""));
        when(media.getFileUrlById("f9")).thenReturn("https://cdn/f9?sig");
        one = service.one("inst-1", id);
        assertEquals("vacademy", one.get("stored_on"));
        assertEquals("https://cdn/f9?sig", link(one).get("url"));
        assertEquals("full", one.get("part"));
    }

    @Test
    void zoomCloudGivesThePlayPageAndPasscodeButNeverTheDownloadUrl() {
        stored("zoom", ZOOM.formatted("2099-01-01T00:00:00Z"));
        Map<String, Object> rec = recordings(service.forClass("inst-1", "c1")).get(0);
        assertEquals("available", rec.get("status"));
        assertEquals("2099-01-01T00:00:00Z", rec.get("available_until"));
        assertEquals("p@ss", link(rec).get("passcode"));
        assertFalse(rec.toString().contains("/download/"));
        assertEquals("full", rec.get("part"));
        stored("zoom", ZOOM.formatted("2099-01-01T00:00:00Z").replace("shared_screen_with_speaker_view", "audio_only"));
        assertEquals("audio", recordings(service.forClass("inst-1", "c1")).get(0).get("part"));
    }

    @Test
    void anExpiredZoomRecordingHasNoLink() {
        stored("zoom", ZOOM.formatted("2020-01-01T00:00:00Z"));
        Map<String, Object> rec = recordings(service.forClass("inst-1", "c1")).get(0);
        assertEquals("expired", rec.get("status"));
        assertNull(rec.get("link"));
    }

    @Test
    void anImportedYoutubeRecordingDoesNotShowItsMeetingTitleAsAPart() {
        stored("bbb", """
                [{"recordingId":"y1","youtubeVideoUrl":"https://www.youtube.com/watch?v=1","type":"Asha's Personal Meeting Room",
                  "recordingStorage":"YOUTUBE"}]""");
        Map<String, Object> rec = recordings(service.forClass("inst-1", "c1")).get(0);
        assertEquals("full", rec.get("part"));
        assertEquals("youtube", link(rec).get("type"));
    }

    @Test
    void aLinkThatCannotBeMadeIs503ForOneAndNullInAList() {
        stored("bbb", BBB);
        when(media.getFileUrlById("f1")).thenThrow(new RuntimeException("down"));
        when(media.getFileUrlById("f2")).thenReturn("https://cdn/f2?sig");
        List<Map<String, Object>> recs = recordings(service.forClass("inst-1", "c1"));
        assertNull(recs.get(0).get("link"));
        assertNotNull(recs.get(1).get("link"));
        LiveClassApiException e = assertThrows(LiveClassApiException.class,
                () -> service.one("inst-1", (String) recs.get(0).get("recording_id")));
        assertEquals("link_unavailable", e.getCode());
        assertEquals(10, e.getRetryAfterSeconds());
    }

    @Test
    void unknownAndForeignIdsAre404() {
        stored("bbb", BBB);
        when(repo.findClass("inst-2", "c1")).thenReturn(Optional.empty());
        String id = (String) recordings(service.forClass("inst-1", "c1")).get(0).get("recording_id");
        for (String bad : List.of("rec_", "x", "rec_c1", "rec_c1_0000000000000000", "../c1")) {
            assertEquals("not_found", assertThrows(LiveClassApiException.class,
                    () -> service.one("inst-1", bad), bad).getCode());
        }
        assertEquals("not_found", assertThrows(LiveClassApiException.class,
                () -> service.one("inst-2", id)).getCode());
    }

    @Test
    void aClassWithoutRecordingsOrWithUnreadableOnesAnswersAnEmptyList() {
        stored("bbb", null);
        assertEquals(List.of(), service.forClass("inst-1", "c1").get("recordings"));
        stored("bbb", "{broken");
        assertEquals(List.of(), service.forClass("inst-1", "c1").get("recordings"));
    }

    @Test
    void aClassPastMidnightEndsTheNextDay() {
        when(repo.findBatches(any())).thenReturn(Map.of());
        when(repo.findClass("inst-1", "c2")).thenReturn(Optional.of(new ClassRow("c2", "s2", "Late", null,
                "2026-12-31", "23:30:00", "00:30:00", "Asia/Calcutta", "bbb", null)));
        Map<String, Object> out = service.forClass("inst-1", "c2");
        assertEquals("2027-01-01T00:30:00+05:30", out.get("ends_at"));
        assertEquals("Asia/Kolkata", out.get("timezone"));
    }
}
