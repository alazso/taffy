package so.alaz.taffy.config;

import org.bukkit.configuration.InvalidConfigurationException;
import org.bukkit.configuration.MemoryConfiguration;
import org.bukkit.configuration.file.YamlConfiguration;
import org.jetbrains.annotations.Nullable;
import org.junit.jupiter.api.Test;
import so.alaz.taffy.platform.ConditionTree;
import so.alaz.taffy.platform.ConditionTree.Kind;
import so.alaz.taffy.platform.ConditionTree.Result;

import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static so.alaz.taffy.platform.ConditionTree.Outcome.FAIL;
import static so.alaz.taffy.platform.ConditionTree.Outcome.PASS;
import static so.alaz.taffy.platform.ConditionTree.Outcome.UNAVAILABLE;

final class ConditionTreeReaderTest {

    private final List<String> warnings = new ArrayList<>();
    private ConfigReader reader;

    /** Leaves of the types pass, fail and unavailable; any other type is the plugin's own error. */
    private static final ConditionTreeReader.Leaves<Object> LEAVES = entry -> {
        String type = entry.text("type", "");
        return switch (type) {
            case "pass" -> value -> PASS;
            case "fail" -> value -> FAIL;
            case "unavailable" -> value -> UNAVAILABLE;
            default -> {
                entry.error("type", "is \"" + type + "\"; expected pass, fail or unavailable", null);
                yield null;
            }
        };
    };

    private @Nullable ConditionTree<Object> read(String yaml) throws InvalidConfigurationException {
        YamlConfiguration file = new YamlConfiguration();
        file.loadFromString(yaml);
        reader = new ConfigReader(file, "triggers.yml", warnings::add);
        return ConditionTreeReader.read(reader, "conditions", LEAVES);
    }

    private @Nullable ConditionTree<Object> read(Object conditions) {
        YamlConfiguration file = new YamlConfiguration();
        file.set("conditions", conditions);
        reader = new ConfigReader(file, warnings::add);
        return ConditionTreeReader.read(reader, "conditions", LEAVES);
    }

    private List<String> errors() {
        return reader.errors();
    }

    @Test
    void aPlainListReadsAsAll() throws Exception {
        ConditionTree<Object> tree = read("""
            conditions:
              - type: pass
              - type: fail
            """);

        assertThat(tree).isNotNull();
        assertThat(tree.kind()).isEqualTo(Kind.ALL);
        assertThat(tree.path()).isEqualTo("conditions");
        assertThat(tree.children()).extracting(ConditionTree::path).containsExactly("conditions[0]", "conditions[1]");
        assertThat(tree.evaluate("value")).isEqualTo(new Result(FAIL, "conditions[1]", null));
        assertThat(errors()).isEmpty();
        assertThat(warnings).isEmpty();
    }

    @Test
    void aTreeThreeLevelsDeepKeepsThePathsItWasReadFromAlsoUnderNot() throws Exception {
        ConditionTree<Object> tree = read("""
            conditions:
              - type: pass
              - any:
                  - type: fail
                  - not:
                      all:
                        - type: pass
                        - type: fail
              - at_least: 2
                of:
                  - type: pass
                  - type: unavailable
                  - type: pass
            """);

        assertThat(tree).isNotNull();
        ConditionTree<Object> any = tree.children().get(1);
        ConditionTree<Object> not = any.children().get(1);
        ConditionTree<Object> all = not.children().getFirst();
        ConditionTree<Object> atLeast = tree.children().get(2);
        assertThat(any.kind()).isEqualTo(Kind.ANY);
        assertThat(any.path()).isEqualTo("conditions[1]");
        assertThat(any.children()).extracting(ConditionTree::path)
            .containsExactly("conditions[1].any[0]", "conditions[1].any[1]");
        assertThat(not.kind()).isEqualTo(Kind.NOT);
        assertThat(all.kind()).isEqualTo(Kind.ALL);
        assertThat(all.path()).isEqualTo("conditions[1].any[1].not");
        assertThat(all.children()).extracting(ConditionTree::path)
            .containsExactly("conditions[1].any[1].not.all[0]", "conditions[1].any[1].not.all[1]");
        assertThat(atLeast.kind()).isEqualTo(Kind.AT_LEAST);
        assertThat(atLeast.count()).isEqualTo(2);
        assertThat(atLeast.children()).extracting(ConditionTree::path)
            .containsExactly("conditions[2].of[0]", "conditions[2].of[1]", "conditions[2].of[2]");
        assertThat(tree.depth()).isEqualTo(5);
        assertThat(tree.evaluate("value")).isEqualTo(new Result(PASS, "conditions", null));
        assertThat(not.evaluate("value")).isEqualTo(new Result(PASS, "conditions[1].any[1].not.all[1]", null));
        assertThat(errors()).isEmpty();
        assertThat(reader.readPaths()).contains("conditions", "conditions[1].any", "conditions[1].any[1].not",
            "conditions[1].any[1].not.all", "conditions[1].any[1].not.all[1].type", "conditions[2].at_least",
            "conditions[2].of");
    }

