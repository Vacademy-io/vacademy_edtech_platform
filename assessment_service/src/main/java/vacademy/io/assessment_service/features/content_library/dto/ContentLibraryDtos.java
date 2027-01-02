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

    // ------------------------------------------------------------ search

    /** tags: group (KIND, BOARD, CLASS, SUBJECT, TOPIC, LANGUAGE, AUDIENCE) to the values picked in it. */
    @JsonNaming(PropertyNamingStrategies.SnakeCaseStrategy.class)
    public record SearchRequest(String query, Map<String, List<String>> tags) {
    }

    /** A tag taken from the typed words: "class 10" picks class 10. Taking the phrase out of the text undoes it. */
    @JsonNaming(PropertyNamingStrategies.SnakeCaseStrategy.class)
    public record DetectedTag(String group, String value, String phrase) {
    }

    @JsonNaming(PropertyNamingStrategies.SnakeCaseStrategy.class)
    public record TagCount(String value, long count) {
    }

    /** A chapter named after the words asked for, and what it holds. */
    @JsonNaming(PropertyNamingStrategies.SnakeCaseStrategy.class)
    public record TopicHit(String id, String name, String path, Map<String, Long> counts) {
    }

    /** Either material or question is set. */
    @JsonNaming(PropertyNamingStrategies.SnakeCaseStrategy.class)
    public record SearchHit(String kind, String path, boolean forTeachers, Material material,
                            vacademy.io.assessment_service.features.question_library.dto.LibraryQuestionDto question) {
    }

    /**
     * With one kind picked, hits is a page of it; otherwise the first few of every kind.
     * corrected: the spelling searched instead of the typed one. closest: no item has every word, so
     * these have some. capped: so many items match that the counts are at least, not exactly.
     */
    @JsonNaming(PropertyNamingStrategies.SnakeCaseStrategy.class)
    public record SearchResponse(String query, List<DetectedTag> detected, String corrected, boolean closest,
                                 Map<String, Long> totals, Map<String, List<TagCount>> tags, List<TopicHit> topics,
                                 List<SearchHit> hits, int number, int size, boolean capped) {
        public static SearchResponse nothing() {
            return new SearchResponse("", List.of(), null, false, Map.of(), Map.of(), List.of(), List.of(), 0, 0, false);
        }
    }
}
