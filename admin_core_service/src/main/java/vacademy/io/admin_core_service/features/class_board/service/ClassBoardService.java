package vacademy.io.admin_core_service.features.class_board.service;

import com.fasterxml.jackson.core.JsonParser;
import com.fasterxml.jackson.core.JsonToken;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.util.StringUtils;
import vacademy.io.admin_core_service.features.class_board.dto.ClassBoardDTO;
import vacademy.io.admin_core_service.features.class_board.dto.ClassBoardDetailDTO;
import vacademy.io.admin_core_service.features.class_board.dto.CreateBoardRequestDTO;
import vacademy.io.admin_core_service.features.class_board.dto.LearnerBoardDTO;
import vacademy.io.admin_core_service.features.class_board.dto.LearnerBoardItemDTO;
import vacademy.io.admin_core_service.features.class_board.dto.SaveSceneRequestDTO;
import vacademy.io.admin_core_service.features.class_board.dto.UpdateBoardRequestDTO;
import vacademy.io.admin_core_service.features.class_board.entity.ClassBoard;
import vacademy.io.admin_core_service.features.class_board.entity.ClassBoardScene;
import vacademy.io.admin_core_service.features.class_board.repository.ClassBoardRepository;
import vacademy.io.admin_core_service.features.class_board.repository.ClassBoardSceneRepository;
import vacademy.io.admin_core_service.features.class_notes.service.ClassNotesAccessGuard;
import vacademy.io.admin_core_service.features.class_notes.service.ClassNotesService;
import vacademy.io.common.auth.model.CustomUserDetails;
import vacademy.io.common.exceptions.VacademyException;

import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

/**
 * The class board: named infinite canvases a teacher keeps per batch. Access is the class-notes
 * rule ({@link ClassNotesAccessGuard}); routes that name only a board resolve its institute and
 * batch from the row. A deleted board does not exist for any route here.
 */
@Service
public class ClassBoardService {

    static final String ACTIVE = "ACTIVE";
    static final int MAX_SCENE_BYTES = 4 * 1024 * 1024;
    static final int MAX_NAME_LENGTH = 200;

    private final ClassBoardRepository boardRepository;
    private final ClassBoardSceneRepository sceneRepository;
    private final ClassNotesAccessGuard accessGuard;
    private final ClassNotesService classNotesService;
    private final ObjectMapper objectMapper;

    public ClassBoardService(ClassBoardRepository boardRepository,
            ClassBoardSceneRepository sceneRepository,
            ClassNotesAccessGuard accessGuard,
            ClassNotesService classNotesService,
            ObjectMapper objectMapper) {
        this.boardRepository = boardRepository;
        this.sceneRepository = sceneRepository;
        this.accessGuard = accessGuard;
        this.classNotesService = classNotesService;
        this.objectMapper = objectMapper;
    }

    /** What a scene save did: the new version, or the version the board is at when the save was stale. */
    public record SceneSaveResult(boolean saved, int version) {
    }

    // ───────────────────────── staff ─────────────────────────

    /** The batch's boards, most recently updated first. Scenes are not read. */
    @Transactional(readOnly = true)
    public List<ClassBoardDTO> staffBoards(CustomUserDetails user, String instituteId, String packageSessionId) {
        accessGuard.requireStaffForBatch(user, instituteId, packageSessionId);
        return boardRepository
                .findByInstituteIdAndPackageSessionIdAndStatusOrderByUpdatedAtDescCreatedAtDesc(instituteId,
                        packageSessionId, ACTIVE)
                .stream().map(ClassBoardService::toDto).toList();
    }