    @Test
    void anAbsentKeyABlankTextAndAnEmptyListGiveNullWithNothingReported() throws Exception {
        assertThat(read("other: 1\n")).isNull();
        assertThat(errors()).isEmpty();
        assertThat(read("conditions: ''\n")).isNull();
        assertThat(errors()).isEmpty();
        assertThat(read("conditions: []\n")).isNull();
        assertThat(errors()).isEmpty();

        assertThat(warnings).isEmpty();
        assertThat(reader.readPaths()).contains("conditions");
    }

    @Test
    void aValueThatIsNotAListIsAnError() throws Exception {
        assertThat(read("conditions: 5\n")).isNull();
        assertThat(errors()).containsExactly("conditions is 5; expected a list of conditions.");

        assertThat(read("conditions:\n  type: pass\n")).isNull();
        assertThat(errors()).containsExactly("conditions is a group of keys; expected a list of conditions.");
        assertThat(reader.problems().getFirst().path()).isEqualTo("conditions");
        assertThat(reader.problems().getFirst().file()).isEqualTo("triggers.yml");
    }

    @Test
    void aListEntryThatIsNotAGroupOfKeysIsAnErrorAndTheOthersAreStillRead() throws Exception {
        assertThat(read("""
            conditions:
              - pass
              -
              - type: other
              - any:
                  - 7
            """)).isNull();

        assertThat(errors()).containsExactly(
            "conditions[0] is \"pass\", which is not a group of keys.",
            "conditions[1] is an empty entry, which is not a group of keys.",
            "conditions[2].type is \"other\"; expected pass, fail or unavailable.",
            "conditions[3].any[0] is 7, which is not a group of keys.");
        assertThat(warnings).isEmpty();
    }

    @Test
    void anEntryNeedsExactlyOneOfTypeAndTheCompositeKeys() throws Exception {
        assertThat(read("""
            conditions:
              - color: red
              - type: pass
                any:
                  - type: pass
              - all:
                  - type: pass
                any:
                  - type: pass
                not:
                  type: pass
              - of:
                  - type: pass
            """)).isNull();

        assertThat(errors()).containsExactly(
            "conditions[0] holds neither type nor one of all, any, not and at_least.",
            "conditions[1] holds type and any; an entry holds only one of type, all, any, not and at_least.",
            "conditions[2] holds all, any and not; an entry holds only one of type, all, any, not and at_least.",
            "conditions[3] holds neither type nor one of all, any, not and at_least.");
    }

    @Test
    void aCompositeEntryTakesNoOtherKeys() throws Exception {
        assertThat(read("""
            conditions:
              - any:
                  - type: pass
                color: red
              - not:
                  type: pass
                of:
                  - type: pass
              - at_least: 1
                of:
                  - type: pass
                weight: 2
            """)).isNull();

        assertThat(errors()).containsExactly(
            "conditions[0].color cannot stand beside any.",
            "conditions[1].of cannot stand beside not.",
            "conditions[2].weight cannot stand beside at_least and of.");
    }

    @Test
    void allAnyAndOfMustBeListsThatHoldAnEntry() throws Exception {
        assertThat(read("""
            conditions:
              - all: 5
              - any: []
              - at_least: 1
                of: pass
              - at_least: 1
                of: []
            """)).isNull();

        assertThat(errors()).containsExactly(
            "conditions[0].all is 5; expected a list of conditions.",
            "conditions[1].any is an empty list; expected at least one condition.",
            "conditions[2].of is \"pass\"; expected a list of conditions.",
            "conditions[3].of is an empty list; expected at least one condition.");
    }

    @Test
    void notMustHoldOneEntryAsAGroupOfKeys() throws Exception {
        assertThat(read("""
            conditions:
              - not:
                  - type: pass
              - any:
                  - not: 5
              - not:
                  color: red
            """)).isNull();

        assertThat(errors()).containsExactly(
            "conditions[0].not is [{type=pass}]; expected one condition as a group of keys.",
            "conditions[1].any[0].not is 5; expected one condition as a group of keys.",
            "conditions[2].not holds neither type nor one of all, any, not and at_least.");
    }

