package vacademy.io.admin_core_service.core.security;

import com.zaxxer.hikari.HikariDataSource;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.boot.autoconfigure.jdbc.DataSourceProperties;
import org.springframework.jdbc.core.RowCallbackHandler;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;
import org.springframework.test.util.ReflectionTestUtils;
import org.springframework.transaction.support.TransactionOperations;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import vacademy.io.admin_core_service.core.security.RecordInstituteResolver.Kind;

import javax.sql.DataSource;
import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collection;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.stream.IntStream;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyMap;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/** Which of several records belong to other institutes only, in how many statements. */
class RecordsOfOtherInstitutesTest {

    private static final String OWN = "inst-1";

    private final NamedParameterJdbcTemplate jdbc = mock(NamedParameterJdbcTemplate.class);
    private RecordInstituteResolver records;

    /** What the database holds: a record id and an institute it belongs to. */
    private final List<String[]> rows = new ArrayList<>();
    /** The ids each statement was asked for. */
    private final List<Collection<String>> asked = new ArrayList<>();

    @BeforeEach
    void setUp() {
        DataSourceProperties nowhere = mock(DataSourceProperties.class);
        records = new RecordInstituteResolver(nowhere, 1, 300);
        ReflectionTestUtils.setField(records, "jdbc", jdbc);
        ReflectionTestUtils.setField(records, "ownTransaction", TransactionOperations.withoutTransaction());
        doAnswer(call -> {
            Map<String, Collection<String>> parameters = call.getArgument(1);
            Collection<String> ids = List.copyOf(parameters.get("ids"));
            asked.add(ids);
            for (String[] row : rows) {
                if (ids.contains(row[0])) {
                    ResultSet found = mock(ResultSet.class);
                    when(found.getString(1)).thenReturn(row[0]);
                    when(found.getString(2)).thenReturn(row[1]);
                    call.<RowCallbackHandler>getArgument(2).processRow(found);
                }
            }
            return null;
        }).when(jdbc).query(anyString(), anyMap(), any(RowCallbackHandler.class));
    }

    @AfterEach
    void close() {
        records.close();
    }

    private void row(String id, String institute) {
        rows.add(new String[] {id, institute});
    }

    @Test
    void aRecordOfNoneOfItsInstitutesIsOneOfOthers() {
        row("own", OWN);
        row("other", "inst-2");
        row("shared", "inst-2");
        row("shared", OWN);
        row("shared", "inst-3");
        row("ofTwoOthers", "inst-2");
        row("ofTwoOthers", "inst-3");
        row("withoutInstitute", null);
        row("blankInstitute", " ");
        for (Kind kind : Kind.values()) {
            assertEquals(Set.of("other", "ofTwoOthers"), records.ofOtherInstitutes(kind, List.of("own", "other", "shared",
                    "ofTwoOthers", "withoutInstitute", "blankInstitute", "names nothing"), OWN), kind.name());
        }
    }

    @Test
    void theIdsGoIntoAsFewStatementsAsPossible() {
        List<String> ids = IntStream.range(0, 5000).mapToObj(i -> "id-" + i).toList();
        row("id-0", "inst-2");
        row("id-499", OWN);
        row("id-500", "inst-2");
        row("id-4999", "inst-2");
        assertEquals(Set.of("id-0", "id-500", "id-4999"), records.ofOtherInstitutes(Kind.PERSON, ids, OWN));
        assertEquals(10, asked.size());
        assertEquals(ids, asked.stream().flatMap(Collection::stream).toList());
        assertEquals(RecordInstituteResolver.IDS_PER_STATEMENT, asked.get(0).size());
    }

    @Test
    void anIdIsAskedForOnceAndABlankOneNever() {
        records.ofOtherInstitutes(Kind.LEAD, Arrays.asList("a", " a ", null, "", " ", "b", "a"), OWN);
        assertEquals(List.of(List.of("a", "b")), asked);
        asked.clear();
        assertEquals(Set.of(), records.ofOtherInstitutes(Kind.LEAD, Arrays.asList(null, " "), OWN));
        assertEquals(Set.of(), records.ofOtherInstitutes(Kind.LEAD, null, OWN));
        assertEquals(List.of(), asked);
    }

    /** Custom fields are found by the institute's own rows first; only the rest is asked for by field. */
    @Test
    void onlyCustomFieldsTheInstituteDoesNotUseAreLookedUpElsewhere() {
        when(jdbc.queryForList(anyString(), anyMap(), eq(String.class))).thenReturn(List.of("own-1", "own-2"));
        row("other", "inst-2");
        assertEquals(Set.of("other"), records.ofOtherInstitutes(Kind.CUSTOM_FIELD, List.of("own-1", "other", "own-2"), OWN));
        assertEquals(List.of(List.of("other")), asked);
        asked.clear();
        assertEquals(Set.of(), records.ofOtherInstitutes(Kind.CUSTOM_FIELD, List.of("own-1", "own-2"), OWN));
        assertEquals(List.of(), asked);
        verify(jdbc, times(2)).queryForList(anyString(), anyMap(), eq(String.class));
    }

    @Test
    void everyOtherKindTakesOneStatement() {
        for (Kind kind : Kind.values()) {
            if (kind != Kind.CUSTOM_FIELD) {
                records.ofOtherInstitutes(kind, List.of("a", "b"), OWN);
            }
        }
        assertEquals(Kind.values().length - 1, asked.size());
        verify(jdbc, never()).queryForList(anyString(), anyMap(), eq(String.class));
    }

    @Test
    void aFailedLookupIsTheCallersToHandle() {
        doThrow(new IllegalStateException("no connection")).when(jdbc)
                .query(anyString(), anyMap(), any(RowCallbackHandler.class));
        assertThrows(IllegalStateException.class, () -> records.ofOtherInstitutes(Kind.WORKFLOW, List.of("wf-1"), OWN));
    }

    /** A workflow asks in the middle of its transaction, and goes on for as long as its steps take. */
    @Test
    void aLookupInsideATransactionGivesItsConnectionBack() throws SQLException {
        PreparedStatement statement = mock(PreparedStatement.class);
        when(statement.executeQuery()).thenReturn(mock(ResultSet.class));
        Connection connection = mock(Connection.class);
        when(connection.isValid(anyInt())).thenReturn(true);
        when(connection.getAutoCommit()).thenReturn(true);
        when(connection.prepareStatement(anyString())).thenReturn(statement);
        DataSource database = mock(DataSource.class);
        when(database.getConnection()).thenReturn(connection);
        RecordInstituteResolver asInTheService = new RecordInstituteResolver(mock(DataSourceProperties.class), 1, 300);
        HikariDataSource pool = (HikariDataSource) ReflectionTestUtils.getField(asInTheService, "pool");
        pool.setDataSource(database);

        TransactionSynchronizationManager.initSynchronization();
        try {
            assertEquals(Set.of(), asInTheService.ofOtherInstitutes(Kind.WORKFLOW, List.of("wf-1"), OWN));
            verify(statement).executeQuery();
            assertEquals(0, pool.getHikariPoolMXBean().getActiveConnections());
            assertTrue(TransactionSynchronizationManager.isSynchronizationActive(), "the caller's transaction goes on");

            // A lookup made before the work of a request starts is not meant for this: it keeps it.
            asInTheService.ofLiveSession("session-1");
            assertEquals(1, pool.getHikariPoolMXBean().getActiveConnections());
        } finally {
            TransactionSynchronizationManager.unbindResourceIfPossible(pool);
            TransactionSynchronizationManager.clearSynchronization();
            asInTheService.close();
        }
    }
}
