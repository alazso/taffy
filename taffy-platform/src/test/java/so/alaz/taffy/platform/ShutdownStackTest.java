package so.alaz.taffy.platform;

import org.junit.jupiter.api.Test;
import so.alaz.taffy.test.CapturedLog;

import java.io.IOException;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.CyclicBarrier;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.logging.Level;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

final class ShutdownStackTest {

    private record Report(String source, Throwable error) {
    }

    private final CapturedLog log = new CapturedLog();
    private final ErrorReports errors = new ErrorReports();
    private final List<Report> reports = Collections.synchronizedList(new ArrayList<>());
    private final List<String> ran = Collections.synchronizedList(new ArrayList<>());
    private final ShutdownStack stack = new ShutdownStack(log.logger, errors);

    ShutdownStackTest() {
        errors.install((source, error) -> reports.add(new Report(source, error)));
    }

    @Test
    void stepsRunLastAddedFirstAndTheLastStepsAfterThemWheneverTheyWereAdded() {
        stack.add("close storage", () -> ran.add("storage"));
        stack.addLast("shut down metrics", () -> ran.add("metrics"));
        stack.add("close menus", () -> ran.add("menus"));
        stack.addLast("clear the sink", () -> ran.add("sink"));
        stack.add("unregister placeholders", () -> ran.add("placeholders"));

        stack.close();

        assertThat(ran).containsExactly("placeholders", "menus", "storage", "sink", "metrics");
        assertThat(log.records).isEmpty();
        assertThat(reports).isEmpty();
    }

    @Test
    void aFailingStepIsLoggedAndReportedAndTheStepsAfterItRun() {
        IOException broken = new IOException("disk gone");
        stack.add("close storage", () -> ran.add("storage"));
        stack.add("settle pending work", () -> {
            throw broken;
        });
        stack.addLast("shut down metrics", () -> ran.add("metrics " + reports.size()));

        stack.close();

        assertThat(ran).containsExactly("storage", "metrics 1");
        assertThat(reports).containsExactly(new Report("shutdown", broken));
        assertThat(log.records).singleElement().satisfies(record -> {
            assertThat(record.getLevel()).isEqualTo(Level.WARNING);
            assertThat(record.getMessage()).isEqualTo("Failed to settle pending work during shutdown");
            assertThat(record.getThrown()).isSameAs(broken);
        });
    }

    @Test
    void anErrorInAStepDoesNotStopTheLastSteps() {
        stack.add("close menus", () -> {
            throw new OutOfMemoryError("heap");
        });
        stack.addLast("shut down metrics", () -> ran.add("metrics"));

        stack.close();

        assertThat(ran).containsExactly("metrics");
        assertThat(reports).singleElement().satisfies(report ->
            assertThat(report.error()).isInstanceOf(OutOfMemoryError.class));
    }

    @Test
    void registerAddsThePartsCloseAndReturnsThePart() {
        AutoCloseable part = () -> ran.add("part");

        assertThat(stack.register("close the part", part)).isSameAs(part);
        stack.close();

        assertThat(ran).containsExactly("part");
    }

    @Test
    void closeRunsTheStepsOnce() {
        stack.add("close storage", () -> ran.add("storage"));

        stack.close();
        stack.close();

        assertThat(ran).containsExactly("storage");
    }

    @Test
    void aStepAddedAfterCloseRunsAtOnce() {
        stack.close();

        stack.add("close storage", () -> ran.add("storage"));
        stack.addLast("shut down metrics", () -> ran.add("metrics"));
        stack.register("close the part", () -> ran.add("part"));
        stack.add("settle pending work", () -> {
            throw new IOException("late");
        });

        assertThat(ran).containsExactly("storage", "metrics", "part");
        assertThat(reports).singleElement().satisfies(report -> assertThat(report.source()).isEqualTo("shutdown"));
        stack.close();
        assertThat(ran).hasSize(3);
    }

