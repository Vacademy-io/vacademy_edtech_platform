package vacademy.io.assessment_service.features.content_library.service;

import jakarta.annotation.PreDestroy;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;
import org.springframework.util.DigestUtils;
import vacademy.io.assessment_service.features.question_library.entity.QuestionLibraryNode;
import vacademy.io.assessment_service.features.question_library.service.QuestionLibraryAccess;
import vacademy.io.assessment_service.features.question_library.service.QuestionLibraryScope;
import vacademy.io.assessment_service.features.question_library.service.QuestionLibraryTreeResolver;

import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.atomic.AtomicBoolean;

/**
 * Keeps the search rows in step with the library: once an hour, and a minute after an import.
 * Only changed items are written. It walks the topics in small steps with a pause after each,
 * because this database also serves live exams.
 */
@Slf4j
@Component
public class ContentLibrarySearchIndexer {

    private static final int TOPICS_AT_ONCE = 100;
    private static final int ROWS_AT_ONCE = 500;

    private final ContentLibrarySearchStore store;
    private final QuestionLibraryAccess access;
    private final QuestionLibraryTreeResolver tree;
    private final long pauseMs;
    private final AtomicBoolean running = new AtomicBoolean();
    private final ExecutorService worker = Executors.newSingleThreadExecutor(r -> {
        Thread t = new Thread(r, "library-search");
        t.setDaemon(true);
        return t;
    });

    public ContentLibrarySearchIndexer(ContentLibrarySearchStore store, QuestionLibraryAccess access,
                                       QuestionLibraryTreeResolver tree,
                                       @Value("${content.library.search-pause-ms:50}") long pauseMs) {
        this.store = store;
        this.access = access;
        this.tree = tree;
        this.pauseMs = pauseMs;
    }

    @Scheduled(fixedDelayString = "${content.library.search-poll-ms:60000}", initialDelay = 90000)
    public void poll() {
        if (access.ownerInstituteId() == null || !running.compareAndSet(false, true)) return;
        worker.execute(() -> {
            try {
                if (store.claim()) refresh();
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
            } catch (RuntimeException e) {
                // The turn runs out in a few minutes and the refresh goes on where it stopped.
                log.warn("[content-library] search refresh failed: {}", e.getMessage());
            } finally {
                running.set(false);
            }
        });
    }

    /** The library changed: refresh soon. Never fails the change itself. */
    public void ask() {
        try {
            store.ask();
        } catch (RuntimeException e) {
            log.warn("[content-library] could not ask for a search refresh: {}", e.getMessage());
        }
    }

    void refresh() throws InterruptedException {
        long started = System.currentTimeMillis();
        List<QuestionLibraryNode> nodes = tree.activeNodes(access.ownerInstituteId());
        Map<String, QuestionLibraryNode> byId = new HashMap<>();
        nodes.forEach(n -> byId.put(n.getId(), n));
        int written = 0;
        int dropped = 0;
        for (int i = 0; i < nodes.size(); i += TOPICS_AT_ONCE) {
            Map<String, String> paths = new HashMap<>();
            List<String> ids = new ArrayList<>();
            List<String> hashes = new ArrayList<>();
            for (QuestionLibraryNode node : nodes.subList(i, Math.min(nodes.size(), i + TOPICS_AT_ONCE))) {
                String path = QuestionLibraryScope.View.pathOf(node.getId(), byId);
                paths.put(node.getId(), path);
                ids.add(node.getId());
                hashes.add(DigestUtils.md5DigestAsHex(path.getBytes(StandardCharsets.UTF_8)));
            }
            String nodesCsv = String.join(",", ids);
            String hashesCsv = String.join(",", hashes);
            written += write(store.changedMaterials(nodesCsv, hashesCsv), paths);
            written += write(store.changedQuestions(nodesCsv, hashesCsv), paths);
            dropped += store.dropGone(nodesCsv);
            store.keepTurn();
            Thread.sleep(pauseMs);
        }
        dropped += store.dropDeadTopics();
        if (written + dropped > 0) store.countWords();
        long seconds = (System.currentTimeMillis() - started) / 1000;
        store.finished(seconds);
        log.info("[content-library] search refreshed in {}s: {} written, {} taken out", seconds, written, dropped);
    }

    private int write(List<ContentLibrarySearchStore.Changed> items, Map<String, String> paths) {
        for (int i = 0; i < items.size(); i += ROWS_AT_ONCE) {
            store.save(items.subList(i, Math.min(items.size(), i + ROWS_AT_ONCE)).stream()
                    .map(item -> row(item, paths.get(item.nodeId()))).toList());
        }
        return items.size();
    }

    static ContentLibrarySearchStore.Row row(ContentLibrarySearchStore.Changed item, String path) {
        boolean question = "QUESTION".equals(item.kind());
        LibraryPlace place = LibraryPlace.of(path);
        List<String> title = question ? SearchWords.ofHtml(item.text()) : SearchWords.of(item.title());
        String language = question ? SearchWords.languageOf(item.text(), path) : item.language();
        List<String> other = new ArrayList<>(SearchWords.of(SearchWords.KIND_WORDS.get(item.kind())));
        other.addAll(SearchWords.of(language));
        if (!question) other.addAll(SearchWords.ofHtml(item.text()));
        List<String> above = new ArrayList<>(SearchWords.of(place.above()));
        if (place.classNumber() != null) above.add(SearchWords.classWord(place.classNumber()));
        String words = new SearchWords.Vector().add(title, 'A', 60).add(SearchWords.of(place.name()), 'B', 30)
                .add(above, 'C', 40).add(other, 'D', 80).toString();
        return new ContentLibrarySearchStore.Row(item, language, title.size(),
                !question && ContentLibraryService.forTeachers(item.title()), words);
    }

    @PreDestroy
    void stop() {
        worker.shutdownNow();
    }
}
