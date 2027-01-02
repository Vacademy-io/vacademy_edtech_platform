package vacademy.io.admin_core_service.features.content_library;

import com.fasterxml.jackson.databind.PropertyNamingStrategies;
import com.fasterxml.jackson.databind.annotation.JsonNaming;

import java.util.List;

/** Library items on their way into a course. */
public final class ContentLibraryDeliveryDtos {

    private ContentLibraryDeliveryDtos() {
    }

    /** delivery is FILE (value is a stored file id), YOUTUBE or LINK (value is the address). */
    @JsonNaming(PropertyNamingStrategies.SnakeCaseStrategy.class)
    public record Item(String title, String kind, String delivery, String value, String credit, String licence,
                       String sourceUrl) {
    }

    @JsonNaming(PropertyNamingStrategies.SnakeCaseStrategy.class)
    public record ChapterItems(String name, List<Item> items) {
    }

    @JsonNaming(PropertyNamingStrategies.SnakeCaseStrategy.class)
    public record NewCourseRequest(String courseName, List<ChapterItems> chapters) {
    }

    @JsonNaming(PropertyNamingStrategies.SnakeCaseStrategy.class)
    public record AddToChapterRequest(String packageSessionId, String chapterId, boolean publish, boolean atTop,
                                      List<Item> items) {
    }

    @JsonNaming(PropertyNamingStrategies.SnakeCaseStrategy.class)
    public record Result(String courseId, int chapters, int slides) {
    }
}
