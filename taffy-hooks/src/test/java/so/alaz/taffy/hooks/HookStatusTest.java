package so.alaz.taffy.hooks;

import org.junit.jupiter.api.Test;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

final class HookStatusTest {

    @Test
    void eachStateDescribesItselfWithThePluginName() {
        assertThat(new HookStatus("Nexo", HookState.SWITCHED_OFF, null, null).describe())
            .isEqualTo("Nexo switched off");
        assertThat(new HookStatus("Nexo", HookState.NOT_INSTALLED, null, null).describe())
            .isEqualTo("Nexo not installed");
        assertThat(new HookStatus("Nexo", HookState.NOT_ENABLED, null, null).describe())
            .isEqualTo("Nexo installed but not enabled");
        assertThat(new HookStatus("Nexo", HookState.NOT_VISIBLE, "2.0", null).describe())
            .isEqualTo("Nexo 2.0 not visible to this plugin");
        assertThat(new HookStatus("Nexo", HookState.API_MISSING, "2.0", null).describe())
            .isEqualTo("Nexo 2.0 lacks the API that is read");
        assertThat(new HookStatus("Vault", HookState.NOT_REGISTERED, "1.7.3", null).describe())
            .isEqualTo("Vault 1.7.3 has nothing registered with it");
        assertThat(new HookStatus("Nexo", HookState.FAILED, "2.0", null).describe())
            .isEqualTo("Nexo 2.0 could not be hooked");
        assertThat(new HookStatus("Nexo", HookState.ON, "2.0", null).describe()).isEqualTo("Nexo on");
        assertThat(new HookStatus("ItemsAdder", HookState.LOADING, "4.0", null).describe())
            .isEqualTo("ItemsAdder on, waiting for its items to load");
    }

    @Test
    void aVersionThatWasNotReadShowsAsUnknown() {
        assertThat(new HookStatus("Vault", HookState.API_MISSING, null, null).describe())
            .isEqualTo("Vault unknown lacks the API that is read");
        assertThat(new HookStatus("Vault", HookState.FAILED, null, null).describe())
            .isEqualTo("Vault unknown could not be hooked");
        assertThat(new HookStatus("Vault", HookState.NOT_VISIBLE, null, null).describe())
            .isEqualTo("Vault unknown not visible to this plugin");
        assertThat(new HookStatus("Vault", HookState.NOT_REGISTERED, null, null).describe())
            .isEqualTo("Vault unknown has nothing registered with it");
    }

    @Test
    void theVersionIsLeftOutOfTheStatesThatDoNotShowIt() {
        assertThat(new HookStatus("Vault", HookState.NOT_ENABLED, "1.7", null).describe())
            .isEqualTo("Vault installed but not enabled");
        assertThat(new HookStatus("Vault", HookState.ON, "1.7", null).describe()).isEqualTo("Vault on");
    }

    @Test
    void theReasonIsKeptAndNeverDescribed() {
        String reason = "Vault is installed, but no economy plugin has registered with it. Install one, such as"
            + " EssentialsX.";
        HookStatus status = new HookStatus("Vault", HookState.NOT_REGISTERED, "1.7.3", reason);

        assertThat(status.reason()).isEqualTo(reason);
        assertThat(status.describe()).isEqualTo("Vault 1.7.3 has nothing registered with it");
        for (HookState state : HookState.values()) {
            assertThat(new HookStatus("Vault", state, "1.7.3", reason).describe()).as(state.name())
                .isEqualTo(new HookStatus("Vault", state, "1.7.3", null).describe());
        }
    }

    @Test
    void aMissingReasonIsAcceptedAndABlankOneIsRefused() {
        assertThat(new HookStatus("Vault", HookState.ON, "1.7", null).reason()).isNull();
        for (String blank : new String[] {"", " ", "\t\n"}) {
            assertThatThrownBy(() -> new HookStatus("Vault", HookState.FAILED, "1.7", blank))
                .isInstanceOf(IllegalArgumentException.class).hasMessage("reason is blank");
        }
    }

    @Test
    void thePluginAndTheStateAreRequired() {
        assertThatThrownBy(() -> new HookStatus(null, HookState.ON, "1.0", null))
            .isInstanceOf(NullPointerException.class).hasMessage("plugin");
        assertThatThrownBy(() -> new HookStatus("Vault", null, "1.0", null))
            .isInstanceOf(NullPointerException.class).hasMessage("state");
    }

