package vacademy.io.admin_core_service.features.class_board.controller;

import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestAttribute;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import vacademy.io.admin_core_service.features.class_board.dto.LearnerBoardItemDTO;
import vacademy.io.admin_core_service.features.class_board.dto.SlideBoardDTO;
import vacademy.io.admin_core_service.features.class_board.service.ClassBoardService;
import vacademy.io.admin_core_service.features.class_board.service.SlideBoardsService;
import vacademy.io.common.auth.model.CustomUserDetails;

import java.util.List;
import java.util.Map;

/**
 * A learner's read-only view of the boards their teacher shared with their batch. The user comes
 * from the token; the service answers nothing unless the caller is enrolled in the batch.
 */
@RestController
@RequestMapping("/admin-core-service/class-board/v1/learner")
public class ClassBoardLearnerController {

    private final ClassBoardService service;
    private final SlideBoardsService slideBoards;

    public ClassBoardLearnerController(ClassBoardService service, SlideBoardsService slideBoards) {
        this.service = service;
        this.slideBoards = slideBoards;
    }

    /** The shared boards of the learner's batch that this slide is placed on. */
    @GetMapping("/slide-boards")
    public ResponseEntity<List<SlideBoardDTO>> slideBoards(
            @RequestParam("packageSessionId") String packageSessionId,
            @RequestParam("slideId") String slideId,
            @RequestAttribute("user") CustomUserDetails user) {
        return ResponseEntity.ok(slideBoards.forLearner(user, packageSessionId, slideId));
    }

    @GetMapping("/boards")
    public ResponseEntity<List<LearnerBoardItemDTO>> boards(
            @RequestParam("packageSessionId") String packageSessionId,
            @RequestAttribute("user") CustomUserDetails user) {
        return ResponseEntity.ok(service.learnerBoards(user, packageSessionId));
    }

    /** Exactly {@code {"available": false}} whenever there is nothing this learner may see. */
    @GetMapping("/boards/{boardId}")
    public ResponseEntity<Object> board(
            @PathVariable String boardId,
            @RequestAttribute("user") CustomUserDetails user) {
        return service.learnerBoard(user, boardId)
                .<ResponseEntity<Object>>map(ResponseEntity::ok)
                .orElseGet(() -> ResponseEntity.ok(Map.of("available", false)));
    }
}
