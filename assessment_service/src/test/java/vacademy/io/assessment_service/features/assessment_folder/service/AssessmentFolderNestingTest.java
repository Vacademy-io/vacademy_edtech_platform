package vacademy.io.assessment_service.features.assessment_folder.service;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.mockito.junit.jupiter.MockitoSettings;
import org.mockito.quality.Strictness;
import vacademy.io.assessment_service.features.assessment_folder.dto.AssessmentFolderDto;
import vacademy.io.assessment_service.features.assessment_folder.dto.AssessmentFolderRequest;
import vacademy.io.assessment_service.features.assessment_folder.dto.LearnerFolderListRequest;
import vacademy.io.assessment_service.features.assessment_folder.dto.LearnerFolderListResponse;
import vacademy.io.assessment_service.features.assessment_folder.dto.MoveFolderRequest;
import vacademy.io.assessment_service.features.assessment_folder.entity.AssessmentFolder;
import vacademy.io.assessment_service.features.assessment_folder.repository.AssessmentFolderMappingRepository;
import vacademy.io.assessment_service.features.assessment_folder.repository.AssessmentFolderRepository;
import vacademy.io.common.exceptions.VacademyException;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.parser.PartTree;

import java.lang.reflect.Method;

import java.util.ArrayList;
import java.util.Iterator;
import java.util.LinkedHashSet;
import java.util.Set;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;

import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyList;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.ArgumentMatchers.isNull;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * Subfolders: a folder can sit inside another folder (parent_id). Existing folders have no
 * parent, so everything that worked with one level must keep working unchanged.
 */
@ExtendWith(MockitoExtension.class)
@MockitoSettings(strictness = Strictness.LENIENT)
class AssessmentFolderNestingTest {

    private static final String INSTITUTE = "inst-1";

    @Mock
    private AssessmentFolderRepository folderRepository;
    @Mock
    private AssessmentFolderMappingRepository mappingRepository;
    @InjectMocks
    private AssessmentFolderService service;

    private final Map<String, AssessmentFolder> folders = new LinkedHashMap<>();

    @BeforeEach
    void wireRepository() {
        when(folderRepository.findByIdAndInstituteId(anyString(), eq(INSTITUTE)))
                .thenAnswer(inv -> Optional.ofNullable(folders.get((String) inv.getArgument(0))));
        when(folderRepository.findByInstituteIdOrderByDisplayOrderAscCreatedAtAsc(INSTITUTE))
                .thenAnswer(inv -> new ArrayList<>(folders.values()));
        when(folderRepository.findByInstituteIdAndParentIdOrderByDisplayOrderAscCreatedAtAsc(eq(INSTITUTE), anyString()))
                .thenAnswer(inv -> folders.values().stream()
                        .filter(f -> inv.getArgument(1).equals(f.getParentId())).toList());
        when(folderRepository.findMaxDisplayOrder(INSTITUTE)).thenReturn(9);
        when(folderRepository.save(any(AssessmentFolder.class))).thenAnswer(inv -> {
            AssessmentFolder f = inv.getArgument(0);
            if (f.getId() == null) f.setId("new");
            return f;
        });
    }

    private AssessmentFolder folder(String id, String parentId, String status) {
        AssessmentFolder f = AssessmentFolder.builder().id(id).instituteId(INSTITUTE).parentId(parentId)
                .name("Folder " + id).displayOrder(folders.size()).status(status).build();
        folders.put(id, f);
        return f;
    }

    /** A row of findLearnerFolders: id, name, description, image_url, display_order, status, parent_id, count. */
    private Object[] learnerRow(String id, long count) {
        AssessmentFolder f = folders.get(id);
        return new Object[]{id, f.getName(), null, null, f.getDisplayOrder(), f.getStatus(), f.getParentId(), count};
    }

    /** The learner query's 10-column row: the 8 above, then live_count and upcoming_count. */
    private Object[] learnerRow(String id, long count, long live, long upcoming) {
        AssessmentFolder f = folders.get(id);
        return new Object[]{id, f.getName(), null, null, f.getDisplayOrder(), f.getStatus(), f.getParentId(), count,
                live, upcoming};
    }

    private void learnerSees(Object[]... rows) {
        when(folderRepository.findLearnerFolders(eq(INSTITUTE), anyList(), anyList(), any(), anyList()))
                .thenReturn(List.of(rows));
        when(folderRepository.countLearnerUnfiled(eq(INSTITUTE), anyList(), anyList(), any(), anyList()))
                .thenReturn(4L);
    }