    @Test
    void theLineIsTheDescriptionAloneWithoutAReason() {
        for (HookState state : HookState.values()) {
            HookStatus status = new HookStatus("Vault", state, "1.7.3", null);

            assertThat(status.line()).as(state.name()).isEqualTo(status.describe());
        }
    }

    @Test
    void theLineJoinsTheDescriptionAndTheReasonWithAFullStopAndASpace() {
        String reason = "Vault is installed, but no economy plugin has registered with it. Install one, such as"
            + " EssentialsX.";

        assertThat(new HookStatus("Vault", HookState.NOT_REGISTERED, "1.7.3", reason).line())
            .isEqualTo("Vault 1.7.3 has nothing registered with it. Vault is installed, but no economy plugin has"
                + " registered with it. Install one, such as EssentialsX.");
        for (HookState state : HookState.values()) {
            HookStatus status = new HookStatus("Vault", state, null, reason);

            assertThat(status.line()).as(state.name()).isEqualTo(status.describe() + ". " + reason);
        }
    }

    @Test
    void theSummaryJoinsEachDescriptionAfterTheLabel() {
        String summary = HookStatus.summary("Custom item plugins", List.of(
            new HookStatus("ItemsAdder", HookState.ON, "4.0.17", null),
            new HookStatus("Nexo", HookState.NOT_INSTALLED, null, null),
            new HookStatus("Oraxen", HookState.SWITCHED_OFF, null, null),
            new HookStatus("HeadDatabase", HookState.NOT_ENABLED, null, null)));

        assertThat(summary).isEqualTo("Custom item plugins: ItemsAdder on; Nexo not installed; Oraxen switched off;"
            + " HeadDatabase installed but not enabled.");
    }

    @Test
    void theSummaryOfOneStatusHasNoSeparator() {
        assertThat(HookStatus.summary("Economy", List.of(new HookStatus("Vault", HookState.FAILED, "1.7", null))))
            .isEqualTo("Economy: Vault 1.7 could not be hooked.");
    }

    @Test
    void theSummaryMatchesTheJavadocExample() {
        assertThat(HookStatus.summary("Economy", List.of(new HookStatus("Vault", HookState.ON, "1.7.3", null),
            new HookStatus("PlayerPoints", HookState.NOT_INSTALLED, null, null))))
            .isEqualTo("Economy: Vault on; PlayerPoints not installed.");
    }

    @Test
    void theSummaryOfNoStatusSaysNone() {
        assertThat(HookStatus.summary("Economy", List.of())).isEqualTo("Economy: none.");
        assertThat(HookStatus.summary("", List.of())).isEqualTo(": none.");
    }

    @Test
    void theSummaryDescribesEveryStateAsDescribeDoes() {
        for (HookState state : HookState.values()) {
            HookStatus status = new HookStatus("Vault", state, "1.7.3", null);

            assertThat(HookStatus.summary("Economy", List.of(status))).as(state.name())
                .isEqualTo("Economy: " + status.describe() + ".");
        }
    }

    @Test
    void theSummaryNeverIncludesAReason() {
        String reason = "A class lookup failed because another plugin on this server is broken"
            + " (java.lang.IllegalStateException: zip file closed). Fix or remove that plugin, then restart the"
            + " server.";

        String summary = HookStatus.summary("Holograms", List.of(
            new HookStatus("DecentHolograms", HookState.FAILED, "2.8", reason),
            new HookStatus("Vault", HookState.NOT_REGISTERED, "1.7.3", "Install an economy plugin.")));

        assertThat(summary).isEqualTo("Holograms: DecentHolograms 2.8 could not be hooked; Vault 1.7.3 has nothing"
            + " registered with it.");
        assertThat(summary).doesNotContain("zip file closed", "Install");
    }

    @Test
    void theSummaryKeepsTheOrderAndEveryStatusOfTheList() {
        HookStatus vault = new HookStatus("Vault", HookState.ON, "1.7", null);
        HookStatus points = new HookStatus("PlayerPoints", HookState.NOT_ENABLED, null, null);

        assertThat(HookStatus.summary("Economy", List.of(points, vault, vault)))
            .isEqualTo("Economy: PlayerPoints installed but not enabled; Vault on; Vault on.");
    }

