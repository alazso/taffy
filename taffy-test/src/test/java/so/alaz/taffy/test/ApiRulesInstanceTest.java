package so.alaz.taffy.test;

import com.example.shop.api.Receipt;
import com.example.shop.api.Shop;
import com.example.shop.api.event.ShopOpened;
import com.example.shop.apiextra.Lookalike;
import org.assertj.core.api.ThrowableAssert.ThrowingCallable;
import org.bukkit.inventory.ItemStack;
import org.bukkit.plugin.Plugin;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.TestInfo;
import org.junit.jupiter.api.io.TempDir;

import java.io.IOException;
import java.lang.classfile.ClassBuilder;
import java.lang.classfile.ClassFile;
import java.lang.constant.ClassDesc;
import java.math.BigDecimal;
import java.net.URL;
import java.net.URLClassLoader;
import java.nio.file.FileSystem;
import java.nio.file.FileSystems;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.CodeSource;
import java.security.ProtectionDomain;
import java.security.cert.Certificate;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Map;
import java.util.function.Consumer;
import java.util.logging.Logger;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/** Runs the instance form of {@link ApiRules} on the fixture module in {@code com.example.shop.api}. */
class ApiRulesInstanceTest {

    private static final String ROOT = "com.example.shop.api";
    private static final String OWN = ROOT + ".";
    private static final String TAFFY = "so.alaz.taffy.";
    private static final String SHOP = ROOT + ".Shop";
    private static final String PRICED = ROOT + ".Priced";
    private static final String RECEIPT = ROOT + ".Receipt";
    private static final String SHOPS = ROOT + ".Shops";
    private static final String SHOP_OPENED = ROOT + ".event.ShopOpened";
    private static final String JARRED = "org.sample.api.Jarred";

    @Test
    void theFixturePassesWithItsOwnPrefixAndEveryPackageItNamesAllowed() throws Exception {
        assertThat(rules("java.", "org.bukkit.", TAFFY, OWN).signatureViolationsOf(Shop.class)).isEmpty();
    }

    @Test
    void aTaffyTypeInASignatureIsAViolationUnlessItsPrefixIsListed() throws Exception {
        assertThat(rules("java.", "org.bukkit.", OWN).signatureViolationsOf(Shop.class))
            .containsExactly(SHOP + ".audit() names " + CapturedLog.class.getName());
    }

    @Test
    void aTypeFromAPackageThatIsNotListedIsAViolation() throws Exception {
        assertThat(rules("java.", TAFFY, OWN).signatureViolationsOf(Shop.class))
            .containsExactly(SHOP + ".icon() names " + ItemStack.class.getName());
    }

    @Test
    void theRootPackageIsNotAllowedUnlessItsPrefixIsListed() throws Exception {
        assertThat(rules("java.", "org.bukkit.", TAFFY).signatureViolationsOf(Shop.class)).containsExactlyInAnyOrder(
            SHOP + " supertype names " + PRICED,
            SHOP + ".buy() names " + RECEIPT,
            SHOP + ".openings() names " + SHOP_OPENED,
            SHOP_OPENED + ".shop names " + SHOP,
            SHOP_OPENED + ".<init>() names " + SHOP,
            SHOP_OPENED + ".shop() names " + SHOP);
    }

    @Test
    void anEmptyListAllowsPrimitiveTypesOnly() throws Exception {
        assertThat(rules().signatureViolationsOf(Shop.class))
            .contains(
                SHOP + ".icon() names " + ItemStack.class.getName(),
                SHOP + ".audit() names " + CapturedLog.class.getName(),
                SHOP + ".buy() names " + RECEIPT,
                SHOP + ".buy() names " + String.class.getName(),
                RECEIPT + ".item names " + String.class.getName())
            .noneMatch(line -> line.endsWith(" names int") || line.endsWith(" names long"));
    }

    @Test
    void aPrefixAllowsOnlyTheNamesThatStartWithIt() throws Exception {
        assertThat(rules("java.lang.", "java.util.", "org.bukkit.", TAFFY, OWN).signatureViolationsOf(Shop.class))
            .containsExactly(PRICED + ".price() names " + BigDecimal.class.getName());
    }

