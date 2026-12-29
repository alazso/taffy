package so.alaz.taffy.config;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import so.alaz.taffy.test.CapturedLog;

import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.function.Function;
import java.util.logging.Level;
import java.util.stream.Stream;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

final class YamlFolderShippedTest {

    private static final String KEY = "crate-version";

    private static final YamlFolder.Parser<String> REWARD = (id, file, yaml) -> {
        String reward = yaml.getString("reward");
        if (reward == null) {
            throw new ConfigLoadException("reward is missing");
        }
        return file + "=" + reward + "," + yaml.getDouble("chance", -1);
    };

    private static final ConfigUpgrade TO_V2 = ConfigUpgrade.none().from(1, keys -> keys.move("prize", "reward"));

    private static final String OLD = """
        # A crate.
        crate-version: 1
        # What it gives.
        prize: DIAMOND
        """;

    private static final String SHIPPED = """
        # A crate.
        crate-version: 2
        # What it gives.
        reward: STONE
        # How often it opens.
        chance: 0.5
        sound:
          key: minecraft:block.chest.open
        """;

    @TempDir
    private Path root;

    private final CapturedLog log = new CapturedLog();

    private final List<String> asked = new ArrayList<>();

    private Path folder() throws IOException {
        return Files.createDirectories(root.resolve("crates"));
    }

    private Path write(String name, String text) throws IOException {
        Path file = folder().resolve(name);
        Files.createDirectories(file.getParent());
        return Files.writeString(file, text);
    }

    private YamlFolder versioned(boolean recursive) throws IOException {
        return new YamlFolder(folder(), log.logger, KEY, 2, TO_V2, recursive);
    }

    private Function<String, InputStream> giving(String text) {
        return id -> {
            asked.add(id);
            return text == null ? null : new ByteArrayInputStream(text.getBytes(StandardCharsets.UTF_8));
        };
    }

    @Test
    void anUpgradeAddsTheKeysTheFileLacksFromItsShippedCopyWithTheirComments() throws Exception {
        Path file = write("gold.yml", OLD);

        YamlFolder.Loaded<String> loaded = versioned(false).shipped(giving(SHIPPED)).load(REWARD);

        assertThat(loaded.errors()).isEmpty();
        assertThat(loaded.entries()).containsExactly(Map.entry("gold", "gold.yml=DIAMOND,0.5"));
        assertThat(Files.readString(file)).isEqualTo("""
            # A crate.
            crate-version: 2
            # What it gives.
            reward: DIAMOND
            # How often it opens.
            chance: 0.5
            sound:
              key: minecraft:block.chest.open
            """);
        assertThat(Files.readString(folder().resolve("gold.yml.v1.bak"))).isEqualTo(OLD);
        assertThat(asked).containsExactly("gold");
        assertThat(log.lines()).containsExactly("INFO Upgraded gold.yml from version 1 to 2 and added chance,"
            + " sound.key; the previous file is kept as gold.yml.v1.bak.");
    }

    @Test
    void aFileOfTheCurrentVersionIsNotFilledAndTheShippedCopyIsNotAsked() throws Exception {
        String current = "crate-version: 2\nreward: IRON\n";
        Path file = write("iron.yml", current);
        Path newer = write("star.yml", "crate-version: 3\nreward: STAR\n");

        YamlFolder.Loaded<String> loaded = versioned(false).shipped(giving(SHIPPED)).load(REWARD);

        assertThat(loaded.entries()).containsExactly(Map.entry("iron", "iron.yml=IRON,-1.0"));
        assertThat(Files.readString(file)).isEqualTo(current);
        assertThat(Files.readString(newer)).isEqualTo("crate-version: 3\nreward: STAR\n");
        assertThat(asked).isEmpty();
        assertThat(log.lines()).isEmpty();
    }

