package vacademy.io.assessment_service.features.content_library.service;

import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import vacademy.io.assessment_service.features.content_library.dto.ContentLibraryDtos.Counts;
import vacademy.io.assessment_service.features.content_library.dto.ContentLibraryDtos.FilterRequest;
import vacademy.io.assessment_service.features.content_library.dto.ContentLibraryDtos.ImportItem;
import vacademy.io.assessment_service.features.content_library.dto.ContentLibraryDtos.ImportRequest;
import vacademy.io.assessment_service.features.content_library.dto.ContentLibraryDtos.ImportResponse;
import vacademy.io.assessment_service.features.content_library.dto.ContentLibraryDtos.Interest;
import vacademy.io.assessment_service.features.content_library.dto.ContentLibraryDtos.Material;
import vacademy.io.assessment_service.features.content_library.dto.ContentLibraryDtos.MaterialPage;
import vacademy.io.assessment_service.features.content_library.dto.ContentLibraryDtos.Pack;
import vacademy.io.assessment_service.features.content_library.dto.ContentLibraryDtos.PackChapter;
import vacademy.io.assessment_service.features.question_library.entity.QuestionLibraryNode;
import vacademy.io.assessment_service.features.question_library.repository.QuestionLibraryNodeRepository;
import vacademy.io.assessment_service.features.question_library.service.QuestionLibraryScope;
import vacademy.io.assessment_service.features.question_library.service.QuestionLibraryService;
import vacademy.io.assessment_service.features.question_library.service.QuestionLibraryTreeResolver;
import vacademy.io.common.exceptions.VacademyException;

import java.util.ArrayList;
import java.util.Collection;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;

/**
 * Videos, PDFs and interactive pages of the Content Library. They sit on the topic tree of the
 * Question Library, so what an institute sees is decided by the same {@link QuestionLibraryScope}.
 */
@Service
public class ContentLibraryService {

    static final Set<String> KINDS = Set.of("VIDEO", "PDF", "INTERACTIVE");
    private static final Set<String> DELIVERIES = Set.of("FILE", "YOUTUBE", "LINK");
    /**
     * Licences that allow use inside a paid product, and things we made ourselves. Anything else is refused at import.
     * AGPL and GPL ask that every page links to its source and to our changes; the page builders in interactive_library/tools do that.
     */
    private static final Set<String> LICENCES = Set.of("CC BY", "CC BY-SA", "CC0", "PUBLIC DOMAIN", "APACHE", "MIT", "AGPL", "GPL", "OWN WORK");
    static final int MAX_PER_CALL = 500;
    private static final int MAX_PAGE = 100;
    private static final int PACK_VIDEOS = 5;
    private static final int PACK_PDFS = 3;
    private static final int PACK_INTERACTIVES = 12;
    private static final int MAX_PACK_CHAPTERS = 60;

    private final ContentLibraryStore store;
    private final ContentLibraryFiles files;
    private final QuestionLibraryScope scope;
    private final QuestionLibraryNodeRepository nodeRepository;

    public ContentLibraryService(ContentLibraryStore store, ContentLibraryFiles files, QuestionLibraryScope scope,
                                 QuestionLibraryNodeRepository nodeRepository) {
        this.store = store;
        this.files = files;
        this.scope = scope;
        this.nodeRepository = nodeRepository;
    }

    // ------------------------------------------------------------ reading

    public Counts counts(String instituteId) {
        return counts(instituteId, null, null);
    }

