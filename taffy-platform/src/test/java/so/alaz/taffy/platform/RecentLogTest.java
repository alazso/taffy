package so.alaz.taffy.platform;

import org.bukkit.plugin.Plugin;
import org.junit.jupiter.api.Test;
import so.alaz.taffy.test.RaceRunner;

import java.time.Instant;
import java.time.ZoneId;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.List;
import java.util.logging.Handler;
import java.util.logging.Level;
import java.util.logging.LogRecord;
import java.util.logging.Logger;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatIllegalArgumentException;
import static org.assertj.core.api.Assertions.assertThatNullPointerException;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

final class RecentLogTest {

    private static final Instant AT = Instant.parse("2026-12-07T01:02:03Z");

    /** The date and time an entry starts with, as a regular expression. */
    private static final String STAMP = "\\d{4}-\\d{2}-\\d{2} \\d{2}:\\d{2}:\\d{2} ";

    private final Logger logger = Logger.getAnonymousLogger();
    private final Plugin plugin = mock(Plugin.class);

    RecentLogTest() {
        logger.setUseParentHandlers(false);
        when(plugin.getLogger()).thenReturn(logger);
    }

    private static LogRecord record(Level level, String message, Object... parameters) {
        LogRecord record = new LogRecord(level, message);
        record.setInstant(AT);
        record.setParameters(parameters.length == 0 ? null : parameters);
        return record;
    }

    private static String entry(LogRecord record) {
        return RecentLog.entry(record, ZoneOffset.UTC);
    }

    private static StackTraceElement frame(int line) {
        return new StackTraceElement("so.alaz.shop.Shop", "run", "Shop.java", line);
    }

    private static StackTraceElement[] frames(int count) {
        StackTraceElement[] frames = new StackTraceElement[count];
        for (int i = 0; i < count; i++) {
            frames[i] = frame(i + 1);
        }
        return frames;
    }

    @Test
    void eachRecordTheLoggerPublishesBecomesOneEntry() {
        RecentLog log = RecentLog.attach(plugin);

        logger.info("Loaded 3 shops");
        logger.warning("Vault is missing");
        logger.fine("below the level");

        assertThat(log.entries()).hasSize(2);
        assertThat(log.entries().get(0)).matches(STAMP + "INFO Loaded 3 shops");
        assertThat(log.entries().get(1)).matches(STAMP + "WARNING Vault is missing");
        assertThat(logger.getHandlers()).hasSize(1);
    }

    @Test
    void anEntryHoldsTheLocalDateAndTimeTheLevelNameAndTheFormattedMessage() {
        LogRecord record = record(Level.WARNING, "Paid {0} to {1}", "5", "Alex");

        assertThat(entry(record)).isEqualTo("2026-12-07 01:02:03 WARNING Paid 5 to Alex");
        assertThat(RecentLog.entry(record, ZoneId.of("Pacific/Auckland")))
            .isEqualTo("2026-12-07 14:02:03 WARNING Paid 5 to Alex");
        LogRecord late = record(Level.INFO, "late");
        late.setInstant(Instant.parse("2026-12-31T23:59:59Z"));
        assertThat(RecentLog.entry(late, ZoneId.of("Pacific/Auckland"))).isEqualTo("2027-01-01 12:59:59 INFO late");
        assertThat(entry(record(Level.INFO, "Use {name} and '{0}'")))
            .isEqualTo("2026-12-07 01:02:03 INFO Use {name} and '{0}'");
        assertThat(entry(record(Level.SEVERE, null))).isEqualTo("2026-12-07 01:02:03 SEVERE null");
        assertThat(entry(record(new Level("NOTICE", 850) {
        }, "custom"))).isEqualTo("2026-12-07 01:02:03 NOTICE custom");
    }

    @Test
    void theParametersAreReadWhenTheRecordIsPublished() {
        RecentLog log = RecentLog.attach(plugin);
        StringBuilder balance = new StringBuilder("10");

        logger.log(Level.INFO, "Balance {0}", balance);
        balance.append("000");

        assertThat(log.entries()).singleElement().asString().endsWith(" INFO Balance 10");
    }

