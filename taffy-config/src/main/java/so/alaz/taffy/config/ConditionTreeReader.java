package so.alaz.taffy.config;

import org.bukkit.configuration.ConfigurationSection;
import org.jetbrains.annotations.Nullable;
import so.alaz.taffy.platform.ConditionTree;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Deque;
import java.util.IdentityHashMap;
import java.util.Iterator;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;

/**
 * Reads a {@link ConditionTree} from a list in a configuration, such as the conditions of a trigger:
 * <pre>{@code
 * conditions:
 *   - type: world
 *     worlds: [arena]
 *   - any:
 *       - type: permission
 *         permission: arena.vip
 *       - not:
 *           type: damage_cause
 *           causes: [fall]
 *   - at_least: 2
 *     of:
 *       - type: sneaking
 *       - type: holding
 *         item: diamond_sword
 *       - type: time
 *         from: night
 * }</pre>
 * The list at the path reads as {@link ConditionTree#all}. Each entry of a list is a group of keys that holds either
 * {@code type}, with the keys of a condition the plugin reads, or exactly one of these:
 * <ul>
 *   <li>{@code all}: a list of entries, read as {@link ConditionTree#all};</li>
 *   <li>{@code any}: a list of entries, read as {@link ConditionTree#any};</li>
 *   <li>{@code not}: one entry, a group of keys, read as {@link ConditionTree#not};</li>
 *   <li>{@code at_least}: a whole number, with {@code of}, a list of entries, read as
 *       {@link ConditionTree#atLeast}.</li>
 * </ul>
 * Each node is given the path the reader writes for it, such as {@code conditions} for the list,
 * {@code conditions[1]} for its second entry, {@code conditions[1].any[0]} for the first entry of an {@code any} and
 * {@code conditions[0].not} for the entry under a {@code not}. Those are the paths a
 * {@linkplain ConditionTree.Result result} names.
 *
 * <p>Every mistake is an {@linkplain ConfigReader#error(String, String, String) error} of the reader, at the path
 * it names, and reading goes on to find the others:
 * <ul>
 *   <li>a value at the path that is not a list:
 *       {@code <path> is <value>; expected a list of conditions.};</li>
 *   <li>a list entry that is not a group of keys:
 *       {@code <path>[<index>] is <entry>, which is not a group of keys.}, with an entry left empty written as
 *       {@code an empty entry};</li>
 *   <li>a key written {@code ""} or holding a dot, which Bukkit refuses or reads as a path, so that
 *       {@code .type} would stand for {@code type}, in any entry, and in the groups of keys at any depth inside an
 *       entry that holds {@code type}:
 *       {@code <entry> holds the key ".type"; a key of a condition cannot be empty or hold a dot.}, once for each
 *       such key, and the entry is not read further;</li>
 *   <li>an entry with neither {@code type} nor a composite key:
 *       {@code <entry> holds neither type nor one of all, any, not and at_least.};</li>
 *   <li>an entry with two of {@code type}, {@code all}, {@code any}, {@code not} and {@code at_least}:
 *       {@code <entry> holds all and any; an entry holds only one of type, all, any, not and at_least.}, naming
 *       them in file order, a key left without a value included, such as a {@code not:} indented one level too
 *       little above the {@code type} it was meant to hold;</li>
 *   <li>a key of a composite entry other than its composite key and, for {@code at_least}, {@code of}:
 *       {@code <entry>.<key> cannot stand beside any.};</li>
 *   <li>an {@code all}, {@code any} or {@code of} that is not a list:
 *       {@code <entry>.any is <value>; expected a list of conditions.}, with a key left without a value written
 *       as {@code empty}, or an empty list:
 *       {@code <entry>.any is an empty list; expected at least one condition.};</li>
 *   <li>a {@code not} that is not a group of keys:
 *       {@code <entry>.not is <value>; expected one condition as a group of keys.}, with a {@code not} left
 *       without a value written as {@code empty};</li>
 *   <li>an {@code at_least} without {@code of}: {@code <entry> holds at_least without of.}, and one that is not a
 *       whole number from 1 to the number of entries of {@code of}:
 *       {@code <entry>.at_least is <value>; expected a whole number from 1 to <n>, the number of conditions in
 *       of.};</li>
 *   <li>an entry deeper than {@link ConditionTree#MAX_DEPTH}, the list counting as the first level:
 *       {@code <entry> is nested <depth> levels deep; at most 16 are allowed.}, and its keys are not read;</li>
 *   <li>an entry that nests groups of keys more than 100 levels deep, as {@link ConfigReader#sections} counts
 *       the levels: {@code <entry> nests groups of keys more than 100 levels deep.}, and its keys are not read;</li>
 *   <li>an entry that takes the keys or the characters of their full paths copied for the reader past their limit,
 *       as {@link ConfigReader#sections} counts them, each entry and each {@code not} once:
 *       {@code <entry> takes the entries read from this configuration past 100000 keys.} or
 *       {@code <entry> takes the paths of the keys read from this configuration past 16777216 characters.},
 *       once, and the rest of the tree is not read. Once either limit is passed, the first entry of a list that
 *       is not empty gives the same error;</li>
 *   <li>a {@code not} whose value is a group of keys it sits inside, which only code can build:
 *       {@code <entry>.not holds a group of keys it sits inside; expected one condition as a group of keys.};</li>
 *   <li>more than {@link ConditionTree#MAX_NODES} nodes:
 *       {@code <path> holds more than 1000 conditions; at most 1000 are allowed.}, once, and the rest of the
 *       tree is not read.</li>
 * </ul>
 * Values are written as {@link ConfigReader#describe} writes them, and a key left without a value as {@code empty}.
 *
 * <p>A leaf is read by the {@link Leaves} the plugin passes, from the reader of its entry, which writes its paths
 * as {@code conditions[1].any[0].type}. The plugin reads and checks the keys of the entry there, or reports its own
 * error and gives {@code null}. The keys inside the entries are not keys of the reader passed to {@link #read}, so
 * its {@link ConfigReader#unreadKeys()} never lists them; a plugin that reports a key it does not know, such as a
 * misspelled one, checks {@link ConfigReader#unreadKeys()} of the entry once it has read it. A key of a leaf's
 * entry whose value is a map the key sits inside, which only code can build, and a key that is a list, a group of
 * keys or an array, which YAML writes as a complex key or a {@code !!binary} key, are left out of the reader of the
 * entry without an error and listed among its unread keys, as {@link ConfigReader#sections} lists them, in an entry
 * under {@code not} too. A list, group or array key whose text, as {@link ConfigReader#describe} writes it, holds a
 * dot is an error as a key with a dot is, so the leaves never see it, and beside a key of a group of conditions such
 * a key is an error as any other key there is.
 *
 * <p>Reading runs on the calling thread and uses the reader given, which is not thread-safe. The tree it gives may
 * be evaluated from any thread, as {@link ConditionTree} states.
 *
 * @since 0.5.5
 */
