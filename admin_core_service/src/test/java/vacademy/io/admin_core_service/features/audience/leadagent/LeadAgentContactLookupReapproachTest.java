package vacademy.io.admin_core_service.features.audience.leadagent;

import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.jdbc.core.namedparam.MapSqlParameterSource;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;
import org.springframework.test.util.ReflectionTestUtils;
import vacademy.io.admin_core_service.features.audience.leadagent.service.LeadAgentContactLookup;

import java.sql.Timestamp;
import java.time.LocalDateTime;
import java.util.List;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

/** A7: a lead lost or not interested long ago no longer blocks re-approaching its organisation. */
class LeadAgentContactLookupReapproachTest {

    private final NamedParameterJdbcTemplate jdbc = mock(NamedParameterJdbcTemplate.class);
    private final LeadAgentContactLookup lookup = new LeadAgentContactLookup(jdbc);

    @Test
    void oldLostLeadsAreLeftOutAfterSixMonthsByDefault() {
        ArgumentCaptor<String> sql = ArgumentCaptor.forClass(String.class);
        ArgumentCaptor<MapSqlParameterSource> params = ArgumentCaptor.forClass(MapSqlParameterSource.class);
        when(jdbc.queryForList(sql.capture(), params.capture(), eq(String.class))).thenReturn(List.of("9876543210"));

        assertEquals(java.util.Set.of("9876543210"), lookup.existingPhones("i1", List.of("9876543210")));

        assertTrue(sql.getValue().contains("'LOST', 'NOT_INTERESTED'"), sql.getValue());
        assertTrue(sql.getValue().contains("<> 'OPTED_OUT'"), "an opt-out always counts");
        Timestamp before = (Timestamp) params.getValue().getValue("lostBefore");
        LocalDateTime sixMonths = LocalDateTime.now().minusMonths(6);
        assertTrue(Math.abs(java.time.Duration.between(before.toLocalDateTime(), sixMonths).toMinutes()) < 2);
    }

    @Test
    void zeroMonthsKeepsEveryOldLeadCounting() {
        ReflectionTestUtils.invokeMethod(lookup, "setReapproachLostAfterMonths", 0);
        ArgumentCaptor<MapSqlParameterSource> params = ArgumentCaptor.forClass(MapSqlParameterSource.class);
        when(jdbc.queryForList(anyString(), params.capture(), eq(String.class))).thenReturn(List.of());

        lookup.existingEmails("i1", List.of("a@b.in"));

        assertTrue(params.getValue().hasValue("lostBefore"));
        assertNull(params.getValue().getValue("lostBefore"));
    }
}