    private static LearnerFolderListRequest nested(String parentId) {
        LearnerFolderListRequest request = new LearnerFolderListRequest();
        request.setBatchIds(List.of("b-1"));
        request.setNested(true);
        request.setParentId(parentId);
        return request;
    }

    private static List<String> ids(List<AssessmentFolderDto> dtos) {
        return dtos.stream().map(AssessmentFolderDto::getId).toList();
    }

    @Test
    @DisplayName("every derived folder query names real entity fields (else the service fails to boot)")
    void derivedQueriesParse() {
        int checked = 0;
        for (Method method : AssessmentFolderRepository.class.getDeclaredMethods()) {
            if (method.isAnnotationPresent(Query.class) || !method.getName().startsWith("find")) continue;
            assertDoesNotThrow(() -> new PartTree(method.getName(), AssessmentFolder.class), method.getName());
            checked++;
        }
        assertTrue(checked >= 4, "expected the derived finders to be checked, got " + checked);
    }

    @Test
    @DisplayName("create without a parent stays a top-level folder, as before")
    void createTopLevel() {
        AssessmentFolderRequest request = new AssessmentFolderRequest();
        request.setName("English");
        AssessmentFolderDto dto = service.create(null, INSTITUTE, request);
        assertNull(dto.getParentId());
        assertEquals(10, dto.getDisplayOrder());
    }

    @Test
    @DisplayName("create with a parent makes a subfolder")
    void createSubfolder() {
        folder("eng", null, "ACTIVE");
        AssessmentFolderRequest request = new AssessmentFolderRequest();
        request.setName("Grammar");
        request.setParentId("eng");
        assertEquals("eng", service.create(null, INSTITUTE, request).getParentId());
    }

    @Test
    @DisplayName("create under another institute's folder is refused")
    void createUnderForeignParent() {
        AssessmentFolderRequest request = new AssessmentFolderRequest();
        request.setName("Grammar");
        request.setParentId("someone-elses");
        assertThrows(VacademyException.class, () -> service.create(null, INSTITUTE, request));
        verify(folderRepository, never()).save(any());
    }

    @Test
    @DisplayName("update never moves a folder, even though the edit form sends no parent")
    void updateKeepsParent() {
        folder("eng", null, "ACTIVE");
        folder("gram", "eng", "ACTIVE");
        AssessmentFolderRequest request = new AssessmentFolderRequest();
        request.setName("Grammar 2");
        assertEquals("eng", service.update(INSTITUTE, "gram", request).getParentId());
    }

    @Test
    @DisplayName("move-folder puts a folder inside another one, and back to the top level")
    void moveFolder() {
        folder("eng", null, "ACTIVE");
        folder("gram", null, "ACTIVE");
        assertEquals("eng", service.moveFolder(INSTITUTE, new MoveFolderRequest("gram", "eng")).getParentId());
        assertNull(service.moveFolder(INSTITUTE, new MoveFolderRequest("gram", " ")).getParentId());
    }

    @Test
    @DisplayName("move-folder refuses itself and its own subfolders (no loops)")
    void moveFolderNoLoops() {
        folder("eng", null, "ACTIVE");
        folder("gram", "eng", "ACTIVE");
        folder("tenses", "gram", "ACTIVE");
        assertThrows(VacademyException.class, () -> service.moveFolder(INSTITUTE, new MoveFolderRequest("eng", "eng")));
        assertThrows(VacademyException.class, () -> service.moveFolder(INSTITUTE, new MoveFolderRequest("eng", "gram")));
        assertThrows(VacademyException.class, () -> service.moveFolder(INSTITUTE, new MoveFolderRequest("eng", "tenses")));
        assertThrows(VacademyException.class, () -> service.moveFolder(INSTITUTE, new MoveFolderRequest("eng", "missing")));
        assertNull(folders.get("eng").getParentId());
    }

    @Test
    @DisplayName("deleting a folder keeps its subfolders: they move up to its place")
    @SuppressWarnings("unchecked")
    void deleteKeepsSubfolders() {
        folder("eng", null, "ACTIVE");
        folder("gram", "eng", "ACTIVE");
        folder("tenses", "gram", "ACTIVE");
        folder("writing", "gram", "ACTIVE");
        service.delete(INSTITUTE, "gram");

        ArgumentCaptor<List<AssessmentFolder>> saved = ArgumentCaptor.forClass(List.class);
        verify(folderRepository).saveAll(saved.capture());
        assertEquals(List.of("tenses", "writing"), saved.getValue().stream().map(AssessmentFolder::getId).toList());
        assertEquals("eng", folders.get("tenses").getParentId());
        assertEquals("eng", folders.get("writing").getParentId());
        verify(mappingRepository).deleteByFolderId("gram");
        verify(folderRepository).delete(folders.get("gram"));
    }