public final class ConditionTreeReader {

    private static final String TYPE = "type";
    private static final String ALL = "all";
    private static final String ANY = "any";
    private static final String NOT = "not";
    private static final String AT_LEAST = "at_least";
    private static final String OF = "of";
    private static final Set<String> COMPOSITES = Set.of(ALL, ANY, NOT, AT_LEAST);

    private ConditionTreeReader() {
    }

    /**
     * Builds the leaf of one entry that holds {@code type}.
     *
     * @param <T> the type of the value the conditions test
     * @since 0.5.5
     */
    @FunctionalInterface
    public interface Leaves<T> {

        /**
         * The condition of the entry {@code entry} reads, or {@code null} after the plugin has reported its own
         * error on {@code entry}, such as an unknown {@code type} or a key the type does not take. A {@code null}
         * returned with no new error gives the error {@code <entry> could not be read as a condition.}. An error
         * reported here gives no tree whatever this method returns. What this method throws reaches the caller of
         * {@link ConditionTreeReader#read}.
         *
         * @param entry the reader of the entry, whose paths are relative to it
         * @since 0.5.5
         */
        ConditionTree.@Nullable Leaf<? super T> read(ConfigReader entry);
    }

    /**
     * The tree in the list at {@code path}, read as the class description states. {@code null} when the key is
     * absent, a blank text or an empty list, with nothing reported, and when an error was reported while reading,
     * by this class or by {@code leaves}; a plugin that
     * refuses a configuration with {@link ConfigReader#errors()} treats {@code null} as no conditions. The path is
     * recorded as read, and so is each composite key.
     *
     * @param reader the reader the path is relative to, which receives every error
     * @param path the key of the list
     * @param leaves builds the condition of each entry that holds {@code type}
     * @throws NullPointerException if an argument is {@code null}, with the message {@code reader}, {@code path} or
     *     {@code leaves}
     * @since 0.5.5
     */
    public static <T> @Nullable ConditionTree<T> read(ConfigReader reader, String path, Leaves<T> leaves) {
        Objects.requireNonNull(reader, "reader");
        Objects.requireNonNull(path, "path");
        Objects.requireNonNull(leaves, "leaves");
        Object value = reader.value(path);
        if (value == null || value instanceof String text && text.isBlank()) {
            return null;
        }
        if (!(value instanceof List<?> list)) {
            reader.error(path, "is " + ConfigReader.describe(value) + "; expected a list of conditions", null);
            return null;
        }
        if (list.isEmpty()) {
            return null;
        }
        Walk<T> walk = new Walk<>(reader, path, leaves);
        walk.nodes++;
        List<ConditionTree<T>> children = walk.list(reader, path, list, 1);
        return walk.failed ? null : ConditionTree.all(reader.at(path), children);
    }

