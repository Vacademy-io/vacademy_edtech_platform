package vacademy.io.admin_core_service.features.learner_review.service;

import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.data.domain.PageRequest;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.util.StringUtils;
import vacademy.io.admin_core_service.features.learner_review.dto.ChapterMasteryDTO;
import vacademy.io.admin_core_service.features.learner_review.dto.ReviewCardDTO;
import vacademy.io.admin_core_service.features.learner_review.dto.ReviewIngestDTO;
import vacademy.io.admin_core_service.features.learner_review.entity.LearnerReviewCard;
import vacademy.io.admin_core_service.features.learner_review.repository.LearnerReviewCardRepository;
import vacademy.io.common.exceptions.VacademyException;

import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

/**
 * A learner's review queue: questions they answered and flashcards they rated,
 * brought back on a widening schedule, and how well they know each chapter.
 * Every read and write is scoped to the user id from the token; the course and
 * chapter fields the app sends only group the learner's own cards.
 */
@Service
public class LearnerReviewService {

    static final Set<String> KINDS = Set.of("MCQ", "FLASHCARD");
    /** Days until the next review, by how many times in a row it was remembered. */
    static final int[] REVIEW_GAP_DAYS = { 1, 3, 7, 16, 35 };
    /** A right first answer starts here (next review in a week). */
    static final int FIRST_RIGHT_STAGE = 2;
    /** The stage counted as fully known for mastery. */
    static final int KNOWN_STAGE = 4;

    static final int MAX_ITEMS_PER_CALL = 60;
    static final int MAX_FRONT_CHARS = 4_000;
    static final int MAX_BACK_CHARS = 6_000;
    static final int MAX_OPTIONS = 8;
    static final int MAX_OPTION_CHARS = 1_000;
    static final int MAX_LABEL_CHARS = 500;
    static final int MAX_KEY_CHARS = 255;
    static final int MAX_CARDS_PER_LEARNER = 50_000;
    static final int MAX_DUE_ITEMS = 50;

    private static final ObjectMapper JSON = new ObjectMapper();

    private final LearnerReviewCardRepository repository;

    public LearnerReviewService(LearnerReviewCardRepository repository) {
        this.repository = repository;
    }

    /** Adds or updates the learner's cards for one slide. Returns how many were stored. */
    public int ingest(String userId, ReviewIngestDTO body) {
        if (body == null || body.getCards() == null || body.getCards().isEmpty()) {
            return 0;
        }
        requireText(body.getInstituteId(), "institute_id");
        requireText(body.getSlideId(), "slide_id");
        if (body.getCards().size() > MAX_ITEMS_PER_CALL) {
            throw new VacademyException(HttpStatus.BAD_REQUEST, "Too many cards in one call");
        }
        long existing = repository.countByUserId(userId);
        Instant now = Instant.now();
        int stored = 0;
        for (ReviewIngestDTO.Item item : body.getCards()) {
            if (!valid(item)) {
                continue;
            }
            LearnerReviewCard card = repository
                    .findByUserIdAndSlideIdAndSourceKey(userId, body.getSlideId(), item.getKey())
                    .orElse(null);
            boolean right = Boolean.TRUE.equals(item.getAnsweredCorrect());
            if (card == null) {
                if (existing >= MAX_CARDS_PER_LEARNER) {
                    continue;
                }
                card = new LearnerReviewCard();
                card.setId(UUID.randomUUID().toString());
                card.setUserId(userId);
                card.setSlideId(body.getSlideId());
                card.setSourceKey(item.getKey());
                card.setCreatedAt(now);
                card.setReviewStage(right ? FIRST_RIGHT_STAGE : 0);
                card.setNextReviewAt(now.plus(Duration.ofDays(gapDays(card.getReviewStage()))));
                existing++;
            } else if (!right) {
                card.setReviewStage(0);
                card.setNextReviewAt(now.plus(Duration.ofDays(gapDays(0))));
            } else if (card.getNextReviewAt() == null || !card.getNextReviewAt().isAfter(now)) {
                // Answered right again once it was due: counts as a successful review.
                card.setReviewStage(card.getReviewStage() + 1);
                card.setNextReviewAt(now.plus(Duration.ofDays(gapDays(card.getReviewStage()))));
            }
            if (right) {
                card.setTimesCorrect(card.getTimesCorrect() + 1);
            } else {
                card.setTimesWrong(card.getTimesWrong() + 1);
            }
            card.setInstituteId(body.getInstituteId());
            card.setCourseId(limit(body.getCourseId(), 255));
            card.setPackageSessionId(limit(body.getPackageSessionId(), 255));
            card.setChapterId(limit(body.getChapterId(), 255));
            card.setChapterName(limit(body.getChapterName(), MAX_LABEL_CHARS));
            card.setCourseName(limit(body.getCourseName(), MAX_LABEL_CHARS));
            card.setSlideTitle(limit(body.getSlideTitle(), MAX_LABEL_CHARS));
            card.setKind(item.getKind());
            card.setFront(limit(clean(item.getFront()), MAX_FRONT_CHARS));
            card.setBack(limit(clean(item.getBack()), MAX_BACK_CHARS));
            card.setOptionsJson(optionsJson(item.getOptions()));
            card.setCorrectIndex(validIndex(item.getCorrectIndex(), item.getOptions()));
            card.setUpdatedAt(now);
            try {
                repository.save(card);
                stored++;
            } catch (DataIntegrityViolationException e) {
                // The same question arrived twice at once; the other request stored it.
            }
        }
        return stored;
    }