    @Test
    @DisplayName("deleting a folder with no subfolders works exactly as before")
    void deleteLeaf() {
        folder("eng", null, "ACTIVE");
        service.delete(INSTITUTE, "eng");
        verify(folderRepository, never()).saveAll(anyList());
        verify(mappingRepository).deleteByFolderId("eng");
    }

    @Test
    @DisplayName("learner list without `nested` is the old flat answer (older app versions)")
    void learnerFlatUnchanged() {
        folder("eng", null, "ACTIVE");
        folder("gram", "eng", "ACTIVE");
        learnerSees(learnerRow("gram", 3));
        LearnerFolderListRequest request = new LearnerFolderListRequest();
        request.setBatchIds(List.of("b-1"));

        LearnerFolderListResponse response = service.listForLearner(INSTITUTE, request);
        assertEquals(List.of("gram"), ids(response.getFolders()));
        assertEquals(3L, response.getFolders().get(0).getAssessmentCount());
        assertNull(response.getFolders().get(0).getTotalCount());
        assertEquals(4L, response.getUnfiledCount());
        assertNull(response.getNested());
        assertNull(response.getParent());
        assertNull(response.getPath());
        verify(folderRepository, never()).findByInstituteIdOrderByDisplayOrderAscCreatedAtAsc(anyString());
    }

    private static Set<String> keys(JsonNode node) {
        Set<String> keys = new LinkedHashSet<>();
        for (Iterator<String> it = node.fieldNames(); it.hasNext(); ) keys.add(it.next());
        return keys;
    }

    @Test
    @DisplayName("JSON of the old flat answer and of a folder is exactly what apps read today")
    void flatJsonShapeUnchanged() throws Exception {
        folder("eng", null, "ACTIVE");
        learnerSees(learnerRow("eng", 2));
        LearnerFolderListRequest request = new LearnerFolderListRequest();
        request.setBatchIds(List.of("b-1"));
        JsonNode json = new ObjectMapper().valueToTree(service.listForLearner(INSTITUTE, request));
        assertEquals(Set.of("folders", "unfiled_count"), keys(json));
        assertEquals(Set.of("id", "name", "description", "image_url", "display_order", "status", "parent_id",
                "assessment_count"), keys(json.get("folders").get(0)));

        // The request body older apps send still parses (no nested / parent_id).
        LearnerFolderListRequest parsed = new ObjectMapper().readValue(
                "{\"batch_ids\":[\"b-1\"],\"user_ids\":[\"u-1\"],\"assessment_types\":[\"ASSESSMENT\"]}",
                LearnerFolderListRequest.class);
        assertNull(parsed.getNested());
        assertNull(parsed.getParentId());
    }

    @Test
    @DisplayName("nested: top level lists parents with counts that include their subfolders")
    void learnerNestedTopLevel() {
        folder("eng", null, "ACTIVE");
        folder("gram", "eng", "ACTIVE");
        folder("maths", null, "ACTIVE");
        folder("empty", null, "ACTIVE");
        learnerSees(learnerRow("eng", 1), learnerRow("gram", 3), learnerRow("maths", 2));

        LearnerFolderListResponse response = service.listForLearner(INSTITUTE, nested(null));
        assertEquals(List.of("eng", "maths"), ids(response.getFolders()));
        AssessmentFolderDto eng = response.getFolders().get(0);
        assertEquals(1L, eng.getAssessmentCount());
        assertEquals(4L, eng.getTotalCount());
        assertEquals(1L, eng.getSubfolderCount());
        assertEquals(4L, response.getUnfiledCount());
        assertEquals(Boolean.TRUE, response.getNested());
        assertNull(response.getParent());
        assertTrue(response.getPath().isEmpty());
    }

    @Test
    @DisplayName("nested: a parent holding only subfolders is still shown")
    void learnerNestedParentWithoutOwnTests() {
        folder("eng", null, "ACTIVE");
        folder("gram", "eng", "ACTIVE");
        learnerSees(learnerRow("gram", 2));
        LearnerFolderListResponse response = service.listForLearner(INSTITUTE, nested(null));
        assertEquals(List.of("eng"), ids(response.getFolders()));
        assertEquals(0L, response.getFolders().get(0).getAssessmentCount());
        assertEquals(2L, response.getFolders().get(0).getTotalCount());
    }

