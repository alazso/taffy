package so.alaz.taffy.config;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import so.alaz.taffy.test.CapturedLog;

import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.stream.Stream;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.junit.jupiter.api.Assumptions.assumeTrue;

final class YamlFolderBackupsTest {

    private static final String KEY = "crate-version";

    private static final YamlFolder.Parser<String> REWARD = (id, file, yaml) -> {
        String reward = yaml.getString("reward");
        if (reward == null) {
            throw new ConfigLoadException("reward is missing");
        }
        return file + "=" + reward;
    };

    private static final ConfigUpgrade TO_V2 = ConfigUpgrade.none().from(1, keys -> keys.move("prize", "reward"));

    private static final String OLD = "crate-version: 1\nprize: DIAMOND\n";

    @TempDir
    private Path root;

    private final CapturedLog log = new CapturedLog();

    private Path folder() throws IOException {
        return Files.createDirectories(root.resolve("crates"));
    }

    private Path backups() {
        return root.resolve("backups").resolve("crates");
    }

    private Path write(String name, String text) throws IOException {
        Path file = folder().resolve(name);
        Files.createDirectories(file.getParent());
        return Files.writeString(file, text);
    }

    private YamlFolder versioned(boolean recursive) throws IOException {
        return new YamlFolder(folder(), log.logger, KEY, 2, TO_V2, recursive);
    }

    /** The start of the name {@link AtomicWriter#replace} gives a copy of {@code file}. */
    private static String prefix(Path file) {
        Path named = file.toAbsolutePath().normalize();
        return named.getFileName() + "." + AtomicWriter.revision(named.toString().getBytes(StandardCharsets.UTF_8))
            .substring(0, 12) + ".";
    }

    @Test
    void theCopyOfAnUpgradeGoesToTheBackupsFolderAndNoneIsWrittenBesideTheFile() throws Exception {
        Path file = write("gold.yml", OLD);

        YamlFolder.Loaded<String> loaded = versioned(false).backups(backups(), 5).load(REWARD);

        assertThat(loaded.entries()).containsExactly(Map.entry("gold", "gold.yml=DIAMOND"));
        assertThat(Files.readString(file)).isEqualTo("crate-version: 2\nreward: DIAMOND\n");
        assertThat(names(folder())).containsExactly("gold.yml");
        List<String> copies = names(backups());
        assertThat(copies).singleElement().asString()
            .startsWith(prefix(file)).matches(".*\\.\\d{8}-\\d{6}-\\d{3}\\.bak");
        assertThat(Files.readString(backups().resolve(copies.getFirst()))).isEqualTo(OLD);
        assertThat(log.lines()).containsExactly("INFO Upgraded gold.yml from version 1 to 2; the previous file is"
            + " kept as " + copies.getFirst() + " in backups/crates.");
    }

    @Test
    void aBackupsFolderOutsideTheParentOfTheFolderIsNamedByItsFullPath() throws Exception {
        Path outside = Files.createDirectories(root.resolve("data")).resolve("crates");
        Files.move(Files.createDirectories(root.resolve("crates")), outside);
        Files.writeString(outside.resolve("gold.yml"), OLD);
        Path elsewhere = root.resolve("copies");

        new YamlFolder(outside, log.logger, KEY, 2, TO_V2, false).backups(elsewhere, 5).load(REWARD);

        assertThat(log.lines()).singleElement().asString()
            .endsWith(" in " + elsewhere.toAbsolutePath().normalize() + ".");
    }

    @Test
    void theNewestCopiesUpToKeepAreKept() throws Exception {
        Path file = write("gold.yml", OLD);
        Files.createDirectories(backups());
        for (String stamp : List.of("20200101-000000-000", "20200102-000000-000", "20200103-000000-000")) {
            Files.writeString(backups().resolve(prefix(file) + stamp + ".bak"), "old " + stamp);
        }

        versioned(false).backups(backups(), 2).load(REWARD);

        List<String> copies = names(backups());
        assertThat(copies).hasSize(2).contains(prefix(file) + "20200103-000000-000.bak")
            .noneMatch(name -> name.contains("20200101") || name.contains("20200102"));
    }

