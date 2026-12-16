package vacademy.io.assessment_service.features.content_library.dto;

import com.fasterxml.jackson.databind.PropertyNamingStrategies;
import com.fasterxml.jackson.databind.annotation.JsonNaming;

import java.util.List;
import java.util.Map;

/** Requests and responses of the Content Library's videos, PDFs and interactive pages. */
public final class ContentLibraryDtos {

    private ContentLibraryDtos() {
    }

    /** content_url plays the item before it is copied; file_id is set once somebody added it. */
    @JsonNaming(PropertyNamingStrategies.SnakeCaseStrategy.class)
    public record Material(String id, String kind, String delivery, String title, String description, String language,
                           String source, String sourcePageUrl, String contentUrl, String thumbnailUrl, Long sizeBytes,
                           String licence, String credit, String fileId, String copyStatus, String status) {
    }

    /** node_ids empty means everything the caller sees. waiting: only items not approved yet (owner institute). */
    @JsonNaming(PropertyNamingStrategies.SnakeCaseStrategy.class)
    public record FilterRequest(List<String> nodeIds, List<String> kinds, List<String> languages, String search,
                                boolean waiting) {
    }

    @JsonNaming(PropertyNamingStrategies.SnakeCaseStrategy.class)
    public record MaterialPage(List<Material> content, long totalElements, int totalPages, int number) {
    }

    /** Per topic, how many of each kind sit on it or below it. waiting is 0 for everyone but the owner. */
    @JsonNaming(PropertyNamingStrategies.SnakeCaseStrategy.class)
    public record Counts(Map<String, Map<String, Long>> byNode, Map<String, Long> total, List<String> languages,
                         long waiting) {
    }

    /** One chapter of a ready-made course, with the best few items for it. */
    @JsonNaming(PropertyNamingStrategies.SnakeCaseStrategy.class)
    public record PackChapter(String nodeId, String name, List<Material> materials) {
    }

    @JsonNaming(PropertyNamingStrategies.SnakeCaseStrategy.class)
    public record Pack(String nodeId, String name, List<PackChapter> chapters) {
    }

    @JsonNaming(PropertyNamingStrategies.SnakeCaseStrategy.class)
    public record IdsRequest(List<String> ids) {
    }

    @JsonNaming(PropertyNamingStrategies.SnakeCaseStrategy.class)
    public record Interest(boolean chosen, List<String> nodeIds, List<String> languages) {
    }

    /** Items show to every institute at once, unless hold_for_review keeps new ones with the owner first. */
    @JsonNaming(PropertyNamingStrategies.SnakeCaseStrategy.class)
    public record ImportRequest(List<ImportItem> items, boolean holdForReview) {
    }

    /** path is the list of topic names from the top, for example ["NCERT", "Class 10", "Science", "Electricity"]. */
    @JsonNaming(PropertyNamingStrategies.SnakeCaseStrategy.class)
    public record ImportItem(List<String> path, String kind, String delivery, String title, String description,
                             String language, String source, String sourceRef, String sourcePageUrl, String contentUrl,
                             String thumbnailUrl, Long sizeBytes, String licence, String credit, Long popularity,
                             Integer displayOrder) {
    }

    @JsonNaming(PropertyNamingStrategies.SnakeCaseStrategy.class)
    public record ImportResponse(int saved, int nodesCreated, List<String> errors) {
    }
}