    /** The state of one read: the nodes counted so far and whether an error was reported. */
    private static final class Walk<T> {

        private final ConfigReader root;
        private final String rootPath;
        private final Leaves<T> leaves;
        private int nodes;
        private boolean failed;
        private boolean full;
        private boolean failedCopy;

        Walk(ConfigReader root, String rootPath, Leaves<T> leaves) {
            this.root = root;
            this.rootPath = rootPath;
            this.leaves = leaves;
        }

        /** The children of the list {@code list} at {@code path} of {@code owner}, whose node is at {@code depth}. */
        List<ConditionTree<T>> list(ConfigReader owner, String path, List<?> list, int depth) {
            List<ConditionTree<T>> children = new ArrayList<>(list.size());
            String spent = owner.copiesSpent();
            if (spent != null && !list.isEmpty()) {
                fail(owner, path + "[0]", spent);
                full = true;
                return children;
            }
            int index = 0;
            for (Object element : list) {
                if (full) {
                    break;
                }
                String entryPath = path + "[" + index++ + "]";
                ConfigReader entry = group(owner, entryPath, element);
                if (full) {
                    break;
                }
                if (failedCopy) {
                    failedCopy = false;
                    continue;
                }
                if (entry == null) {
                    fail(owner, entryPath, "is " + (element == null ? "an empty entry" : ConfigReader.describe(element))
                        + ", which is not a group of keys");
                    continue;
                }
                ConditionTree<T> child = entry(owner, entryPath, entry, element, depth + 1);
                if (child != null) {
                    children.add(child);
                }
            }
            return children;
        }

