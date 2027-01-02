package vacademy.io.admin_core_service.features.class_board;

import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpStatus;
import vacademy.io.admin_core_service.features.class_board.dto.ClassBoardDTO;
import vacademy.io.admin_core_service.features.class_board.dto.CreateBoardRequestDTO;
import vacademy.io.admin_core_service.features.class_board.dto.LearnerBoardDTO;
import vacademy.io.admin_core_service.features.class_board.dto.SaveSceneRequestDTO;
import vacademy.io.admin_core_service.features.class_board.dto.UpdateBoardRequestDTO;
import vacademy.io.admin_core_service.features.class_board.entity.ClassBoard;
import vacademy.io.admin_core_service.features.class_board.entity.ClassBoardScene;
import vacademy.io.admin_core_service.features.class_board.repository.ClassBoardRepository;
import vacademy.io.admin_core_service.features.class_board.repository.ClassBoardSceneRepository;
import vacademy.io.admin_core_service.features.class_board.service.ClassBoardService;
import vacademy.io.admin_core_service.features.class_notes.service.ClassNotesAccessGuard;
import vacademy.io.admin_core_service.features.class_notes.service.ClassNotesService;
import vacademy.io.common.auth.dto.UserServiceDTO;
import vacademy.io.common.auth.model.CustomUserDetails;
import vacademy.io.common.exceptions.ForbiddenException;
import vacademy.io.common.exceptions.VacademyException;

import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.List;
import java.util.Optional;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyBoolean;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.ArgumentMatchers.isNull;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.inOrder;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

class ClassBoardServiceTest {

    private static final String INSTITUTE = "inst-1";
    private static final String BATCH = "ps-1";
    private static final String BOARD = "board-1";
    private static final String SCENE = "{\"v\":1,\"elements\":[],\"app_state\":{},\"files\":{}}";
    private static final int FOUR_MB = 4 * 1024 * 1024;

    private final ClassBoardRepository boards = mock(ClassBoardRepository.class);
    private final ClassBoardSceneRepository scenes = mock(ClassBoardSceneRepository.class);
    private final ClassNotesAccessGuard guard = mock(ClassNotesAccessGuard.class);
    private final ClassNotesService classNotes = mock(ClassNotesService.class);
    private final ClassBoardService service = new ClassBoardService(boards, scenes, guard, classNotes,
            new ObjectMapper().findAndRegisterModules());

    private final CustomUserDetails teacher = user("teacher-1");
    private final CustomUserDetails learner = user("learner-1");

    @BeforeEach
    void setUp() {
        when(boards.findByIdAndStatus(BOARD, "ACTIVE")).thenReturn(Optional.of(board(3, false)));
    }

    private static CustomUserDetails user(String id) {
        UserServiceDTO dto = new UserServiceDTO();
        dto.setUserId(id);
        dto.setUsername(id);
        dto.setFullName(id);
        dto.setAuthorities(List.of("TEACHER"));
        return new CustomUserDetails(dto);
    }

    private static ClassBoard board(int version, boolean shared) {
        ClassBoard board = new ClassBoard();
        board.setId(BOARD);
        board.setInstituteId(INSTITUTE);
        board.setPackageSessionId(BATCH);
        board.setName("Board");
        board.setStatus("ACTIVE");
        board.setVersion(version);
        board.setSharedWithLearners(shared);
        board.setCreatedBy("teacher-0");
        board.setUpdatedBy("teacher-0");
        board.setCreatedAt(Instant.parse("2026-11-01T00:00:00Z"));
        board.setUpdatedAt(Instant.parse("2026-11-02T00:00:00Z"));
        return board;
    }

    private static SaveSceneRequestDTO save(String scene, Integer baseVersion) {
        SaveSceneRequestDTO body = new SaveSceneRequestDTO();
        body.setSceneJson(scene);
        body.setBaseVersion(baseVersion);
        return body;
    }

    private static CreateBoardRequestDTO create(String name) {
        CreateBoardRequestDTO body = new CreateBoardRequestDTO();
        body.setInstituteId(INSTITUTE);
        body.setPackageSessionId(BATCH);
        body.setName(name);
        return body;
    }

    private static String ofBytes(int bytes) {
        String head = "{\"d\":\"";
        return head + "a".repeat(bytes - head.length() - 2) + "\"}";
    }

    // ───────────── scene save ─────────────

    @Test
    void aSaveFromTheCurrentVersionBumpsThenWritesTheScene() {
        when(boards.bumpVersionIfAt(BOARD, 3, "teacher-1")).thenReturn(1);

        ClassBoardService.SceneSaveResult result = service.saveScene(teacher, BOARD, save(SCENE, 3));

        assertTrue(result.saved());
        assertEquals(4, result.version());
        var order = inOrder(guard, boards, scenes);
        order.verify(guard).requireStaffForBatch(teacher, INSTITUTE, BATCH);
        order.verify(boards).bumpVersionIfAt(BOARD, 3, "teacher-1");
        order.verify(scenes).upsert(BOARD, SCENE);
    }