    @Test
    void theClassesAreThoseBelowTheRootPackageWhicheverOfThemIsTheAnchor() throws Exception {
        ApiRules rules = rules();

        assertThat(rules.classesOf(Shop.class).stream().map(Class::getName))
            .containsExactly(PRICED, RECEIPT, SHOP, SHOPS, SHOP_OPENED);
        assertThat(rules.classesOf(ShopOpened.class)).isEqualTo(rules.classesOf(Receipt.class));
    }

    @Test
    void aRootPackageCoversItsSubpackagesAndNoPackageThatOnlyStartsWithItsName() throws Exception {
        assertThat(ApiRules.of("com.example.shop", List.of()).classesOf(Shop.class))
            .contains(Shop.class, ShopOpened.class, Lookalike.class);
        assertThat(rules().classesOf(Shop.class)).doesNotContain(Lookalike.class);
        assertThat(rules("java.", "org.bukkit.", TAFFY, OWN).signatureViolationsOf(Shop.class))
            .noneMatch(line -> line.contains(TestInfo.class.getName()));
    }

    @Test
    void aStaticHolderIsReportedAndFollowedIntoTheClassesBelowTheRootPackage() throws Exception {
        assertThat(rules().staticHoldersOf(Shop.class)).containsExactlyInAnyOrder(
            SHOPS + ".instance is static and holds " + Logger.class.getName() + " in " + SHOPS + ".logger",
            SHOPS + ".owner is static and holds " + Plugin.class.getName());
    }

    @Test
    void theOutputOfTheFixtureHoldsNoResourceFile() throws Exception {
        assertThat(rules().resourceFilesOf(Shop.class)).isEmpty();
    }

    @Test
    void anAnchorOutsideTheRootPackageFailsEachCheck() {
        for (Class<?> anchor : List.of(Lookalike.class, ApiRulesInstanceTest.class, Test.class)) {
            String message = anchor.getName() + " is not in " + ROOT + " or a subpackage of it: these rules check"
                + " only the classes below com/example/shop/api";

            for (ThrowingCallable check : checks(rules(OWN), anchor)) {
                assertThatThrownBy(check).isExactlyInstanceOf(IllegalArgumentException.class).hasMessage(message);
            }
        }
    }

    @Test
    void anOutputWithNoClassBelowTheRootPackageFailsEachCheck(@TempDir Path temp) throws Exception {
        Path empty = Files.createDirectories(temp.resolve("build/classes/java/main"));
        Class<?> anchor = definedIn(empty, "org.sample.api.Anchor");

        for (ThrowingCallable check : checks(ApiRules.of("org.sample.api", List.of()), anchor)) {
            assertThatThrownBy(check).isExactlyInstanceOf(IllegalStateException.class)
                .hasMessage("No class file below org/sample/api in [" + empty + "]");
        }
    }

    @Test
    void anAnchorWithNoCodeSourceFailsEachCheck() {
        for (ThrowingCallable check : checks(ApiRules.of("java.lang", List.of()), String.class)) {
            assertThatThrownBy(check).isExactlyInstanceOf(NullPointerException.class);
        }
    }

    @Test
    void aJarIsScannedThroughTheAnchorWithItsResourceFiles(@TempDir Path temp) throws Exception {
        Path jar = temp.resolve("api.jar");
        try (FileSystem zip = FileSystems.newFileSystem(jar, Map.of("create", "true"))) {
            Path root = zip.getPath("/");
            writeClass(root, JARRED, type -> type
                .withField("gone", ClassDesc.of("missing.library.Gone"), ClassFile.ACC_PUBLIC));
            writeClass(root, "org.sample.other.Other", type -> {
            });
            Files.createDirectories(root.resolve("META-INF"));
            Files.createFile(root.resolve("META-INF/MANIFEST.MF"));
            Files.createFile(root.resolve("plugin.yml"));
        }

        try (URLClassLoader loader = new URLClassLoader(new URL[] {jar.toUri().toURL()}, getClass().getClassLoader())) {
            Class<?> anchor = Class.forName(JARRED, false, loader);
            ApiRules rules = ApiRules.of("org.sample.api", List.of("java."));

            assertThat(rules.classesOf(anchor)).containsExactly(anchor);
            assertThat(rules.resourceFilesOf(anchor)).containsExactly("plugin.yml");
            assertThat(rules.signatureViolationsOf(anchor)).singleElement().asString()
                .startsWith(JARRED + " names a type that is not on the test classpath: ")
                .contains("missing/library/Gone");
        }
    }