    @Test
    void atLeastNeedsOfAndAWholeNumberFromOneToTheNumberOfItsEntries() throws Exception {
        assertThat(read("""
            conditions:
              - at_least: 1
              - at_least: 3
                of:
                  - type: pass
                  - type: pass
              - at_least: 0
                of:
                  - type: pass
              - at_least: two
                of:
                  - type: pass
              - at_least: 1.5
                of:
                  - type: pass
            """)).isNull();

        assertThat(errors()).containsExactly(
            "conditions[0] holds at_least without of.",
            "conditions[1].at_least is 3; expected a whole number from 1 to 2, the number of conditions in of.",
            "conditions[2].at_least is 0; expected a whole number from 1 to 1, the number of conditions in of.",
            "conditions[3].at_least is \"two\"; expected a whole number from 1 to 1, the number of conditions in of.",
            "conditions[4].at_least is 1.5; expected a whole number from 1 to 1, the number of conditions in of.");
    }

    @Test
    void atLeastAtOneAndAtTheNumberOfItsEntriesIsRead() throws Exception {
        ConditionTree<Object> tree = read("""
            conditions:
              - at_least: 1
                of:
                  - type: fail
                  - type: pass
              - at_least: 2
                of:
                  - type: pass
                  - type: pass
            """);

        assertThat(tree).isNotNull();
        assertThat(tree.children()).extracting(ConditionTree::count).containsExactly(1, 2);
        assertThat(tree.evaluate("value").passed()).isTrue();
    }

    @Test
    void aCompositeKeyLeftWithoutAValueIsNotDropped() throws Exception {
        assertThat(read("""
            conditions:
              - not:
                type: pass
              - any:
              - not:
              - at_least: 1
                of:
              - all:
                type: fail
            """)).isNull();

        assertThat(errors()).containsExactly(
            "conditions[0] holds not and type; an entry holds only one of type, all, any, not and at_least.",
            "conditions[1].any is empty; expected a list of conditions.",
            "conditions[2].not is empty; expected one condition as a group of keys.",
            "conditions[3].of is empty; expected a list of conditions.",
            "conditions[4] holds all and type; an entry holds only one of type, all, any, not and at_least.");
    }

    @Test
    void aKeyLeftWithoutAValueUnderANotIsNotDroppedEither() throws Exception {
        assertThat(read("""
            conditions:
              - not:
                  not:
                  type: pass
              - not:
                  any:
              - not:
                  any:
                    - type: pass
                  extra:
              - at_least:
                of:
                  - type: pass
            """)).isNull();

        assertThat(errors()).containsExactly(
            "conditions[0].not holds not and type; an entry holds only one of type, all, any, not and at_least.",
            "conditions[1].not.any is empty; expected a list of conditions.",
            "conditions[2].not.extra cannot stand beside any.",
            "conditions[3].at_least is empty; expected a whole number from 1 to 1, the number of conditions in of.");
    }

    @Test
    void aKeyBukkitCannotStoreIsAnErrorInsteadOfFailingTheRead() throws Exception {
        assertThat(read("""
            conditions:
              - type: pass
                "trailing.": 1
              - not:
                  "": 1
                  type: fail
              - all:
                  - type: pass
                "any.":
                  - type: fail
              - any:
                  - type: pass
                "two..dots": 1
            """)).isNull();

        assertThat(errors()).containsExactly(
            "conditions[0] holds the key \"trailing.\"; a key of a condition cannot be empty or hold a dot.",
            "conditions[1].not holds the key \"\"; a key of a condition cannot be empty or hold a dot.",
            "conditions[2] holds the key \"any.\"; a key of a condition cannot be empty or hold a dot.",
            "conditions[3] holds the key \"two..dots\"; a key of a condition cannot be empty or hold a dot.");
    }

    @Test
    void aKeyBukkitCannotStoreInAGroupInsideAConditionsEntryIsAnError() throws Exception {
        assertThat(read("""
            conditions:
              - type: pass
                item:
                  "name.": Excalibur
                  material: diamond_sword
              - type: pass
                rewards:
                  - amount: 1
                    "": 2
              - type: pass
                shared: &shared
                  ok: 1
                again: *shared
            """)).isNull();

        assertThat(errors()).containsExactly(
            "conditions[0] holds the key \"name.\"; a key of a condition cannot be empty or hold a dot.",
            "conditions[1] holds the key \"\"; a key of a condition cannot be empty or hold a dot.");
    }

    @Test
    void aKeyWithADotThatBukkitWouldReadAsAnotherKeyIsAnError() throws Exception {
        assertThat(read("""
            conditions:
              - type: fail
                .type: pass
              - not:
                  type: fail
                  ..type: pass
              - type: pass
                item:
                  a.b: 1
            """)).isNull();

        assertThat(errors()).containsExactly(
            "conditions[0] holds the key \".type\"; a key of a condition cannot be empty or hold a dot.",
            "conditions[1].not holds the key \"..type\"; a key of a condition cannot be empty or hold a dot.",
            "conditions[2] holds the key \"a.b\"; a key of a condition cannot be empty or hold a dot.");
    }