    /**
     * How many items of each kind every topic holds. levels and under ask for the same part of
     * the tree as the question library's tree call; the totals are always the whole library's,
     * and are left out when only one course is asked for.
     */
    public Counts counts(String instituteId, Integer levels, String under) {
        QuestionLibraryScope.View view = scope.of(instituteId);
        if (view.empty()) return new Counts(Map.of(), Map.of(), List.of(), 0);
        boolean course = !blank(under);
        Set<String> from = course ? ids(view.courseOf(under.trim())) : view.nodeIds();
        Set<String> answer = course || levels == null ? from : ids(view.upTo(Math.max(1, levels)));
        Map<String, String> parents = new HashMap<>();
        for (QuestionLibraryNode node : view.nodes()) parents.put(node.getId(), view.parentOf(node));

        // Sets, because one item placed on two chapters counts once for the subject above them.
        Map<String, Map<String, Set<String>>> seen = new HashMap<>();
        Map<String, Set<String>> all = new TreeMap<>();
        for (ContentLibraryStore.Placement p : store.placements(from, statuses(view))) {
            all.computeIfAbsent(p.kind(), k -> new HashSet<>()).add(p.materialId());
            String node = p.nodeId();
            for (int hop = 0; node != null && hop <= QuestionLibraryService.MAX_DEPTH; hop++) {
                seen.computeIfAbsent(node, k -> new TreeMap<>())
                        .computeIfAbsent(p.kind(), k -> new HashSet<>()).add(p.materialId());
                node = parents.get(node);
            }
        }
        Map<String, Map<String, Long>> byNode = new HashMap<>();
        seen.forEach((node, kinds) -> {
            if (answer.contains(node)) byNode.put(node, sizes(kinds));
        });
        if (course) return new Counts(byNode, Map.of(), List.of(), 0);
        long waiting = view.manager() ? store.count(view.nodeIds(), null, null, null, ContentLibraryStore.WAITING) : 0;
        return new Counts(byNode, sizes(all), store.languages(view.owner(), statuses(view)), waiting);
    }

    private static Set<String> ids(List<QuestionLibraryNode> nodes) {
        return nodes.stream().map(QuestionLibraryNode::getId).collect(java.util.stream.Collectors.toSet());
    }

    /** Items that nobody has reviewed yet are the owner's business only. */
    private static String statuses(QuestionLibraryScope.View view) {
        return view.manager() ? ContentLibraryStore.APPROVED_AND_WAITING : ContentLibraryStore.APPROVED;
    }

    private static Map<String, Long> sizes(Map<String, Set<String>> kinds) {
        Map<String, Long> out = new TreeMap<>();
        kinds.forEach((kind, ids) -> out.put(kind, (long) ids.size()));
        return out;
    }

    public MaterialPage list(String instituteId, FilterRequest request, int page, int size) {
        int safeSize = Math.max(1, Math.min(MAX_PAGE, size));
        int safePage = Math.max(0, page);
        QuestionLibraryScope.View view = scope.of(instituteId);
        FilterRequest f = request == null ? new FilterRequest(null, null, null, null, false) : request;
        List<String> nodes = view.empty() ? List.of() : under(view, f.nodeIds());
        if (nodes.isEmpty() || f.waiting() && !view.manager()) return new MaterialPage(List.of(), 0, 0, safePage);
        String statuses = f.waiting() ? ContentLibraryStore.WAITING : statuses(view);
        long total = store.count(nodes, f.kinds(), f.languages(), f.search(), statuses);
        List<Material> rows = total == 0 ? List.of()
                : store.page(nodes, f.kinds(), f.languages(), f.search(), statuses, safePage, safeSize);
        return new MaterialPage(rows, total, (int) ((total + safeSize - 1) / safeSize), safePage);
    }