    @Test
    void aStaleSaveWritesNothingAndReportsTheCurrentVersion() {
        when(boards.bumpVersionIfAt(BOARD, 2, "teacher-1")).thenReturn(0);
        when(boards.findActiveVersion(BOARD)).thenReturn(Optional.of(3));

        ClassBoardService.SceneSaveResult result = service.saveScene(teacher, BOARD, save(SCENE, 2));

        assertFalse(result.saved());
        assertEquals(3, result.version());
        verify(scenes, never()).upsert(anyString(), anyString());
    }

    @Test
    void theDecisionIsTheUpdateCountNotTheVersionReadBeforehand() {
        // The row read first says version 3, but another save got in before the UPDATE.
        when(boards.bumpVersionIfAt(BOARD, 3, "teacher-1")).thenReturn(0);
        when(boards.findActiveVersion(BOARD)).thenReturn(Optional.of(4));

        ClassBoardService.SceneSaveResult result = service.saveScene(teacher, BOARD, save(SCENE, 3));

        assertFalse(result.saved());
        assertEquals(4, result.version());
        verify(scenes, never()).upsert(anyString(), anyString());
    }

    @Test
    void aBoardDeletedDuringTheSaveIsNotFound() {
        when(boards.bumpVersionIfAt(BOARD, 3, "teacher-1")).thenReturn(0);
        when(boards.findActiveVersion(BOARD)).thenReturn(Optional.empty());

        VacademyException e = assertThrows(VacademyException.class, () -> service.saveScene(teacher, BOARD, save(SCENE, 3)));
        assertEquals(HttpStatus.NOT_FOUND, e.getStatus());
        verify(scenes, never()).upsert(anyString(), anyString());
    }

    @Test
    void aSceneOverFourMegabytesIsRefusedBeforeAnyWrite() {
        String atLimit = ofBytes(FOUR_MB);
        String over = ofBytes(FOUR_MB + 1);
        // Fewer than 4M characters but more than 4 MB as UTF-8 (3 bytes each).
        String multiByte = "{\"d\":\"" + "ऊ".repeat(FOUR_MB / 3 + 10) + "\"}";
        assertTrue(multiByte.length() < FOUR_MB && multiByte.getBytes(StandardCharsets.UTF_8).length > FOUR_MB);
        when(boards.bumpVersionIfAt(BOARD, 3, "teacher-1")).thenReturn(1);

        for (String scene : List.of(over, multiByte)) {
            VacademyException e = assertThrows(VacademyException.class, () -> service.saveScene(teacher, BOARD, save(scene, 3)));
            assertEquals(HttpStatus.PAYLOAD_TOO_LARGE, e.getStatus());
        }
        verify(boards, never()).bumpVersionIfAt(anyString(), anyInt(), anyString());
        verify(scenes, never()).upsert(anyString(), anyString());

        assertTrue(service.saveScene(teacher, BOARD, save(atLimit, 3)).saved(), "exactly 4 MB is taken");
        String multiByteFits = "{\"d\":\"" + "ऊ".repeat(FOUR_MB / 3 - 10) + "\"}";
        assertTrue(service.saveScene(teacher, BOARD, save(multiByteFits, 3)).saved());
    }

    @Test
    void aSceneThatIsNotOneJsonObjectIsRefusedBeforeAnyWrite() {
        for (String scene : List.of("", " ", "not json", "[1,2]", "\"text\"", "12", "null", "true", "{\"a\":", "{\"a\":1}x",
                "{\"a\":1}{\"b\":2}", "{\"a\":1},")) {
            VacademyException e = assertThrows(VacademyException.class,
                    () -> service.saveScene(teacher, BOARD, save(scene, 3)), scene);
            assertEquals(HttpStatus.BAD_REQUEST, e.getStatus(), scene);
        }
        for (SaveSceneRequestDTO body : new SaveSceneRequestDTO[] { null, save(null, 3), save(SCENE, null) }) {
            assertEquals(HttpStatus.BAD_REQUEST,
                    assertThrows(VacademyException.class, () -> service.saveScene(teacher, BOARD, body)).getStatus());
        }
        verify(boards, never()).bumpVersionIfAt(anyString(), anyInt(), anyString());
        verify(scenes, never()).upsert(anyString(), anyString());

        when(boards.bumpVersionIfAt(BOARD, 3, "teacher-1")).thenReturn(1);
        assertTrue(service.saveScene(teacher, BOARD, save(" {\"a\":{\"b\":[1,{\"c\":null}]}} \n", 3)).saved());
        assertTrue(service.saveScene(teacher, BOARD, save("{}", 3)).saved());
    }