    public List<ReviewCardDTO> due(String userId, String instituteId, String courseId, int limit) {
        requireText(instituteId, "institute_id");
        int size = Math.min(Math.max(limit, 1), MAX_DUE_ITEMS);
        return repository.findDue(userId, instituteId, orEmpty(courseId), Instant.now(), PageRequest.of(0, size))
                .stream().map(LearnerReviewService::toDto).toList();
    }

    public long dueCount(String userId, String instituteId, String courseId) {
        requireText(instituteId, "institute_id");
        return repository.countDue(userId, instituteId, orEmpty(courseId), Instant.now());
    }

    @Transactional
    public ReviewCardDTO recordReview(String userId, String id, boolean remembered) {
        LearnerReviewCard card = repository.findById(id)
                .filter(c -> userId.equals(c.getUserId()))
                .orElseThrow(() -> new VacademyException(HttpStatus.NOT_FOUND, "Card not found"));
        Instant now = Instant.now();
        int stage = remembered ? card.getReviewStage() + 1 : 0;
        card.setReviewStage(stage);
        card.setLastReviewedAt(now);
        card.setNextReviewAt(now.plus(Duration.ofDays(gapDays(stage))));
        if (remembered) {
            card.setTimesCorrect(card.getTimesCorrect() + 1);
        } else {
            card.setTimesWrong(card.getTimesWrong() + 1);
        }
        card.setUpdatedAt(now);
        return toDto(repository.save(card));
    }

    /** One row per chapter the learner has answered questions in, in first-seen order. */
    public List<ChapterMasteryDTO> mastery(String userId, String courseId) {
        requireText(courseId, "course_id");
        Instant now = Instant.now();
        Map<String, List<LearnerReviewCard>> byChapter = new LinkedHashMap<>();
        repository.findTop5000ByUserIdAndCourseId(userId, courseId).stream()
                .sorted((a, b) -> a.getCreatedAt().compareTo(b.getCreatedAt()))
                .forEach(c -> byChapter.computeIfAbsent(orEmpty(c.getChapterId()), k -> new ArrayList<>()).add(c));
        List<ChapterMasteryDTO> out = new ArrayList<>();
        byChapter.forEach((chapterId, cards) -> out.add(chapterMastery(chapterId, cards, now)));
        return out;
    }