    @Test
    void stepsAddedByARunningStepJoinTheStepsStillToRun() {
        stack.addLast("shut down metrics", () -> ran.add("metrics"));
        stack.add("close storage", () -> ran.add("storage"));
        stack.add("close menus", () -> {
            ran.add("menus");
            stack.addLast("clear the sink", () -> ran.add("sink"));
            stack.add("flush the log", () -> ran.add("log"));
        });

        stack.close();

        assertThat(ran).containsExactly("menus", "log", "storage", "sink", "metrics");
    }

    @Test
    void closeCalledByARunningStepRunsNothing() {
        stack.add("close storage", () -> ran.add("storage"));
        stack.add("close menus", () -> {
            stack.close();
            ran.add("menus");
        });

        stack.close();

        assertThat(ran).containsExactly("menus", "storage");
    }

    @Test
    void aStepAddedByAnotherThreadWhileCloseRunsJoinsTheStepsStillToRun() throws Exception {
        CountDownLatch running = new CountDownLatch(1);
        CountDownLatch added = new CountDownLatch(1);
        stack.addLast("shut down metrics", () -> ran.add("metrics"));
        stack.add("close storage", () -> ran.add("storage"));
        stack.add("close menus", () -> {
            running.countDown();
            if (!added.await(30, TimeUnit.SECONDS)) {
                throw new IllegalStateException("the steps were not added");
            }
            ran.add("menus");
        });
        Thread closer = Thread.ofPlatform().start(stack::close);

        assertThat(running.await(30, TimeUnit.SECONDS)).isTrue();
        stack.addLast("clear the sink", () -> ran.add("sink"));
        stack.add("settle pending work", () -> ran.add("settle"));
        stack.close();
        added.countDown();
        closer.join(TimeUnit.SECONDS.toMillis(30));

        assertThat(closer.isAlive()).isFalse();
        assertThat(ran).containsExactly("menus", "settle", "storage", "sink", "metrics");
        assertThat(reports).isEmpty();
    }

    @Test
    void aNullArgumentThrows() {
        assertThatThrownBy(() -> stack.add(null, () -> { })).isInstanceOf(NullPointerException.class)
            .hasMessage("what");
        assertThatThrownBy(() -> stack.add("close", null)).isInstanceOf(NullPointerException.class)
            .hasMessage("step");
        assertThatThrownBy(() -> stack.addLast(null, () -> { })).isInstanceOf(NullPointerException.class)
            .hasMessage("what");
        assertThatThrownBy(() -> stack.addLast("close", null)).isInstanceOf(NullPointerException.class)
            .hasMessage("step");
        assertThatThrownBy(() -> stack.register("close", null)).isInstanceOf(NullPointerException.class)
            .hasMessage("part");
        assertThatThrownBy(() -> stack.register(null, () -> { })).isInstanceOf(NullPointerException.class)
            .hasMessage("what");
        assertThatThrownBy(() -> new ShutdownStack(null, errors)).isInstanceOf(NullPointerException.class)
            .hasMessage("logger");
        assertThatThrownBy(() -> new ShutdownStack(log.logger, null)).isInstanceOf(NullPointerException.class)
            .hasMessage("errors");
    }

    @Test
    void stepsAddedFromManyThreadsAllRun() throws Exception {
        int threads = 8;
        int adds = 500;
        CyclicBarrier start = new CyclicBarrier(threads);
        ExecutorService pool = Executors.newFixedThreadPool(threads);
        try {
            List<Future<?>> done = new ArrayList<>();
            for (int t = 0; t < threads; t++) {
                done.add(pool.submit(() -> {
                    start.await();
                    for (int i = 0; i < adds; i++) {
                        stack.add("step", () -> ran.add("step"));
                    }
                    return null;
                }));
            }
            for (Future<?> future : done) {
                future.get(30, TimeUnit.SECONDS);
            }
        } finally {
            pool.shutdownNow();
        }

        stack.close();

        assertThat(ran).hasSize(threads * adds);
    }
}
