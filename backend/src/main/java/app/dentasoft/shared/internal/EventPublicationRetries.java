package app.dentasoft.shared.internal;

import java.time.Duration;
import net.javacrumbs.shedlock.spring.annotation.SchedulerLock;
import org.springframework.modulith.events.CompletedEventPublications;
import org.springframework.modulith.events.FailedEventPublications;
import org.springframework.modulith.events.ResubmissionOptions;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

/**
 * Gives a failed event to its listener again (ADR 0013 and ADR 0038). Spring Modulith keeps the publications whose
 * listener failed, and marks as failed the ones that a stopped replica left halfway ({@code
 * spring.modulith.events.staleness}), but tries none again by itself. After {@code
 * spring.modulith.events.resubmission.abandon-after-attempts} retries it abandons one, and its row stays. The ones
 * that finished are deleted here: the {@code delete} completion mode would also delete the abandoned ones.
 *
 * <p>So a listener may get the same event more than once: it must be safe to repeat.
 */
@Component
public class EventPublicationRetries {

    /** Each run's limit, so a long outage does not come back as a flood. */
    private static final int BATCH = 100;

    private final FailedEventPublications failed;
    private final CompletedEventPublications completed;

    EventPublicationRetries(FailedEventPublications failed, CompletedEventPublications completed) {
        this.failed = failed;
        this.completed = completed;
    }

    /** Once across replicas, every {@code dentasoft.events.retry-interval}. */
    @Scheduled(
            fixedDelayString = "${dentasoft.events.retry-interval:PT5M}",
            initialDelayString = "${dentasoft.events.retry-interval:PT5M}")
    @SchedulerLock(name = "event-publication-retry")
    public void retryOnSchedule() {
        deleteCompleted();
        retry();
    }

    /** Never an abandoned one. */
    public void deleteCompleted() {
        completed.deletePublicationsOlderThan(Duration.ZERO);
    }

    /** The listeners run on their own threads: this returns before they finish. */
    public void retry() {
        failed.resubmit(ResubmissionOptions.defaults().withBatchSize(BATCH).withMaxInFlight(BATCH));
    }
}
