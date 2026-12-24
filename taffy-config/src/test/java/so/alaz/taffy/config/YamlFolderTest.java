package so.alaz.taffy.config;

import org.assertj.core.api.InstanceOfAssertFactories;
import org.jetbrains.annotations.Nullable;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import so.alaz.taffy.test.FakeFolders;

import java.io.IOException;
import java.nio.charset.Charset;
import java.nio.charset.StandardCharsets;
import java.nio.file.DirectoryIteratorException;
import java.nio.file.DirectoryStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Iterator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.logging.Logger;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

final class YamlFolderTest {

    /** The title of the file; a file without one is not a usable entry. */
    private static final YamlFolder.Parser<String> TITLE = (id, file, yaml) -> {
        String title = yaml.getString("title");
        if (title == null) {
            throw new ConfigLoadException("title is missing");
        }
        return title;
    };

    @TempDir
    private Path root;

    private Path folder() throws IOException {
        return Files.createDirectories(root.resolve("menus"));
    }

    private Path write(String name, String text) throws IOException {
        return Files.writeString(folder().resolve(name), text);
    }

    @Test
    void anAbsentFolderGivesAnEmptyResult() throws Exception {
        YamlFolder.Loaded<String> loaded = new YamlFolder(root.resolve("menus")).load(TITLE);

        assertThat(loaded.entries()).isEmpty();
        assertThat(loaded.errors()).isEmpty();
        assertThat(root.resolve("menus")).doesNotExist();
    }

    @Test
    void aFileWhereTheFolderBelongsGivesAnEmptyResult() throws Exception {
        Path file = Files.writeString(root.resolve("menus"), "title: Shop\n");

        YamlFolder.Loaded<String> loaded = new YamlFolder(file).load(TITLE);

        assertThat(loaded.entries()).isEmpty();
        assertThat(loaded.errors()).isEmpty();
    }

    @Test
    void filesLoadInTheOrderOfTheirNames() throws Exception {
        write("shop.yml", "title: Shop\n");
        write("bank.yml", "title: Bank\n");
        write("arena.yml", "title: Arena\n");

        YamlFolder.Loaded<String> loaded = new YamlFolder(folder()).load(TITLE);

        assertThat(loaded.entries()).containsExactly(
            Map.entry("arena", "Arena"), Map.entry("bank", "Bank"), Map.entry("shop", "Shop"));
        assertThat(loaded.errors()).isEmpty();
    }

    @Test
    void theParserGetsTheIdTheFileNameAndTheParsedFile() throws Exception {
        write("Main-Menu.yml", "rows: 6\n");
        List<String> seen = new ArrayList<>();

        new YamlFolder(folder()).load((id, file, yaml) -> {
            seen.add(id + " " + file + " " + yaml.getInt("rows"));
            return id;
        });

        assertThat(seen).containsExactly("Main-Menu Main-Menu.yml 6");
    }

    @Test
    void aFileInASubfolderIsNotRead() throws Exception {
        write("shop.yml", "title: Shop\n");
        Path nested = Files.createDirectories(folder().resolve("old"));
        Files.writeString(nested.resolve("bank.yml"), "title: Bank\n");

        YamlFolder.Loaded<String> loaded = new YamlFolder(folder()).load(TITLE);

        assertThat(loaded.entries()).containsOnlyKeys("shop");
        assertThat(loaded.errors()).isEmpty();
    }

    @Test
    void anUpperCaseSuffixCountsAndTheIdKeepsItsLetterCase() throws Exception {
        write("Kit.YML", "title: Kit\n");

        YamlFolder.Loaded<String> loaded = new YamlFolder(folder()).load(TITLE);

        assertThat(loaded.entries()).containsExactly(Map.entry("Kit", "Kit"));
    }

    @Test
    void namesWithAnotherEndingAreIgnored() throws Exception {
        write("shop.yml.bak", "title: Backup\n");
        write("shop.yml.tmp", "title: Partial\n");
        write("bank.yaml.bak", "title: Bank\n");
        write("notes.txt", "not yaml: [\n");
        write("yml", "title: Bare\n");

        YamlFolder.Loaded<String> loaded = new YamlFolder(folder()).load(TITLE);

        assertThat(loaded.entries()).isEmpty();
        assertThat(loaded.errors()).isEmpty();
    }

