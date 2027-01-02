package vacademy.io.notification_service.features.send.service;

import org.junit.jupiter.api.Test;

import java.time.LocalDateTime;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

class BulkEmailDailyBudgetTest {

    private static final LocalDateTime NINE = LocalDateTime.of(2026, 11, 30, 9, 0);

    @Test
    void thereIsRoomWhileTheWindowIsUnderTheCap() {
        List<BulkEmailDailyBudget.Bucket> buckets = List.of(new BulkEmailDailyBudget.Bucket(NINE, 100_000));
        assertThat(BulkEmailDailyBudget.freeAt(buckets, 25, 120_000)).isNull();
    }

    @Test
    void aFullWindowFreesUpWhenItsOldestHoursLeaveIt() {
        List<BulkEmailDailyBudget.Bucket> buckets = List.of(
                new BulkEmailDailyBudget.Bucket(NINE, 60_000),
                new BulkEmailDailyBudget.Bucket(NINE.plusHours(2), 60_000));
        // Full at 120,000: the 09:00 hour has to leave the 25-hour window first.
        assertThat(BulkEmailDailyBudget.freeAt(buckets, 25, 120_000)).isEqualTo(NINE.plusHours(25));
    }

    @Test
    void theWindowCoversThisHourAndTheTwentyFourBefore() {
        assertThat(BulkEmailDailyBudget.windowStart(NINE)).isEqualTo(NINE.minusHours(24));
    }
}
