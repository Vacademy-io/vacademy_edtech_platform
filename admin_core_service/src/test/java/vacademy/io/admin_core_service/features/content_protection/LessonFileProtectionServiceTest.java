package vacademy.io.admin_core_service.features.content_protection;

import org.junit.jupiter.api.Test;
import org.springframework.jdbc.core.namedparam.MapSqlParameterSource;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;
import org.springframework.jdbc.core.namedparam.SqlParameterSource;
import vacademy.io.admin_core_service.features.media_service.service.MediaService;

import java.util.List;
import java.util.Map;
import java.util.stream.IntStream;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

class LessonFileProtectionServiceTest {

    private final NamedParameterJdbcTemplate jdbc = mock(NamedParameterJdbcTemplate.class);
    private final MediaService media = mock(MediaService.class);

    private LessonFileProtectionService service(String institutes) {
        return new LessonFileProtectionService(jdbc, media, institutes);
    }

    private void found(List<String> ids) {
        when(jdbc.queryForList(anyString(), any(SqlParameterSource.class), eq(String.class))).thenReturn(ids);
    }

    @Test
    void offWhenNoInstituteIsListed() {
        assertEquals(Map.of(), service(" ").sweep(60));
        verifyNoInteractions(jdbc, media);
    }

    @Test
    void remembersWhatHappenedToEachFile() {
        found(List.of("a", "b"));
        when(media.protectLessonFiles(List.of("a", "b"))).thenReturn(Map.of("a", "protected"));
        assertEquals(Map.of("protected", 1, "failed", 1), service("i1").sweep(60));
        verify(jdbc, times(2)).update(anyString(), any(MapSqlParameterSource.class));
    }

    @Test
    void remembersNothingWhenTheMediaServiceIsDown() {
        found(IntStream.range(0, 25).mapToObj(i -> "f" + i).toList());
        when(media.protectLessonFiles(any())).thenReturn(Map.of());
        assertEquals(Map.of(), service("*").sweep(60));
        verify(media, times(1)).protectLessonFiles(any());
        verify(jdbc, never()).update(anyString(), any(MapSqlParameterSource.class));
    }

    @Test
    void asksInSmallGroups() {
        found(IntStream.range(0, 25).mapToObj(i -> "f" + i).toList());
        when(media.protectLessonFiles(any())).thenAnswer(i -> {
            List<String> ids = i.getArgument(0);
            return ids.stream().collect(java.util.stream.Collectors.toMap(x -> x, x -> "protected"));
        });
        assertEquals(Map.of("protected", 25), service("*").sweep(60));
        verify(media, times(3)).protectLessonFiles(any());
    }
}