    @Test
    void aFileWithTheLongSuffixIsReportedWithTheNameToGiveIt() throws Exception {
        write("bank.yaml", "title: Bank\n");
        write("Menu.YAML", "title: [\n");
        write("a.yml", "rows: 6\n");
        write("shop.yml", "title: Shop\n");
        write(".yaml", "title: Bare\n");
        write(".hidden.yaml", "title: Hidden\n");
        Files.createDirectories(folder().resolve("old.yaml"));
        YamlFolder folder = new YamlFolder(folder());

        YamlFolder.Loaded<String> loaded = folder.load(TITLE);

        assertThat(loaded.entries()).containsExactly(Map.entry("shop", "Shop"));
        assertThat(loaded.errors()).containsExactly(
            "Menu.YAML: rename it to Menu.yml to have it read",
            "a.yml: title is missing",
            "bank.yaml: rename it to bank.yml to have it read");
        assertThat(folder.loadOne("bank", TITLE)).isNull();
    }

    @Test
    void aNameThatStartsWithADotIsSkippedWithoutALine() throws Exception {
        Files.write(folder().resolve("._shop.yml"), new byte[] {0, 5, 22, 7, (byte) 0xFF, (byte) 0xFE});
        write(".hidden.yml", "title: Hidden\n");
        write("shop.yml", "title: Shop\n");
        YamlFolder folder = new YamlFolder(folder());

        YamlFolder.Loaded<String> loaded = folder.load(TITLE);

        assertThat(loaded.entries()).containsExactly(Map.entry("shop", "Shop"));
        assertThat(loaded.errors()).isEmpty();
        assertThat(folder.loadOne("._shop", TITLE)).isNull();
        assertThat(folder.loadOne(".hidden", TITLE)).isNull();
    }

    @Test
    void aNameThatIsOnlyTheSuffixIsIgnored() throws Exception {
        write(".yml", "title: Untitled\n");
        write(".YML", "title: Untitled\n");
        write("shop.yml", "title: Shop\n");
        YamlFolder folder = new YamlFolder(folder());

        YamlFolder.Loaded<String> loaded = folder.load(TITLE);

        assertThat(loaded.entries()).containsExactly(Map.entry("shop", "Shop"));
        assertThat(loaded.errors()).isEmpty();
        assertThat(folder.loadOne("", TITLE)).isNull();
    }

    @Test
    void aParserThatReturnsNullIsReportedAndTheOtherFilesLoad() throws Exception {
        write("bank.yml", "title: Bank\n");
        write("shop.yml", "title: Shop\n");

        YamlFolder.Loaded<String> loaded = new YamlFolder(folder())
            .load((id, file, yaml) -> id.equals("bank") ? null : id);

        assertThat(loaded.entries()).containsExactly(Map.entry("shop", "shop"));
        assertThat(loaded.errors()).containsExactly("bank.yml: NullPointerException the parser returned null");
    }

    @Test
    void malformedYamlIsReportedWithItsReasonAndTheOtherFilesLoad() throws Exception {
        write("arena.yml", "title: Arena\n");
        write("bank.yml", "title: [Bank\n");
        write("shop.yml", "title: Shop\n");

        YamlFolder.Loaded<String> loaded = new YamlFolder(folder()).load(TITLE);

        assertThat(loaded.entries()).containsOnlyKeys("arena", "shop");
        assertThat(loaded.errors()).singleElement(InstanceOfAssertFactories.STRING)
            .startsWith("bank.yml is not valid YAML: ")
            .hasSizeGreaterThan("bank.yml is not valid YAML: ".length());
    }

    @Test
    void aFileNotSavedAsUtf8IsReported() throws Exception {
        Files.write(folder().resolve("bank.yml"), "title: Café\n".getBytes(StandardCharsets.ISO_8859_1));
        write("shop.yml", "title: Shop\n");

        YamlFolder.Loaded<String> loaded = new YamlFolder(folder()).load(TITLE);

        assertThat(loaded.entries()).containsOnlyKeys("shop");
        assertThat(loaded.errors())
            .containsExactly("bank.yml is not saved as UTF-8: the first byte that is not UTF-8 is on line 1");
    }