    @Test
    void aThrowableAddsItsTextUpToEightFramesAndEachCause() {
        IllegalStateException cause = new IllegalStateException("inner");
        cause.setStackTrace(frames(2));
        RuntimeException thrown = new RuntimeException("outer", cause);
        thrown.setStackTrace(frames(10));
        LogRecord record = record(Level.SEVERE, "Save failed");
        record.setThrown(thrown);

        assertThat(entry(record)).isEqualTo(String.join("\n",
            "2026-12-07 01:02:03 SEVERE Save failed",
            "java.lang.RuntimeException: outer",
            "at so.alaz.shop.Shop.run(Shop.java:1)",
            "at so.alaz.shop.Shop.run(Shop.java:2)",
            "at so.alaz.shop.Shop.run(Shop.java:3)",
            "at so.alaz.shop.Shop.run(Shop.java:4)",
            "at so.alaz.shop.Shop.run(Shop.java:5)",
            "at so.alaz.shop.Shop.run(Shop.java:6)",
            "at so.alaz.shop.Shop.run(Shop.java:7)",
            "at so.alaz.shop.Shop.run(Shop.java:8)",
            "... 2 more",
            "Caused by: java.lang.IllegalStateException: inner",
            "at so.alaz.shop.Shop.run(Shop.java:1)",
            "at so.alaz.shop.Shop.run(Shop.java:2)"));

        IllegalStateException bare = new IllegalStateException();
        bare.setStackTrace(new StackTraceElement[0]);
        record.setThrown(bare);
        assertThat(entry(record)).isEqualTo("2026-12-07 01:02:03 SEVERE Save failed\njava.lang.IllegalStateException");
    }

    @Test
    void anEntryOverItsLimitIsCutAfterTheLastLineBreakThatLeavesRoomForTheDots() {
        String head = "2026-12-07 01:02:03 INFO ";
        String whole = "x".repeat(RecentLog.MAX_ENTRY - head.length());
        assertThat(entry(record(Level.INFO, whole))).isEqualTo(head + whole);

        String lines = "x x\n".repeat(1000) + "y\ty z".repeat(30);
        assertThat(entry(record(Level.INFO, lines))).isEqualTo(head + "x x\n".repeat(1000) + "...");

        String breakAtTheEdge = "x".repeat(RecentLog.MAX_ENTRY - 3 - head.length() - 1) + "\n" + "y".repeat(10);
        assertThat(entry(record(Level.INFO, breakAtTheEdge)))
            .isEqualTo(head + "x".repeat(RecentLog.MAX_ENTRY - 3 - head.length() - 1) + "\n...")
            .hasSize(RecentLog.MAX_ENTRY);

        assertThat(entry(record(Level.INFO, "a\n" + "x".repeat(5000)))).isEqualTo(head + "a\n...");
        assertThat(entry(record(Level.INFO, "a\r\n" + "x".repeat(5000)))).isEqualTo(head + "a\r\n...");

        String emoji = "x\n".repeat(2000) + "\uD83D\uDE00".repeat(100);
        assertThat(entry(record(Level.INFO, emoji))).isEqualTo(head + "x\n".repeat(2000) + "...");

        RuntimeException thrown = new RuntimeException("y".repeat(RecentLog.MAX_ENTRY));
        thrown.setStackTrace(frames(8));
        LogRecord withThrown = record(Level.INFO, "x".repeat(4000));
        withThrown.setThrown(thrown);
        assertThat(entry(withThrown)).isEqualTo(head + "x".repeat(4000) + "\n...");
    }

    @Test
    void anEntryWhoseFirstLineIsOverItsLimitKeepsItsDateTimeAndLevel() {
        String head = "2026-12-07 01:02:03 INFO ";

        assertThat(entry(record(Level.INFO, "x".repeat(RecentLog.MAX_ENTRY)))).isEqualTo(head + "...");
        assertThat(entry(record(Level.INFO, "x ".repeat(2100) + "\ny"))).isEqualTo(head + "...");
    }

