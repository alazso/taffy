package so.alaz.taffy.expression;

import org.junit.jupiter.api.Test;
import so.alaz.taffy.test.ApiRules;

import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

/** Checks the module's design rules against every class and file of its compiled main output. */
class PublicApiRulesTest {

    @Test
    void scanFindsTheModuleClasses() throws Exception {
        assertThat(ApiRules.classes(Formula.class))
            .contains(Formula.class, FormulaException.class, FormulaProblem.class, FormulaProblem.Reason.class)
            .allSatisfy(type -> assertThat(type.getPackageName()).startsWith(getClass().getPackageName()));
    }

    @Test
    void publicSignaturesNameOnlyAllowedTypes() throws Exception {
        assertThat(ApiRules.signatureViolations(Formula.class)).isEmpty();
    }

    @Test
    void publicSignaturesNameOnlyJdkTypesAndTheModuleOwn() throws Exception {
        ApiRules plainJava = ApiRules.of(getClass().getPackageName(), List.of("java.", getClass().getPackageName()
            + "."));

        assertThat(plainJava.signatureViolationsOf(Formula.class)).isEmpty();
    }

    @Test
    void noStaticFieldHoldsAPluginLoggerExecutorOrThread() throws Exception {
        assertThat(ApiRules.staticHolderViolations(Formula.class)).isEmpty();
    }

    @Test
    void mainOutputHoldsNoResourceFiles() throws Exception {
        assertThat(ApiRules.resourceFiles(Formula.class)).isEmpty();
    }
}