    /**
     * A ready-made course from one topic: a chapter per topic directly below it, each with the
     * few most used videos and PDFs. A subject can hold 40 items a chapter, which nobody wants
     * to teach from, so the rest stay in the library to be added one by one.
     */
    public Pack pack(String instituteId, String nodeId, List<String> languages) {
        QuestionLibraryScope.View view = scope.of(instituteId);
        QuestionLibraryNode root = view.nodes().stream().filter(n -> n.getId().equals(nodeId)).findFirst()
                .orElseThrow(() -> new VacademyException("This course is no longer in the Content Library"));
        List<QuestionLibraryNode> chapters = view.nodes().stream()
                .filter(n -> nodeId.equals(view.parentOf(n))).limit(MAX_PACK_CHAPTERS).toList();
        if (chapters.isEmpty()) chapters = List.of(root);
        List<PackChapter> out = new ArrayList<>();
        Set<String> used = new HashSet<>();
        for (QuestionLibraryNode chapter : chapters) {
            List<String> below = under(view, List.of(chapter.getId()));
            List<Material> picked = new ArrayList<>(inPartOrder(distinct(store.best(below, "VIDEO", languages, statuses(view), PACK_VIDEOS * 6), PACK_VIDEOS, used)));
            picked.addAll(inPartOrder(distinct(store.best(below, "PDF", languages, statuses(view), PACK_PDFS * 8), PACK_PDFS, used)));
            // Topics made of activities only, such as the STEM section, still give a course.
            if (picked.isEmpty()) {
                picked.addAll(distinct(store.best(below, "INTERACTIVE", languages, statuses(view), PACK_INTERACTIVES * 3), PACK_INTERACTIVES, used));
            }
            if (!picked.isEmpty()) out.add(new PackChapter(chapter.getId(), chapter.getName(), picked));
        }
        return new Pack(root.getId(), root.getName(), out);
    }

    /** "Ch 4 Electricity", "Chapter-4: ELECTRICITY" and "Electricity" are the same title; "Part 2" is not "Part 1". */
    public static String titleKey(String title) {
        String plain = title.toLowerCase(Locale.ROOT)
                .replaceAll("\\b(ch|chapter)\\b[\\s.:-]*\\d*", " ")
                .replaceAll("[^\\p{L}\\p{M}\\p{N}]+", " ").trim();
        return plain.isEmpty() ? title.trim().toLowerCase(Locale.ROOT) : plain;
    }

    private static final java.util.regex.Pattern PART =
            java.util.regex.Pattern.compile("^(.*?)\\s*(?:part\\s*)?(\\d{1,2}|i{1,3}|iv|v|vi{1,3})$");

    /** Keeps the most-used first, but puts the parts of one series together and in order: Part 1, 2, 3. */
    static List<Material> inPartOrder(List<Material> items) {
        java.util.Map<String, java.util.TreeMap<Integer, List<Material>>> series = new java.util.LinkedHashMap<>();
        for (Material m : items) {
            String key = titleKey(m.title());
            var part = PART.matcher(key);
            boolean numbered = part.matches() && !part.group(1).isBlank();
            series.computeIfAbsent(numbered ? part.group(1) : key, k -> new java.util.TreeMap<>())
                    .computeIfAbsent(numbered ? partNumber(part.group(2)) : 0, k -> new ArrayList<>()).add(m);
        }
        return series.values().stream().flatMap(s -> s.values().stream()).flatMap(List::stream).toList();
    }

    private static int partNumber(String value) {
        int roman = List.of("i", "ii", "iii", "iv", "v", "vi", "vii", "viii").indexOf(value);
        return roman >= 0 ? roman + 1 : Integer.parseInt(value);
    }

    private static final java.util.regex.Pattern FOR_TEACHERS = java.util.regex.Pattern.compile(
            "\\b(lesson|unit|teaching)\\s*-?\\s*plans?\\b|\\banswer sheets?\\b"
                    + "|\\((answers?|teachers?|for teachers?)\\b[^)]*\\)|\\bteacher (information|instructions|guide)\\b");

    /** Lesson plans, teacher guides and answer sheets stay in the library, but do not belong in a learner's chapter. */
    public static boolean forTeachers(String title) {
        return FOR_TEACHERS.matcher(title.toLowerCase(Locale.ROOT)).find();
    }

    /** Topic names are typed with any of the dash characters; they mean the same topic. */
    static String plainDashes(String name) {
        return name.replaceAll("[\\u2010-\\u2015\\u2212]", "-");
    }

    /** Skips items already in the pack, second uploads of the same title and teacher-only papers. */
    private static List<Material> distinct(List<Material> from, int max, Set<String> used) {
        List<Material> out = new ArrayList<>();
        Set<String> titles = new HashSet<>();
        for (Material m : from) {
            if (out.size() >= max) break;
            if (forTeachers(m.title()) || !titles.add(titleKey(m.title())) || !used.add(m.id())) continue;
            out.add(m);
        }
        return out;
    }

