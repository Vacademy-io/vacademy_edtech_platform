package vacademy.io.admin_core_service.core.security;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.boot.autoconfigure.jdbc.DataSourceProperties;
import org.springframework.jdbc.core.RowCallbackHandler;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;
import org.springframework.test.util.ReflectionTestUtils;

import java.sql.ResultSet;
import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.function.Function;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyMap;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.verifyNoMoreInteractions;
import static org.mockito.Mockito.when;

/** The lookups that answer per record: one statement, whatever the number of ids. */
class RecordInstituteResolverTest {

    private final NamedParameterJdbcTemplate jdbc = mock(NamedParameterJdbcTemplate.class);
    private final RecordInstituteResolver records = resolver(jdbc);

    /** The lookups on the statements of {@code jdbc}; its own pool opens no connection. */
    private static RecordInstituteResolver resolver(NamedParameterJdbcTemplate jdbc) {
        DataSourceProperties nowhere = new DataSourceProperties();
        nowhere.setUrl("jdbc:postgresql://127.0.0.1:1/none");
        nowhere.setUsername("none");
        nowhere.setPassword("none");
        RecordInstituteResolver records = new RecordInstituteResolver(nowhere, 1, 300);
        ReflectionTestUtils.setField(records, "jdbc", jdbc);
        return records;
    }

    @AfterEach
    void tearDown() {
        records.close();
    }

    /** Every statement finds these rows: id, institute. */
    private void rows(String[]... rows) {
        doAnswer(call -> {
            for (String[] row : rows) {
                ResultSet found = mock(ResultSet.class);
                when(found.getString(1)).thenReturn(row[0]);
                when(found.getString(2)).thenReturn(row[1]);
                call.<RowCallbackHandler>getArgument(2).processRow(found);
            }
            return null;
        }).when(jdbc).query(anyString(), anyMap(), any(RowCallbackHandler.class));
    }

    private void assertPerRecord(Function<List<String>, Map<String, String>> lookup, String table) {
        rows(new String[]{"id-1", "inst-1"}, new String[]{"id-2", " "}, new String[]{"id-3", null});
        Map<String, String> expected = new LinkedHashMap<>();
        expected.put("id-1", "inst-1");
        expected.put("id-2", null);
        expected.put("id-3", null);

        assertEquals(expected, lookup.apply(Arrays.asList("id-1", "id-2", null, "", "id-3", "id-1", "id-of-nothing")));
        verify(jdbc).query(org.mockito.ArgumentMatchers.contains(" FROM " + table + " "),
                eq(Map.of("ids", List.of("id-1", "id-2", "id-3", "id-of-nothing"))), any(RowCallbackHandler.class));
        verifyNoMoreInteractions(jdbc);
    }

    @Test
    @DisplayName("lead lists: the institute of each, null for one without an institute, nothing for an unknown id")
    void leadLists() {
        assertPerRecord(records::institutesByAudience, "audience");
    }

    @Test
    @DisplayName("leads: the institute of each, null for one without an institute, nothing for an unknown id")
    void leads() {
        assertPerRecord(records::institutesByLead, "audience_response");
    }

    @Test
    @DisplayName("follow-ups: the institute of each, null for one without an institute, nothing for an unknown id")
    void followUps() {
        assertPerRecord(records::institutesByLeadFollowup, "lead_followup");
    }

    @Test
    @DisplayName("lead statuses: the institute of each, null for one without an institute, nothing for an unknown id")
    void leadStatuses() {
        assertPerRecord(records::institutesByLeadStatus, "lead_status");
    }

    @Test
    @DisplayName("lead tiers: the institute of each, null for one without an institute, nothing for an unknown id")
    void leadTiers() {
        assertPerRecord(records::institutesByLeadTier, "lead_tier");
    }

    @Test
    @DisplayName("no ids: no statement")
    void noIds() {
        for (Function<List<String>, Map<String, String>> lookup : List.<Function<List<String>, Map<String, String>>>of(
                records::institutesByAudience, records::institutesByLead, records::institutesByLeadFollowup,
                records::institutesByLeadStatus, records::institutesByLeadTier)) {
            assertEquals(Map.of(), lookup.apply(null));
            assertEquals(Map.of(), lookup.apply(Arrays.asList(null, " ")));
        }
        verifyNoInteractions(jdbc);
    }
}
