package vacademy.io.notification_service.features.send.service;

import org.junit.jupiter.api.Test;
import vacademy.io.notification_service.features.send.dto.SendProgressDTO;
import vacademy.io.notification_service.features.send.repository.SendBatchRepository.ProgressRow;

import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

class BulkSendProgressServiceTest {

    private static final String BULK = "STUDENT_MANAGEMENT_BULK_EMAIL";

    /** Record components named like the projection's getters, so it implements it as is. */
    record Row(String getId, String getInstituteId, String getSource, String getSourceId, String getStatus,
               int getTotalRecipients, int getSentCount, int getFailedCount, String getErrorMessage,
               LocalDateTime getCreatedAt, LocalDateTime getCompletedAt) implements ProgressRow {
    }

    private static Row part(String id, String institute, String send, String status, int total, int sent) {
        return new Row(id, institute, BULK, send, status, total, sent, 0, null,
                LocalDateTime.now().minusMinutes(5), null);
    }

    private static BulkSendProgressService.Platform platform(List<? extends ProgressRow> unfinished) {
        return new BulkSendProgressService.Platform(new ArrayList<>(unfinished), 500, 2000, 3, () -> 3600);
    }

    @Test
    void aSendOnItsOwnGoesAtTheInstituteRate() {
        assertThat(BulkSendProgressService.finishSeconds(List.of(1000), 1000, 500)).isEqualTo(120);
    }

    @Test
    void aSmallSendBesideABigOneFinishesFirstAndTheBigOneThenSpeedsUp() {
        List<Integer> sends = List.of(60, 63_000);
        // Both at 250/min until the small one is done, then the big one alone at 500/min.
        assertThat(BulkSendProgressService.finishSeconds(sends, 60, 500)).isEqualTo(14);
        assertThat(BulkSendProgressService.finishSeconds(sends, 63_000, 500)).isEqualTo(7567);
    }

    @Test
    void fourInstitutesEachGetTheirFullRateAndAFifthMakesEveryoneShare() {
        List<Row> four = new ArrayList<>();
        for (int i = 0; i < 4; i++) {
            four.add(part("b" + i, "inst-" + i, "s" + i, "PROCESSING", 1000, 0));
        }
        assertThat(platform(four).instituteRate("inst-0")).isEqualTo(500);
        assertThat(platform(four).busy()).isFalse();

        List<Row> five = new ArrayList<>(four);
        five.add(part("b4", "inst-4", "s4", "PROCESSING", 1000, 0));
        assertThat(platform(five).instituteRate("inst-0")).isEqualTo(400);
        assertThat(platform(five).busy()).isTrue();
        assertThat(platform(five).otherInstitutes("inst-0")).isEqualTo(4);
    }

    @Test
    void aSendIsSummedOverItsPartsWithTimeLeft() {
        List<Row> parts = List.of(
                part("p1", "inst", "send-1", "COMPLETED", 1000, 1000),
                part("p2", "inst", "send-1", "PROCESSING", 1000, 400),
                part("p3", "inst", "send-1", "QUEUED", 1000, 0));
        SendProgressDTO dto = BulkSendProgressService.summarise("send-1", parts, platform(parts.subList(1, 3)));

        assertThat(dto.getStatus()).isEqualTo("SENDING");
        assertThat(dto.getTotal()).isEqualTo(3000);
        assertThat(dto.getSent()).isEqualTo(1400);
        assertThat(dto.getParts()).isEqualTo(3);
        assertThat(dto.getFinishInSeconds()).isEqualTo(192); // 1,600 left at 500 a minute
        assertThat(dto.getRatePerMinute()).isEqualTo(500);
        assertThat(dto.getCompletedAt()).isNull();
    }

    @Test
    void aSendWaitingBehindAFullLaneShowsWhenItStarts() {
        List<Row> unfinished = List.of(
                part("a1", "inst", "big", "PROCESSING", 1000, 500),
                part("a2", "inst", "big", "PROCESSING", 1000, 700),
                part("a3", "inst", "big", "PROCESSING", 1000, 800),
                part("n1", "inst", "new", "QUEUED", 60, 0));
        SendProgressDTO dto = BulkSendProgressService.summarise("new", List.of(unfinished.get(3)), platform(unfinished));

        assertThat(dto.getStatus()).isEqualTo("QUEUED");
        // The closest running part has 200 left; three running parts share 500 a minute.
        assertThat(dto.getStartsInSeconds()).isEqualTo(72);
    }

    @Test
    void aQueuedSendWithAFreeSlotStartsNow() {
        List<Row> unfinished = List.of(part("n1", "inst", "new", "QUEUED", 60, 0));
        SendProgressDTO dto = BulkSendProgressService.summarise("new", unfinished, platform(unfinished));
        assertThat(dto.getStartsInSeconds()).isZero();
    }

    @Test
    void aSendPausedAtTheDailyLimitSaysWhenItCarriesOn() {
        List<Row> parts = List.of(part("p1", "inst", "s", "WAITING", 1000, 400));
        SendProgressDTO dto = BulkSendProgressService.summarise("s", parts, platform(List.of()));

        assertThat(dto.getStatus()).isEqualTo("PAUSED");
        assertThat(dto.getResumesInSeconds()).isEqualTo(3600);
        assertThat(dto.getFinishInSeconds()).isEqualTo(3600 + 72); // then 600 left at 500 a minute
    }

    @Test
    void finishedSendsReportHowTheyEnded() {
        Row done = new Row("p1", "inst", BULK, "s", "COMPLETED", 10, 10, 0, null, LocalDateTime.now(), LocalDateTime.now());
        Row someFailed = new Row("p2", "inst", BULK, "s", "PARTIAL", 10, 8, 2, null, LocalDateTime.now(), LocalDateTime.now());
        Row stopped = new Row("p3", "inst", BULK, "s", "STOPPED", 600, 0, 0, "Auto-stopped at 0 of 600: bounces",
                LocalDateTime.now(), LocalDateTime.now());

        assertThat(BulkSendProgressService.summarise("s", List.of(done), platform(List.of())).getStatus())
                .isEqualTo("COMPLETED");
        assertThat(BulkSendProgressService.summarise("s", List.of(done, someFailed), platform(List.of())).getStatus())
                .isEqualTo("PARTIAL");
        SendProgressDTO halted = BulkSendProgressService.summarise("s", List.of(stopped), platform(List.of()));
        assertThat(halted.getStatus()).isEqualTo("STOPPED");
        assertThat(halted.getMessage()).contains("bounces");
        assertThat(halted.getFinishInSeconds()).isNull();
    }

    @Test
    void theWholeSendIsCheckedForCreditsOnItsFirstPartOnly() {
        assertThat(UnifiedSendService.wholeSendUnits(1000, 1000, 63_108, false)).isEqualTo(63_108);
        assertThat(UnifiedSendService.wholeSendUnits(1000, 1000, 63_108, true)).isEqualTo(1000);
        assertThat(UnifiedSendService.wholeSendUnits(60, 60, null, false)).isEqualTo(60);
        assertThat(UnifiedSendService.wholeSendUnits(2000, 1000, 2000, false)).isEqualTo(4000); // units per mail kept
    }
}