    @Transactional
    public ClassBoardDTO create(CustomUserDetails user, CreateBoardRequestDTO body) {
        if (body == null) {
            throw badRequest("A request body is required");
        }
        accessGuard.requireStaffForBatch(user, body.getInstituteId(), body.getPackageSessionId());
        String name = cleanName(body.getName());
        String id = UUID.randomUUID().toString();
        boardRepository.insertBoard(id, body.getInstituteId(), body.getPackageSessionId(),
                accessGuard.callerSubOrgIdForBatch(user, body.getPackageSessionId()), name,
                classNotesService.autoShareWithLearners(body.getInstituteId()), user.getUserId());
        return toDto(boardRepository.findByIdAndStatus(id, ACTIVE)
                .orElseThrow(() -> new VacademyException("The board could not be created")));
    }

    @Transactional(readOnly = true)
    public ClassBoardDetailDTO staffBoard(CustomUserDetails user, String boardId) {
        ClassBoard board = requireBoardForStaff(user, boardId);
        ClassBoardDetailDTO dto = new ClassBoardDetailDTO();
        dto.setId(board.getId());
        dto.setName(board.getName());
        dto.setSharedWithLearners(board.isSharedWithLearners());
        dto.setVersion(board.getVersion());
        dto.setUpdatedAt(board.getUpdatedAt());
        dto.setUpdatedBy(board.getUpdatedBy());
        dto.setCreatedAt(board.getCreatedAt());
        dto.setSceneJson(sceneRepository.findById(board.getId()).map(ClassBoardScene::getSceneJson).orElse(null));
        return dto;
    }

    /**
     * Saves the scene if the board is still at {@code base_version}. The check and the version
     * bump are one conditional UPDATE; the scene is written only after it matched, in the same
     * transaction. A stale save writes nothing and reports the version the board is at.
     */
    @Transactional
    public SceneSaveResult saveScene(CustomUserDetails user, String boardId, SaveSceneRequestDTO body) {
        ClassBoard board = requireBoardForStaff(user, boardId);
        if (body == null || body.getSceneJson() == null) {
            throw badRequest("scene_json is required");
        }
        if (body.getBaseVersion() == null) {
            throw badRequest("base_version is required");
        }
        String sceneJson = body.getSceneJson();
        // A char is at most 3 UTF-8 bytes (4 per surrogate pair), so only count when it could matter.
        if (sceneJson.length() > MAX_SCENE_BYTES
                || (sceneJson.length() > MAX_SCENE_BYTES / 3
                        && sceneJson.getBytes(StandardCharsets.UTF_8).length > MAX_SCENE_BYTES)) {
            throw new VacademyException(HttpStatus.PAYLOAD_TOO_LARGE,
                    "This board is too large to save (limit 4 MB)");
        }
        if (!isJsonObject(sceneJson)) {
            throw badRequest("scene_json must be a JSON object");
        }

        int updated = boardRepository.bumpVersionIfAt(board.getId(), body.getBaseVersion(), user.getUserId());
        if (updated == 1) {
            sceneRepository.upsert(board.getId(), sceneJson);
            return new SceneSaveResult(true, body.getBaseVersion() + 1);
        }
        // Not at base_version any more, or deleted since it was read above.
        int current = boardRepository.findActiveVersion(board.getId()).orElseThrow(ClassBoardService::notFound);
        return new SceneSaveResult(false, current);
    }

    /** Renames and/or shares. The scene version is not changed. */
    @Transactional
    public ClassBoardDTO update(CustomUserDetails user, String boardId, UpdateBoardRequestDTO body) {
        ClassBoard board = requireBoardForStaff(user, boardId);
        if (body == null || (body.getName() == null && body.getShared() == null)) {
            throw badRequest("name or shared is required");
        }
        String name = body.getName() == null ? null : cleanName(body.getName());
        if (boardRepository.updateDetails(board.getId(), name, body.getShared(), user.getUserId()) != 1) {
            throw notFound();
        }
        return toDto(boardRepository.findByIdAndStatus(board.getId(), ACTIVE).orElseThrow(ClassBoardService::notFound));
    }

    /** Soft delete: the row and its scene stay, and no route returns them again. */
    @Transactional
    public void delete(CustomUserDetails user, String boardId) {
        ClassBoard board = requireBoardForStaff(user, boardId);
        boardRepository.softDelete(board.getId(), user.getUserId());
    }