    /** The given topics and everything below them that the caller sees; all it sees when none are given. */
    private static List<String> under(QuestionLibraryScope.View view, Collection<String> nodeIds) {
        List<String> asked = nodeIds == null ? List.of()
                : nodeIds.stream().filter(id -> id != null && !id.isBlank()).toList();
        if (asked.isEmpty()) return new ArrayList<>(view.nodeIds());
        Set<String> visible = view.nodeIds();
        List<String> roots = asked.stream().filter(visible::contains).toList();
        return new ArrayList<>(QuestionLibraryTreeResolver.subtreeIds(
                QuestionLibraryTreeResolver.childrenByParent(view.nodes()), roots));
    }

    // ------------------------------------------------------------ adding to a course

    /**
     * Gets items ready to become slides: every stored file gets its id now and is copied in the
     * background. Items the caller may not see are left out of the answer.
     */
    public List<Material> prepare(String instituteId, List<String> ids) {
        if (ids == null || ids.isEmpty()) throw new VacademyException("Choose at least one item");
        if (ids.size() > MAX_PER_CALL) throw new VacademyException("Add at most " + MAX_PER_CALL + " items at a time");
        QuestionLibraryScope.View view = scope.of(instituteId);
        if (view.empty()) throw new VacademyException("These items are no longer in the Content Library");
        for (Material m : store.byIds(ids, view.nodeIds(), statuses(view))) {
            if (!"FILE".equals(m.delivery())) continue;
            if (m.fileId() == null) store.reserveFile(m.id(), files.reserve(m.kind()));
            else if ("FAILED".equals(m.copyStatus())) store.retryFailed(m.id());
        }
        Map<String, Material> ready = new HashMap<>();
        for (Material m : store.byIds(ids, view.nodeIds(), statuses(view))) ready.put(m.id(), m);
        if (ready.isEmpty()) throw new VacademyException("These items are no longer in the Content Library");
        return ids.stream().distinct().map(ready::get).filter(m -> m != null).toList();
    }

    // ------------------------------------------------------------ what an institute teaches

    public Interest interest(String instituteId) {
        Interest saved = store.interest(instituteId);
        Set<String> visible = scope.of(instituteId).nodeIds();
        return new Interest(saved.chosen(), saved.nodeIds().stream().filter(visible::contains).toList(), saved.languages());
    }

    public Interest saveInterest(String instituteId, String userId, Interest request) {
        if (request == null) throw new VacademyException("Choose what you teach");
        Set<String> visible = scope.of(instituteId).nodeIds();
        List<String> nodes = request.nodeIds() == null ? List.of()
                : request.nodeIds().stream().filter(visible::contains).distinct().limit(MAX_PER_CALL).toList();
        store.saveInterest(instituteId, nodes, request.languages(), userId);
        return interest(instituteId);
    }

    // ------------------------------------------------------------ owner

    @Transactional
    public ImportResponse importItems(String ownerId, String userId, ImportRequest request) {
        if (request == null || request.items() == null || request.items().isEmpty()) {
            throw new VacademyException("Add at least one item");
        }
        if (request.items().size() > MAX_PER_CALL) {
            throw new VacademyException("At most " + MAX_PER_CALL + " items at a time");
        }
        String status = request.holdForReview() ? ContentLibraryStore.WAITING : ContentLibraryStore.APPROVED;
        Topics topics = new Topics(ownerId, userId);
        List<String> errors = new ArrayList<>();
        int saved = 0;
        for (int i = 0; i < request.items().size(); i++) {
            ImportItem item = request.items().get(i);
            String problem = problem(item);
            if (problem != null) {
                errors.add("Item " + (i + 1) + ": " + problem);
                continue;
            }
            String node = topics.resolve(item.path());
            store.place(node, store.upsert(ownerId, item, status), item.displayOrder() == null ? 0 : item.displayOrder());
            saved++;
        }
        return new ImportResponse(saved, topics.created, errors);
    }

