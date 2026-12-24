package so.alaz.taffy.platform;

import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.minimessage.MiniMessage;
import net.kyori.adventure.text.minimessage.tag.resolver.TagResolver;
import net.kyori.adventure.text.serializer.plain.PlainTextComponentSerializer;
import org.junit.jupiter.api.Test;

import java.time.Duration;
import java.util.Arrays;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static so.alaz.taffy.platform.DurationFormat.ENGLISH;
import static so.alaz.taffy.platform.DurationFormat.Style.CLOCK;
import static so.alaz.taffy.platform.DurationFormat.Style.COMPACT;
import static so.alaz.taffy.platform.DurationFormat.Style.FULL;

final class DurationFormatTest {

    private static final MiniMessage MINI = MiniMessage.miniMessage();

    @Test
    void zeroAndANegativeDurationAreWrittenAsZero() {
        for (Duration duration : List.of(Duration.ZERO, Duration.ofSeconds(-5), Duration.ofNanos(-1))) {
            assertThat(ENGLISH.format(duration, CLOCK)).isEqualTo("0:00");
            assertThat(ENGLISH.format(duration, COMPACT)).isEqualTo("0s");
            assertThat(ENGLISH.format(duration, FULL)).isEqualTo("0 seconds");
        }
    }

    @Test
    void aRemainderIsRoundedUpToAWholeSecond() {
        assertThat(ENGLISH.format(Duration.ofNanos(1), COMPACT)).isEqualTo("1s");
        assertThat(ENGLISH.format(Duration.ofMillis(400), CLOCK)).isEqualTo("0:01");
        assertThat(ENGLISH.format(Duration.ofMillis(999), FULL)).isEqualTo("1 second");
        assertThat(ENGLISH.format(Duration.ofMillis(9_100), COMPACT)).isEqualTo("10s");
        assertThat(ENGLISH.format(Duration.ofMillis(8_000), COMPACT)).isEqualTo("8s");
        assertThat(ENGLISH.format(Duration.ofMillis(59_001), COMPACT)).isEqualTo("1m");
    }

    @Test
    void eachUnitBoundaryMovesToTheNextUnit() {
        assertThat(ENGLISH.format(Duration.ofSeconds(59), CLOCK)).isEqualTo("0:59");
        assertThat(ENGLISH.format(Duration.ofSeconds(60), CLOCK)).isEqualTo("1:00");
        assertThat(ENGLISH.format(Duration.ofSeconds(3_599), CLOCK)).isEqualTo("59:59");
        assertThat(ENGLISH.format(Duration.ofHours(1), CLOCK)).isEqualTo("1:00:00");
        assertThat(ENGLISH.format(Duration.ofSeconds(86_399), CLOCK)).isEqualTo("23:59:59");
        assertThat(ENGLISH.format(Duration.ofDays(1), CLOCK)).isEqualTo("1:00:00:00");

        assertThat(ENGLISH.format(Duration.ofSeconds(59), COMPACT)).isEqualTo("59s");
        assertThat(ENGLISH.format(Duration.ofSeconds(60), COMPACT)).isEqualTo("1m");
        assertThat(ENGLISH.format(Duration.ofSeconds(3_599), COMPACT)).isEqualTo("59m 59s");
        assertThat(ENGLISH.format(Duration.ofHours(1), COMPACT)).isEqualTo("1h");
        assertThat(ENGLISH.format(Duration.ofSeconds(86_399), COMPACT)).isEqualTo("23h 59m 59s");
        assertThat(ENGLISH.format(Duration.ofDays(1), COMPACT)).isEqualTo("1d");

        assertThat(ENGLISH.format(Duration.ofSeconds(1), FULL)).isEqualTo("1 second");
        assertThat(ENGLISH.format(Duration.ofSeconds(60), FULL)).isEqualTo("1 minute");
        assertThat(ENGLISH.format(Duration.ofHours(1), FULL)).isEqualTo("1 hour");
        assertThat(ENGLISH.format(Duration.ofDays(1), FULL)).isEqualTo("1 day");
        assertThat(ENGLISH.format(Duration.ofSeconds(3_599), FULL)).isEqualTo("59 minutes 59 seconds");
    }