    // ───────────────────────── learner ─────────────────────────

    /** The batch's shared boards, or nothing when the caller is not enrolled in it. */
    @Transactional(readOnly = true)
    public List<LearnerBoardItemDTO> learnerBoards(CustomUserDetails user, String packageSessionId) {
        if (!StringUtils.hasText(packageSessionId) || !accessGuard.isEnrolledLearner(user, packageSessionId)) {
            return List.of();
        }
        return boardRepository
                .findByPackageSessionIdAndStatusAndSharedWithLearnersTrueOrderByUpdatedAtDescCreatedAtDesc(
                        packageSessionId, ACTIVE)
                .stream()
                .map(board -> new LearnerBoardItemDTO(board.getId(), board.getName(), board.getUpdatedAt()))
                .toList();
    }

    /**
     * A shared board for a learner of its batch. Empty in every other case (no such board,
     * deleted, not shared, caller not enrolled), and the scene is read only after all of them pass.
     */
    @Transactional(readOnly = true)
    public Optional<LearnerBoardDTO> learnerBoard(CustomUserDetails user, String boardId) {
        if (!StringUtils.hasText(boardId)) {
            return Optional.empty();
        }
        ClassBoard board = boardRepository.findByIdAndStatus(boardId, ACTIVE).orElse(null);
        if (board == null || !board.isSharedWithLearners()
                || !accessGuard.isEnrolledLearner(user, board.getPackageSessionId())) {
            return Optional.empty();
        }
        LearnerBoardDTO dto = new LearnerBoardDTO();
        dto.setId(board.getId());
        dto.setName(board.getName());
        dto.setUpdatedAt(board.getUpdatedAt());
        dto.setSceneJson(sceneRepository.findById(board.getId()).map(ClassBoardScene::getSceneJson).orElse(null));
        return Optional.of(dto);
    }

    // ───────────────────────── helpers ─────────────────────────

    /** The live board, after checking the caller is staff of ITS institute and may act on ITS batch. */
    private ClassBoard requireBoardForStaff(CustomUserDetails user, String boardId) {
        ClassBoard board = boardRepository.findByIdAndStatus(boardId, ACTIVE)
                .orElseThrow(ClassBoardService::notFound);
        accessGuard.requireStaffForBatch(user, board.getInstituteId(), board.getPackageSessionId());
        return board;
    }

    private static ClassBoardDTO toDto(ClassBoard board) {
        ClassBoardDTO dto = new ClassBoardDTO();
        dto.setId(board.getId());
        dto.setName(board.getName());
        dto.setSharedWithLearners(board.isSharedWithLearners());
        dto.setVersion(board.getVersion());
        dto.setUpdatedAt(board.getUpdatedAt());
        dto.setUpdatedBy(board.getUpdatedBy());
        dto.setCreatedAt(board.getCreatedAt());
        return dto;
    }

    private static String cleanName(String raw) {
        String name = raw == null ? "" : raw.trim();
        if (name.isEmpty()) {
            throw badRequest("name is required");
        }
        if (name.length() > MAX_NAME_LENGTH) {
            throw badRequest("name is too long (limit " + MAX_NAME_LENGTH + " characters)");
        }
        return name;
    }

    /** One JSON object and nothing after it. Streamed, so a 4 MB scene is not built as a tree. */
    private boolean isJsonObject(String value) {
        try (JsonParser parser = objectMapper.getFactory().createParser(value)) {
            if (parser.nextToken() != JsonToken.START_OBJECT) {
                return false;
            }
            parser.skipChildren();
            return parser.nextToken() == null;
        } catch (Exception e) {
            return false;
        }
    }

    private static VacademyException notFound() {
        return new VacademyException(HttpStatus.NOT_FOUND, "Board not found");
    }

    private static VacademyException badRequest(String message) {
        return new VacademyException(HttpStatus.BAD_REQUEST, message);
    }
}
