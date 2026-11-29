package vacademy.io.admin_core_service.features.class_board.repository;

import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;
import vacademy.io.admin_core_service.features.class_board.entity.ClassBoardScene;

public interface ClassBoardSceneRepository extends JpaRepository<ClassBoardScene, String> {

    /** One row per board; saving again replaces the scene. */
    @Modifying(clearAutomatically = true, flushAutomatically = true)
    @Query(value = """
            INSERT INTO class_board_scene (board_id, scene_json, updated_at)
             VALUES (:boardId, :sceneJson, now())
             ON CONFLICT (board_id) DO UPDATE
             SET scene_json = EXCLUDED.scene_json,
             updated_at = now()
            """, nativeQuery = true)
    void upsert(@Param("boardId") String boardId, @Param("sceneJson") String sceneJson);
}