    @Test
    void aConditionThatHoldsItselfThroughAnAliasIsAnError() throws Exception {
        assertThat(read("conditions: [ &l [ {a: *l} ] ]\n")).isNull();
        assertThat(errors()).containsExactly("conditions[0] is a list of 1 entry, which is not a group of keys.");
    }

    @Test
    void aNotWhoseValueReachesItselfAgainIsAnError() {
        List<Object> outer = new ArrayList<>();
        outer.add(new ArrayList<>(List.of(outer)));

        assertThat(read(List.of(entry("not", outer)))).isNull();
        assertThat(errors())
            .containsExactly("conditions[0].not is a list of 1 entry; expected one condition as a group of keys.");
    }

    @Test
    void anAnyThatHoldsItselfStopsAtTheNestingLimit() {
        List<Object> any = new ArrayList<>();
        Map<String, Object> condition = new LinkedHashMap<>();
        condition.put("any", any);
        any.add(condition);

        assertThat(read(List.of(condition))).isNull();
        assertThat(errors()).containsExactly("conditions[0]" + ".any[0]".repeat(15)
            + " is nested 17 levels deep; at most 16 are allowed.");
    }

    @Test
    void aConditionWhoseMapHoldsItselfLeavesThatKeyOutAndListsItAsUnread() {
        Map<String, Object> condition = new LinkedHashMap<>();
        condition.put("type", "pass");
        condition.put("again", condition);
        List<String> keys = new ArrayList<>();
        List<String> unread = new ArrayList<>();
        YamlConfiguration file = new YamlConfiguration();
        file.set("conditions", List.of(condition));
        reader = new ConfigReader(file, warnings::add);

        ConditionTree<Object> tree = ConditionTreeReader.read(reader, "conditions", entry -> {
            keys.addAll(entry.root().getKeys(true));
            entry.text("type", "");
            unread.addAll(entry.unreadKeys());
            return value -> PASS;
        });

        assertThat(tree).isNotNull();
        assertThat(keys).containsExactly("type");
        assertThat(unread).containsExactly("conditions[0].again");
        assertThat(errors()).isEmpty();
    }

    @Test
    void theLeavesCanReportAKeyThatIsAListThroughTheReaderOfTheirEntry() throws Exception {
        YamlConfiguration file = new YamlConfiguration();
        file.loadFromString("conditions:\n  - type: pass\n    ? [a, b]\n    : 1\n");
        reader = new ConfigReader(file, warnings::add);

        ConditionTree<Object> tree = ConditionTreeReader.read(reader, "conditions", entry -> {
            entry.text("type", "");
            entry.unreadKeys().forEach(key -> entry.error(key + " is not a key of this condition."));
            return value -> PASS;
        });

        assertThat(tree).isNull();
        assertThat(errors()).containsExactly("conditions[0].[a, b] is not a key of this condition.");
    }

    @Test
    void theLeavesSeeAGroupKeyAndABinaryKeyAmongTheUnreadKeysOfTheirEntry() throws Exception {
        YamlConfiguration file = new YamlConfiguration();
        file.loadFromString("conditions:\n  - type: pass\n    ? {a: 1}\n    : 1\n    ? !!binary aGk=\n    : 2\n");
        reader = new ConfigReader(file, warnings::add);
        List<String> unread = new ArrayList<>();

        ConditionTree<Object> tree = ConditionTreeReader.read(reader, "conditions", entry -> {
            entry.text("type", "");
            unread.addAll(entry.unreadKeys());
            return value -> PASS;
        });

        assertThat(tree).isNotNull();
        assertThat(unread).containsExactly("conditions[0].{a=1}", "conditions[0].[104, 105]");
        assertThat(errors()).isEmpty();
    }

    @Test
    void aKeyBuiltFromAnArrayWhoseElementsHoldADotIsAnErrorTheLeavesNeverSee() {
        Map<Object, Object> entry = new LinkedHashMap<>();
        entry.put("type", "pass");
        entry.put(new double[] {1.5}, 1);
        YamlConfiguration file = new YamlConfiguration();
        file.set("conditions", List.of(entry));
        reader = new ConfigReader(file, warnings::add);
        List<String> called = new ArrayList<>();

        ConditionTree<Object> tree = ConditionTreeReader.read(reader, "conditions", leaf -> {
            called.add(leaf.text("type", ""));
            return value -> PASS;
        });

        assertThat(tree).isNull();
        assertThat(called).isEmpty();
        assertThat(errors()).containsExactly(
            "conditions[0] holds the key \"[1.5]\"; a key of a condition cannot be empty or hold a dot.");
    }

