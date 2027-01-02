package vacademy.io.assessment_service.features.content_library.service;

import jakarta.annotation.PreDestroy;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

import java.util.Optional;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Semaphore;

/**
 * Copies queued library files to our storage. The database is the queue, so a restart loses
 * nothing. Copies run on their own small pool: they can take minutes and must never hold the
 * scheduler thread or the pool exams use.
 */
@Slf4j
@Component
public class ContentLibraryCopyRunner {

    private final ContentLibraryStore store;
    private final ContentLibraryFiles files;
    private final Semaphore free;
    private final ExecutorService pool;

    public ContentLibraryCopyRunner(ContentLibraryStore store, ContentLibraryFiles files,
                                    @Value("${content.library.copy-workers:2}") int workers) {
        this.store = store;
        this.files = files;
        int n = Math.max(0, workers);
        this.free = new Semaphore(n);
        this.pool = Executors.newFixedThreadPool(Math.max(1, n), r -> {
            Thread t = new Thread(r, "library-copy");
            t.setDaemon(true);
            return t;
        });
    }

    @Scheduled(fixedDelayString = "${content.library.copy-poll-ms:10000}", initialDelay = 30000)
    public void poll() {
        while (free.tryAcquire()) {
            Optional<ContentLibraryStore.CopyJob> job;
            try {
                job = store.claimCopy();
            } catch (RuntimeException e) {
                free.release();
                log.warn("[content-library] could not read the copy queue: {}", e.getMessage());
                return;
            }
            if (job.isEmpty()) {
                free.release();
                return;
            }
            pool.execute(() -> {
                try {
                    run(job.get());
                } finally {
                    free.release();
                }
            });
        }
    }

    void run(ContentLibraryStore.CopyJob job) {
        try {
            long bytes = files.copy(job.fileId(), job.kind(), job.contentUrl());
            store.copyDone(job.id(), bytes);
            log.info("[content-library] copied {} ({} bytes)", job.id(), bytes);
        } catch (Exception e) {
            log.warn("[content-library] copy of {} failed, attempt {}: {}", job.id(), job.attempts(), e.getMessage());
            store.copyFailed(job.id(), e.getMessage());
        }
    }

    @PreDestroy
    void stop() {
        pool.shutdownNow();
    }
}
