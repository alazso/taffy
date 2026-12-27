package so.alaz.taffy.platform;

import org.junit.jupiter.api.Test;
import so.alaz.taffy.platform.ConditionTree.Kind;
import so.alaz.taffy.platform.ConditionTree.Outcome;
import so.alaz.taffy.platform.ConditionTree.Result;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static so.alaz.taffy.platform.ConditionTree.Outcome.FAIL;
import static so.alaz.taffy.platform.ConditionTree.Outcome.PASS;
import static so.alaz.taffy.platform.ConditionTree.Outcome.UNAVAILABLE;

final class ConditionTreeTest {

    private static ConditionTree<Object> fixed(String path, Outcome outcome) {
        return ConditionTree.leaf(path, value -> outcome);
    }

    private static List<ConditionTree<Object>> leaves(Outcome... outcomes) {
        List<ConditionTree<Object>> leaves = new ArrayList<>();
        for (int index = 0; index < outcomes.length; index++) {
            leaves.add(fixed("c[" + index + "]", outcomes[index]));
        }
        return leaves;
    }

    private static Result all(Outcome... outcomes) {
        return ConditionTree.all("c", leaves(outcomes)).evaluate("value");
    }

    private static Result any(Outcome... outcomes) {
        return ConditionTree.any("c", leaves(outcomes)).evaluate("value");
    }

    private static Result atLeast(int count, Outcome... outcomes) {
        return ConditionTree.atLeast("c", count, leaves(outcomes)).evaluate("value");
    }

    /** A leaf that counts its calls and passes. */
    private static ConditionTree<Object> probe(AtomicInteger calls) {
        return ConditionTree.leaf("probe", value -> {
            calls.incrementAndGet();
            return PASS;
        });
    }

    @Test
    void allFailsOnTheFirstFailElseIsUnavailableWhenAChildIsElsePasses() {
        assertThat(all(PASS)).isEqualTo(new Result(PASS, "c", null));
        assertThat(all(PASS, PASS, PASS)).isEqualTo(new Result(PASS, "c", null));
        assertThat(all(FAIL)).isEqualTo(new Result(FAIL, "c[0]", null));
        assertThat(all(PASS, FAIL, FAIL)).isEqualTo(new Result(FAIL, "c[1]", null));
        assertThat(all(UNAVAILABLE, FAIL)).isEqualTo(new Result(FAIL, "c[1]", null));
        assertThat(all(PASS, UNAVAILABLE, UNAVAILABLE)).isEqualTo(new Result(UNAVAILABLE, "c[1]", null));
        assertThat(all(UNAVAILABLE, PASS)).isEqualTo(new Result(UNAVAILABLE, "c[0]", null));
    }

    @Test
    void anyPassesOnTheFirstPassElseIsUnavailableWhenAChildIsElseFails() {
        assertThat(any(PASS)).isEqualTo(new Result(PASS, "c[0]", null));
        assertThat(any(FAIL, PASS, PASS)).isEqualTo(new Result(PASS, "c[1]", null));
        assertThat(any(UNAVAILABLE, PASS)).isEqualTo(new Result(PASS, "c[1]", null));
        assertThat(any(FAIL)).isEqualTo(new Result(FAIL, "c", null));
        assertThat(any(FAIL, FAIL, FAIL)).isEqualTo(new Result(FAIL, "c", null));
        assertThat(any(FAIL, UNAVAILABLE, UNAVAILABLE)).isEqualTo(new Result(UNAVAILABLE, "c[1]", null));
    }

    @Test
    void notSwapsPassAndFailAndKeepsUnavailable() {
        assertThat(ConditionTree.not("n", fixed("n.not", PASS)).evaluate("value"))
            .isEqualTo(new Result(FAIL, "n.not", null));
        assertThat(ConditionTree.not("n", fixed("n.not", FAIL)).evaluate("value"))
            .isEqualTo(new Result(PASS, "n.not", null));
        assertThat(ConditionTree.not("n", fixed("n.not", UNAVAILABLE)).evaluate("value"))
            .isEqualTo(new Result(UNAVAILABLE, "n.not", null));
    }