    @Test
    void theLeavesSeeAKeyBuiltFromAnArrayOfObjectsAsTheListOfItsElements() {
        Map<Object, Object> entry = new LinkedHashMap<>();
        entry.put("type", "pass");
        entry.put(new String[] {"a", "b"}, 1);
        YamlConfiguration file = new YamlConfiguration();
        file.set("conditions", List.of(entry));
        reader = new ConfigReader(file, warnings::add);
        List<String> unread = new ArrayList<>();

        ConditionTree<Object> tree = ConditionTreeReader.read(reader, "conditions", leaf -> {
            leaf.text("type", "");
            unread.addAll(leaf.unreadKeys());
            return value -> PASS;
        });

        assertThat(tree).isNotNull();
        assertThat(unread).containsExactly("conditions[0].[a, b]");
        assertThat(errors()).isEmpty();
    }

    @Test
    void theLeafUnderANotListsAKeyThatIsAListAmongItsUnreadKeys() throws Exception {
        YamlConfiguration file = new YamlConfiguration();
        file.loadFromString("conditions:\n  - not:\n      type: pass\n      ? [a, b]\n      : 1\n");
        reader = new ConfigReader(file, warnings::add);

        ConditionTree<Object> tree = ConditionTreeReader.read(reader, "conditions", entry -> {
            entry.text("type", "");
            entry.unreadKeys().forEach(key -> entry.error(key + " is not a key of this condition."));
            return value -> PASS;
        });

        assertThat(tree).isNull();
        assertThat(errors()).containsExactly("conditions[0].not.[a, b] is not a key of this condition.");
    }

    @Test
    void theLeafUnderANotInsideANotListsAKeyThatIsAListAtItsFullPath() throws Exception {
        YamlConfiguration file = new YamlConfiguration();
        file.loadFromString("conditions:\n  - not:\n      not:\n        type: pass\n        ? [a, b]\n        : 1\n");
        reader = new ConfigReader(file, warnings::add);
        List<String> unread = new ArrayList<>();

        ConditionTree<Object> tree = ConditionTreeReader.read(reader, "conditions", entry -> {
            entry.text("type", "");
            unread.addAll(entry.unreadKeys());
            return value -> PASS;
        });

        assertThat(tree).isNotNull();
        assertThat(unread).containsExactly("conditions[0].not.not.[a, b]");
    }

    @Test
    void theLeafUnderANotListsNoKeyLeftOutBesideTheNot() throws Exception {
        YamlConfiguration file = new YamlConfiguration();
        file.loadFromString("conditions:\n  - not:\n      type: pass\n    ? [a]\n    : 1\n");
        reader = new ConfigReader(file, warnings::add);
        List<String> unread = new ArrayList<>();
        List<String> called = new ArrayList<>();

        ConditionTree<Object> tree = ConditionTreeReader.read(reader, "conditions", entry -> {
            called.add(entry.text("type", ""));
            unread.addAll(entry.unreadKeys());
            return value -> PASS;
        });

        assertThat(tree).isNull();
        assertThat(called).containsExactly("pass");
        assertThat(unread).isEmpty();
        assertThat(errors()).containsExactly("conditions[0].[a] cannot stand beside not.");
    }

    @Test
    void aKeyThatIsAListWhoseTextHoldsADotIsAnErrorTheLeavesNeverSee() throws Exception {
        YamlConfiguration file = new YamlConfiguration();
        file.loadFromString("conditions:\n  - type: pass\n    ? [a.b]\n    : 1\n"
            + "  - type: pass\n    group:\n      ? [c.d]\n      : 1\n");
        reader = new ConfigReader(file, warnings::add);
        List<String> called = new ArrayList<>();

        ConditionTree<Object> tree = ConditionTreeReader.read(reader, "conditions", entry -> {
            called.add(entry.text("type", ""));
            return value -> PASS;
        });

        assertThat(tree).isNull();
        assertThat(called).isEmpty();
        assertThat(errors()).containsExactly(
            "conditions[0] holds the key \"[a.b]\"; a key of a condition cannot be empty or hold a dot.",
            "conditions[1] holds the key \"[c.d]\"; a key of a condition cannot be empty or hold a dot.");
    }

