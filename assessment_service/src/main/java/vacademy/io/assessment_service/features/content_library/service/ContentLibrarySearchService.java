package vacademy.io.assessment_service.features.content_library.service;

import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;
import vacademy.io.assessment_service.features.content_library.dto.ContentLibraryDtos.DetectedTag;
import vacademy.io.assessment_service.features.content_library.dto.ContentLibraryDtos.Interest;
import vacademy.io.assessment_service.features.content_library.dto.ContentLibraryDtos.Material;
import vacademy.io.assessment_service.features.content_library.dto.ContentLibraryDtos.SearchHit;
import vacademy.io.assessment_service.features.content_library.dto.ContentLibraryDtos.SearchRequest;
import vacademy.io.assessment_service.features.content_library.dto.ContentLibraryDtos.SearchResponse;
import vacademy.io.assessment_service.features.content_library.dto.ContentLibraryDtos.TagCount;
import vacademy.io.assessment_service.features.content_library.dto.ContentLibraryDtos.TopicHit;
import vacademy.io.assessment_service.features.question_library.dto.LibraryQuestionDto;
import vacademy.io.assessment_service.features.question_library.entity.QuestionLibraryNode;
import vacademy.io.assessment_service.features.question_library.service.QuestionLibraryScope;
import vacademy.io.assessment_service.features.question_library.service.QuestionLibraryService;
import vacademy.io.assessment_service.features.question_library.service.QuestionLibraryTreeResolver;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collection;
import java.util.Comparator;
import java.util.EnumMap;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;

/**
 * One search over videos, PDFs, interactive pages and questions. The database gives the rows
 * whose words match; the tags, their counts and the order are worked out here, because they come
 * from the topic tree and from what the institute teaches.
 */
@Slf4j
@Service
public class ContentLibrarySearchService {

    /** What results can be narrowed by. */
    enum Tag { KIND, BOARD, CLASS, SUBJECT, TOPIC, LANGUAGE, AUDIENCE }

    private static final int MAX_ROWS = 40_000;
    /** With only some words matching, the long tail is noise. */
    private static final int MAX_CLOSE_ROWS = 300;
    private static final int FIRST_LOOK = 6;
    private static final int MAX_PAGE = 60;
    private static final int MAX_TAGS = 20;
    private static final int MAX_TOPICS = 3;
    private static final long WORDS_FRESH_MS = 30 * 60_000L;
    private static final List<String> KIND_ORDER = List.of("VIDEO", "INTERACTIVE", "PDF", "QUESTION");

    private final ContentLibrarySearchStore store;
    private final ContentLibraryStore materials;
    private final QuestionLibraryScope scope;
    private final QuestionLibraryService questions;

    private volatile Map<String, Integer> words = Map.of();
    private volatile long wordsReadAt;

    public ContentLibrarySearchService(ContentLibrarySearchStore store, ContentLibraryStore materials,
                                       QuestionLibraryScope scope, QuestionLibraryService questions) {
        this.store = store;
        this.materials = materials;
        this.scope = scope;
        this.questions = questions;
    }

    /** One matching row with its tags. */
    private record Row(ContentLibrarySearchStore.Match match, LibraryPlace place, double score) {
        String value(Tag tag) {
            return switch (tag) {
                case KIND -> match.kind();
                case BOARD -> place.board();
                case CLASS -> place.classNumber();
                case SUBJECT -> place.subject();
                case TOPIC -> place.topic();
                case LANGUAGE -> match.language();
                case AUDIENCE -> match.forTeachers() ? "TEACHER" : "STUDENT";
            };
        }
    }