    @Test
    void notOverALeafThatCannotReadWhatItTestsDoesNotPass() {
        IllegalStateException missing = new IllegalStateException("no damage cause");
        ConditionTree<Object> notFall = ConditionTree.not("conditions[0]",
            ConditionTree.leaf("conditions[0].not", value -> {
                throw missing;
            }));

        assertThat(notFall.evaluate("value")).isEqualTo(new Result(UNAVAILABLE, "conditions[0].not", missing));
        assertThat(ConditionTree.not("n", notFall).evaluate("value").outcome()).isEqualTo(UNAVAILABLE);
    }

    @Test
    void atLeastPassesOnceEnoughPassFailsOnceTheyCannotAndIsOtherwiseUnavailable() {
        assertThat(atLeast(1, PASS, FAIL)).isEqualTo(new Result(PASS, "c", null));
        assertThat(atLeast(1, FAIL, FAIL)).isEqualTo(new Result(FAIL, "c", null));
        assertThat(atLeast(1, FAIL, UNAVAILABLE)).isEqualTo(new Result(UNAVAILABLE, "c[1]", null));
        assertThat(atLeast(3, PASS, PASS, PASS)).isEqualTo(new Result(PASS, "c", null));
        assertThat(atLeast(3, PASS, FAIL, PASS)).isEqualTo(new Result(FAIL, "c", null));
        assertThat(atLeast(3, PASS, UNAVAILABLE, PASS)).isEqualTo(new Result(UNAVAILABLE, "c[1]", null));
        assertThat(atLeast(2, UNAVAILABLE, UNAVAILABLE, FAIL)).isEqualTo(new Result(UNAVAILABLE, "c[0]", null));
        assertThat(atLeast(2, UNAVAILABLE, FAIL, FAIL)).isEqualTo(new Result(FAIL, "c", null));
        assertThat(atLeast(2, UNAVAILABLE, PASS, PASS)).isEqualTo(new Result(PASS, "c", null));
    }

    @Test
    void everyCompositeMatchesItsOutcomeTableForEveryListOfUpToThreeOutcomes() {
        for (List<Outcome> outcomes : lists(3)) {
            Outcome[] given = outcomes.toArray(Outcome[]::new);
            long passes = outcomes.stream().filter(PASS::equals).count();
            long unavailable = outcomes.stream().filter(UNAVAILABLE::equals).count();
            boolean anyFail = outcomes.contains(FAIL);
            Outcome expectedAll = anyFail ? FAIL : unavailable > 0 ? UNAVAILABLE : PASS;
            Outcome expectedAny = passes > 0 ? PASS : unavailable > 0 ? UNAVAILABLE : FAIL;
            assertThat(all(given).outcome()).as("all %s", outcomes).isEqualTo(expectedAll);
            assertThat(any(given).outcome()).as("any %s", outcomes).isEqualTo(expectedAny);
            for (int count = 1; count <= given.length; count++) {
                Outcome expected = passes >= count ? PASS : passes + unavailable < count ? FAIL : UNAVAILABLE;
                assertThat(atLeast(count, given).outcome()).as("at_least %d %s", count, outcomes)
                    .isEqualTo(expected);
            }
        }
    }

    private static List<List<Outcome>> lists(int longest) {
        List<List<Outcome>> lists = new ArrayList<>();
        List<List<Outcome>> previous = List.of(List.of());
        for (int length = 1; length <= longest; length++) {
            List<List<Outcome>> next = new ArrayList<>();
            for (List<Outcome> start : previous) {
                for (Outcome outcome : Outcome.values()) {
                    List<Outcome> longer = new ArrayList<>(start);
                    longer.add(outcome);
                    next.add(longer);
                }
            }
            lists.addAll(next);
            previous = next;
        }
        return lists;
    }