    @Test
    void anEntryCutInsideAUriKeepsNoPartOfIt() {
        String head = "2026-12-07 01:02:03 WARNING ";
        String uri = "redis://default:hunter2@cache:6379";
        int before = RecentLog.MAX_ENTRY - 3 - head.length() - 1 - "redis://default:hun".length();
        String message = "Connecting\n" + "x".repeat(before - "Connecting\n".length()) + " " + uri + " refused";

        String entry = entry(record(Level.WARNING, message));

        assertThat(entry).isEqualTo(head + "Connecting\n...");
    }

    @Test
    void anEntryCutInsideAQuotedPasswordKeepsNoPartOfIt() {
        String head = "2026-12-07 01:02:03 WARNING ";
        String message = "x".repeat(4043) + " password=\"correct horse battery staple\"";

        assertThat(entry(record(Level.WARNING, message))).isEqualTo(head + "...");
        assertThat(entry(record(Level.WARNING, "Login failed\n" + message))).isEqualTo(head + "Login failed\n...");
    }

    @Test
    void aLoopOfCausesEndsAtTheLimit() {
        IllegalStateException first = new IllegalStateException("first");
        IllegalStateException second = new IllegalStateException("second", first);
        first.initCause(second);
        first.setStackTrace(frames(1));
        second.setStackTrace(frames(1));
        LogRecord record = record(Level.SEVERE, "Loop");
        record.setThrown(first);

        String entry = entry(record);

        assertThat(entry).hasSizeBetween(RecentLog.MAX_ENTRY - 64, RecentLog.MAX_ENTRY).endsWith("...")
            .contains("Caused by: java.lang.IllegalStateException: second\nat so.alaz.shop.Shop.run(Shop.java:1)\n"
                + "Caused by: java.lang.IllegalStateException: first");
    }

    @Test
    void aRecordThatCannotBeFormattedBecomesAnEntryThatSaysSo() {
        RecentLog log = RecentLog.attach(plugin);
        Object failing = new Object() {
            @Override
            public String toString() {
                throw new IllegalStateException("no text");
            }
        };
        Object breaking = new Object() {
            @Override
            public String toString() {
                throw new AssertionError("no text");
            }
        };
        RuntimeException thrown = new RuntimeException() {
            @Override
            public String getLocalizedMessage() {
                throw new UnsupportedOperationException("no message");
            }
        };
        LogRecord unreadable = new LogRecord(Level.INFO, "head") {
            @Override
            public Instant getInstant() {
                throw new IllegalStateException("no time");
            }
        };

        assertThatCode(() -> {
            logger.log(Level.WARNING, "Value {0}", failing);
            logger.log(Level.WARNING, "Value {0}", breaking);
            logger.log(Level.SEVERE, "Failed", thrown);
            logger.log(unreadable);
        }).doesNotThrowAnyException();

        assertThat(log.entries()).hasSize(4);
        assertThat(log.entries().get(0)).matches(STAMP + "WARNING Value \\{0}");
        assertThat(log.entries().get(1)).matches(STAMP + "WARNING could not be formatted: java.lang.AssertionError");
        assertThat(log.entries().get(2))
            .matches(STAMP + "SEVERE could not be formatted: java.lang.UnsupportedOperationException");
        assertThat(log.entries().get(3)).isEqualTo("could not be formatted: java.lang.IllegalStateException");
    }

    @Test
    void onlyTheNewestEntriesUpToTheCapacityAreKeptTheOldestFirst() {
        RecentLog log = RecentLog.attach(plugin, 3);

        for (int i = 1; i <= 5; i++) {
            logger.info("line " + i);
        }

        assertThat(log.entries()).hasSize(3);
        assertThat(log.entries()).extracting(entry -> entry.substring(20))
            .containsExactly("INFO line 3", "INFO line 4", "INFO line 5");
    }