        /**
         * The node of the entry {@code entry} at {@code path} of {@code owner}, at {@code depth}, or {@code null}.
         * {@code written} is the entry as the file holds it, whose keys include those left without a value.
         */
        @Nullable ConditionTree<T> entry(ConfigReader owner, String path, ConfigReader entry, Object written,
                                         int depth) {
            if (full) {
                return null;
            }
            if (depth > ConditionTree.MAX_DEPTH) {
                fail(owner, path, "is nested " + depth + " levels deep; at most " + ConditionTree.MAX_DEPTH
                    + " are allowed");
                return null;
            }
            if (++nodes > ConditionTree.MAX_NODES) {
                full = true;
                fail(root, rootPath, "holds more than " + ConditionTree.MAX_NODES + " conditions; at most "
                    + ConditionTree.MAX_NODES + " are allowed");
                return null;
            }
            Set<String> keys = keys(written);
            List<String> unreadable = new ArrayList<>();
            for (String key : keys) {
                if (!readable(key)) {
                    unreadable.add(key);
                }
            }
            if (keys.contains(TYPE) && written instanceof Map<?, ?> map) {
                Set<Object> seen = Collections.newSetFromMap(new IdentityHashMap<>());
                seen.add(map);
                collectUnreadable(map.values(), unreadable, seen);
            }
            if (!unreadable.isEmpty()) {
                for (String key : unreadable) {
                    fail(owner, path, "holds the key " + ConfigReader.describe(key)
                        + "; a key of a condition cannot be empty or hold a dot");
                }
                return null;
            }
            List<String> kinds = keys.stream().filter(key -> key.equals(TYPE) || COMPOSITES.contains(key)).toList();
            if (kinds.isEmpty()) {
                fail(owner, path, "holds neither type nor one of all, any, not and at_least");
                return null;
            }
            if (kinds.size() > 1) {
                fail(owner, path, "holds " + named(kinds)
                    + "; an entry holds only one of type, all, any, not and at_least");
                return null;
            }
            String kind = kinds.getFirst();
            String nodePath = owner.at(path);
            if (kind.equals(TYPE)) {
                return leaf(owner, path, entry, nodePath);
            }
            String beside = kind.equals(AT_LEAST) ? "at_least and of" : kind;
            for (String key : keys) {
                if (!key.equals(kind) && !(kind.equals(AT_LEAST) && key.equals(OF))) {
                    fail(entry, key, "cannot stand beside " + beside);
                }
            }
            return switch (kind) {
                case ALL, ANY -> {
                    List<ConditionTree<T>> children = children(entry, kind, depth);
                    yield children == null || failed ? null : kind.equals(ALL)
                        ? ConditionTree.all(nodePath, children)
                        : ConditionTree.any(nodePath, children);
                }
                case NOT -> {
                    entry.value(NOT);
                    Object value = written instanceof Map<?, ?> map ? map.get(NOT) : entry.root().get(NOT);
                    // The copy of an entry written as a map holds the group as a section, so its keys are not copied
                    // and counted again; a map inside a given section is copied and counted here.
                    ConfigReader child = group(entry, NOT, entry.root().get(NOT));
                    if (full || failedCopy) {
                        failedCopy = false;
                        yield null;
                    }
                    if (child == null) {
                        fail(entry, NOT, (value instanceof Map<?, ?> ? "holds a group of keys it sits inside"
                            : "is " + written(value)) + "; expected one condition as a group of keys");
                        yield null;
                    }
                    ConditionTree<T> negated = entry(entry, NOT, child, Objects.requireNonNull(value), depth + 1);
                    yield negated == null || failed ? null : ConditionTree.not(nodePath, negated);
                }
                default -> atLeast(owner, path, entry, keys, nodePath, depth);
            };
        }

        private @Nullable ConditionTree<T> leaf(ConfigReader owner, String path, ConfigReader entry,
                                                String nodePath) {
            int before = root.errors().size();
            ConditionTree.Leaf<? super T> leaf = leaves.read(entry);
            if (leaf == null || root.errors().size() > before) {
                if (root.errors().size() == before) {
                    fail(owner, path, "could not be read as a condition");
                }
                failed = true;
                return null;
            }
            return ConditionTree.leaf(nodePath, leaf);
        }