    @Test
    void theSummaryRefusesANullLabelListOrStatus() {
        List<HookStatus> one = List.of(new HookStatus("Vault", HookState.ON, "1.7", null));

        assertThatThrownBy(() -> HookStatus.summary(null, one))
            .isInstanceOf(NullPointerException.class).hasMessage("label");
        assertThatThrownBy(() -> HookStatus.summary(null, List.of()))
            .isInstanceOf(NullPointerException.class).hasMessage("label");
        assertThatThrownBy(() -> HookStatus.summary("Economy", null))
            .isInstanceOf(NullPointerException.class).hasMessage("statuses");
        assertThatThrownBy(() -> HookStatus.summary("Economy",
            Arrays.asList(new HookStatus("Vault", HookState.ON, "1.7", null), null)))
            .isInstanceOf(NullPointerException.class).hasMessage("status");
        assertThatThrownBy(() -> HookStatus.summary("Economy", Arrays.asList((HookStatus) null)))
            .isInstanceOf(NullPointerException.class).hasMessage("status");
    }

    @Test
    void activeNamesThePluginsThatAreOnOrLoading() {
        List<HookStatus> statuses = new ArrayList<>();
        for (HookState state : HookState.values()) {
            statuses.add(new HookStatus(state.name(), state, "1.0", null));
        }

        assertThat(HookStatus.active(statuses)).containsExactly("ON", "LOADING");
        for (HookState state : HookState.values()) {
            List<String> expected = state == HookState.ON || state == HookState.LOADING ? List.of("Vault") : List.of();

            assertThat(HookStatus.active(List.of(new HookStatus("Vault", state, null, null)))).as(state.name())
                .isEqualTo(expected);
        }
    }

    @Test
    void activeKeepsTheOrderOfTheStatuses() {
        assertThat(HookStatus.active(List.of(new HookStatus("Nexo", HookState.LOADING, "1.0", null),
            new HookStatus("ItemsAdder", HookState.ON, "4.0", null),
            new HookStatus("Oraxen", HookState.NOT_INSTALLED, null, null),
            new HookStatus("CraftEngine", HookState.ON, "0.0.60", null))))
            .containsExactly("Nexo", "ItemsAdder", "CraftEngine");
    }

    @Test
    void activeNamesAPluginOnceWhereItFirstWorks() {
        assertThat(HookStatus.active(List.of(new HookStatus("Vault", HookState.NOT_REGISTERED, "1.7", null),
            new HookStatus("PlaceholderAPI", HookState.ON, "2.11", null),
            new HookStatus("Vault", HookState.ON, "1.7", null),
            new HookStatus("PlaceholderAPI", HookState.LOADING, "2.11", null),
            new HookStatus("Vault", HookState.LOADING, "1.7", null),
            new HookStatus("PlaceholderAPI", HookState.ON, "2.11", null))))
            .containsExactly("PlaceholderAPI", "Vault");
    }

    @Test
    void activeOfNoWorkingIntegrationIsEmpty() {
        assertThat(HookStatus.active(List.of())).isEmpty();
        assertThat(HookStatus.active(List.of(new HookStatus("Vault", HookState.FAILED, "1.7", "It broke."),
            new HookStatus("Nexo", HookState.SWITCHED_OFF, null, null)))).isEmpty();
    }

    @Test
    void activeTakesAnyCollectionAndGivesAnUnmodifiableCopy() {
        ArrayDeque<HookStatus> statuses = new ArrayDeque<>();
        statuses.add(new HookStatus("Vault", HookState.ON, "1.7", null));

        List<String> active = HookStatus.active(statuses);
        statuses.addFirst(new HookStatus("Nexo", HookState.ON, "1.0", null));

        assertThat(active).containsExactly("Vault");
        assertThat(HookStatus.active(statuses)).containsExactly("Nexo", "Vault");
        assertThatThrownBy(() -> active.add("Nexo")).isInstanceOf(UnsupportedOperationException.class);
        assertThatThrownBy(() -> HookStatus.active(List.of()).add("Nexo"))
            .isInstanceOf(UnsupportedOperationException.class);
    }

    @Test
    void activeRefusesANullCollectionOrStatus() {
        assertThatThrownBy(() -> HookStatus.active(null))
            .isInstanceOf(NullPointerException.class).hasMessage("statuses");
        assertThatThrownBy(() -> HookStatus.active(
            Arrays.asList(new HookStatus("Vault", HookState.ON, "1.7", null), null)))
            .isInstanceOf(NullPointerException.class).hasMessage("status");
        assertThatThrownBy(() -> HookStatus.active(
            Arrays.asList(null, new HookStatus("Vault", HookState.SWITCHED_OFF, null, null))))
            .isInstanceOf(NullPointerException.class).hasMessage("status");
    }
}