    @Test
    void aLenientFolderLoadsAFileSavedInALegacyCodePageAndWarnsOncePerFile() throws Exception {
        Charset windows1252 = Charset.forName("windows-1252");
        Files.write(folder().resolve("bank.yml"),
            "rows: 3\n# caf\u00e9\ntitle: Caf\u00e9 \u20ac\n".getBytes(windows1252));
        Files.write(folder().resolve("cafe.yml"), "title: \"Caf\u00e9\n".getBytes(windows1252));
        write("shop.yml", "title: Shop\n");
        List<String> warnings = new ArrayList<>();
        YamlFolder strict = new YamlFolder(folder());

        YamlFolder.Loaded<String> loaded = strict.lenient(warnings::add).load(TITLE);

        assertThat(loaded.entries()).containsExactly(Map.entry("bank", "Caf\uFFFD \uFFFD"), Map.entry("shop", "Shop"));
        assertThat(loaded.errors()).singleElement(InstanceOfAssertFactories.STRING)
            .startsWith("cafe.yml is not valid YAML: ");
        assertThat(warnings).containsExactly(
            "bank.yml is not saved as UTF-8, so each byte that is not UTF-8 is read as the replacement character"
                + " U+FFFD; the first is on line 2. Save the file as UTF-8.",
            "cafe.yml is not saved as UTF-8, so each byte that is not UTF-8 is read as the replacement character"
                + " U+FFFD; the first is on line 1. Save the file as UTF-8.");
        assertThat(strict.load(TITLE).entries()).containsOnlyKeys("shop");
        assertThat(strict.lenient(warnings::add).loadOne("bank", TITLE).entries())
            .containsExactly(Map.entry("bank", "Caf\uFFFD \uFFFD"));
        assertThat(warnings).hasSize(3);
    }

    @Test
    void aFolderNamedLikeAFileIsReportedAsUnreadable() throws Exception {
        Path named = Files.createDirectories(folder().resolve("bank.yml"));
        write("shop.yml", "title: Shop\n");

        YamlFolder.Loaded<String> loaded = new YamlFolder(folder()).load(TITLE);

        assertThat(loaded.entries()).containsOnlyKeys("shop");
        assertThat(loaded.errors()).singleElement(InstanceOfAssertFactories.STRING)
            .startsWith("cannot read bank.yml: ")
            .doesNotContain(named.toString());
    }

    @Test
    void aParserFailureGivesTheFileNameAndItsMessage() throws Exception {
        write("bank.yml", "rows: 6\n");
        write("shop.yml", "title: Shop\n");

        YamlFolder.Loaded<String> loaded = new YamlFolder(folder()).load(TITLE);

        assertThat(loaded.entries()).containsOnlyKeys("shop");
        assertThat(loaded.errors()).containsExactly("bank.yml: title is missing");
    }

    @Test
    void anUncheckedParserFailureGivesItsClassNameAndMessage() throws Exception {
        write("bank.yml", "title: Bank\n");
        write("shop.yml", "title: Shop\n");

        YamlFolder.Loaded<String> loaded = new YamlFolder(folder()).load((id, file, yaml) -> {
            if (id.equals("bank")) {
                throw new IllegalStateException("the menu is locked");
            }
            return id;
        });

        assertThat(loaded.entries()).containsOnlyKeys("shop");
        assertThat(loaded.errors()).containsExactly("bank.yml: IllegalStateException the menu is locked");
    }

    @Test
    void anUncheckedFailureIsHandedToTheFailureConsumerWithItsFileName() throws Exception {
        write("bank.yml", "title: Bank\n");
        write("empty.yml", "title: Empty\n");
        write("plain.yml", "rows: 6\n");
        write("shop.yml", "title: Shop\n");
        Map<String, Throwable> failures = new LinkedHashMap<>();
        IllegalStateException bug = new IllegalStateException("the menu is locked");
        YamlFolder.Parser<String> parser = (id, file, yaml) -> switch (id) {
            case "bank" -> throw bug;
            case "empty" -> null;
            default -> TITLE.parse(id, file, yaml);
        };
        YamlFolder folder = new YamlFolder(folder(), failures::put);

        YamlFolder.Loaded<String> loaded = folder.load(parser);

        assertThat(loaded.entries()).containsExactly(Map.entry("shop", "Shop"));
        assertThat(loaded.errors()).containsExactly(
            "bank.yml: IllegalStateException the menu is locked",
            "empty.yml: NullPointerException the parser returned null",
            "plain.yml: title is missing");
        assertThat(failures).containsOnlyKeys("bank.yml", "empty.yml");
        assertThat(failures.get("bank.yml")).isSameAs(bug);
        assertThat(failures.get("empty.yml")).isInstanceOf(NullPointerException.class);
        failures.clear();
        assertThat(folder.lenient(line -> { }).loadOne("bank", parser).errors()).hasSize(1);
        assertThat(failures).containsOnlyKeys("bank.yml");
    }