    @Test
    void anEntryWithNoShippedCopyIsUpgradedWithNoKeyAdded() throws Exception {
        Path file = write("gold.yml", OLD);

        YamlFolder.Loaded<String> loaded = versioned(false).shipped(giving(null)).load(REWARD);

        assertThat(loaded.entries()).containsExactly(Map.entry("gold", "gold.yml=DIAMOND,-1.0"));
        assertThat(Files.readString(file)).contains("crate-version: 2").doesNotContain("chance");
        assertThat(log.lines()).containsExactly("INFO Upgraded gold.yml from version 1 to 2; it has no shipped"
            + " copy, so no key was added; the previous file is kept as gold.yml.v1.bak.");
    }

    @Test
    void aShippedCopyThatAddsNothingGivesThePlainLine() throws Exception {
        write("gold.yml", OLD);

        versioned(false).shipped(giving("crate-version: 2\nreward: STONE\n")).load(REWARD);

        assertThat(log.lines()).containsExactly(
            "INFO Upgraded gold.yml from version 1 to 2; the previous file is kept as gold.yml.v1.bak.");
    }

    @Test
    void theFunctionGetsTheIdLoadGivesTheFileInASubfolder() throws Exception {
        write("rare/Gold.yml", OLD);
        write("zinc.yml", OLD);

        versioned(true).shipped(giving(SHIPPED)).load(REWARD);

        assertThat(asked).containsExactly("rare/Gold", "zinc");
    }

    @Test
    void theShippedCopyIsAskedOnlyAfterTheStepsRanAndNotWhenAStepFails() throws Exception {
        write("gold.yml", OLD);
        List<String> order = new ArrayList<>();
        ConfigUpgrade steps = ConfigUpgrade.none().from(1, keys -> {
            order.add("step");
            keys.move("prize", "reward");
        });
        Function<String, InputStream> shipped = id -> {
            order.add("shipped");
            return new ByteArrayInputStream(SHIPPED.getBytes(StandardCharsets.UTF_8));
        };

        new YamlFolder(folder(), log.logger, KEY, 2, steps, false).shipped(shipped).load(REWARD);
        write("iron.yml", OLD);
        ConfigUpgrade failing = ConfigUpgrade.none().from(1, keys -> {
            throw new IllegalStateException("broken");
        });
        new YamlFolder(folder(), log.logger, KEY, 2, failing, false).shipped(shipped).load(REWARD);

        assertThat(order).containsExactly("step", "shipped");
    }

    @Test
    void aShippedCopyThatCannotBeUsedLeavesTheFileAndTheEntryStillLoads() throws Exception {
        IllegalStateException closed = new IllegalStateException("zip file closed");
        Function<String, InputStream> failing = id -> new InputStream() {
            @Override
            public int read() throws IOException {
                throw new IOException("the jar is gone");
            }
        };
        byte[] text = SHIPPED.getBytes(StandardCharsets.UTF_8);
        Function<String, InputStream> closing = id -> new ByteArrayInputStream(text) {
            @Override
            public void close() {
                throw new IllegalStateException("closing");
            }
        };
        byte[] latin = "crate-version: 2\nreward: caf\u00e9\n".getBytes(StandardCharsets.ISO_8859_1);
        Function<String, InputStream> endless = id -> new InputStream() {
            @Override
            public int read() {
                return 'a';
            }

            @Override
            public int read(byte[] bytes, int offset, int length) {
                Arrays.fill(bytes, offset, offset + length, (byte) 'a');
                return length;
            }
        };
        List<Map.Entry<String, Function<String, InputStream>>> broken = List.of(
            Map.entry("cannot be read: IllegalStateException zip file closed", id -> {
                throw closed;
            }),
            Map.entry("cannot be read: IOException the jar is gone", failing),
            Map.entry("cannot be read: IllegalStateException closing", closing),
            Map.entry("is not saved as UTF-8: the first byte that is not UTF-8 is on line 2",
                id -> new ByteArrayInputStream(latin)),
            Map.entry("has crate-version 1, not the current version 2",
                giving("crate-version: 1\nprize: STONE\n")),
            Map.entry("has no crate-version", giving("reward: STONE\n")),
            Map.entry("has no crate-version", giving("crate-version: soon\n")),
            Map.entry("is larger than 16 MiB", endless));
        for (Map.Entry<String, Function<String, InputStream>> shipped : broken) {
            Path file = write("gold.yml", OLD);
            log.records.clear();

            YamlFolder.Loaded<String> loaded = versioned(false).shipped(shipped.getValue()).load(REWARD);

            assertThat(loaded.errors()).isEmpty();
            assertThat(loaded.entries()).containsExactly(Map.entry("gold", "gold.yml=DIAMOND,-1.0"));
            assertThat(Files.readString(file)).isEqualTo(OLD);
            assertThat(names(folder())).containsExactly("gold.yml");
            assertThat(log.lines()).containsExactly("WARNING Could not save the upgraded gold.yml: the shipped"
                + " copy of gold.yml " + shipped.getKey() + ". The upgraded entry is used and the save is tried"
                + " again the next time the file is loaded.");
        }
        Files.writeString(folder().resolve("gold.yml"), OLD);
        log.records.clear();
        versioned(false).shipped(id -> {
            throw closed;
        }).load(REWARD);
        assertThat(log.records).singleElement().satisfies(record -> {
            assertThat(record.getLevel()).isEqualTo(Level.WARNING);
            assertThat(record.getThrown()).isSameAs(closed);
        });
    }

