package vacademy.io.assessment_service.features.question_library.service;

import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Component;
import vacademy.io.assessment_service.features.question_library.entity.QuestionLibraryNode;
import vacademy.io.assessment_service.features.question_library.repository.QuestionLibraryNodeRepository;

import java.util.*;
import java.util.stream.Collectors;

/**
 * Which part of the Question Library one institute may see.
 * <p>
 * The owner institute sees and manages all of it. Every other institute sees all of it
 * too, except the topics hidden from it (question_library_access) and everything below
 * them. Platform staff hide topics per institute from the health dashboard.
 */
@Component
public class QuestionLibraryScope {

    @Autowired
    private QuestionLibraryAccess access;

    @Autowired
    private QuestionLibraryTreeResolver treeResolver;

    @Autowired
    private QuestionLibraryNodeRepository nodeRepository;

    public View of(String callerInstituteId) {
        String owner = access.ownerInstituteId();
        if (owner == null) return new View(null, false, List.of(), Set.of());
        List<QuestionLibraryNode> active = treeResolver.activeNodes(owner);
        if (access.isOwner(callerInstituteId)) return new View(owner, true, active, Set.of(), true);

        Set<String> activeIds = active.stream().map(QuestionLibraryNode::getId).collect(Collectors.toSet());
        Set<String> hidden = new HashSet<>(nodeRepository.findHiddenNodeIds(owner, callerInstituteId));
        hidden.retainAll(activeIds);
        if (hidden.isEmpty()) return new View(owner, false, active, Set.of(), true);

        Map<String, List<QuestionLibraryNode>> children = QuestionLibraryTreeResolver.childrenByParent(active);
        Set<String> gone = QuestionLibraryTreeResolver.subtreeIds(children, hidden);
        List<QuestionLibraryNode> nodes = active.stream().filter(n -> !gone.contains(n.getId())).toList();
        return new View(owner, false, nodes, Set.of());
    }

    /**
     * One institute's view of the library.
     *
     * @param owner   the owner institute, null when no library is configured
     * @param manager true for the owner institute itself
     * @param nodes   the active topics this institute sees, in display order
     * @param roots   topics shown at the top level although they have a parent (none today:
     *                a hidden topic takes everything below it, so parents stay visible)
     * @param whole   true when no topic is hidden from this institute
     */
    public record View(String owner, boolean manager, List<QuestionLibraryNode> nodes, Set<String> roots, boolean whole) {

        public View(String owner, boolean manager, List<QuestionLibraryNode> nodes, Set<String> roots) {
            this(owner, manager, nodes, roots, manager);
        }

        /** Nothing to show and nothing to read. */
        public boolean empty() {
            return owner == null || nodes.isEmpty();
        }

        public Set<String> nodeIds() {
            return nodes.stream().map(QuestionLibraryNode::getId).collect(Collectors.toCollection(LinkedHashSet::new));
        }

        public boolean sees(String nodeId) {
            return nodeId != null && nodes.stream().anyMatch(n -> n.getId().equals(nodeId));
        }

        /** Parent as this institute sees it: a root has none. */
        public String parentOf(QuestionLibraryNode node) {
            return roots.contains(node.getId()) ? null : node.getParentId();
        }

        /** The topics of the first levels of the tree: 1 is the top level only. */
        public List<QuestionLibraryNode> upTo(int levels) {
            Map<String, List<QuestionLibraryNode>> children = childrenByParent();
            Set<String> keep = new HashSet<>();
            List<QuestionLibraryNode> level = children.getOrDefault(null, List.of());
            for (int i = 0; i < levels && !level.isEmpty(); i++) {
                List<QuestionLibraryNode> next = new ArrayList<>();
                for (QuestionLibraryNode node : level) {
                    if (keep.add(node.getId())) next.addAll(children.getOrDefault(node.getId(), List.of()));
                }
                level = next;
            }
            return nodes.stream().filter(n -> keep.contains(n.getId())).toList();
        }

        /** The top-level topic the given one sits in, with everything below it. Empty when it is not visible. */
        public List<QuestionLibraryNode> courseOf(String nodeId) {
            String top = courseIdOf(nodeId, byId());
            if (top == null) return List.of();
            Set<String> keep = QuestionLibraryTreeResolver.subtreeIds(childrenByParent(), List.of(top));
            return nodes.stream().filter(n -> keep.contains(n.getId())).toList();
        }

        /** The top-level topic above the given one, or itself. Null when it is not visible. */
        public String courseIdOf(String nodeId, Map<String, QuestionLibraryNode> byId) {
            QuestionLibraryNode top = byId.get(nodeId);
            Set<String> seen = new HashSet<>();
            while (top != null && parentOf(top) != null && byId.containsKey(parentOf(top)) && seen.add(top.getId())) {
                top = byId.get(parentOf(top));
            }
            return top == null ? null : top.getId();
        }

        public Map<String, QuestionLibraryNode> byId() {
            return nodes.stream().collect(Collectors.toMap(QuestionLibraryNode::getId, n -> n));
        }

        public Map<String, List<QuestionLibraryNode>> childrenByParent() {
            return QuestionLibraryTreeResolver.childrenByParent(nodes);
        }

        /** "NCERT › Class 10 › Science". Null when the topic is not visible. */
        public static String pathOf(String nodeId, Map<String, QuestionLibraryNode> byId) {
            QuestionLibraryNode node = byId.get(nodeId);
            if (node == null) return null;
            Deque<String> names = new ArrayDeque<>();
            Set<String> seen = new HashSet<>();
            while (node != null && seen.add(node.getId())) {
                names.addFirst(node.getName());
                node = byId.get(node.getParentId());
            }
            return String.join(" › ", names);
        }

        /**
         * The topics a request may read. Empty means everything this institute sees. A reader
         * asking for topics hidden from it gets the empty list back, which callers treat as
         * "nothing matches", never as "everything".
         */
        public List<String> restrict(List<String> requested) {
            List<String> clean = requested == null ? List.of() : requested.stream()
                    .filter(id -> id != null && !id.isBlank() && !id.contains(","))
                    .map(String::trim)
                    .distinct()
                    .toList();
            if (clean.isEmpty()) return new ArrayList<>(nodeIds());
            if (manager) return clean;
            Set<String> visible = nodeIds();
            return clean.stream().filter(visible::contains).toList();
        }

        /**
         * Drops the topics this institute does not see. A topic it sees can have a hidden
         * topic below it, so every "topic and everything below it" list goes through here.
         */
        public List<String> visibleOnly(Collection<String> ids) {
            if (ids == null) return List.of();
            if (manager) return new ArrayList<>(ids);
            Set<String> visible = nodeIds();
            return ids.stream().filter(visible::contains).distinct().toList();
        }

        /** For queries: null for the owner (any active topic), the csv of visible topics otherwise. */
        public String limitCsv() {
            return manager ? null : String.join(",", nodeIds());
        }
    }
}