    @Test
    void everyFailingFileIsReportedInTheOrderOfTheNames() throws Exception {
        write("c.yml", "rows: 6\n");
        write("a.yml", "title: [\n");
        write("b.yml", "title: B\n");

        YamlFolder.Loaded<String> loaded = new YamlFolder(folder()).load(TITLE);

        assertThat(loaded.entries()).containsOnlyKeys("b");
        assertThat(loaded.errors()).hasSize(2);
        assertThat(loaded.errors().get(0)).startsWith("a.yml is not valid YAML: ");
        assertThat(loaded.errors().get(1)).isEqualTo("c.yml: title is missing");
    }

    @Test
    void aFolderThatCannotBeListedThrows() {
        Path folder = FakeFolders.unlistable(null);

        assertThatThrownBy(() -> new YamlFolder(folder).load(TITLE))
            .isInstanceOf(ConfigLoadException.class)
            .hasMessage("cannot read the folder " + folder + ": IOException access denied")
            .hasCauseInstanceOf(IOException.class);
    }

    @Test
    void aFolderThatFailsWhileItIsListedThrowsBeforeAnyFileIsRead() throws Exception {
        Path shop = write("shop.yml", "title: Shop\n");
        List<String> parsed = new ArrayList<>();
        Path folder = FakeFolders.unlistable(stream(List.of(shop), new IOException("device error")));

        assertThatThrownBy(() -> new YamlFolder(folder).load((id, file, yaml) -> {
            parsed.add(id);
            return id;
        }))
            .isInstanceOf(ConfigLoadException.class)
            .hasMessage("cannot read the folder " + folder + ": IOException device error")
            .cause().hasMessage("device error");
        assertThat(parsed).isEmpty();
    }

    @Test
    void twoNamesWithTheSameIdKeepTheEntryReadLater() throws Exception {
        Path upper = Files.createDirectories(root.resolve("upper"));
        Path lower = Files.createDirectories(root.resolve("lower"));
        Path first = Files.writeString(upper.resolve("kit.YML"), "title: Upper\n");
        Path second = Files.writeString(lower.resolve("kit.yml"), "title: Lower\n");
        Path folder = FakeFolders.unlistable(stream(List.of(second, first), null));

        YamlFolder.Loaded<String> loaded = new YamlFolder(folder).load(TITLE);

        assertThat(loaded.entries()).containsExactly(Map.entry("kit", "Lower"));
        assertThat(loaded.errors()).isEmpty();
    }

    @Test
    void theResultIsAnUnmodifiableCopy() throws Exception {
        write("shop.yml", "title: Shop\n");
        write("bank.yml", "rows: 6\n");
        YamlFolder.Loaded<String> loaded = new YamlFolder(folder()).load(TITLE);

        assertThatThrownBy(() -> loaded.entries().put("arena", "Arena"))
            .isInstanceOf(UnsupportedOperationException.class);
        assertThatThrownBy(() -> loaded.errors().add("arena.yml: broken"))
            .isInstanceOf(UnsupportedOperationException.class);

        Map<String, String> entries = new LinkedHashMap<>(Map.of("shop", "Shop"));
        List<String> errors = new ArrayList<>(List.of("bank.yml: broken"));
        YamlFolder.Loaded<String> copy = new YamlFolder.Loaded<>(entries, errors);
        entries.put("arena", "Arena");
        errors.clear();
        assertThat(copy.entries()).containsOnlyKeys("shop");
        assertThat(copy.errors()).containsExactly("bank.yml: broken");
    }

    @Test
    void loadOneReadsOnlyThatFile() throws Exception {
        write("shop.yml", "title: Shop\n");
        write("bank.yml", "title: [\n");

        YamlFolder.Loaded<String> loaded = new YamlFolder(folder()).loadOne("shop", TITLE);

        assertThat(loaded).isNotNull();
        assertThat(loaded.entries()).containsExactly(Map.entry("shop", "Shop"));
        assertThat(loaded.errors()).isEmpty();
    }