    @Test
    void theStaticChecksStillRejectAnAnchorOutsideTaffy() {
        assertThatThrownBy(() -> ApiRules.signatureViolations(Shop.class))
            .isExactlyInstanceOf(IllegalArgumentException.class)
            .hasMessage(SHOP + " is not in a Taffy module: ApiRules checks only the classes below so/alaz/taffy");
    }

    @Test
    void aRootPackageThatIsNotAPackageNameIsRejected() {
        for (String rootPackage : List.of("", " ", ".com.example", "com.example.")) {
            assertThatThrownBy(() -> ApiRules.of(rootPackage, List.of("java.")))
                .isExactlyInstanceOf(IllegalArgumentException.class)
                .hasMessage("Not the name of a package: \"" + rootPackage + "\"");
        }
    }

    @Test
    void anEmptyPrefixIsRejected() {
        assertThatThrownBy(() -> ApiRules.of(ROOT, List.of("java.", "")))
            .isExactlyInstanceOf(IllegalArgumentException.class)
            .hasMessage("An empty prefix allows every type");
    }

    @Test
    void aNullArgumentOrPrefixIsRejected() {
        assertThatThrownBy(() -> ApiRules.of(null, List.of())).isExactlyInstanceOf(NullPointerException.class);
        assertThatThrownBy(() -> ApiRules.of(ROOT, null)).isExactlyInstanceOf(NullPointerException.class);
        assertThatThrownBy(() -> ApiRules.of(ROOT, Arrays.asList("java.", null)))
            .isExactlyInstanceOf(NullPointerException.class);
    }

    @Test
    void theRulesKeepTheListTheyWereMadeWith() throws Exception {
        List<String> allowed = new ArrayList<>(List.of("java.", "org.bukkit.", TAFFY, OWN));
        ApiRules rules = ApiRules.of(ROOT, allowed);

        allowed.clear();

        assertThat(rules.signatureViolationsOf(Shop.class)).isEmpty();
    }

    private static ApiRules rules(String... allowedPackagePrefixes) {
        return ApiRules.of(ROOT, List.of(allowedPackagePrefixes));
    }

    private static List<ThrowingCallable> checks(ApiRules rules, Class<?> anchor) {
        return List.of(
            () -> rules.classesOf(anchor),
            () -> rules.signatureViolationsOf(anchor),
            () -> rules.staticHoldersOf(anchor),
            () -> rules.resourceFilesOf(anchor));
    }

    /** An empty class whose code source is {@code output}, which need not hold its class file. */
    private static Class<?> definedIn(Path output, String name) throws IOException {
        byte[] bytes = ClassFile.of().build(ClassDesc.of(name), type -> {
        });
        ProtectionDomain domain =
            new ProtectionDomain(new CodeSource(output.toUri().toURL(), (Certificate[]) null), null);
        return new ClassLoader(ApiRulesInstanceTest.class.getClassLoader()) {
            Class<?> define() {
                return defineClass(name, bytes, 0, bytes.length, domain);
            }
        }.define();
    }

    private static void writeClass(Path root, String name, Consumer<ClassBuilder> body) throws IOException {
        Path file = root.resolve(name.replace('.', '/') + ".class");
        Files.createDirectories(file.getParent());
        Files.write(file, ClassFile.of().build(ClassDesc.of(name), body));
    }
}