    @Test
    @DisplayName("nested: inside a folder, its subfolders, the open folder and the path above it")
    void learnerNestedInside() {
        folder("eng", null, "ACTIVE");
        folder("gram", "eng", "ACTIVE");
        folder("tenses", "gram", "ACTIVE");
        folder("writing", "eng", "ACTIVE");
        learnerSees(learnerRow("tenses", 2), learnerRow("writing", 1));

        LearnerFolderListResponse inEng = service.listForLearner(INSTITUTE, nested("eng"));
        assertEquals(List.of("gram", "writing"), ids(inEng.getFolders()));
        assertEquals("eng", inEng.getParent().getId());
        assertEquals(3L, inEng.getParent().getTotalCount());
        assertTrue(inEng.getPath().isEmpty());
        assertEquals(0L, inEng.getUnfiledCount());

        LearnerFolderListResponse inGram = service.listForLearner(INSTITUTE, nested("gram"));
        assertEquals(List.of("tenses"), ids(inGram.getFolders()));
        assertEquals(List.of("eng"), ids(inGram.getPath()));
        verify(folderRepository, never()).countLearnerUnfiled(anyString(), anyList(), anyList(), isNull(), anyList());
    }

    @Test
    @DisplayName("nested: a hidden folder's subfolders show in its place, so no test is lost")
    void learnerNestedHiddenParent() {
        folder("eng", null, "HIDDEN");
        folder("gram", "eng", "ACTIVE");
        folder("maths", null, "ACTIVE");
        folder("algebra", "maths", "HIDDEN");
        folder("linear", "algebra", "ACTIVE");
        learnerSees(learnerRow("gram", 2), learnerRow("linear", 1));

        LearnerFolderListResponse top = service.listForLearner(INSTITUTE, nested(null));
        assertEquals(List.of("gram", "maths"), ids(top.getFolders()));
        assertEquals(1L, top.getFolders().get(1).getTotalCount());

        LearnerFolderListResponse inMaths = service.listForLearner(INSTITUTE, nested("maths"));
        assertEquals(List.of("linear"), ids(inMaths.getFolders()));

        // Opening the hidden folder by its link shows nothing, as before.
        LearnerFolderListResponse inHidden = service.listForLearner(INSTITUTE, nested("eng"));
        assertTrue(inHidden.getFolders().isEmpty());
        assertNull(inHidden.getParent());
    }

    @Test
    @DisplayName("nested: a missing parent or a loop in the data never hangs and lands at the top level")
    void learnerNestedBrokenTree() {
        folder("orphan", "deleted-long-ago", "ACTIVE");
        folder("a", "b", "ACTIVE");
        folder("b", "a", "HIDDEN");
        learnerSees(learnerRow("orphan", 1), learnerRow("a", 1));
        LearnerFolderListResponse top = service.listForLearner(INSTITUTE, nested(null));
        assertEquals(List.of("orphan", "a"), ids(top.getFolders()));
    }

    @Test
    @DisplayName("nested: live and upcoming counts roll up from subfolders, like the totals")
    void learnerNestedLiveCounts() {
        folder("eng", null, "ACTIVE");
        folder("gram", "eng", "ACTIVE");
        folder("maths", null, "ACTIVE");
        learnerSees(learnerRow("eng", 1, 0, 1), learnerRow("gram", 3, 2, 0), learnerRow("maths", 2, 0, 0));

        LearnerFolderListResponse top = service.listForLearner(INSTITUTE, nested(null));
        AssessmentFolderDto eng = top.getFolders().get(0);
        assertEquals(2L, eng.getLiveCount());
        assertEquals(1L, eng.getUpcomingCount());
        assertEquals(4L, eng.getTotalCount());
        AssessmentFolderDto maths = top.getFolders().get(1);
        assertEquals(0L, maths.getLiveCount());
        assertEquals(0L, maths.getUpcomingCount());

        LearnerFolderListResponse inEng = service.listForLearner(INSTITUTE, nested("eng"));
        assertEquals(2L, inEng.getParent().getLiveCount());
        assertEquals(2L, inEng.getFolders().get(0).getLiveCount());
    }

    @Test
    @DisplayName("rows without the two extra columns (admin rows, older callers) leave the counts unset")
    void learnerRowsWithoutLiveColumns() {
        folder("eng", null, "ACTIVE");
        learnerSees(learnerRow("eng", 2));
        AssessmentFolderDto eng = service.listForLearner(INSTITUTE, nested(null)).getFolders().get(0);
        assertEquals(0L, eng.getLiveCount());
        assertEquals(2L, eng.getTotalCount());
    }
}