    @Test
    void theLeafUnderANotListsAKeyWhoseMapHoldsItAmongItsUnreadKeys() {
        Map<String, Object> negated = new LinkedHashMap<>();
        negated.put("type", "pass");
        negated.put("again", negated);
        List<String> unread = new ArrayList<>();
        YamlConfiguration file = new YamlConfiguration();
        file.set("conditions", List.of(Map.of("not", negated)));
        reader = new ConfigReader(file, warnings::add);

        ConditionTree<Object> tree = ConditionTreeReader.read(reader, "conditions", entry -> {
            entry.text("type", "");
            unread.addAll(entry.unreadKeys());
            return value -> PASS;
        });

        assertThat(tree).isNotNull();
        assertThat(unread).containsExactly("conditions[0].not.again");
        assertThat(errors()).isEmpty();
    }

    @Test
    void aKeyWithADotIsReportedOnceInAConditionReachedAgainFromItsOwnValues() throws Exception {
        assertThat(read("conditions: &c [ {type: pass, \"a.b\": 1, again: *c} ]\n")).isNull();
        assertThat(errors()).containsExactly(
            "conditions[0] holds the key \"a.b\"; a key of a condition cannot be empty or hold a dot.");
    }

    @Test
    void aConditionThatHoldsADeepChainOfListAliasesIsRead() throws Exception {
        StringBuilder text = new StringBuilder("l0: &l0 [x]\n");
        for (int i = 1; i <= 20_000; i++) {
            text.append('l').append(i).append(": &l").append(i).append(" [*l").append(i - 1).append("]\n");
        }

        assertThat(read(text.append("conditions: [ {type: pass, chain: *l20000} ]\n").toString())).isNotNull();
        assertThat(errors()).isEmpty();
    }

    /** A condition of type pass whose key {@code deep} nests {@code levels} groups beneath the condition. */
    private static Map<String, Object> deepCondition(int levels) {
        Map<String, Object> group = new LinkedHashMap<>();
        group.put("end", true);
        for (int level = 1; level < levels; level++) {
            Map<String, Object> outer = new LinkedHashMap<>();
            outer.put("inner", group);
            group = outer;
        }
        Map<String, Object> condition = new LinkedHashMap<>();
        condition.put("type", "pass");
        condition.put("deep", group);
        return condition;
    }

    /** A condition of type pass that also holds {@code count} keys of its own beneath {@code wide}. */
    private static Map<String, Object> wideCondition(int count) {
        Map<String, Object> group = new LinkedHashMap<>();
        for (int key = 0; key < count; key++) {
            group.put("k" + key, key);
        }
        Map<String, Object> condition = new LinkedHashMap<>();
        condition.put("type", "pass");
        condition.put("wide", group);
        return condition;
    }

    @Test
    void aConditionThatNestsGroupsMoreThanAHundredLevelsDeepIsAnError() {
        assertThat(read(List.of(deepCondition(99), deepCondition(100)))).isNull();
        assertThat(errors()).containsExactly(
            "conditions[1] nests groups of keys more than 100 levels deep.");
    }

    @Test
    void conditionsThatTakeTheCopiedKeysPastAHundredThousandStopTheRead() {
        Map<String, Object> condition = wideCondition(40_000);

        assertThat(read(List.of(condition, condition, condition, condition))).isNull();
        assertThat(errors()).containsExactly(
            "conditions[2] takes the entries read from this configuration past 100000 keys.");
    }

    @Test
    void theKeysOfANotCountOnce() {
        assertThat(read(List.of(Map.of("not", wideCondition(60_000))))).isNotNull();
        assertThat(errors()).isEmpty();
    }

    @Test
    void anEntryOfAnAnyThatRunsOutOfKeysStopsTheWholeRead() {
        Map<String, Object> any = Map.of("any", List.of(wideCondition(60_000), wideCondition(60_000)));

        assertThat(read(List.of(any, Map.of("type", "bogus")))).isNull();
        assertThat(errors()).containsExactly(
            "conditions[0].any[1] takes the entries read from this configuration past 100000 keys.");
    }

    @Test
    void theKeysTheReadersOfTwoEntriesCopyCountTogether() {
        Map<String, Object> first = Map.of("any", List.of(wideCondition(60_000)));
        Map<String, Object> second = Map.of("any", List.of(wideCondition(60_000)));

        assertThat(read(List.of(first, second))).isNull();
        assertThat(errors()).containsExactly(
            "conditions[1].any[0] takes the entries read from this configuration past 100000 keys.");
    }

    @Test
    void aNotTooDeepToCopyIsAnError() {
        MemoryConfiguration entry = new MemoryConfiguration();
        entry.set("not", deepCondition(100));

        assertThat(read(List.of(entry, Map.of("type", "bogus")))).isNull();
        assertThat(errors()).containsExactly(
            "conditions[0].not nests groups of keys more than 100 levels deep.",
            "conditions[1].type is \"bogus\"; expected pass, fail or unavailable.");
    }