    @Test
    void loadOneReportsABadFileWithNoEntry() throws Exception {
        write("bank.yml", "rows: 6\n");

        YamlFolder.Loaded<String> loaded = new YamlFolder(folder()).loadOne("bank", TITLE);

        assertThat(loaded).isNotNull();
        assertThat(loaded.entries()).isEmpty();
        assertThat(loaded.errors()).containsExactly("bank.yml: title is missing");
    }

    @Test
    void loadOneOfAMissingFileIsNull() throws Exception {
        write("shop.yml", "title: Shop\n");

        assertThat(new YamlFolder(folder()).loadOne("bank", TITLE)).isNull();
        assertThat(new YamlFolder(root.resolve("absent")).loadOne("shop", TITLE)).isNull();
    }

    @Test
    void loadOneOfAFolderNamedLikeAFileIsNull() throws Exception {
        Files.createDirectories(folder().resolve("bank.yml"));

        assertThat(new YamlFolder(folder()).loadOne("bank", TITLE)).isNull();
    }

    @Test
    void loadOneOfAnIdThatIsNotAPlainFileNameIsNull() throws Exception {
        Files.writeString(root.resolve("config.yml"), "title: Outside\n");
        Path nested = Files.createDirectories(folder().resolve("old"));
        Files.writeString(nested.resolve("bank.yml"), "title: Bank\n");
        Files.writeString(folder().resolve("..yml"), "title: Dot\n");
        YamlFolder folder = new YamlFolder(folder());

        assertThat(folder.loadOne("../config", TITLE)).isNull();
        assertThat(folder.loadOne("old/bank", TITLE)).isNull();
        assertThat(folder.loadOne(".", TITLE)).isNull();
        assertThat(folder.loadOne("..", TITLE)).isNull();
        assertThat(folder.loadOne("bank\0", TITLE)).isNull();
    }

    @Test
    void aFileWithAnAnchorUsedInsideItselfIsReportedAndTheOtherFilesLoad() throws Exception {
        write("a.yml", "title: A\n");
        write("b.yml", "title: &loop\n  inner: *loop\n");
        write("c.yml", "title: C\n");

        YamlFolder.Loaded<String> loaded = new YamlFolder(folder()).load(TITLE);

        assertThat(loaded.entries()).containsExactly(Map.entry("a", "A"), Map.entry("c", "C"));
        assertThat(loaded.errors())
            .containsExactly("b.yml is not valid YAML: an anchor is used inside the value it names");
    }

    /** The title of the file read through a reader, with the reader's problems on both ways out. */
    private static final YamlFolder.ReportingParser<String> REPORTED_TITLE = (id, file, yaml) -> {
        ConfigReader reader = new ConfigReader(yaml, file, warning -> { });
        int rows = reader.integer("rows", 3);
        String title = reader.requiredText("title", "add a title");
        if (!reader.errors().isEmpty()) {
            throw ConfigLoadException.withProblems(String.join(" ", reader.errors()), reader.problems());
        }
        return new YamlFolder.Parsed<>(title + " " + rows, reader.problems());
    };

    @Test
    void loadReportGivesTheWarningsOfLoadedFilesAndARecordForEachFailedFile() throws Exception {
        write("a.yml", "title: A\nrows: 6\n");
        write("b.yml", "title: B\nrows: six\n");
        write("c.yml", "rows: none\n");
        write("d.yml", "title: [\n");
        write("e.yaml", "title: E\n");
        write("f.yml", "title: boom\n");
        YamlFolder.ReportingParser<String> parser = (id, file, yaml) -> {
            if ("boom".equals(yaml.getString("title"))) {
                throw new IllegalStateException("no slot");
            }
            return REPORTED_TITLE.parse(id, file, yaml);
        };

        YamlFolder.Report<String> report = new YamlFolder(folder()).loadReport(parser);

        assertThat(report.entries()).containsExactly(Map.entry("a", "A 6"), Map.entry("b", "B 3"));
        String unreadable = report.errors().get(1);
        assertThat(unreadable).startsWith("d.yml is not valid YAML: ");
        assertThat(report.errors()).containsExactly(
            "c.yml: title is missing; add a title.",
            unreadable,
            "e.yaml: rename it to e.yml to have it read",
            "f.yml: IllegalStateException no slot");
        assertThat(report.problems()).containsExactly(
            new ConfigProblem("b.yml", "rows", ConfigProblem.Severity.WARNING,
                "rows is \"six\"; expected a whole number, so 3 is used.", null),
            new ConfigProblem("c.yml", null, ConfigProblem.Severity.ERROR, "c.yml: title is missing; add a title.",
                null),
            new ConfigProblem("c.yml", "rows", ConfigProblem.Severity.WARNING,
                "rows is \"none\"; expected a whole number, so 3 is used.", null),
            new ConfigProblem("c.yml", "title", ConfigProblem.Severity.ERROR, "title is missing; add a title.",
                "add a title"),
            new ConfigProblem("d.yml", null, ConfigProblem.Severity.ERROR, unreadable, null),
            new ConfigProblem("e.yaml", null, ConfigProblem.Severity.ERROR,
                "e.yaml: rename it to e.yml to have it read", "rename it to e.yml"),
            new ConfigProblem("f.yml", null, ConfigProblem.Severity.ERROR, "f.yml: IllegalStateException no slot",
                null));
    }