    @Test
    void aFileInASubfolderHasItsCopiesInTheSameSubfolderOfTheBackupsFolder() throws Exception {
        Path file = write("rare/gold.yml", OLD);

        versioned(true).backups(backups(), 5).load(REWARD);

        List<String> copies = names(backups().resolve("rare"));
        assertThat(copies).singleElement().asString().startsWith(prefix(file));
        assertThat(log.lines()).containsExactly("INFO Upgraded rare/gold.yml from version 1 to 2; the previous file"
            + " is kept as " + copies.getFirst() + " in backups/crates/rare.");
    }

    @Test
    void aBackupsFolderInsideTheFolderIsNeverRead() throws Exception {
        write("gold.yml", OLD);
        Path inside = folder().resolve("saved");
        write("saved/stray.yml", "crate-version: 2\nreward: STRAY\n");

        YamlFolder reader = versioned(true).backups(inside, 5);
        reader.load(REWARD);
        YamlFolder.Loaded<String> again = reader.load(REWARD);

        assertThat(again.entries()).containsOnlyKeys("gold");
        assertThat(again.errors()).isEmpty();
        assertThat(names(inside)).hasSize(2).contains("stray.yml");
        assertThat(reader.loadOne("saved/stray", REWARD)).isNull();
        assertThat(reader.loadOne("gold", REWARD)).isNotNull();
        if (Files.exists(folder().resolve("SAVED").resolve("stray.yml"))) {
            assertThat(reader.loadOne("SAVED/stray", REWARD)).isNull();
        }
        if (System.getProperty("os.name").toLowerCase(Locale.ROOT).startsWith("windows")) {
            assertThat(reader.loadOne("saved./stray", REWARD)).isNull();
        }
    }

    @Test
    void aFileInASubfolderLoadedByItselfGetsItsShippedCopyAndItsCopiesByItsPath() throws Exception {
        Path file = write("rare/gold.yml", OLD);
        List<String> asked = new ArrayList<>();
        String shipped = "crate-version: 2\nreward: STONE\nchance: 0.5\n";

        YamlFolder.Loaded<String> one = versioned(true).backups(backups(), 5).shipped(id -> {
            asked.add(id);
            return new ByteArrayInputStream(shipped.getBytes(StandardCharsets.UTF_8));
        }).loadOne("rare/gold", REWARD);

        assertThat(one.entries()).containsOnlyKeys("rare/gold");
        assertThat(asked).containsExactly("rare/gold");
        List<String> copies = names(backups().resolve("rare"));
        assertThat(copies).singleElement().asString().startsWith(prefix(file));
        assertThat(log.lines()).containsExactly("INFO Upgraded rare/gold.yml from version 1 to 2 and added chance;"
            + " the previous file is kept as " + copies.getFirst() + " in backups/crates/rare.");
    }

    @Test
    void aLaterCallReplacesTheCountOfCopies() throws Exception {
        Path file = write("gold.yml", OLD);
        Files.createDirectories(backups());
        for (String stamp : List.of("20200101-000000-000", "20200102-000000-000")) {
            Files.writeString(backups().resolve(prefix(file) + stamp + ".bak"), "old " + stamp);
        }

        versioned(false).backups(backups(), 5).backups(backups(), 1).load(REWARD);

        assertThat(names(backups())).hasSize(1).doesNotContain(prefix(file) + "20200101-000000-000.bak",
            prefix(file) + "20200102-000000-000.bak");
    }

    @Test
    void loadAndLoadOneTakeTheCopiesOfAFileUnderOnePathIdWhenTheFolderIsSpelledInAnotherCase() throws Exception {
        write("gold.yml", OLD);
        Path spelled = root.resolve("CRATES");
        assumeTrue(Files.exists(spelled.resolve("GOLD.yml")), "the file system tells letter case apart");
        Path given = spelled.resolve("gold.yml");

        new YamlFolder(spelled, log.logger, KEY, 2, TO_V2, false).backups(backups(), 5).load(REWARD);
        Files.writeString(given, OLD.replace("DIAMOND", "IRON"));
        new YamlFolder(spelled, log.logger, KEY, 2, TO_V2, false).backups(backups(), 5).loadOne("GOLD", REWARD);

        assertThat(names(backups())).hasSize(2).allMatch(name -> name.startsWith(prefix(given)));
    }