    @Test
    void moreThanADayKeepsCountingInDays() {
        Duration duration = Duration.ofDays(2).plusHours(1).plusMinutes(2).plusSeconds(3);

        assertThat(ENGLISH.format(duration, CLOCK)).isEqualTo("2:01:02:03");
        assertThat(ENGLISH.format(duration, COMPACT)).isEqualTo("2d 1h 2m 3s");
        assertThat(ENGLISH.format(duration, FULL)).isEqualTo("2 days 1 hour 2 minutes 3 seconds");
        assertThat(ENGLISH.format(Duration.ofDays(400).plusSeconds(5), COMPACT)).isEqualTo("400d 5s");
        assertThat(ENGLISH.format(Duration.ofDays(400).plusSeconds(5), CLOCK)).isEqualTo("400:00:00:05");
        assertThat(ENGLISH.format(Duration.ofSeconds(Long.MAX_VALUE, 999_999_999), COMPACT))
            .isEqualTo("106751991167300d 15h 30m 7s");
    }

    @Test
    void theFullStyleUsesTheWordsOfTheFormat() {
        DurationFormat german = new DurationFormat(
            "Tag", "Tage", "Stunde", "Stunden", "Minute", "Minuten", "Sekunde", "Sekunden");
        Duration duration = Duration.ofDays(1).plusHours(2).plusSeconds(1);

        assertThat(german.format(duration, FULL)).isEqualTo("1 Tag 2 Stunden 1 Sekunde");
        assertThat(german.format(Duration.ZERO, FULL)).isEqualTo("0 Sekunden");
        assertThat(german.format(duration, COMPACT)).isEqualTo("1d 2h 1s");
        assertThat(german.format(duration, CLOCK)).isEqualTo("1:02:00:01");
    }

    @Test
    void theTagPicksTheStyleItsArgumentNames() {
        Duration duration = Duration.ofMinutes(1).plusSeconds(5);
        TagResolver tag = ENGLISH.tag("cooldown", duration);

        assertThat(plain("<cooldown>", tag)).isEqualTo("1m 5s");
        assertThat(plain("<cooldown:clock>", tag)).isEqualTo("1:05");
        assertThat(plain("<cooldown:compact>", tag)).isEqualTo("1m 5s");
        assertThat(plain("<cooldown:full>", tag)).isEqualTo("1 minute 5 seconds");
        assertThat(plain("<cooldown:FULL>", tag)).isEqualTo("1 minute 5 seconds");
        assertThat(plain("<cooldown:Clock>", tag)).isEqualTo("1:05");
        assertThat(Arrays.stream(DurationFormat.Style.values()).map(style -> plain("<cooldown:" + style + ">", tag)))
            .containsExactly("1:05", "1m 5s", "1 minute 5 seconds");
    }

    @Test
    void aTagWithAnUnknownStyleOrTwoArgumentsIsLeftAsWritten() {
        TagResolver tag = ENGLISH.tag("cooldown", Duration.ofSeconds(5));

        assertThat(plain("Wait <cooldown:compat>", tag)).isEqualTo("Wait <cooldown:compat>");
        assertThat(plain("<cooldown:full:clock>", tag)).isEqualTo("<cooldown:full:clock>");
        assertThat(plain("<cooldown:>", tag)).isEqualTo("<cooldown:>");
    }

    @Test
    void theTagInsertsTheWordsAsPlainText() {
        DurationFormat marked = new DurationFormat("<red>d", "<red>dd", "h", "hs", "m", "ms", "<b>s", "<b>ss");
        Component shown = MINI.deserialize("<t:full>", marked.tag("t", Duration.ofDays(2)));

        assertThat(PlainTextComponentSerializer.plainText().serialize(shown)).isEqualTo("2 <red>dd");
    }

    @Test
    void nullsAndABadTagNameAreRefused() {
        assertThatThrownBy(() -> new DurationFormat(null, "", "", "", "", "", "", ""))
            .isExactlyInstanceOf(NullPointerException.class).hasMessage("day");
        assertThatThrownBy(() -> new DurationFormat("", "", "", "", "", "", "", null))
            .isExactlyInstanceOf(NullPointerException.class).hasMessage("seconds");
        assertThatThrownBy(() -> ENGLISH.format(null, CLOCK))
            .isExactlyInstanceOf(NullPointerException.class).hasMessage("duration");
        assertThatThrownBy(() -> ENGLISH.format(Duration.ZERO, null))
            .isExactlyInstanceOf(NullPointerException.class).hasMessage("style");
        assertThatThrownBy(() -> ENGLISH.tag(null, Duration.ZERO))
            .isExactlyInstanceOf(NullPointerException.class).hasMessage("name");
        assertThatThrownBy(() -> ENGLISH.tag("t", null))
            .isExactlyInstanceOf(NullPointerException.class).hasMessage("duration");
        assertThatThrownBy(() -> ENGLISH.tag("Bad Name", Duration.ZERO))
            .isInstanceOf(IllegalArgumentException.class);
    }

    private static String plain(String template, TagResolver tag) {
        return PlainTextComponentSerializer.plainText().serialize(MINI.deserialize(template, tag));
    }
}