    @Test
    void aShippedCopyThatIsNotValidYamlNamesItself() throws Exception {
        Path file = write("gold.yml", OLD);

        versioned(false).shipped(giving("crate-version: 2\nreward: [STONE\n")).load(REWARD);

        assertThat(Files.readString(file)).isEqualTo(OLD);
        assertThat(log.lines()).singleElement().asString()
            .startsWith("WARNING Could not save the upgraded gold.yml: the shipped copy of gold.yml is not valid"
                + " YAML: ");
    }

    @Test
    void theNextLoadSavesOnceTheShippedCopyCanBeRead() throws Exception {
        Path file = write("gold.yml", OLD);
        versioned(false).shipped(giving("crate-version: 1\n")).load(REWARD);

        versioned(false).shipped(giving(SHIPPED)).load(REWARD);

        assertThat(Files.readString(file)).contains("crate-version: 2", "chance: 0.5");
    }

    @Test
    void anOwnerKeyedSectionKeepsTheEntriesTheOwnerHasAndGetsTheirMissingKeys() throws Exception {
        Path file = write("gold.yml", """
            crate-version: 1
            prize: DIAMOND
            rewards:
              mine:
                item: DIRT
              common:
                item: COAL
            """);
        String shipped = """
            crate-version: 2
            reward: STONE
            rewards:
              common:
                item: STONE
                weight: 5
              rare:
                item: GOLD
            """;
        Map<String, Set<String>> owned = new HashMap<>(Map.of("rewards", new HashSet<>()));
        YamlFolder reader = versioned(false).shipped(giving(shipped), owned);
        owned.get("rewards").add("rare");

        reader.load(REWARD);

        String saved = Files.readString(file);
        assertThat(saved).contains("mine:", "weight: 5", "item: COAL").doesNotContain("rare", "GOLD");
        assertThat(log.lines()).containsExactly("INFO Upgraded gold.yml from version 1 to 2 and added"
            + " rewards.common.weight; the previous file is kept as gold.yml.v1.bak.");
    }

    @Test
    void aShippedKeyIsNotAddedBeneathAKeyThatHoldsAValue() throws Exception {
        Path file = write("gold.yml", OLD + "sound: loud\n");

        versioned(false).shipped(giving(SHIPPED)).load(REWARD);

        assertThat(Files.readString(file)).contains("sound: loud", "chance: 0.5").doesNotContain("block.chest");
    }

    @Test
    void aFileWithoutTheVersionKeyGetsTheKeyWithTheShippedComments() throws Exception {
        Path file = write("gold.yml", "reward: DIAMOND\n");
        String shipped = "# The layout of this file.\ncrate-version: 1\nreward: STONE\nchance: 0.5\n";

        new YamlFolder(folder(), log.logger, KEY, 1, ConfigUpgrade.none(), false).shipped(giving(shipped))
            .load(REWARD);

        assertThat(Files.readString(file))
            .isEqualTo("reward: DIAMOND\n# The layout of this file.\ncrate-version: 1\nchance: 0.5\n");
        assertThat(log.lines()).containsExactly("INFO Upgraded gold.yml from version 0 to 1 and added chance; the"
            + " previous file is kept as gold.yml.v0.bak.");
    }