    @Test
    void aNotThatHoldsItsOwnEntryIsAnError() {
        Map<String, Object> condition = new LinkedHashMap<>();
        condition.put("not", condition);

        assertThat(read(List.of(condition))).isNull();
        assertThat(errors()).containsExactly(
            "conditions[0].not holds a group of keys it sits inside; expected one condition as a group of keys.");
    }

    @Test
    void aConditionWithAKeyThatIsAListIsReadWithoutWritingItOut() {
        List<Object> key = Collections.nCopies(10, "x");
        for (int level = 0; level < 9; level++) {
            key = Collections.nCopies(10, key);
        }
        Map<Object, Object> condition = new LinkedHashMap<>();
        condition.put("type", "pass");
        condition.put(key, Map.of(key, 1));

        assertThat(read(List.of(condition))).isNotNull();
        assertThat(errors()).isEmpty();
    }

    @Test
    void anEntryTooDeepToCopyLeavesTheEntriesAfterItRead() {
        assertThat(read(List.of(deepCondition(100), Map.of("type", "bogus")))).isNull();
        assertThat(errors()).containsExactly(
            "conditions[0] nests groups of keys more than 100 levels deep.",
            "conditions[1].type is \"bogus\"; expected pass, fail or unavailable.");
    }

    @Test
    void aTreeReadOnceTheKeysHaveRunOutIsAnErrorAtItsFirstEntry() {
        YamlConfiguration file = new YamlConfiguration();
        file.set("rewards", List.of(wideCondition(100_000)));
        file.set("conditions", List.of("oops", Map.of(), Map.of("type", "bogus")));
        reader = new ConfigReader(file, warnings::add);

        assertThat(reader.sections("rewards")).isEmpty();
        assertThat(ConditionTreeReader.read(reader, "conditions", LEAVES)).isNull();
        assertThat(errors()).containsExactly(
            "conditions[0] takes the entries read from this configuration past 100000 keys.");
    }

    @Test
    void anErrorTheLeavesReportGivesNoTreeEvenWhenTheyReturnALeaf() throws Exception {
        YamlConfiguration file = new YamlConfiguration();
        file.loadFromString("conditions:\n  - type: pass\n  - any:\n      - type: pass\n        amount: lots\n");
        reader = new ConfigReader(file, warnings::add);

        ConditionTree<Object> tree = ConditionTreeReader.read(reader, "conditions", entry -> {
            if (entry.root().contains("amount")) {
                entry.error("amount", "is not a number", null);
            }
            return value -> PASS;
        });

        assertThat(tree).isNull();
        assertThat(errors()).containsExactly("conditions[1].any[0].amount is not a number.");
    }

    @Test
    void theLeavesCanReportAKeyTheyDoNotKnowThroughTheReaderOfTheirEntry() throws Exception {
        YamlConfiguration file = new YamlConfiguration();
        file.loadFromString("conditions:\n  - any:\n      - type: pass\n        permision: arena.vip\n");
        reader = new ConfigReader(file, warnings::add);

        ConditionTree<Object> tree = ConditionTreeReader.read(reader, "conditions", entry -> {
            entry.text("type", "");
            entry.unreadKeys().forEach(key -> entry.error(key + " is not a key of this condition."));
            return value -> PASS;
        });

        assertThat(tree).isNull();
        assertThat(errors()).containsExactly("conditions[0].any[0].permision is not a key of this condition.");
        assertThat(reader.unreadKeys()).isEmpty();
    }

    @Test
    void aLeafThatGivesNullWithoutAnErrorOfItsOwnIsAnError() throws Exception {
        YamlConfiguration file = new YamlConfiguration();
        file.loadFromString("conditions:\n  - type: pass\n  - any:\n      - type: odd\n");
        reader = new ConfigReader(file, warnings::add);

        ConditionTree<Object> tree = ConditionTreeReader.read(reader, "conditions",
            entry -> entry.text("type", "").equals("pass") ? value -> PASS : null);

        assertThat(tree).isNull();
        assertThat(errors()).containsExactly("conditions[1].any[0] could not be read as a condition.");
    }