    @Test
    void aBackupsFolderWhoseParentCannotBeMadeIsNamedInTheWarning() throws Exception {
        Path file = write("gold.yml", OLD);
        Files.writeString(root.resolve("blocker"), "not a folder");

        versioned(false).backups(root.resolve("blocker").resolve("crates"), 5).load(REWARD);

        assertThat(Files.readString(file)).isEqualTo(OLD);
        assertThat(log.lines()).singleElement().asString()
            .startsWith("WARNING Could not save the upgraded gold.yml: cannot copy it to blocker/crates: ");
    }

    @Test
    void aCopyThatCannotBeWrittenLeavesTheFileAndNamesTheBackupsFolder() throws Exception {
        Path file = write("gold.yml", OLD);
        Files.createDirectories(backups().getParent());
        Files.writeString(backups(), "not a folder");

        YamlFolder.Loaded<String> loaded = versioned(false).backups(backups(), 5).load(REWARD);

        assertThat(loaded.entries()).containsExactly(Map.entry("gold", "gold.yml=DIAMOND"));
        assertThat(Files.readString(file)).isEqualTo(OLD);
        assertThat(names(folder())).containsExactly("gold.yml");
        assertThat(log.lines()).singleElement().asString()
            .startsWith("WARNING Could not save the upgraded gold.yml: cannot copy it to backups/crates: ")
            .endsWith(". The upgraded entry is used and the save is tried again the next time the file is loaded.");
    }

    @Test
    void aFileThatCannotBeWrittenIsNamedAndTheCopyTakenForItIsRemoved() throws Exception {
        Path file = write("gold.yml", OLD);
        Path blocked = Files.createDirectory(folder().resolve("gold.yml.tmp"));
        Files.writeString(blocked.resolve("keep"), "x");

        YamlFolder.Loaded<String> loaded = versioned(false).backups(backups(), 5).load(REWARD);

        assertThat(loaded.entries()).containsExactly(Map.entry("gold", "gold.yml=DIAMOND"));
        assertThat(Files.readString(file)).isEqualTo(OLD);
        assertThat(names(backups())).isEmpty();
        assertThat(log.lines()).singleElement().asString()
            .startsWith("WARNING Could not save the upgraded gold.yml: cannot write it: ");
    }

    @Test
    void aCopyWhoseWriteFailsNamesTheBackupsFolderAndLeavesTheFile() throws Exception {
        Path file = write("gold.yml", OLD);
        Files.createDirectories(backups());
        Path newest = Files.writeString(backups().resolve(prefix(file) + "20991231-000000-000.bak"), "other");
        Path blocked = Files.createDirectory(backups().resolve(prefix(file) + "20991231-000000-000-1.bak.tmp"));
        Files.writeString(blocked.resolve("keep"), "x");

        YamlFolder.Loaded<String> loaded = versioned(false).backups(backups(), 5).load(REWARD);

        assertThat(loaded.entries()).containsExactly(Map.entry("gold", "gold.yml=DIAMOND"));
        assertThat(Files.readString(file)).isEqualTo(OLD);
        assertThat(names(backups())).containsExactlyInAnyOrder(newest.getFileName().toString(),
            blocked.getFileName().toString());
        assertThat(log.lines()).singleElement().asString()
            .startsWith("WARNING Could not save the upgraded gold.yml: cannot copy it to backups/crates: ");
    }

    @Test
    void aFileThatChangedWhileItWasReadIsNotReplacedAndNoCopyIsTaken() throws Exception {
        Path file = write("gold.yml", OLD);
        String edited = OLD.replace("DIAMOND", "EMERALD");
        ConfigUpgrade upgrades = ConfigUpgrade.none().from(1, keys -> {
            keys.move("prize", "reward");
            try {
                Files.writeString(file, edited);
            } catch (IOException failure) {
                throw new UncheckedIOException(failure);
            }
        });

        new YamlFolder(folder(), log.logger, KEY, 2, upgrades, false).backups(backups(), 5).load(REWARD);

        assertThat(Files.readString(file)).isEqualTo(edited);
        assertThat(Files.exists(backups())).isFalse();
        assertThat(log.lines()).containsExactly("WARNING Could not save the upgraded gold.yml: the file changed"
            + " while it was read. The upgraded entry is used and the save is tried again the next time the file is"
            + " loaded.");
    }

