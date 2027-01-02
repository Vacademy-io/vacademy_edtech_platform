package vacademy.io.media_service.lesson_video;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import lombok.Getter;
import lombok.NoArgsConstructor;
import lombok.Setter;

import java.time.LocalDateTime;

/** The encrypted copy of one video: where its pieces are and the key that opens them. */
@Entity
@Table(name = "lesson_video_stream")
@Getter
@Setter
@NoArgsConstructor
public class LessonVideoStream {

    public static final String PREPARING = "PREPARING";
    public static final String READY = "READY";
    public static final String FAILED = "FAILED";
    /** A format browsers cannot play from pieces without converting it; stays a signed file. */
    public static final String UNSUPPORTED = "UNSUPPORTED";

    @Id
    @Column(name = "file_id")
    private String fileId;

    private String status;

    private String folder;

    /** AES-128 key, hex. */
    @Column(name = "content_key")
    private String contentKey;

    /** The list of pieces as the packager wrote it: bare piece names, {@code KEYURI} for the key address. */
    private String playlist;

    private int attempts;

    @Column(name = "updated_at")
    private LocalDateTime updatedAt;
}