        private @Nullable ConditionTree<T> atLeast(ConfigReader owner, String path, ConfigReader entry,
                                                   Set<String> keys, String nodePath, int depth) {
            Object count = entry.value(AT_LEAST);
            if (!keys.contains(OF)) {
                fail(owner, path, "holds at_least without of");
                return null;
            }
            List<ConditionTree<T>> children = children(entry, OF, depth);
            if (children == null) {
                return null;
            }
            int size = ((List<?>) Objects.requireNonNull(entry.value(OF))).size();
            if (!(count instanceof Integer number) || number < 1 || number > size) {
                fail(entry, AT_LEAST, "is " + written(count) + "; expected a whole number from 1 to "
                    + size + ", the number of conditions in of");
                return null;
            }
            return failed ? null : ConditionTree.atLeast(nodePath, number, children);
        }

        /** The children of the list at {@code key} of {@code entry}, or {@code null} when it is not one. */
        private @Nullable List<ConditionTree<T>> children(ConfigReader entry, String key, int depth) {
            Object value = entry.value(key);
            if (!(value instanceof List<?> list)) {
                fail(entry, key, "is " + written(value) + "; expected a list of conditions");
                return null;
            }
            if (list.isEmpty()) {
                fail(entry, key, "is an empty list; expected at least one condition");
                return null;
            }
            return list(entry, key, list, depth);
        }

        /**
         * The reader of the group {@code value} at {@code path} of {@code owner}, as {@link ConfigReader#group}
         * gives it. A group too large to copy is reported, sets {@link #failedCopy} and gives {@code null}, and one
         * that takes the keys or the path characters copied for the reader past their limit also sets {@link #full}.
         */
        private @Nullable ConfigReader group(ConfigReader owner, String path, @Nullable Object value) {
            try {
                return owner.group(path, value);
            } catch (ConfigReader.EntryTooLarge tooLarge) {
                fail(owner, path, tooLarge.getMessage());
                failedCopy = true;
                full |= tooLarge.budget;
                return null;
            }
        }

        private void fail(ConfigReader owner, String path, String message) {
            failed = true;
            owner.error(path, message, null);
        }

        /** The keys of a group of keys as written, a key without a value and an empty key included. */
        private static Set<String> keys(Object group) {
            if (group instanceof ConfigurationSection section) {
                return section.getKeys(false);
            }
            Set<String> keys = new LinkedHashSet<>();
            if (group instanceof Map<?, ?> map) {
                for (Object key : map.keySet()) {
                    keys.add(ConfigReader.keyText(key));
                }
            }
            return keys;
        }

        /**
         * Whether {@code key} is read as written: Bukkit refuses an empty key and reads a dot as the separator of a
         * path, so {@code .type} would be read as {@code type}.
         */
        private static boolean readable(String key) {
            return !key.isEmpty() && key.indexOf('.') < 0;
        }

        /**
         * Adds to {@code found} each key that is not {@linkplain #readable readable} in the groups of keys inside
         * {@code values}, at any depth and inside lists, in file order. Each group or list is visited once, so an
         * alias that repeats one is looked at once. It runs without recursion, so no depth overflows the stack.
         */
        private static void collectUnreadable(Iterable<?> values, List<String> found, Set<Object> seen) {
            Deque<Iterator<?>> work = new ArrayDeque<>();
            work.push(values.iterator());
            while (!work.isEmpty()) {
                Iterator<?> rest = work.peek();
                if (!rest.hasNext()) {
                    work.pop();
                    continue;
                }
                Object value = rest.next();
                if (value instanceof Map<?, ?> map && seen.add(map)) {
                    for (Map.Entry<?, ?> entry : map.entrySet()) {
                        String key = ConfigReader.keyText(entry.getKey());
                        if (!readable(key)) {
                            found.add(key);
                        }
                    }
                    work.push(map.values().iterator());
                } else if (value instanceof List<?> list && seen.add(list)) {
                    work.push(list.iterator());
                }
            }
        }

        private static String written(@Nullable Object value) {
            return value == null ? "empty" : ConfigReader.describe(value);
        }

        private static String named(List<String> keys) {
            return String.join(", ", keys.subList(0, keys.size() - 1)) + " and " + keys.getLast();
        }
    }
}