    public SearchResponse search(String instituteId, SearchRequest request, int page, int size) {
        String text = request == null || request.query() == null ? "" : request.query().trim();
        if (text.length() > 200) text = text.substring(0, 200);
        QuestionLibraryScope.View view = scope.of(instituteId);
        SearchWords.Query query = SearchWords.parse(text);
        if (view.empty() || query.words().isEmpty() && query.value("CLASS") == null) return SearchResponse.nothing();

        Map<String, Integer> uses = knownWords();
        List<SearchWords.Spelling> spelled = new ArrayList<>();
        for (int i = 0; i < query.words().size(); i++) {
            spelled.add(SearchWords.check(query.words().get(i), i == query.words().size() - 1, uses));
        }
        String classNumber = query.value("CLASS");
        List<String> classWord = classNumber == null ? List.of() : List.of(SearchWords.classWord(classNumber));

        Map<String, QuestionLibraryNode> byId = view.byId();
        Map<String, LibraryPlace> places = new HashMap<>();
        // The class narrows the rows in the database only when there is no word to do it: then the
        // other classes can still be offered as tags.
        List<ContentLibrarySearchStore.Match> found = seen(store.match(
                SearchWords.tsQuery(spelled, spelled.isEmpty() ? classWord : List.of(), false), MAX_ROWS), byId);
        // Nothing with every word, or nothing in the class asked for: show what comes near it instead.
        boolean closest = spelled.size() > 1 && found.stream().noneMatch(m -> classNumber == null
                || classNumber.equals(LibraryPlace.of(QuestionLibraryScope.View.pathOf(m.nodeId(), byId)).classNumber()));
        if (closest) found = seen(store.match(SearchWords.tsQuery(spelled, classWord, true), MAX_CLOSE_ROWS), byId);

        Map<Tag, Set<String>> chosen = chosen(request, query);
        Interest interest = materials.interest(instituteId);
        Set<String> taught = QuestionLibraryTreeResolver.subtreeIds(view.childrenByParent(), interest.nodeIds());
        // Without a choice, what is typed in English is first answered in English.
        Set<String> languages = new HashSet<>(interest.languages());
        String typed = SearchWords.languageOf(text, "");
        if (languages.isEmpty() && typed != null) languages.add(typed);
        int asked = Math.max(1, spelled.size());

        List<Row> rows = new ArrayList<>(found.size());
        for (ContentLibrarySearchStore.Match m : found) {
            LibraryPlace place = places.computeIfAbsent(m.nodeId(), id -> LibraryPlace.of(QuestionLibraryScope.View.pathOf(id, byId)));
            rows.add(new Row(m, place, score(m, asked, taught.contains(m.nodeId()), languages.contains(m.language()))));
        }

        // Each group of tags is counted with its own choice left out, so a second class shows what it adds.
        Map<Tag, Map<String, Set<String>>> counted = new EnumMap<>(Tag.class);
        for (Tag tag : Tag.values()) counted.put(tag, new HashMap<>());
        Map<String, Row> best = new HashMap<>();
        List<Row> passing = new ArrayList<>();
        for (Row row : rows) {
            Tag missed = null;
            int misses = 0;
            for (Tag tag : Tag.values()) {
                Set<String> wanted = chosen.get(tag);
                if (wanted == null || wanted.contains(key(row.value(tag)))) continue;
                missed = tag;
                if (++misses > 1) break;
            }
            if (misses > 1) continue;
            for (Tag tag : misses == 0 ? Tag.values() : new Tag[]{missed}) {
                String value = row.value(tag);
                if (value != null) counted.get(tag).computeIfAbsent(value, k -> new HashSet<>()).add(row.match().sameKey());
            }
            if (misses == 0) {
                passing.add(row);
                best.merge(row.match().sameKey(), row, (a, b) -> b.score() > a.score() ? b : a);
            }
        }

        Map<String, List<Row>> byKind = new HashMap<>();
        for (Row row : best.values()) byKind.computeIfAbsent(row.match().kind(), k -> new ArrayList<>()).add(row);
        // Teacher guides and answer sheets are there for who wants them, after everything else.
        Comparator<Row> order = Comparator.<Row, Boolean>comparing(r -> r.match().forTeachers())
                .thenComparing(Comparator.comparingDouble(Row::score).reversed()).thenComparing(r -> r.match().itemId());
        boolean one = chosen.getOrDefault(Tag.KIND, Set.of()).size() == 1;
        int pageSize = one ? Math.max(1, Math.min(MAX_PAGE, size)) : FIRST_LOOK;
        long from = one ? (long) Math.max(0, page) * pageSize : 0;
        List<Row> shown = new ArrayList<>();
        Map<String, Long> totals = new LinkedHashMap<>();
        for (String kind : KIND_ORDER) {
            List<Row> list = byKind.getOrDefault(kind, List.of());
            totals.put(kind, (long) list.size());
            shown.addAll(list.stream().sorted(order).skip(from).limit(pageSize).toList());
        }

        if (page <= 0) log(instituteId, text, best.size());
        return new SearchResponse(text,
                query.found().stream().map(f -> new DetectedTag(f.group(), f.value(), f.phrase())).toList(),
                spelled.stream().anyMatch(SearchWords.Spelling::replaced)
                        ? String.join(" ", spelled.stream().map(SearchWords.Spelling::word).toList()) : null,
                closest, totals, tags(counted, chosen), closest || spelled.isEmpty() ? List.of() : topics(passing, spelled, byId, view, taught),
                hits(view, shown), one ? Math.max(0, page) : 0, pageSize, found.size() >= MAX_ROWS);
    }