    /** Null when the item can be saved. Checked before anything is written. */
    String problem(ImportItem item) {
        if (item == null) return "is empty";
        if (blank(item.title()) || item.title().length() > 500) return "needs a title of at most 500 characters";
        if (item.kind() == null || !KINDS.contains(item.kind())) return "kind must be VIDEO, PDF or INTERACTIVE";
        if (item.delivery() == null || !DELIVERIES.contains(item.delivery())) return "delivery must be FILE, YOUTUBE or LINK";
        if (blank(item.source()) || blank(item.sourceRef())) return "source and source_ref are required";
        if (blank(item.credit())) return "a credit line is required";
        if (!reusable(item.licence())) return "licence does not allow use in a paid product: " + item.licence();
        if (blank(item.contentUrl()) || !item.contentUrl().startsWith("https://")) return "content_url must be https";
        if ("FILE".equals(item.delivery()) && !files.canCopyFrom(item.contentUrl())) return "site is not on the copy list";
        if ("FILE".equals(item.delivery()) && "INTERACTIVE".equals(item.kind())) return "interactive items can only be links";
        List<String> path = item.path() == null ? List.of() : item.path();
        if (path.isEmpty() || path.size() > QuestionLibraryService.MAX_DEPTH) return "path must have 1 to "
                + QuestionLibraryService.MAX_DEPTH + " topics";
        if (path.stream().anyMatch(name -> blank(name) || name.trim().length() > 255)) return "a topic name is empty or too long";
        return null;
    }

    /** "CC BY-SA 4.0" is fine, "CC BY-NC-SA 4.0" and "CC BY-ND 4.0" are not. */
    public static boolean reusable(String licence) {
        if (licence == null) return false;
        String name = licence.trim().toUpperCase(Locale.ROOT).replaceAll("\\s+\\d+(\\.\\d+)?$", "");
        return LICENCES.contains(name);
    }

    public int approve(String ownerId, List<String> ids) {
        if (ids == null || ids.isEmpty()) return 0;
        return store.approve(ownerId, ids);
    }

    public int remove(String ownerId, List<String> ids) {
        if (ids == null || ids.isEmpty()) return 0;
        return store.remove(ownerId, ids);
    }

    private static boolean blank(String v) {
        return v == null || v.isBlank();
    }

    /** Finds topics by name, ignoring case, and creates the missing ones once. */
    private final class Topics {
        private final String ownerId;
        private final String userId;
        private final Map<String, String> ids = new HashMap<>();
        private int created;

        Topics(String ownerId, String userId) {
            this.ownerId = ownerId;
            this.userId = userId;
            for (QuestionLibraryNode n : nodeRepository
                    .findByInstituteIdAndStatusOrderByDisplayOrderAscCreatedAtAsc(ownerId, QuestionLibraryTreeResolver.ACTIVE)) {
                ids.putIfAbsent(key(n.getParentId(), n.getName()), n.getId());
            }
        }

        String resolve(List<String> path) {
            String parent = null;
            for (String raw : path) {
                String name = raw.trim().replaceAll("\\s+", " ");
                String id = ids.get(key(parent, name));
                if (id == null) {
                    Integer max = nodeRepository.findMaxDisplayOrder(ownerId, parent);
                    id = nodeRepository.saveAndFlush(QuestionLibraryNode.builder().instituteId(ownerId).parentId(parent)
                            .name(name).displayOrder(max == null ? 0 : max + 1)
                            .status(QuestionLibraryTreeResolver.ACTIVE).createdBy(userId).build()).getId();
                    ids.put(key(parent, name), id);
                    created++;
                }
                parent = id;
            }
            return parent;
        }

        private static String key(String parent, String name) {
            return (parent == null ? "" : parent) + "\u0000" + plainDashes(name).trim().toLowerCase(Locale.ROOT);
        }
    }
}