    @Test
    void loadReportGivesTheEntriesAndErrorLinesOfLoad() throws Exception {
        write("a.yml", "title: A\n");
        write("b.yml", "rows: 6\n");
        write("c.yaml", "title: C\n");
        YamlFolder folder = new YamlFolder(folder());

        YamlFolder.Loaded<String> loaded = folder.load(TITLE);
        YamlFolder.Report<String> report =
            folder.loadReport((id, file, yaml) -> new YamlFolder.Parsed<>(TITLE.parse(id, file, yaml), List.of()));

        assertThat(report.entries()).containsExactlyEntriesOf(loaded.entries());
        assertThat(report.errors()).isEqualTo(loaded.errors());
        assertThat(report.problems()).extracting(ConfigProblem::message).isEqualTo(loaded.errors());
    }

    @Test
    void loadReportOfAnAbsentFolderIsEmptyAndItsResultIsAnUnmodifiableCopy() throws Exception {
        YamlFolder.Report<String> report = new YamlFolder(root.resolve("menus")).loadReport(REPORTED_TITLE);

        assertThat(report.entries()).isEmpty();
        assertThat(report.errors()).isEmpty();
        assertThat(report.problems()).isEmpty();
        assertThatThrownBy(() -> report.problems().add(null)).isInstanceOf(UnsupportedOperationException.class);
        assertThatThrownBy(() -> report.entries().put("a", "A")).isInstanceOf(UnsupportedOperationException.class);
    }

    @Test
    void aReportingParserThatReturnsNoEntryIsReportedAndTheOtherFilesLoad() throws Exception {
        write("a.yml", "title: A\n");
        write("b.yml", "title: B\n");
        write("c.yml", "title: C\n");

        YamlFolder.Report<String> report = new YamlFolder(folder()).loadReport((id, file, yaml) -> switch (id) {
            case "a" -> null;
            case "b" -> new YamlFolder.Parsed<>(null, List.of());
            default -> new YamlFolder.Parsed<>(id, List.of());
        });

        assertThat(report.entries()).containsExactly(Map.entry("c", "c"));
        assertThat(report.errors()).containsExactly(
            "a.yml: NullPointerException the parser returned null",
            "b.yml: NullPointerException the parser returned null");
    }

    @Test
    void reloadKeepsThePreviousEntryOfAFileThatNoLongerLoads() throws Exception {
        write("arena.yml", "title: Arena 2\n");
        write("bank.yml", "name: Bank\n");
        write("shop.yml", "title: [unclosed\n");
        write("vault.yml", "title: Vault\n");
        Map<String, String> previous = new LinkedHashMap<>();
        previous.put("shop", "Shop");
        previous.put("arena", "Arena");
        previous.put("bank", "Bank");

        YamlFolder.Reloaded<String> reloaded = new YamlFolder(folder()).reload(previous, TITLE);

        assertThat(reloaded.entries()).containsExactly(
            Map.entry("arena", "Arena 2"), Map.entry("bank", "Bank"), Map.entry("shop", "Shop"),
            Map.entry("vault", "Vault"));
        assertThat(reloaded.kept()).containsExactly("bank", "shop");
        assertThat(reloaded.removed()).isEmpty();
        assertThat(reloaded.errors()).hasSize(2);
        assertThat(reloaded.errors().get(0)).isEqualTo("bank.yml: title is missing");
        assertThat(reloaded.errors().get(1)).startsWith("shop.yml is not valid YAML: ");
    }