    @Test
    void theDefaultCapacityKeepsTwoHundredEntries() {
        RecentLog log = RecentLog.attach(plugin);

        for (int i = 1; i <= RecentLog.DEFAULT_CAPACITY + 1; i++) {
            logger.info("line " + i);
        }

        assertThat(log.entries()).hasSize(RecentLog.DEFAULT_CAPACITY);
        assertThat(log.entries().getFirst()).endsWith(" INFO line 2");
        assertThat(log.entries().getLast()).endsWith(" INFO line 201");
    }

    @Test
    void aCapacityOutsideItsRangeIsRefusedBeforeTheLoggerIsRead() {
        assertThatIllegalArgumentException().isThrownBy(() -> RecentLog.attach(plugin, 0))
            .withMessage("capacity must be from 1 to 1000: 0");
        assertThatIllegalArgumentException().isThrownBy(() -> RecentLog.attach(plugin, 1001))
            .withMessage("capacity must be from 1 to 1000: 1001");
        assertThatNullPointerException().isThrownBy(() -> RecentLog.attach(null)).withMessage("plugin");
        verify(plugin, never()).getLogger();
        assertThat(logger.getHandlers()).isEmpty();

        assertThat(RecentLog.attach(plugin, 1)).isNotNull();
        assertThat(RecentLog.attach(plugin, RecentLog.MAX_CAPACITY)).isNotNull();
        assertThat(logger.getHandlers()).hasSize(2);
    }

    @Test
    void theEntriesAreASnapshot() {
        RecentLog log = RecentLog.attach(plugin);
        logger.info("first");

        List<String> entries = log.entries();
        logger.info("second");

        assertThat(entries).hasSize(1);
        assertThat(log.entries()).hasSize(2);
        assertThatThrownBy(() -> entries.add("x")).isInstanceOf(UnsupportedOperationException.class);
    }

    @Test
    void closeRemovesTheHandlerAndKeepsTheEntriesReadable() {
        Handler other = mock(Handler.class);
        logger.addHandler(other);
        RecentLog log = RecentLog.attach(plugin);
        Handler handler = logger.getHandlers()[1];
        logger.info("kept");

        log.close();
        logger.info("after close");
        handler.publish(record(Level.INFO, "late"));
        log.close();

        assertThat(logger.getHandlers()).containsExactly(other);
        assertThat(log.entries()).singleElement().asString().endsWith(" INFO kept");
    }

    @Test
    void theHandlerIgnoresANullRecordAndItsFlushAndCloseDoNothing() {
        RecentLog log = RecentLog.attach(plugin);
        Handler handler = logger.getHandlers()[0];

        handler.publish(null);
        handler.flush();
        handler.close();
        logger.info("still kept");

        assertThat(log.entries()).singleElement().asString().endsWith(" INFO still kept");
    }

    @Test
    void recordsPublishedFromManyThreadsAtOnceAreEachKeptInTheirThreadsOrder() throws Exception {
        RecentLog log = RecentLog.attach(plugin, RecentLog.MAX_CAPACITY);
        int threads = 8;
        int each = 400;

        RaceRunner.race(threads, thread -> {
            for (int i = 0; i < each; i++) {
                logger.info("thread " + thread + " line " + i);
            }
            return null;
        });

        List<String> entries = log.entries();
        assertThat(entries).hasSize(RecentLog.MAX_CAPACITY);
        Pattern shape = Pattern.compile(STAMP + "INFO thread (\\d) line (\\d+)");
        List<Integer> last = new ArrayList<>(List.of(-1, -1, -1, -1, -1, -1, -1, -1));
        for (String entry : entries) {
            Matcher matcher = shape.matcher(entry);
            assertThat(matcher.matches()).as(entry).isTrue();
            int thread = Integer.parseInt(matcher.group(1));
            int line = Integer.parseInt(matcher.group(2));
            assertThat(line).isGreaterThan(last.get(thread));
            last.set(thread, line);
        }
        assertThat(last).contains(each - 1);
    }
}