    @Test
    void aCompositeStopsAsSoonAsItsOutcomeIsDecided() {
        AtomicInteger calls = new AtomicInteger();
        ConditionTree<Object> probe = probe(calls);

        ConditionTree.all("c", List.of(fixed("a", FAIL), probe)).evaluate("value");
        ConditionTree.any("c", List.of(fixed("a", PASS), probe)).evaluate("value");
        ConditionTree.atLeast("c", 1, List.of(fixed("a", PASS), probe)).evaluate("value");
        ConditionTree.atLeast("c", 2, List.of(fixed("a", FAIL), fixed("b", FAIL), probe)).evaluate("value");
        ConditionTree.atLeast("c", 2, List.of(fixed("a", PASS), fixed("b", PASS), probe)).evaluate("value");
        assertThat(ConditionTree.atLeast("c", 2, List.of(fixed("a", UNAVAILABLE), fixed("b", UNAVAILABLE), probe))
            .evaluate("value")).isEqualTo(new Result(UNAVAILABLE, "a", null));
        assertThat(ConditionTree.atLeast("c", 3, List.of(fixed("a", PASS), fixed("b", UNAVAILABLE),
            fixed("d", UNAVAILABLE), probe)).evaluate("value")).isEqualTo(new Result(UNAVAILABLE, "b", null));
        assertThat(calls).hasValue(0);

        ConditionTree.all("c", List.of(fixed("a", UNAVAILABLE), probe)).evaluate("value");
        ConditionTree.any("c", List.of(fixed("a", UNAVAILABLE), probe)).evaluate("value");
        ConditionTree.atLeast("c", 2, List.of(fixed("a", PASS), fixed("b", UNAVAILABLE), probe)).evaluate("value");
        assertThat(calls).hasValue(3);
    }

    @Test
    void childrenAreTestedInListOrderWithTheValueAsGiven() {
        List<String> seen = Collections.synchronizedList(new ArrayList<>());
        ConditionTree<String> tree = ConditionTree.all("c", List.of(
            ConditionTree.leaf("c[0]", value -> {
                seen.add("first " + value);
                return PASS;
            }),
            ConditionTree.any("c[1]", List.of(ConditionTree.<String>leaf("c[1].any[0]", value -> {
                seen.add("second " + value);
                return FAIL;
            }), ConditionTree.leaf("c[1].any[1]", value -> {
                seen.add("third " + value);
                return PASS;
            })))));

        assertThat(tree.evaluate("v")).isEqualTo(new Result(PASS, "c", null));
        assertThat(seen).containsExactly("first v", "second v", "third v");
        assertThat(ConditionTree.<String>leaf("c", value -> value == null ? UNAVAILABLE : PASS).evaluate(null))
            .isEqualTo(new Result(UNAVAILABLE, "c", null));
    }

    @Test
    void theResultNamesTheDecidingLeafThroughNestedComposites() {
        ConditionTree<Object> tree = ConditionTree.all("conditions", List.of(
            fixed("conditions[0]", PASS),
            ConditionTree.any("conditions[1]", List.of(
                fixed("conditions[1].any[0]", FAIL),
                ConditionTree.not("conditions[1].any[1]", fixed("conditions[1].any[1].not", PASS))))));

        assertThat(tree.evaluate("value")).isEqualTo(new Result(FAIL, "conditions[1]", null));
        assertThat(ConditionTree.not("n", tree).evaluate("value")).isEqualTo(new Result(PASS, "conditions[1]", null));
    }