    @Test
    void accessIsCheckedOnTheBoardsOwnInstituteAndBatchBeforeValidationOrWrites() {
        doThrow(new ForbiddenException("no")).when(guard).requireStaffForBatch(teacher, INSTITUTE, BATCH);

        assertThrows(ForbiddenException.class, () -> service.saveScene(teacher, BOARD, save("not json", 3)));
        assertThrows(ForbiddenException.class, () -> service.staffBoard(teacher, BOARD));
        UpdateBoardRequestDTO rename = new UpdateBoardRequestDTO();
        rename.setName("x");
        assertThrows(ForbiddenException.class, () -> service.update(teacher, BOARD, rename));
        assertThrows(ForbiddenException.class, () -> service.delete(teacher, BOARD));
        assertThrows(ForbiddenException.class, () -> service.staffBoards(teacher, INSTITUTE, BATCH));
        assertThrows(ForbiddenException.class, () -> service.create(teacher, create("Board")));

        verifyNoInteractions(scenes);
        verify(boards, never()).bumpVersionIfAt(anyString(), anyInt(), anyString());
        verify(boards, never()).updateDetails(anyString(), any(), any(), anyString());
        verify(boards, never()).softDelete(anyString(), anyString());
        verify(boards, never()).insertBoard(anyString(), anyString(), anyString(), any(), anyString(), anyBoolean(), anyString());
    }

    // ───────────── boards ─────────────

    @Test
    void aDeletedOrUnknownBoardIsNotFoundAndItsSceneIsNeverRead() {
        when(boards.findByIdAndStatus("gone", "ACTIVE")).thenReturn(Optional.empty());
        UpdateBoardRequestDTO rename = new UpdateBoardRequestDTO();
        rename.setName("x");

        assertEquals(HttpStatus.NOT_FOUND, assertThrows(VacademyException.class, () -> service.staffBoard(teacher, "gone")).getStatus());
        assertEquals(HttpStatus.NOT_FOUND, assertThrows(VacademyException.class, () -> service.saveScene(teacher, "gone", save(SCENE, 0))).getStatus());
        assertEquals(HttpStatus.NOT_FOUND, assertThrows(VacademyException.class, () -> service.update(teacher, "gone", rename)).getStatus());
        assertEquals(HttpStatus.NOT_FOUND, assertThrows(VacademyException.class, () -> service.delete(teacher, "gone")).getStatus());
        assertTrue(service.learnerBoard(learner, "gone").isEmpty());

        verifyNoInteractions(scenes);
        verifyNoInteractions(guard);
    }

    @Test
    void aNewBoardTakesTheCallersBranchAndTheInstitutesSharingDefault() {
        when(guard.callerSubOrgIdForBatch(teacher, BATCH)).thenReturn("sub-org-1");
        when(classNotes.autoShareWithLearners(INSTITUTE)).thenReturn(true);
        when(boards.findByIdAndStatus(anyString(), eq("ACTIVE"))).thenReturn(Optional.of(board(0, true)));

        ClassBoardDTO created = service.create(teacher, create("  My board "));

        verify(guard).requireStaffForBatch(teacher, INSTITUTE, BATCH);
        verify(boards).insertBoard(anyString(), eq(INSTITUTE), eq(BATCH), eq("sub-org-1"), eq("My board"), eq(true), eq("teacher-1"));
        assertEquals(0, created.getVersion());
        assertTrue(created.isSharedWithLearners());
    }

    @Test
    void aNameIsRequiredAndAtMostTwoHundredCharacters() {
        for (String name : new String[] { null, "", "   ", "x".repeat(201) }) {
            assertEquals(HttpStatus.BAD_REQUEST,
                    assertThrows(VacademyException.class, () -> service.create(teacher, create(name))).getStatus());
        }
        assertEquals(HttpStatus.BAD_REQUEST, assertThrows(VacademyException.class, () -> service.create(teacher, null)).getStatus());
        verify(boards, never()).insertBoard(anyString(), anyString(), anyString(), any(), anyString(), anyBoolean(), anyString());

        when(boards.findByIdAndStatus(anyString(), eq("ACTIVE"))).thenReturn(Optional.of(board(0, false)));
        service.create(teacher, create("x".repeat(200)));
        verify(boards).insertBoard(anyString(), eq(INSTITUTE), eq(BATCH), isNull(), eq("x".repeat(200)), eq(false), eq("teacher-1"));
    }