    @Test
    void reloadGivesNoEntryForANewFileThatFails() throws Exception {
        write("arena.yml", "name: Arena\n");

        YamlFolder.Reloaded<String> reloaded = new YamlFolder(folder()).reload(Map.of(), TITLE);

        assertThat(reloaded.entries()).isEmpty();
        assertThat(reloaded.kept()).isEmpty();
        assertThat(reloaded.removed()).isEmpty();
        assertThat(reloaded.errors()).containsExactly("arena.yml: title is missing");
    }

    @Test
    void reloadReportsTheIdsWhoseFileIsGoneInThePreviousOrder() throws Exception {
        write("arena.yml", "title: Arena\n");
        write("shop.yaml", "title: Shop\n");
        Map<String, String> previous = new LinkedHashMap<>();
        previous.put("shop", "Shop");
        previous.put("arena", "Arena");
        previous.put("bank", "Bank");

        YamlFolder.Reloaded<String> reloaded = new YamlFolder(folder()).reload(previous, TITLE);

        assertThat(reloaded.entries()).containsExactly(Map.entry("arena", "Arena"));
        assertThat(reloaded.kept()).isEmpty();
        assertThat(reloaded.removed()).containsExactly("shop", "bank");
        assertThat(reloaded.errors()).containsExactly("shop.yaml: rename it to shop.yml to have it read");
    }

    @Test
    void reloadComparesIdsInTheLetterCaseOfTheFileName() throws Exception {
        write("Shop.yml", "name: Shop\n");

        YamlFolder.Reloaded<String> reloaded = new YamlFolder(folder()).reload(Map.of("shop", "Shop"), TITLE);

        assertThat(reloaded.entries()).isEmpty();
        assertThat(reloaded.kept()).isEmpty();
        assertThat(reloaded.removed()).containsExactly("shop");
    }

    @Test
    void reloadOfAnAbsentFolderRemovesEveryPreviousId() throws Exception {
        YamlFolder.Reloaded<String> reloaded =
            new YamlFolder(root.resolve("menus")).reload(Map.of("shop", "Shop"), TITLE);

        assertThat(reloaded.entries()).isEmpty();
        assertThat(reloaded.errors()).isEmpty();
        assertThat(reloaded.kept()).isEmpty();
        assertThat(reloaded.removed()).containsExactly("shop");
        assertThatThrownBy(() -> reloaded.removed().add("x")).isInstanceOf(UnsupportedOperationException.class);
        assertThatThrownBy(() -> reloaded.kept().add("x")).isInstanceOf(UnsupportedOperationException.class);
        assertThatThrownBy(() -> reloaded.entries().put("a", "A")).isInstanceOf(UnsupportedOperationException.class);
    }

    @Test
    void reloadOfAFolderThatCannotBeListedThrowsAsLoadDoes() {
        Path folder = FakeFolders.unlistable(null);

        assertThatThrownBy(() -> new YamlFolder(folder).reload(Map.of("shop", "Shop"), TITLE))
            .isInstanceOf(ConfigLoadException.class)
            .hasMessage("cannot read the folder " + folder + ": IOException access denied");
    }

    @Test
    void reloadOrdersTheEntriesAsLoadDoesWhenTwoNamesGiveOneId() throws Exception {
        Path upper = Files.createDirectories(root.resolve("upper"));
        Path middle = Files.createDirectories(root.resolve("middle"));
        Path lower = Files.createDirectories(root.resolve("lower"));
        Path failing = Files.writeString(upper.resolve("kit.YML"), "name: Upper\n");
        Path other = Files.writeString(middle.resolve("kit.Zzz.yml"), "title: Other\n");
        Path loading = Files.writeString(lower.resolve("kit.yml"), "title: Lower\n");
        Path folder = FakeFolders.unlistable(stream(List.of(loading, other, failing), null));
        Path failingOnly = FakeFolders.unlistable(stream(List.of(other, failing), null));

        YamlFolder.Loaded<String> loaded = new YamlFolder(folder).load(TITLE);
        YamlFolder.Reloaded<String> reloaded = new YamlFolder(folder).reload(Map.of("kit", "Kit"), TITLE);
        YamlFolder.Reloaded<String> kept = new YamlFolder(failingOnly).reload(Map.of("kit", "Kit"), TITLE);

        assertThat(loaded.entries()).containsExactly(Map.entry("kit.Zzz", "Other"), Map.entry("kit", "Lower"));
        assertThat(reloaded.entries()).containsExactly(Map.entry("kit.Zzz", "Other"), Map.entry("kit", "Lower"));
        assertThat(reloaded.kept()).isEmpty();
        assertThat(kept.entries()).containsExactly(Map.entry("kit", "Kit"), Map.entry("kit.Zzz", "Other"));
        assertThat(kept.kept()).containsExactly("kit");
    }