    @Test
    void aCompositeHandsOnTheResultOfADescendantSeveralLevelsDown() {
        IllegalStateException missing = new IllegalStateException("no cause");
        ConditionTree<Object> failsDeep = ConditionTree.all("conditions", List.of(
            fixed("conditions[0]", PASS),
            ConditionTree.all("conditions[1]", List.of(
                fixed("conditions[1].all[0]", PASS),
                ConditionTree.not("conditions[1].all[1]", fixed("conditions[1].all[1].not", PASS))))));
        ConditionTree<Object> passesDeep = ConditionTree.any("conditions", List.of(
            fixed("conditions[0]", FAIL),
            ConditionTree.any("conditions[1]", List.of(fixed("conditions[1].any[0]", FAIL),
                fixed("conditions[1].any[1]", PASS)))));
        ConditionTree<Object> unavailableDeep = ConditionTree.atLeast("conditions", 2, List.of(
            fixed("conditions[0]", PASS),
            ConditionTree.all("conditions[1]", List.of(fixed("conditions[1].all[0]", PASS),
                ConditionTree.leaf("conditions[1].all[1]", value -> {
                    throw missing;
                }))),
            fixed("conditions[2]", FAIL)));

        assertThat(failsDeep.evaluate("value")).isEqualTo(new Result(FAIL, "conditions[1].all[1].not", null));
        assertThat(passesDeep.evaluate("value")).isEqualTo(new Result(PASS, "conditions[1].any[1]", null));
        assertThat(unavailableDeep.evaluate("value"))
            .isEqualTo(new Result(UNAVAILABLE, "conditions[1].all[1]", missing));
    }

    @Test
    void aLeafThatThrowsAnExceptionOrALinkageErrorIsUnavailableAndCarriesWhatItThrew() {
        Exception checked = new java.io.IOException("unreadable");
        NoClassDefFoundError linkage = new NoClassDefFoundError("missing/Api");
        ConditionTree<Object> throwsChecked = ConditionTree.leaf("a", value -> {
            throw checked;
        });
        ConditionTree<Object> throwsLinkage = ConditionTree.leaf("b", value -> {
            throw linkage;
        });

        assertThat(throwsChecked.evaluate("value")).isEqualTo(new Result(UNAVAILABLE, "a", checked));
        assertThat(throwsLinkage.evaluate("value")).isEqualTo(new Result(UNAVAILABLE, "b", linkage));
        assertThat(ConditionTree.all("c", List.of(throwsChecked, fixed("f", FAIL))).evaluate("value"))
            .isEqualTo(new Result(FAIL, "f", null));
        assertThat(ConditionTree.any("c", List.of(throwsLinkage, fixed("f", FAIL))).evaluate("value"))
            .isEqualTo(new Result(UNAVAILABLE, "b", linkage));
    }

    @Test
    void aLeafThatIsInterruptedIsUnavailableAndTheInterruptStatusIsSetAgain() {
        InterruptedException interrupted = new InterruptedException("stopped");
        ConditionTree<Object> tree = ConditionTree.leaf("a", value -> {
            throw interrupted;
        });

        try {
            assertThat(tree.evaluate("value")).isEqualTo(new Result(UNAVAILABLE, "a", interrupted));
            assertThat(Thread.currentThread().isInterrupted()).isTrue();
        } finally {
            Thread.interrupted();
        }
    }

    @Test
    void anotherErrorReachesTheCaller() {
        AssertionError error = new AssertionError("broken");
        ConditionTree<Object> tree = ConditionTree.all("c", List.of(fixed("a", PASS), ConditionTree.leaf("b", value -> {
            throw error;
        })));

        assertThatThrownBy(() -> tree.evaluate("value")).isSameAs(error);
    }

    @Test
    void aLeafThatReturnsNullIsUnavailableWithANullPointerException() {
        Result result = ConditionTree.leaf("a", value -> null).evaluate("value");

        assertThat(result.outcome()).isEqualTo(UNAVAILABLE);
        assertThat(result.path()).isEqualTo("a");
        assertThat(result.failure()).isExactlyInstanceOf(NullPointerException.class)
            .hasMessage("the condition at a gave no outcome");
        assertThat(result.passed()).isFalse();
    }

    @Test
    void aTreeMayBeAsDeepAsTheLimitAndNoDeeper() {
        ConditionTree<Object> tree = fixed("leaf", PASS);
        for (int level = 2; level <= ConditionTree.MAX_DEPTH; level++) {
            tree = ConditionTree.not("level " + level, tree);
        }
        assertThat(tree.depth()).isEqualTo(ConditionTree.MAX_DEPTH);
        assertThat(tree.evaluate("value").outcome()).isEqualTo(ConditionTree.MAX_DEPTH % 2 == 1 ? PASS : FAIL);
        ConditionTree<Object> deepest = tree;

        assertThatThrownBy(() -> ConditionTree.not("too deep", deepest))
            .isExactlyInstanceOf(IllegalArgumentException.class)
            .hasMessage("the condition at too deep is 17 levels deep; at most 16 are allowed");
        assertThatThrownBy(() -> ConditionTree.all("too deep", List.of(fixed("a", PASS), deepest)))
            .isExactlyInstanceOf(IllegalArgumentException.class);
    }