    private static List<ContentLibrarySearchStore.Match> seen(List<ContentLibrarySearchStore.Match> rows, Map<String, QuestionLibraryNode> visible) {
        return rows.stream().filter(r -> visible.containsKey(r.nodeId())).toList();
    }

    private static double score(ContentLibrarySearchStore.Match m, int asked, boolean taught, boolean language) {
        // A title that is just the words asked for beats a long one that mentions them.
        double exact = 1 + 0.5 * Math.min(1, (double) asked / Math.max(1, m.titleWords()));
        return (m.rank() * exact + 0.02 * Math.log10(1 + Math.max(0, m.popularity())))
                * (taught ? 1.5 : 1) * (language ? 1.3 : 1);
    }

    /** Values are compared without case, so "Social science" and "Social Science" are one tag. */
    private static String key(String value) {
        return value == null ? null : value.trim().toLowerCase(Locale.ROOT);
    }

    private static Map<Tag, Set<String>> chosen(SearchRequest request, SearchWords.Query query) {
        Map<Tag, Set<String>> out = new EnumMap<>(Tag.class);
        if (request.tags() != null) {
            request.tags().forEach((group, values) -> {
                Tag tag = Arrays.stream(Tag.values()).filter(t -> t.name().equalsIgnoreCase(group)).findFirst().orElse(null);
                if (tag == null || values == null) return;
                values.stream().filter(v -> v != null && !v.isBlank())
                        .forEach(v -> out.computeIfAbsent(tag, k -> new HashSet<>()).add(key(v)));
            });
        }
        query.found().forEach(f -> out.computeIfAbsent(Tag.valueOf(f.group()), k -> new HashSet<>()).add(key(f.value())));
        return out;
    }

    private static Map<String, List<TagCount>> tags(Map<Tag, Map<String, Set<String>>> counted, Map<Tag, Set<String>> chosen) {
        Map<String, List<TagCount>> out = new LinkedHashMap<>();
        for (Tag tag : Tag.values()) {
            // One tag per value, named the way most items write it.
            Map<String, Set<String>> items = new TreeMap<>();
            Map<String, String> names = new HashMap<>();
            Map<String, Integer> most = new HashMap<>();
            counted.get(tag).forEach((value, keys) -> {
                String k = key(value);
                items.computeIfAbsent(k, x -> new HashSet<>()).addAll(keys);
                if (keys.size() > most.getOrDefault(k, 0)) {
                    most.put(k, keys.size());
                    names.put(k, value);
                }
            });
            Set<String> picked = chosen.getOrDefault(tag, Set.of());
            picked.forEach(k -> {
                items.putIfAbsent(k, Set.of());
                names.putIfAbsent(k, tag == Tag.KIND || tag == Tag.AUDIENCE ? k.toUpperCase(Locale.ROOT) : k);
            });
            Comparator<TagCount> order = Comparator.comparingLong(TagCount::count).reversed().thenComparing(TagCount::value);
            List<TagCount> all = items.entrySet().stream().map(e -> new TagCount(names.get(e.getKey()), e.getValue().size())).sorted(order).toList();
            List<TagCount> list = new ArrayList<>(all.stream().limit(MAX_TAGS).toList());
            all.stream().skip(MAX_TAGS).filter(t -> picked.contains(key(t.value()))).forEach(list::add);
            if (tag == Tag.CLASS) list.sort(Comparator.comparingInt(t -> Integer.parseInt(t.value().replaceAll("\\D", "0"))));
            out.put(tag.name(), list);
        }
        return out;
    }

