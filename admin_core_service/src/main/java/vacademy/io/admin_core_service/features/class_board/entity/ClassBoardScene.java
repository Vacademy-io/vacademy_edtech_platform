package vacademy.io.admin_core_service.features.class_board.entity;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import lombok.Getter;
import lombok.NoArgsConstructor;
import lombok.Setter;

import java.time.Instant;

/** A board's canvas. Written and read by the apps; opaque here. */
@Entity
@Table(name = "class_board_scene")
@Getter
@Setter
@NoArgsConstructor
public class ClassBoardScene {

    @Id
    @Column(name = "board_id", length = 36, nullable = false)
    private String boardId;

    @Column(name = "scene_json", columnDefinition = "TEXT", nullable = false)
    private String sceneJson;

    @Column(name = "updated_at", nullable = false)
    private Instant updatedAt;
}