    @Test
    void aTreeMayHoldAsManyNodesAsTheLimitAndNoMore() {
        List<ConditionTree<Object>> leaves = new ArrayList<>();
        for (int index = 0; index < ConditionTree.MAX_NODES - 1; index++) {
            leaves.add(fixed("c[" + index + "]", PASS));
        }
        ConditionTree<Object> full = ConditionTree.all("c", leaves);
        assertThat(full.size()).isEqualTo(ConditionTree.MAX_NODES);
        assertThat(full.evaluate("value").passed()).isTrue();

        leaves.add(fixed("one more", PASS));
        assertThatThrownBy(() -> ConditionTree.any("c", leaves))
            .isExactlyInstanceOf(IllegalArgumentException.class)
            .hasMessage("the condition at c holds 1001 nodes; at most 1000 are allowed");
        ConditionTree<Object> half = ConditionTree.all("half", leaves.subList(0, 600));
        assertThatThrownBy(() -> ConditionTree.all("twice", List.of(half, half)))
            .isExactlyInstanceOf(IllegalArgumentException.class)
            .hasMessage("the condition at twice holds 1203 nodes; at most 1000 are allowed");
    }

    @Test
    void oneTreeEvaluatedFromSeveralThreadsAtOnceGivesTheSameResult() throws Exception {
        ConditionTree<Integer> tree = ConditionTree.atLeast("c", 2, List.of(
            ConditionTree.leaf("even", value -> value % 2 == 0 ? PASS : FAIL),
            ConditionTree.not("not small", ConditionTree.leaf("small", value -> value < 10 ? PASS : FAIL)),
            ConditionTree.any("odd or large", List.of(
                ConditionTree.leaf("odd", value -> value % 2 == 1 ? PASS : FAIL),
                ConditionTree.leaf("large", value -> value > 100 ? PASS : UNAVAILABLE)))));
        int threads = 8;
        CountDownLatch start = new CountDownLatch(1);
        ExecutorService pool = Executors.newFixedThreadPool(threads);
        try {
            List<Future<Boolean>> runs = new ArrayList<>();
            for (int thread = 0; thread < threads; thread++) {
                runs.add(pool.submit(() -> {
                    start.await();
                    for (int value = 0; value < 2_000; value++) {
                        Outcome expected = expected(value);
                        if (tree.evaluate(value).outcome() != expected) {
                            return false;
                        }
                    }
                    return true;
                }));
            }
            start.countDown();
            for (Future<Boolean> run : runs) {
                assertThat(run.get(30, TimeUnit.SECONDS)).isTrue();
            }
        } finally {
            pool.shutdownNow();
        }
    }

    private static Outcome expected(int value) {
        int passes = 0;
        int unavailable = 0;
        passes += value % 2 == 0 ? 1 : 0;
        passes += value < 10 ? 0 : 1;
        if (value % 2 == 1 || value > 100) {
            passes++;
        } else {
            unavailable++;
        }
        return passes >= 2 ? PASS : passes + unavailable < 2 ? FAIL : UNAVAILABLE;
    }