    @Test
    void reloadReadsThePreviousEntriesAsTheyWereWhenTheCallStarted() throws Exception {
        write("a.yml", "title: A\n");
        write("shop.yml", "name: Shop\n");
        Map<String, String> previous = new LinkedHashMap<>();
        previous.put("shop", "Shop");

        YamlFolder.Reloaded<String> reloaded = new YamlFolder(folder()).reload(previous, (id, file, yaml) -> {
            previous.put("shop", "Changed");
            return TITLE.parse(id, file, yaml);
        });

        assertThat(reloaded.entries()).containsExactly(Map.entry("a", "A"), Map.entry("shop", "Shop"));
        assertThat(reloaded.kept()).containsExactly("shop");
    }

    @Test
    void reloadCopiesThePreviousEntriesAndRefusesNulls() throws Exception {
        write("shop.yml", "name: Shop\n");
        Map<String, String> previous = new LinkedHashMap<>();
        previous.put("shop", "Shop");
        YamlFolder folder = new YamlFolder(folder());
        Map<String, String> withNullEntry = new LinkedHashMap<>();
        withNullEntry.put("shop", null);
        Map<String, String> withNullId = new LinkedHashMap<>();
        withNullId.put(null, "Shop");

        YamlFolder.Reloaded<String> reloaded = folder.reload(previous, TITLE);
        previous.put("shop", "Changed");

        assertThat(reloaded.entries()).containsExactly(Map.entry("shop", "Shop"));
        assertThatThrownBy(() -> folder.reload(null, TITLE))
            .isExactlyInstanceOf(NullPointerException.class).hasMessage("previous");
        assertThatThrownBy(() -> folder.reload(Map.of(), null))
            .isExactlyInstanceOf(NullPointerException.class).hasMessage("parser");
        assertThatThrownBy(() -> folder.reload(withNullEntry, TITLE))
            .isExactlyInstanceOf(NullPointerException.class).hasMessage("a previous entry");
        assertThatThrownBy(() -> folder.reload(withNullId, TITLE))
            .isExactlyInstanceOf(NullPointerException.class).hasMessage("a previous id");
    }

    @Test
    void reloadOfAFolderWithSubfoldersKeepsTheEntryOfAFileInOne() throws Exception {
        Files.createDirectories(folder().resolve("rare"));
        write("rare/gold.yml", "name: Gold\n");
        YamlFolder folder = new YamlFolder(folder(), Logger.getAnonymousLogger(), "v", 1,
            ConfigUpgrade.none(), true);

        YamlFolder.Reloaded<String> reloaded = folder.reload(Map.of("rare/gold", "Gold", "gone", "Gone"), TITLE);

        assertThat(reloaded.entries()).containsExactly(Map.entry("rare/gold", "Gold"));
        assertThat(reloaded.kept()).containsExactly("rare/gold");
        assertThat(reloaded.removed()).containsExactly("gone");
    }

    /** A directory stream that gives {@code files}, then fails with {@code failure} when it is not {@code null}. */
    private static DirectoryStream<Path> stream(List<Path> files, @Nullable IOException failure) {
        return new DirectoryStream<>() {
            @Override
            public Iterator<Path> iterator() {
                Iterator<Path> listed = files.iterator();
                return new Iterator<>() {
                    @Override
                    public boolean hasNext() {
                        if (!listed.hasNext() && failure != null) {
                            throw new DirectoryIteratorException(failure);
                        }
                        return listed.hasNext();
                    }

                    @Override
                    public Path next() {
                        return listed.next();
                    }
                };
            }

            @Override
            public void close() {
            }
        };
    }
}