    @Test
    void renameAndShareSendOnlyWhatWasGivenAndNeverTouchTheVersion() {
        when(boards.updateDetails(eq(BOARD), any(), any(), eq("teacher-1"))).thenReturn(1);

        UpdateBoardRequestDTO rename = new UpdateBoardRequestDTO();
        rename.setName(" New name ");
        service.update(teacher, BOARD, rename);
        verify(boards).updateDetails(BOARD, "New name", null, "teacher-1");

        UpdateBoardRequestDTO share = new UpdateBoardRequestDTO();
        share.setShared(true);
        service.update(teacher, BOARD, share);
        verify(boards).updateDetails(BOARD, null, true, "teacher-1");

        UpdateBoardRequestDTO blank = new UpdateBoardRequestDTO();
        blank.setName("  ");
        blank.setShared(true);
        for (UpdateBoardRequestDTO bad : new UpdateBoardRequestDTO[] { null, new UpdateBoardRequestDTO(), blank }) {
            assertEquals(HttpStatus.BAD_REQUEST,
                    assertThrows(VacademyException.class, () -> service.update(teacher, BOARD, bad)).getStatus());
        }
        verify(boards, never()).bumpVersionIfAt(anyString(), anyInt(), anyString());
        verify(boards, never()).save(any());
    }

    @Test
    void theListNeverReadsScenes() {
        when(boards.findByInstituteIdAndPackageSessionIdAndStatusOrderByUpdatedAtDescCreatedAtDesc(INSTITUTE, BATCH, "ACTIVE"))
                .thenReturn(List.of(board(3, false)));
        when(boards.findByPackageSessionIdAndStatusAndSharedWithLearnersTrueOrderByUpdatedAtDescCreatedAtDesc(BATCH, "ACTIVE"))
                .thenReturn(List.of(board(3, true)));
        when(guard.isEnrolledLearner(learner, BATCH)).thenReturn(true);

        assertEquals(1, service.staffBoards(teacher, INSTITUTE, BATCH).size());
        assertEquals(1, service.learnerBoards(learner, BATCH).size());
        verifyNoInteractions(scenes);
    }

    @Test
    void theStaffReadCarriesTheSceneOrNullForANewBoard() {
        assertNull(service.staffBoard(teacher, BOARD).getSceneJson());
        ClassBoardScene scene = new ClassBoardScene();
        scene.setBoardId(BOARD);
        scene.setSceneJson(SCENE);
        when(scenes.findById(BOARD)).thenReturn(Optional.of(scene));
        assertEquals(SCENE, service.staffBoard(teacher, BOARD).getSceneJson());
        assertEquals(3, service.staffBoard(teacher, BOARD).getVersion());
    }

    // ───────────── learner ─────────────

    @Test
    void aLearnerGetsASceneOnlyWhenSharedAndEnrolledInTheBoardsBatch() {
        ClassBoardScene scene = new ClassBoardScene();
        scene.setBoardId(BOARD);
        scene.setSceneJson(SCENE);
        when(scenes.findById(BOARD)).thenReturn(Optional.of(scene));

        // Not shared: refused without asking about enrolment or reading the scene.
        when(guard.isEnrolledLearner(learner, BATCH)).thenReturn(true);
        assertTrue(service.learnerBoard(learner, BOARD).isEmpty());
        verifyNoInteractions(scenes);

        // Shared, but the caller is not in the board's batch.
        when(boards.findByIdAndStatus(BOARD, "ACTIVE")).thenReturn(Optional.of(board(3, true)));
        when(guard.isEnrolledLearner(learner, BATCH)).thenReturn(false);
        assertTrue(service.learnerBoard(learner, BOARD).isEmpty());
        verifyNoInteractions(scenes);

        when(guard.isEnrolledLearner(learner, BATCH)).thenReturn(true);
        LearnerBoardDTO dto = service.learnerBoard(learner, BOARD).orElseThrow();
        assertTrue(dto.isAvailable());
        assertEquals(BOARD, dto.getId());
        assertEquals(SCENE, dto.getSceneJson());
        // Staff rules are never consulted on the learner routes.
        verify(guard, never()).requireStaffForBatch(any(), anyString(), anyString());
    }

    @Test
    void aLearnerNotEnrolledInTheBatchGetsAnEmptyListWithoutAQuery() {
        when(guard.isEnrolledLearner(learner, BATCH)).thenReturn(false);
        assertEquals(List.of(), service.learnerBoards(learner, BATCH));
        assertEquals(List.of(), service.learnerBoards(learner, " "));
        verify(boards, never()).findByPackageSessionIdAndStatusAndSharedWithLearnersTrueOrderByUpdatedAtDescCreatedAtDesc(
                anyString(), anyString());
    }
}
