package vacademy.io.admin_core_service.features.class_board.controller;

import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestAttribute;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import vacademy.io.admin_core_service.features.class_board.dto.BoardVersionConflictDTO;
import vacademy.io.admin_core_service.features.class_board.dto.ClassBoardDTO;
import vacademy.io.admin_core_service.features.class_board.dto.ClassBoardDetailDTO;
import vacademy.io.admin_core_service.features.class_board.dto.CreateBoardRequestDTO;
import vacademy.io.admin_core_service.features.class_board.dto.SaveSceneRequestDTO;
import vacademy.io.admin_core_service.features.class_board.dto.SceneSavedDTO;
import vacademy.io.admin_core_service.features.class_board.dto.UpdateBoardRequestDTO;
import vacademy.io.admin_core_service.features.class_board.dto.SlideBoardDTO;
import vacademy.io.admin_core_service.features.class_board.service.ClassBoardService;
import vacademy.io.admin_core_service.features.class_board.service.SlideBoardsService;
import vacademy.io.common.auth.model.CustomUserDetails;

import java.util.List;

/**
 * Class board, staff side. Every route checks in the service that the caller is staff of the
 * institute that owns the batch (and, for a branch-scoped caller, that the batch is theirs);
 * routes that name only a board resolve the institute and batch from that row.
 */
@RestController
@RequestMapping("/admin-core-service/class-board/v1/staff")
public class ClassBoardStaffController {

    private final ClassBoardService service;
    private final SlideBoardsService slideBoards;

    public ClassBoardStaffController(ClassBoardService service, SlideBoardsService slideBoards) {
        this.service = service;
        this.slideBoards = slideBoards;
    }

    /** The boards this slide is placed on that the caller may see; most recently used first. */
    @GetMapping("/slide-boards")
    public ResponseEntity<List<SlideBoardDTO>> slideBoards(
            @RequestParam("instituteId") String instituteId,
            @RequestParam("slideId") String slideId,
            @RequestAttribute("user") CustomUserDetails user) {
        return ResponseEntity.ok(slideBoards.forStaff(user, instituteId, slideId));
    }

    @GetMapping("/boards")
    public ResponseEntity<List<ClassBoardDTO>> boards(
            @RequestParam("instituteId") String instituteId,
            @RequestParam("packageSessionId") String packageSessionId,
            @RequestAttribute("user") CustomUserDetails user) {
        return ResponseEntity.ok(service.staffBoards(user, instituteId, packageSessionId));
    }

    @PostMapping("/boards")
    public ResponseEntity<ClassBoardDTO> create(
            @RequestBody CreateBoardRequestDTO body,
            @RequestAttribute("user") CustomUserDetails user) {
        return ResponseEntity.ok(service.create(user, body));
    }

    @GetMapping("/boards/{boardId}")
    public ResponseEntity<ClassBoardDetailDTO> board(
            @PathVariable String boardId,
            @RequestAttribute("user") CustomUserDetails user) {
        return ResponseEntity.ok(service.staffBoard(user, boardId));
    }

    /**
     * A stale save answers 409 with {@code {"code":"BOARD_VERSION_CONFLICT","version":<current>}}.
     * It is returned from here, not thrown: the global exception handler writes every exception
     * as its own ErrorInfo shape, which has no place for the current version.
     */
    @PutMapping("/boards/{boardId}/scene")
    public ResponseEntity<Object> saveScene(
            @PathVariable String boardId,
            @RequestBody SaveSceneRequestDTO body,
            @RequestAttribute("user") CustomUserDetails user) {
        ClassBoardService.SceneSaveResult result = service.saveScene(user, boardId, body);
        if (!result.saved()) {
            return ResponseEntity.status(HttpStatus.CONFLICT).body(new BoardVersionConflictDTO(result.version()));
        }
        return ResponseEntity.ok(new SceneSavedDTO(result.version()));
    }

    @PutMapping("/boards/{boardId}")
    public ResponseEntity<ClassBoardDTO> update(
            @PathVariable String boardId,
            @RequestBody UpdateBoardRequestDTO body,
            @RequestAttribute("user") CustomUserDetails user) {
        return ResponseEntity.ok(service.update(user, boardId, body));
    }

    @DeleteMapping("/boards/{boardId}")
    public ResponseEntity<Void> delete(
            @PathVariable String boardId,
            @RequestAttribute("user") CustomUserDetails user) {
        service.delete(user, boardId);
        return ResponseEntity.noContent().build();
    }
}