    @Test
    void backupsAndShippedCopiesComposeInEitherOrderAndALaterCallReplacesTheFolder() throws Exception {
        write("gold.yml", OLD);
        write("iron.yml", OLD.replace("DIAMOND", "IRON"));
        String shipped = "crate-version: 2\nreward: STONE\nchance: 0.5\n";
        YamlFolder first = versioned(false).backups(root.resolve("unused"), 5).backups(backups(), 5)
            .shipped(id -> new ByteArrayInputStream(shipped.getBytes(StandardCharsets.UTF_8)));

        first.loadOne("gold", REWARD);
        versioned(false).shipped(id -> new ByteArrayInputStream(shipped.getBytes(StandardCharsets.UTF_8)))
            .backups(backups(), 5).loadOne("iron", REWARD);

        assertThat(Files.exists(root.resolve("unused"))).isFalse();
        assertThat(names(backups())).hasSize(2);
        assertThat(Files.readString(folder().resolve("gold.yml"))).contains("chance: 0.5");
        assertThat(Files.readString(folder().resolve("iron.yml"))).contains("chance: 0.5");
    }

    @Test
    void backupsNeedAReaderOfFilesWithAVersionAndAKeepFromOneTo1000() throws Exception {
        assertThatThrownBy(() -> new YamlFolder(folder()).backups(backups(), 5))
            .isInstanceOf(IllegalStateException.class)
            .hasMessage("backups need a reader of files with a version");
        assertThatThrownBy(() -> versioned(false).backups(backups(), 0))
            .isInstanceOf(IllegalArgumentException.class)
            .hasMessage("keep is 0; expected 1 to 1000");
        assertThatThrownBy(() -> versioned(false).backups(backups(), 1001))
            .isInstanceOf(IllegalArgumentException.class)
            .hasMessage("keep is 1001; expected 1 to 1000");
        assertThatThrownBy(() -> versioned(false).backups(null, 5)).isInstanceOf(NullPointerException.class);
        assertThat(versioned(false).backups(backups(), 1000)).isNotNull();
        assertThat(Files.exists(backups())).isFalse();
    }

    @Test
    void loadOneInAnotherLetterCaseKeepsTheNameOfTheFileOnTheDisk() throws Exception {
        Path file = write("gold.yml", OLD);
        assumeTrue(Files.exists(folder().resolve("GOLD.yml")), "the file system tells letter case apart");
        List<String> asked = new ArrayList<>();
        String shipped = "crate-version: 2\nreward: STONE\nchance: 0.5\n";

        YamlFolder.Loaded<String> one = versioned(false).backups(backups(), 5).shipped(id -> {
            asked.add(id);
            return new ByteArrayInputStream(shipped.getBytes(StandardCharsets.UTF_8));
        }).loadOne("GOLD", REWARD);

        assertThat(one.entries()).containsOnlyKeys("GOLD");
        assertThat(names(folder())).containsExactly("gold.yml");
        assertThat(Files.readString(file)).contains("chance: 0.5");
        assertThat(asked).containsExactly("gold");
        assertThat(names(backups())).singleElement().asString().startsWith(prefix(file));
    }

    @Test
    void aRecursiveReaderDoesNotEnterAWindowsJunction() throws Exception {
        assumeTrue(System.getProperty("os.name").toLowerCase(Locale.ROOT).startsWith("windows"), "Windows only");
        Path elsewhere = Files.createDirectories(root.resolve("elsewhere"));
        Files.writeString(elsewhere.resolve("far.yml"), "crate-version: 2\nreward: FAR\n");
        write("gold.yml", "crate-version: 2\nreward: GOLD\n");
        Path junction = folder().resolve("linked");
        Process mklink = new ProcessBuilder("cmd", "/c", "mklink", "/J", junction.toString(), elsewhere.toString())
            .redirectErrorStream(true).start();
        mklink.getInputStream().readAllBytes();
        assumeTrue(mklink.waitFor() == 0 && Files.exists(junction), "a junction could be made");

        YamlFolder.Loaded<String> loaded = versioned(true).load(REWARD);

        assertThat(loaded.entries()).containsOnlyKeys("gold");
        assertThat(versioned(true).loadOne("linked/far", REWARD)).isNull();
    }

    private static List<String> names(Path directory) throws IOException {
        try (Stream<Path> files = Files.list(directory)) {
            return files.map(path -> path.getFileName().toString()).sorted().toList();
        }
    }
}
