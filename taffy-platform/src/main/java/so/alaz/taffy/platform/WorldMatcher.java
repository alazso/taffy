package so.alaz.taffy.platform;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Objects;

/**
 * Tells whether a world's name is one of a list of patterns, such as the worlds an owner lists in a configuration
 * file to allow or to block something in:
 * <pre>{@code
 * WorldMatcher allowed = WorldMatcher.of(List.of("spawn", "mine_*", "arena_?"));
 * if (!allowed.matches(player.getWorld().getName())) {
 *     return;
 * }
 * }</pre>
 *
 * <p>A pattern matches the whole name. In a pattern, {@code *} stands for any run of characters, none included,
 * and {@code ?} for exactly one character. Every other character stands for itself and is compared without regard
 * to case, as {@link String#equalsIgnoreCase(String)} compares, which does not depend on the default locale. So
 * {@code mine_*} matches {@code mine_1}, {@code Mine_East} and {@code mine_} but not {@code mine}, and
 * {@code arena_?} matches {@code arena_1} but not {@code arena_10}. A character is a code point, so {@code ?}
 * matches one character outside the Basic Multilingual Plane, which a string holds as two {@code char}s. There is
 * no escape: {@code *} and {@code ?} are always wildcards, and since each also matches itself, a name that holds
 * one is matched by the pattern that writes it. A space is a character like any other: a pattern is not trimmed.
 *
 * <p>Only the name is compared. The matcher knows nothing of a world's key, such as {@code minecraft:overworld},
 * or of its environment, so {@code world} matches the world named {@code world} and no other overworld, and
 * {@code *_nether} matches every world whose name ends in {@code _nether}.
 *
 * <p>A pattern may not be empty, and may not start with {@code !}: that character is reserved at the start of a
 * pattern, so that a later version can give it a meaning without changing what a list this version accepts
 * matches. A {@code !} anywhere else stands for itself, and {@code ?} matches a name that starts with one.
 *
 * <p>A matcher is immutable, and every method may be called on any thread. It calls no server API.
 *
 * <p>Two matchers are equal when their patterns are equal, in the same order and the same case.
 *
 * @since 0.4.22
 */
public final class WorldMatcher {

    private static final int ANY_RUN = -1;
    private static final int ANY_ONE = -2;

    private final List<String> patterns;
    private final int[][] compiled;

    private WorldMatcher(List<String> patterns, int[][] compiled) {
        this.patterns = patterns;
        this.compiled = compiled;
    }

    /**
     * Reads a list of patterns. The list is copied and the copy is checked: first that it holds a pattern, then each
     * pattern in list order. Indexes count from 0, as the list does. The first problem found throws
     * {@link IllegalArgumentException} with one of these messages:
     * <ul>
     *   <li>{@code there are no patterns}</li>
     *   <li>{@code pattern <index> is empty}</li>
     *   <li>{@code pattern <index> starts with !, which is reserved}</li>
     * </ul>
     *
     * @param patterns the patterns
     * @return the matcher
     * @throws NullPointerException if {@code patterns} or a pattern is {@code null}, for a pattern with the message
     *     {@code pattern <index>}
     * @throws IllegalArgumentException if the list is empty, or a pattern is empty or starts with {@code !}
     * @since 0.4.22
     */
    public static WorldMatcher of(List<String> patterns) {
        Objects.requireNonNull(patterns, "patterns");
        List<String> copy = new ArrayList<>(patterns);
        if (copy.isEmpty()) {
            throw new IllegalArgumentException("there are no patterns");
        }
        int[][] compiled = new int[copy.size()][];
        for (int index = 0; index < compiled.length; index++) {
            String pattern = copy.get(index);
            if (pattern == null) {
                throw new NullPointerException("pattern " + index);
            }
            if (pattern.isEmpty()) {
                throw new IllegalArgumentException("pattern " + index + " is empty");
            }
            if (pattern.charAt(0) == '!') {
                throw new IllegalArgumentException("pattern " + index + " starts with !, which is reserved");
            }
            compiled[index] = compile(pattern);
        }
        return new WorldMatcher(List.copyOf(copy), compiled);
    }

    // Consecutive stars collapse to one ANY_RUN; every other code point is folded.
    private static int[] compile(String pattern) {
        int[] codePoints = pattern.codePoints().toArray();
        int[] compiled = new int[codePoints.length];
        int length = 0;
        for (int codePoint : codePoints) {
            if (codePoint == '*') {
                if (length == 0 || compiled[length - 1] != ANY_RUN) {
                    compiled[length++] = ANY_RUN;
                }
            } else if (codePoint == '?') {
                compiled[length++] = ANY_ONE;
            } else {
                compiled[length++] = fold(codePoint);
            }
        }
        return Arrays.copyOf(compiled, length);
    }

    // Two code points fold equal exactly when String.equalsIgnoreCase treats them as equal, without the default
    // locale. A folded value is never negative, so it never equals ANY_RUN or ANY_ONE.
    private static int fold(int codePoint) {
        return Character.toLowerCase(Character.toUpperCase(codePoint));
    }

    /**
     * Tells whether a name matches one of the patterns.
     *
     * @param worldName the name of the world, as {@link org.bukkit.World#getName()} gives it
     * @return {@code true} when at least one pattern matches the whole name
     * @throws NullPointerException if {@code worldName} is {@code null}
     * @since 0.4.22
     */
    public boolean matches(String worldName) {
        Objects.requireNonNull(worldName, "worldName");
        int[] name = worldName.codePoints().map(WorldMatcher::fold).toArray();
        for (int[] pattern : compiled) {
            if (matches(pattern, name)) {
                return true;
            }
        }
        return false;
    }

    // A greedy glob that keeps one backtrack point, the last star: O(pattern x name) steps, without recursion.
    private static boolean matches(int[] pattern, int[] name) {
        int p = 0;
        int n = 0;
        int star = -1;
        int resume = 0;
        while (n < name.length) {
            if (p < pattern.length && (pattern[p] == ANY_ONE || pattern[p] == name[n])) {
                p++;
                n++;
            } else if (p < pattern.length && pattern[p] == ANY_RUN) {
                star = p++;
                resume = n;
            } else if (star >= 0) {
                p = star + 1;
                n = ++resume;
            } else {
                return false;
            }
        }
        while (p < pattern.length && pattern[p] == ANY_RUN) {
            p++;
        }
        return p == pattern.length;
    }

    /**
     * Gives the patterns, as {@link #of} was given them.
     *
     * @return the patterns, in list order; not empty, unmodifiable
     * @since 0.4.22
     */
    public List<String> patterns() {
        return patterns;
    }

    @Override
    public boolean equals(Object other) {
        return other instanceof WorldMatcher that && patterns.equals(that.patterns);
    }

    @Override
    public int hashCode() {
        return patterns.hashCode();
    }

    /** Gives {@code WorldMatcher[patterns=<patterns>]}, such as {@code WorldMatcher[patterns=[spawn, mine_*]]}. */
    @Override
    public String toString() {
        return "WorldMatcher[patterns=" + patterns + "]";
    }
}