    @Test
    void aLaterCallReplacesTheShippedCopiesAndTheCopiesKeepTheOtherSettings() throws Exception {
        write("gold.yml", OLD);
        Files.write(folder().resolve("zinc.yml"),
            "# caf\u00e9\ncrate-version: 2\nreward: ZINC\n".getBytes(StandardCharsets.ISO_8859_1));
        List<String> warnings = new ArrayList<>();

        YamlFolder.Loaded<String> first =
            versioned(false).lenient(warnings::add).shipped(giving(null)).shipped(giving(SHIPPED)).load(REWARD);

        assertThat(first.entries()).containsKeys("gold", "zinc");
        assertThat(warnings).hasSize(1);
        assertThat(asked).containsExactly("gold");
        assertThat(Files.readString(folder().resolve("gold.yml"))).contains("chance: 0.5");
        Files.delete(folder().resolve("zinc.yml"));
        Files.write(folder().resolve("iron.yml"),
            "# caf\u00e9\ncrate-version: 1\nprize: IRON\n".getBytes(StandardCharsets.ISO_8859_1));
        assertThat(versioned(false).shipped(giving(SHIPPED)).lenient(warnings::add).load(REWARD).entries())
            .containsEntry("iron", "iron.yml=IRON,0.5");
        assertThat(asked).containsExactly("gold", "iron");
        assertThat(warnings).hasSize(2);
    }

    @Test
    void aLaterCallReplacesTheOwnerKeyedSectionsAnEarlierOneNamed() throws Exception {
        Path file = write("gold.yml", "crate-version: 1\nprize: DIAMOND\nrewards:\n  mine:\n    item: DIRT\n");
        String shipped = "crate-version: 2\nreward: STONE\nrewards:\n  rare:\n    item: GOLD\n";

        versioned(false).shipped(giving(shipped), Map.of("rewards", Set.of())).shipped(giving(shipped))
            .load(REWARD);

        assertThat(Files.readString(file)).contains("mine:", "rare:", "item: GOLD");
    }

    @Test
    void theParserGetsTheCurrentVersionWhenTheShippedCopyCannotBeUsed() throws Exception {
        Path file = write("gold.yml", OLD);
        List<Integer> versions = new ArrayList<>();

        versioned(false).shipped(giving("crate-version: 1\n")).load((id, name, yaml) -> {
            versions.add(yaml.getInt(KEY));
            return name;
        });

        assertThat(versions).containsExactly(2);
        assertThat(Files.readString(file)).isEqualTo(OLD);
    }

    @Test
    void shippedCopiesNeedAReaderOfFilesWithAVersionAndRefuseBadArguments() throws Exception {
        YamlFolder plain = new YamlFolder(folder());

        assertThatThrownBy(() -> plain.shipped(giving(SHIPPED)))
            .isInstanceOf(IllegalStateException.class)
            .hasMessage("shipped copies need a reader of files with a version");
        assertThatThrownBy(() -> versioned(false).shipped(null)).isInstanceOf(NullPointerException.class);
        assertThatThrownBy(() -> versioned(false).shipped(giving(SHIPPED), null))
            .isInstanceOf(NullPointerException.class);
        assertThatThrownBy(() -> versioned(false).shipped(giving(SHIPPED),
            Map.of("rewards", Set.of(), "rewards.rare", Set.of())))
            .isInstanceOf(IllegalArgumentException.class)
            .hasMessage("the owner-keyed section rewards.rare lies inside the owner-keyed section rewards");
    }

    private static List<String> names(Path directory) throws IOException {
        try (Stream<Path> files = Files.list(directory)) {
            return files.map(path -> path.getFileName().toString()).sorted().toList();
        }
    }
}