    @Test
    void theNodesTellTheirKindPathChildrenCountDepthAndSize() {
        List<ConditionTree<Object>> given = new ArrayList<>(leaves(PASS, FAIL));
        ConditionTree<Object> atLeast = ConditionTree.atLeast("c", 2, given);
        given.clear();
        ConditionTree<Object> leaf = fixed("leaf", PASS);
        ConditionTree<Object> not = ConditionTree.not("n", atLeast);

        assertThat(atLeast.kind()).isEqualTo(Kind.AT_LEAST);
        assertThat(atLeast.path()).isEqualTo("c");
        assertThat(atLeast.children()).extracting(ConditionTree::path).containsExactly("c[0]", "c[1]");
        assertThat(atLeast.count()).isEqualTo(2);
        assertThat(atLeast.depth()).isEqualTo(2);
        assertThat(atLeast.size()).isEqualTo(3);
        assertThatThrownBy(() -> atLeast.children().clear()).isInstanceOf(UnsupportedOperationException.class);
        assertThat(leaf.kind()).isEqualTo(Kind.LEAF);
        assertThat(leaf.children()).isEmpty();
        assertThat(leaf.count()).isZero();
        assertThat(leaf.depth()).isEqualTo(1);
        assertThat(leaf.size()).isEqualTo(1);
        assertThat(not.kind()).isEqualTo(Kind.NOT);
        assertThat(not.children()).containsExactly(atLeast);
        assertThat(not.depth()).isEqualTo(3);
        assertThat(not.size()).isEqualTo(4);
        assertThat(ConditionTree.all("a", leaves(PASS)).kind()).isEqualTo(Kind.ALL);
        assertThat(ConditionTree.any("a", leaves(PASS)).kind()).isEqualTo(Kind.ANY);
    }

    @Test
    void theFactoriesRefuseNullsEmptyListsAndACountOutOfRange() {
        List<ConditionTree<Object>> one = leaves(PASS);
        List<ConditionTree<Object>> withNull = new ArrayList<>(one);
        withNull.add(null);

        assertThatThrownBy(() -> ConditionTree.leaf(null, value -> PASS)).hasMessage("path");
        assertThatThrownBy(() -> ConditionTree.leaf("a", null)).hasMessage("leaf");
        assertThatThrownBy(() -> ConditionTree.all(null, one)).hasMessage("path");
        assertThatThrownBy(() -> ConditionTree.all("a", null)).hasMessage("children");
        assertThatThrownBy(() -> ConditionTree.any("a", withNull)).hasMessage("child");
        assertThatThrownBy(() -> ConditionTree.not(null, one.getFirst())).hasMessage("path");
        assertThatThrownBy(() -> ConditionTree.not("a", null)).hasMessage("child");
        assertThatThrownBy(() -> ConditionTree.atLeast(null, 1, one)).hasMessage("path");
        assertThatThrownBy(() -> ConditionTree.atLeast("a", 1, null)).hasMessage("children");
        assertThatThrownBy(() -> ConditionTree.all("a", List.of()))
            .isExactlyInstanceOf(IllegalArgumentException.class)
            .hasMessage("the condition at a has no children; expected at least one");
        assertThatThrownBy(() -> ConditionTree.any("a", List.of()))
            .isExactlyInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> ConditionTree.atLeast("a", 1, List.of()))
            .isExactlyInstanceOf(IllegalArgumentException.class)
            .hasMessage("the condition at a has no children; expected at least one");
        assertThatThrownBy(() -> ConditionTree.atLeast("a", 0, one))
            .isExactlyInstanceOf(IllegalArgumentException.class)
            .hasMessage("the condition at a needs 0 of 1 children to pass; expected 1 to 1");
        assertThatThrownBy(() -> ConditionTree.atLeast("a", 2, one))
            .isExactlyInstanceOf(IllegalArgumentException.class)
            .hasMessage("the condition at a needs 2 of 1 children to pass; expected 1 to 1");
    }

    @Test
    void aResultChecksItsParts() {
        IllegalStateException failure = new IllegalStateException("x");

        assertThat(new Result(PASS, "a", null).passed()).isTrue();
        assertThat(new Result(UNAVAILABLE, "a", failure).failure()).isSameAs(failure);
        assertThatThrownBy(() -> new Result(null, "a", null)).hasMessage("outcome");
        assertThatThrownBy(() -> new Result(PASS, null, null)).hasMessage("path");
        assertThatThrownBy(() -> new Result(FAIL, "a", failure))
            .isExactlyInstanceOf(IllegalArgumentException.class)
            .hasMessage("a failure goes with the outcome UNAVAILABLE, not FAIL");
    }
}