    @Test
    void theLeavesReadTheirEntryWithItsPathAndWhatTheyThrowReachesTheCaller() throws Exception {
        YamlConfiguration file = new YamlConfiguration();
        file.loadFromString("conditions:\n  - not:\n      type: pass\n      amount: 5\n");
        reader = new ConfigReader(file, warnings::add);
        List<String> seen = new ArrayList<>();

        ConditionTree<Object> tree = ConditionTreeReader.read(reader, "conditions", entry -> {
            seen.add(entry.at("amount") + "=" + entry.integer("amount", 0));
            return value -> PASS;
        });
        IllegalStateException broken = new IllegalStateException("broken");

        assertThat(tree).isNotNull();
        assertThat(seen).containsExactly("conditions[0].not.amount=5");
        assertThat(tree.evaluate("value")).isEqualTo(new Result(FAIL, "conditions[0].not", null));
        assertThatThrownBy(() -> ConditionTreeReader.read(reader, "conditions", entry -> {
            throw broken;
        })).isSameAs(broken);
    }

    @Test
    void theReaderOfAnEntryWritesThePathOfItsListInsideAnotherEntry() throws Exception {
        YamlConfiguration file = new YamlConfiguration();
        file.loadFromString("""
            triggers:
              - event: join
                conditions:
                  - any:
                      - type: nope
            """);
        reader = new ConfigReader(file, warnings::add);
        ConfigReader trigger = reader.sections("triggers").getFirst();

        assertThat(ConditionTreeReader.read(trigger, "conditions", LEAVES)).isNull();
        assertThat(errors()).containsExactly(
            "triggers[0].conditions[0].any[0].type is \"nope\"; expected pass, fail or unavailable.");
    }

    private static Map<String, Object> entry(String key, Object value) {
        Map<String, Object> entry = new LinkedHashMap<>();
        entry.put(key, value);
        return entry;
    }

    /** A list of one entry: {@code nots} nested {@code not} keys over a {@code type: pass}. */
    private static List<Object> nested(int nots) {
        Object entry = entry("type", "pass");
        for (int level = 0; level < nots; level++) {
            entry = entry("not", entry);
        }
        return List.of(entry);
    }

    @Test
    void aTreeMayBeAsDeepAsTheLimitAndAnEntryPastItIsAnError() {
        int nots = ConditionTree.MAX_DEPTH - 2;
        ConditionTree<Object> deepest = read(nested(nots));
        assertThat(deepest).isNotNull();
        assertThat(deepest.depth()).isEqualTo(ConditionTree.MAX_DEPTH);
        assertThat(errors()).isEmpty();

        assertThat(read(nested(nots + 1))).isNull();
        assertThat(errors()).containsExactly("conditions[0]" + ".not".repeat(nots + 1)
            + " is nested 17 levels deep; at most 16 are allowed.");
        assertThat(reader.readPaths()).contains("conditions[0]" + ".not".repeat(nots + 1))
            .noneMatch(path -> path.endsWith(".type"));
    }

    @Test
    void aTreeMayHoldAsManyNodesAsTheLimitAndMoreIsOneError() {
        List<Object> entries = new ArrayList<>();
        for (int index = 0; index < ConditionTree.MAX_NODES - 1; index++) {
            entries.add(entry("type", "pass"));
        }
        ConditionTree<Object> full = read(entries);
        assertThat(full).isNotNull();
        assertThat(full.size()).isEqualTo(ConditionTree.MAX_NODES);

        entries.add(entry("type", "pass"));
        entries.add(entry("any", List.of(entry("type", "pass"))));
        assertThat(read(entries)).isNull();
        assertThat(errors()).containsExactly("conditions holds more than 1000 conditions; at most 1000 are allowed.");
        assertThat(reader.readPaths()).contains("conditions[998].type")
            .doesNotContain("conditions[999].type", "conditions[1000].any", "conditions[1000].any[0].type");
    }

    @Test
    void theNodeLimitCountsNodesInsideComposites() {
        List<Object> inner = new ArrayList<>();
        for (int index = 0; index < ConditionTree.MAX_NODES - 2; index++) {
            inner.add(entry("type", "pass"));
        }
        assertThat(read(List.of(entry("any", inner)))).isNotNull();

        inner.add(entry("type", "pass"));
        assertThat(read(List.of(entry("not", entry("any", inner))))).isNull();
        assertThat(errors()).containsExactly("conditions holds more than 1000 conditions; at most 1000 are allowed.");
    }

    @Test
    void readRefusesNullArguments() throws Exception {
        read("conditions: []\n");

        assertThatThrownBy(() -> ConditionTreeReader.read(null, "conditions", LEAVES))
            .isExactlyInstanceOf(NullPointerException.class).hasMessage("reader");
        assertThatThrownBy(() -> ConditionTreeReader.read(reader, null, LEAVES))
            .isExactlyInstanceOf(NullPointerException.class).hasMessage("path");
        assertThatThrownBy(() -> ConditionTreeReader.read(reader, "conditions", null))
            .isExactlyInstanceOf(NullPointerException.class).hasMessage("leaves");
    }
}