    static ChapterMasteryDTO chapterMastery(String chapterId, List<LearnerReviewCard> cards, Instant now) {
        double stageSum = 0;
        int right = 0, answers = 0, due = 0;
        String name = null;
        for (LearnerReviewCard c : cards) {
            stageSum += Math.min(c.getReviewStage(), KNOWN_STAGE) / (double) KNOWN_STAGE;
            right += c.getTimesCorrect();
            answers += c.getTimesCorrect() + c.getTimesWrong();
            if (c.getNextReviewAt() != null && !c.getNextReviewAt().isAfter(now)) {
                due++;
            }
            if (name == null && StringUtils.hasText(c.getChapterName())) {
                name = c.getChapterName();
            }
        }
        int schedule = cards.isEmpty() ? 0 : (int) Math.round(100 * stageSum / cards.size());
        int accuracy = answers == 0 ? 0 : (int) Math.round(100.0 * right / answers);
        int mastery = (int) Math.round((schedule + accuracy) / 2.0);
        String level = mastery >= 70 ? "STRONG" : mastery >= 40 ? "GROWING" : "REVISE";
        return new ChapterMasteryDTO(chapterId, name, cards.size(), due, mastery, accuracy, level);
    }

    static int gapDays(int stage) {
        return REVIEW_GAP_DAYS[Math.min(Math.max(stage, 0), REVIEW_GAP_DAYS.length - 1)];
    }

    static boolean valid(ReviewIngestDTO.Item item) {
        if (item == null || !StringUtils.hasText(item.getKey()) || item.getKey().length() > MAX_KEY_CHARS
                || !KINDS.contains(item.getKind()) || !StringUtils.hasText(item.getFront())) {
            return false;
        }
        if ("MCQ".equals(item.getKind())) {
            List<String> options = item.getOptions();
            return options != null && options.size() >= 2 && options.size() <= MAX_OPTIONS
                    && validIndex(item.getCorrectIndex(), options) != null;
        }
        return StringUtils.hasText(item.getBack());
    }

    static Integer validIndex(Integer index, List<String> options) {
        return index != null && options != null && index >= 0 && index < options.size() ? index : null;
    }

    private static String optionsJson(List<String> options) {
        if (options == null || options.isEmpty()) {
            return null;
        }
        List<String> safe = options.stream().limit(MAX_OPTIONS)
                .map(o -> limit(clean(o == null ? "" : o), MAX_OPTION_CHARS)).toList();
        try {
            return JSON.writeValueAsString(safe);
        } catch (Exception e) {
            return null;
        }
    }

    static ReviewCardDTO toDto(LearnerReviewCard c) {
        ReviewCardDTO dto = new ReviewCardDTO();
        dto.setId(c.getId());
        dto.setCourseId(c.getCourseId());
        dto.setPackageSessionId(c.getPackageSessionId());
        dto.setChapterId(c.getChapterId());
        dto.setChapterName(c.getChapterName());
        dto.setCourseName(c.getCourseName());
        dto.setSlideId(c.getSlideId());
        dto.setSlideTitle(c.getSlideTitle());
        dto.setKind(c.getKind());
        dto.setFront(c.getFront());
        dto.setBack(c.getBack());
        if (c.getOptionsJson() != null) {
            try {
                dto.setOptions(JSON.readValue(c.getOptionsJson(), new TypeReference<List<String>>() {}));
            } catch (Exception e) {
                dto.setOptions(null);
            }
        }
        dto.setCorrectIndex(c.getCorrectIndex());
        dto.setReviewStage(c.getReviewStage());
        dto.setNextReviewAt(c.getNextReviewAt());
        dto.setLastReviewedAt(c.getLastReviewedAt());
        dto.setTimesCorrect(c.getTimesCorrect());
        dto.setTimesWrong(c.getTimesWrong());
        return dto;
    }

    /** Postgres text columns refuse NUL characters. */
    static String clean(String value) {
        return value == null ? null : value.replace("\u0000", "");
    }

    static String limit(String value, int max) {
        if (value == null) {
            return null;
        }
        String v = value.trim();
        return v.length() > max ? v.substring(0, max) : v;
    }

    private static String orEmpty(String value) {
        return value == null ? "" : value.trim();
    }

    private static void requireText(String value, String name) {
        if (!StringUtils.hasText(value)) {
            throw new VacademyException(HttpStatus.BAD_REQUEST, name + " is required");
        }
    }
}
