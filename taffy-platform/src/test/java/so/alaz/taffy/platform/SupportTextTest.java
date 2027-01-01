package so.alaz.taffy.platform;

import org.junit.jupiter.api.Test;

import java.time.Duration;
import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.junit.jupiter.api.Assertions.assertTimeoutPreemptively;

final class SupportTextTest {

    private static final List<String> LONE_BREAKS = List.of("\r", "\u0085", "\u2028", "\u2029");

    /**
     * Each text with S for the lone line break, and the text as read, with S written as \n where it is one and as
     * {@link #kept} where it is not.
     */
    private static final Map<String, String> READ = Map.ofEntries(
        Map.entry("a: 1Sb: 2", "a: 1\nb: 2"),
        Map.entry("mysql:S  password: x", "mysql:\n  password: x"),
        Map.entry("a: 1SS\"b\": 2", "a: 1\n\n\"b\": 2"),
        Map.entry("tokens:S  - a", "tokens:\n  - a"),
        Map.entry("tokens:S-", "tokens:\n-"),
        Map.entry("a: 1S# c", "a: 1\n# c"),
        Map.entry("# it'sSb: 2", "# it's\nb: 2"),
        Map.entry("key: |S  text", "key: |\n  text"),
        Map.entry("key: >-S  text", "key: >-\n  text"),
        Map.entry("key: |2+ # pemS  text", "key: |2+ # pem\n  text"),
        Map.entry("key:S  text", "key:\n  text"),
        Map.entry("key: |SS  text", "key: |\n\n  text"),
        Map.entry("password:S# noteS  hunter2", "password:\n# note\n  hunter2"),
        Map.entry("storage:S  password:S  # noteS    hunter2", "storage:\n  password:\n  # note\n    hunter2"),
        Map.entry("token:SS# noteSS  value", "token:\n\n# note\n\n  value"),
        Map.entry("a: 1S# noteS  text", "a: 1\n# noteS  text"),
        Map.entry("  S", "  \n"),
        Map.entry("password: \"aSb: c\"", "password: \"aSb: c\""),
        Map.entry("password: \"a\\\"Sb: c\"", "password: \"a\\\"Sb: c\""),
        Map.entry("secret: 'it''sSb: c'", "secret: 'it''sSb: c'"),
        Map.entry("list: [\"aSb: c\"]", "list: [\"aSb: c\"]"),
        Map.entry("password=aSb", "password=aSb"),
        Map.entry("password: my aSb", "password: my aSb"),
        Map.entry("password: aS  b", "password: aS  b"),
        Map.entry("password:SSvalue", "password:SSvalue"),
        Map.entry("key:|S  text", "key:|S  text"),
        Map.entry("key: -S  text", "key: -S  text"),
        Map.entry(":S  text", ":S  text"),
        Map.entry("said \"hiSb: c", "said \"hi\nb: c"),
        Map.entry("motd: Welcome, 'tis the seasonSdiscord:S  token:S    abc123",
            "motd: Welcome, 'tis the season\ndiscord:\n  token:\n    abc123"),
        Map.entry("a: 'tisSb: c", "a: 'tis\nb: c"),
        Map.entry("a: \"xSb: c", "a: \"x\nb: c"),
        Map.entry("a: 'xSb: c\nd: 'e'", "a: 'x\nb: c\nd: 'e'"),
        Map.entry("a: 'xSb: c'", "a: 'xSb: c'"),
        Map.entry("a: x, 'ySb: c'", "a: x, 'y\nb: c'"),
        Map.entry("a: x - 'ySb: c'", "a: x - 'y\nb: c'"),
        Map.entry("a: x ['ySb: c']", "a: x ['y\nb: c']"),
        Map.entry("a: 'x' 'ySb: c'", "a: 'x' 'y\nb: c'"),
        Map.entry("a: ['x', 'ySb: c']", "a: ['x', 'ySb: c']"),
        Map.entry("a: {k: 'ySb: c'}", "a: {k: 'ySb: c'}"),
        Map.entry("- 'xSb: c'", "- 'xSb: c'"),
        Map.entry("password=>'xSb: c'", "password=>'xSb: c'"),
        Map.entry("storage:S  pool-size: 10S  database-cluster-connection-pool-authentication-credentials-password:S"
            + "    hunter2", "storage:\n  pool-size: 10\n"
            + "  database-cluster-connection-pool-authentication-credentials-password:\n    hunter2"));

