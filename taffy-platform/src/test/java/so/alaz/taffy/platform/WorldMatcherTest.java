package so.alaz.taffy.platform;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.MethodSource;
import so.alaz.taffy.test.JvmDefaults;

import java.time.Duration;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.stream.Stream;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.junit.jupiter.api.Assertions.assertTimeoutPreemptively;

final class WorldMatcherTest {

    private static WorldMatcher of(String... patterns) {
        return WorldMatcher.of(List.of(patterns));
    }

    @Test
    void aPatternWithoutWildcardsMatchesTheWholeNameOnly() {
        WorldMatcher spawn = of("spawn");

        assertThat(spawn.matches("spawn")).isTrue();
        assertThat(spawn.matches("spawn2")).isFalse();
        assertThat(spawn.matches("my_spawn")).isFalse();
        assertThat(spawn.matches("spaw")).isFalse();
    }

    @Test
    void letterCaseIsIgnoredWhateverTheDefaultLocale() throws Exception {
        JvmDefaults.withLocale(JvmDefaults.TURKISH, () -> {
            assertThat(of("WORLD_NETHER").matches("world_nether")).isTrue();
            assertThat(of("mine_*").matches("MINE_EAST")).isTrue();
            assertThat(of("Spawn").matches("SPAWN")).isTrue();
        });
    }

    @ParameterizedTest(name = "{0} and {1}")
    @CsvSource({
        "mine, MİNE, true",
        "mıne, MINE, true",
        "σ, ς, true",
        "k, K, true",
        "𐐀, 𐐨, true",
        "straße, STRASSE, false",
        "a, b, false"})
    void aPatternWithoutWildcardsMatchesAsEqualsIgnoreCaseDoes(String pattern, String name, boolean matches) {
        assertThat(of(pattern).matches(name)).isEqualTo(matches).isEqualTo(pattern.equalsIgnoreCase(name));
    }

    @Test
    void aStarMatchesAnyRunOfCharactersNoneIncluded() {
        WorldMatcher mines = of("mine_*");
        assertThat(mines.matches("mine_")).isTrue();
        assertThat(mines.matches("mine_1")).isTrue();
        assertThat(mines.matches("mine_east_2")).isTrue();
        assertThat(mines.matches("mine")).isFalse();
        assertThat(mines.matches("my_mine_1")).isFalse();

        assertThat(of("*").matches("")).isTrue();
        assertThat(of("*").matches("anything")).isTrue();
        assertThat(of("*_nether").matches("world_nether")).isTrue();
        WorldMatcher abc = of("a*b*c");
        assertThat(abc.matches("abc")).isTrue();
        assertThat(abc.matches("aXbYc")).isTrue();
        assertThat(abc.matches("abbc")).isTrue();
        assertThat(abc.matches("acb")).isFalse();
        assertThat(of("*ab").matches("aab")).isTrue();
        assertThat(of("a*a").matches("a")).isFalse();
        assertThat(of("**").matches("")).isTrue();
    }

    @Test
    void aQuestionMarkMatchesExactlyOneCharacter() {
        WorldMatcher arenas = of("arena_?");
        assertThat(arenas.matches("arena_1")).isTrue();
        assertThat(arenas.matches("arena_")).isFalse();
        assertThat(arenas.matches("arena_10")).isFalse();

        assertThat(of("?").matches("𐐀")).isTrue();
        assertThat(of("?").matches("ab")).isFalse();
    }

    @Test
    void wildcardsAlsoMatchThemselves() {
        assertThat(of("a*").matches("a*")).isTrue();
        assertThat(of("a?").matches("a?")).isTrue();
        assertThat(of("?nether").matches("!nether")).isTrue();
        assertThat(of("a!b").matches("A!B")).isTrue();
    }

    @Test
    void oneMatchingPatternIsEnough() {
        WorldMatcher matcher = of("spawn", "mine_*");

        assertThat(matcher.matches("mine_3")).isTrue();
        assertThat(matcher.matches("nether")).isFalse();
    }

    @Test
    void keysAndEnvironmentNamesAreNotNames() {
        assertThat(of("minecraft:overworld").matches("world")).isFalse();
        assertThat(of("overworld").matches("world")).isFalse();
        assertThat(of("world").matches("world_nether")).isFalse();
    }

    @Test
    void aPatternIsNotTrimmed() {
        assertThat(of(" spawn").matches("spawn")).isFalse();
        assertThat(of(" spawn").matches(" spawn")).isTrue();
    }

    static Stream<Arguments> badLists() {
        return Stream.of(
            Arguments.of(List.of(), "there are no patterns"),
            Arguments.of(List.of("spawn", ""), "pattern 1 is empty"),
            Arguments.of(List.of("!nether"), "pattern 0 starts with !, which is reserved"),
            Arguments.of(List.of("", "!x"), "pattern 0 is empty"));
    }

    @ParameterizedTest(name = "{0}")
    @MethodSource("badLists")
    void badListsAreRefused(List<String> patterns, String message) {
        assertThatThrownBy(() -> WorldMatcher.of(patterns))
            .isExactlyInstanceOf(IllegalArgumentException.class)
            .hasMessage(message);
    }

    @Test
    void nullsAreRefused() {
        assertThatThrownBy(() -> WorldMatcher.of(null))
            .isExactlyInstanceOf(NullPointerException.class).hasMessage("patterns");
        assertThatThrownBy(() -> WorldMatcher.of(Arrays.asList("spawn", null)))
            .isExactlyInstanceOf(NullPointerException.class).hasMessage("pattern 1");
        assertThatThrownBy(() -> WorldMatcher.of(Arrays.asList("", null)))
            .isExactlyInstanceOf(IllegalArgumentException.class).hasMessage("pattern 0 is empty");
        WorldMatcher matcher = of("spawn");
        assertThatThrownBy(() -> matcher.matches(null))
            .isExactlyInstanceOf(NullPointerException.class).hasMessage("worldName");
    }

    @Test
    void aMatcherCopiesItsPatternsAndGivesAnUnmodifiableList() {
        List<String> source = new ArrayList<>(List.of("spawn"));
        WorldMatcher matcher = WorldMatcher.of(source);
        source.set(0, "nether");
        source.add("*");

        assertThat(matcher.patterns()).containsExactly("spawn");
        assertThat(matcher.matches("nether")).isFalse();
        assertThatThrownBy(() -> matcher.patterns().add("x")).isInstanceOf(UnsupportedOperationException.class);
    }

    @Test
    void matchersAreValues() {
        WorldMatcher matcher = of("spawn", "mine_*");

        assertThat(matcher).isEqualTo(of("spawn", "mine_*")).hasSameHashCodeAs(of("spawn", "mine_*"));
        assertThat(matcher).isNotEqualTo(of("mine_*", "spawn")).isNotEqualTo(of("Spawn", "mine_*"))
            .isNotEqualTo("spawn");
        assertThat(matcher).hasToString("WorldMatcher[patterns=[spawn, mine_*]]");
    }

    @Test
    void manyStarsAgainstALongNameFinishQuickly() {
        WorldMatcher matcher = of("*a*a*a*a*a*a*a*a*b");
        String name = "a".repeat(5_000);

        assertTimeoutPreemptively(Duration.ofSeconds(2), () -> assertThat(matcher.matches(name)).isFalse());
    }
}