    /** Topics named after the words asked for, with what they hold: "Electricity" in Class 10 Science. */
    private static List<TopicHit> topics(List<Row> rows, List<SearchWords.Spelling> spelled, Map<String, QuestionLibraryNode> byId,
                                         QuestionLibraryScope.View view, Set<String> taught) {
        Map<String, Integer> fit = new HashMap<>();
        Map<String, Map<String, Set<String>>> inside = new HashMap<>();
        for (Row row : rows) {
            String at = row.match().nodeId();
            for (int hop = 0; at != null && byId.containsKey(at) && hop <= QuestionLibraryService.MAX_DEPTH; hop++) {
                QuestionLibraryNode node = byId.get(at);
                if (fit.computeIfAbsent(at, id -> fit(node.getName(), spelled)) > 0) {
                    inside.computeIfAbsent(at, k -> new TreeMap<>()).computeIfAbsent(row.match().kind(), k -> new HashSet<>())
                            .add(row.match().sameKey());
                }
                at = view.parentOf(node);
            }
        }
        Set<String> parents = new HashSet<>();
        view.nodes().forEach(n -> parents.add(view.parentOf(n)));
        // Only chapters: something a teacher can add as a whole.
        inside.keySet().removeAll(parents);
        record Candidate(String id, int fit, boolean taught, int size) {
        }
        return inside.entrySet().stream()
                .map(e -> new Candidate(e.getKey(), fit.get(e.getKey()), taught.contains(e.getKey()),
                        e.getValue().values().stream().mapToInt(Set::size).sum()))
                .sorted(Comparator.comparing(Candidate::taught).thenComparingInt(Candidate::fit).thenComparingInt(Candidate::size).reversed()
                        .thenComparing(Candidate::id))
                .limit(MAX_TOPICS)
                .map(c -> {
                    Map<String, Long> counts = new TreeMap<>();
                    inside.get(c.id()).forEach((kind, keys) -> counts.put(kind, (long) keys.size()));
                    return new TopicHit(c.id(), byId.get(c.id()).getName(), QuestionLibraryScope.View.pathOf(c.id(), byId),
                            counts);
                }).toList();
    }

    /** 0: the name lacks a word. 2: the name is exactly the words. 1: it says more. */
    private static int fit(String name, List<SearchWords.Spelling> spelled) {
        Set<String> has = new LinkedHashSet<>(SearchWords.of(name));
        for (SearchWords.Spelling s : spelled) {
            boolean hit = has.contains(s.word()) || s.alsoTry() != null && has.contains(s.alsoTry())
                    || s.prefix() && has.stream().anyMatch(w -> w.startsWith(s.word()));
            if (!hit) return 0;
        }
        return has.size() == spelled.size() ? 2 : 1;
    }

    private List<SearchHit> hits(QuestionLibraryScope.View view, List<Row> rows) {
        Map<String, Material> items = new HashMap<>();
        materials.active(ids(rows, false)).forEach(m -> items.put(m.id(), m));
        Map<String, LibraryQuestionDto> asked = new HashMap<>();
        questions.questionsByIds(view, ids(rows, true)).forEach(q -> asked.put(q.getQuestion().getId(), q));
        List<SearchHit> out = new ArrayList<>();
        for (Row row : rows) {
            Material material = items.get(row.match().itemId());
            LibraryQuestionDto question = asked.get(row.match().itemId());
            // Removed since the index was last refreshed.
            if (material == null && question == null) continue;
            out.add(new SearchHit(row.match().kind(), row.place().path(), row.match().forTeachers(), material, question));
        }
        return out;
    }

    private static Collection<String> ids(List<Row> rows, boolean question) {
        return rows.stream().filter(r -> question == "QUESTION".equals(r.match().kind())).map(r -> r.match().itemId()).toList();
    }

    private Map<String, Integer> knownWords() {
        long now = System.currentTimeMillis();
        if (now - wordsReadAt > (words.isEmpty() ? 60_000 : WORDS_FRESH_MS)) {
            wordsReadAt = now;
            words = store.words();
        }
        return words;
    }

    private void log(String instituteId, String text, long results) {
        try {
            store.log(instituteId, text.toLowerCase(Locale.ROOT), results);
        } catch (RuntimeException e) {
            log.warn("[content-library] could not note a search: {}", e.getMessage());
        }
    }
}