    private static String read(String text, String lineBreak, boolean whole) {
        return SupportText.unified(text.replace("S", lineBreak), whole);
    }

    /** The character a lone line break that is not read as one is written as. */
    private static String kept(String lineBreak) {
        return lineBreak.equals("\r") ? "\u2028" : lineBreak;
    }

    @Test
    void aLoneLineBreakIsOneWhereALineOfYamlCanStartAfterIt() {
        for (String lineBreak : LONE_BREAKS) {
            READ.forEach((text, read) -> assertThat(read(text, lineBreak, true)).as("%s %s", text, lineBreak)
                .isEqualTo(read.replace("S", kept(lineBreak))));
        }
    }

    @Test
    void aLineFeedAndACarriageReturnBeforeOneAreAlwaysALineBreak() {
        assertThat(SupportText.unified("password: \"a\r\nb\"\r\nc\n\"d\n")).isEqualTo("password: \"a\nb\"\nc\n\"d\n");
        assertThat(SupportText.unified("a\r\r\n")).isEqualTo("a\n\n");
    }

    @Test
    void aDecisionThatDependsOnWhatFollowsTheEndOfACutTextReadsNoLineBreak() {
        for (String lineBreak : LONE_BREAKS) {
            assertThat(read("a: 1S", lineBreak, true)).isEqualTo("a: 1\n");
            assertThat(read("a: 1S", lineBreak, false)).isEqualTo("a: 1" + kept(lineBreak));
            assertThat(read("a: 1Sb:", lineBreak, true)).isEqualTo("a: 1\nb:");
            assertThat(read("a: 1Sb:", lineBreak, false)).isEqualTo("a: 1" + kept(lineBreak) + "b:");
            assertThat(read("a: 1Sbc", lineBreak, false)).isEqualTo("a: 1" + kept(lineBreak) + "bc");
            assertThat(read("a: 1S-", lineBreak, false)).isEqualTo("a: 1" + kept(lineBreak) + "-");
            assertThat(read("a: 1Sb: 2S", lineBreak, false)).isEqualTo("a: 1\nb: 2" + kept(lineBreak));
            assertThat(read("a: 1S# c", lineBreak, false)).isEqualTo("a: 1\n# c");
            assertThat(read("a: 1SS", lineBreak, false)).isEqualTo("a: 1" + kept(lineBreak) + kept(lineBreak));
            assertThat(read("a: 'xSb: c", lineBreak, false)).isEqualTo("a: 'x" + kept(lineBreak) + "b: c");
        }
    }

    @Test
    void theTimeTakenGrowsLinearlyWithTheLengthOfTheText() {
        int count = 200_000;
        List<String> texts = List.of(
            "x" + "\u2028".repeat(count) + "y",
            "x" + "\r ".repeat(count) + "y",
            "a:" + " ".repeat(count) + "|" + "\u2028 ".repeat(count) + "x",
            "a: 1" + "\u2028b".repeat(count),
            "key: |" + "\u2028  text".repeat(count),
            "k" + "\u2028".repeat(count) + " " + "w".repeat(count),
            "[a, 'b''c" + "[a, 'b''c\u2028".repeat(count),
            "a: '" + "x\u2028".repeat(count),
            "a: \"" + "x\\\u2028\\\"".repeat(count));

        assertTimeoutPreemptively(Duration.ofSeconds(20), () -> {
            for (String text : texts) {
                assertThat(SupportText.unified(text)).hasSizeLessThanOrEqualTo(text.length());
                assertThat(SupportText.unified(text, false)).hasSizeLessThanOrEqualTo(text.length());
            }
        });
    }
}
