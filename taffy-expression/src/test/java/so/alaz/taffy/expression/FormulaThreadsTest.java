package so.alaz.taffy.expression;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;

import java.lang.management.ManagementFactory;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;

import static org.assertj.core.api.Assertions.assertThat;
import static org.junit.jupiter.api.Assumptions.assumeTrue;

class FormulaThreadsTest {

    private static final int THREADS = 8;
    private static final int CALLS = 50_000;

    @Test
    @Timeout(value = 60, unit = TimeUnit.SECONDS)
    void oneFormulaIsEvaluatedFromSeveralThreadsAtOnce() throws Exception {
        Formula formula = Formula.compile("if(level > 2 and distance != 0, min(12, distance * 0.65 + level),"
            + " 10 / max(level, 1))", "level", "distance");
        CountDownLatch start = new CountDownLatch(1);
        ExecutorService pool = Executors.newFixedThreadPool(THREADS);
        try {
            List<Future<Integer>> results = new ArrayList<>();
            for (int t = 0; t < THREADS; t++) {
                int thread = t;
                results.add(pool.submit(() -> {
                    double[] inputs = new double[2];
                    int wrong = 0;
                    start.await();
                    for (int i = 0; i < CALLS; i++) {
                        double level = (i + thread) % 7;
                        double distance = (i * 31 + thread) % 23;
                        inputs[0] = level;
                        inputs[1] = distance;
                        double expected = level > 2 && distance != 0
                            ? Math.min(12, distance * 0.65 + level)
                            : 10 / Math.max(level, 1);
                        if (formula.evaluate(inputs) != expected) {
                            wrong++;
                        }
                    }
                    return wrong;
                }));
            }
            start.countDown();
            for (Future<Integer> result : results) {
                assertThat(result.get()).isZero();
            }
        } finally {
            pool.shutdownNow();
        }
    }

    @Test
    void evaluatingAllocatesNothingWhetherItGivesANumberOrFails() throws FormulaException {
        assumeTrue(ManagementFactory.getThreadMXBean() instanceof com.sun.management.ThreadMXBean);
        com.sun.management.ThreadMXBean threads = (com.sun.management.ThreadMXBean) ManagementFactory.getThreadMXBean();
        assumeTrue(threads.isThreadAllocatedMemorySupported());
        threads.setThreadAllocatedMemoryEnabled(true);
        Formula formula = Formula.compile("if(level > 0, min(12, fall_distance * 0.65 + level) / level, 1 / level)",
            "level", "fall_distance");
        double[] good = {2, 10};
        double[] bad = {0, 10};
        long thread = Thread.currentThread().threadId();

        double sum = 0;
        int failures = 0;
        for (int i = 0; i < 20_000; i++) {
            sum += formula.evaluate(good);
            failures += failures(formula, bad);
        }
        long before = threads.getThreadAllocatedBytes(thread);
        for (int i = 0; i < 200_000; i++) {
            sum += formula.evaluate(good);
            failures += failures(formula, bad);
        }
        long allocated = threads.getThreadAllocatedBytes(thread) - before;

        assertThat(sum).isEqualTo(220_000 * 4.25);
        assertThat(failures).isEqualTo(220_000);
        assertThat(allocated).as("bytes allocated by 400000 evaluations").isLessThan(4096);
    }

    @Test
    void evaluatingWithAGeneratorAllocatesNothingWhetherItGivesANumberOrFails() throws FormulaException {
        assumeTrue(ManagementFactory.getThreadMXBean() instanceof com.sun.management.ThreadMXBean);
        com.sun.management.ThreadMXBean threads = (com.sun.management.ThreadMXBean) ManagementFactory.getThreadMXBean();
        assumeTrue(threads.isThreadAllocatedMemorySupported());
        threads.setThreadAllocatedMemoryEnabled(true);
        Formula formula = Formula.compile(
            "pow(sqrt(level), 2) + lerp(0, 1, random()) + random(1, 2) + remap(level, 0, 4, 0, 1)"
                + " + smoothstep(0, 4, level) - 1 / (level - 4)", "level");
        java.util.SplittableRandom random = new java.util.SplittableRandom(7);
        double[] good = {2};
        double[] bad = {4};
        long thread = Thread.currentThread().threadId();

        double sum = 0;
        int failures = 0;
        for (int i = 0; i < 20_000; i++) {
            sum += formula.evaluate(random, good);
            failures += failures(formula, random, bad);
        }
        long before = threads.getThreadAllocatedBytes(thread);
        for (int i = 0; i < 200_000; i++) {
            sum += formula.evaluate(random, good);
            failures += failures(formula, random, bad);
        }
        long allocated = threads.getThreadAllocatedBytes(thread) - before;

        assertThat(sum).isGreaterThan(0);
        assertThat(failures).isEqualTo(220_000);
        assertThat(allocated).as("bytes allocated by 400000 evaluations").isLessThan(4096);
    }

    private static int failures(Formula formula, java.util.random.RandomGenerator random, double[] values) {
        try {
            formula.evaluate(random, values);
            return 0;
        } catch (FormulaException expected) {
            return 1;
        }
    }

    private static int failures(Formula formula, double[] values) {
        try {
            formula.evaluate(values);
            return 0;
        } catch (FormulaException expected) {
            return 1;
        }
    }
}
