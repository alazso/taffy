package so.alaz.taffy.hooks;

import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

final class RegionLookupTest {

    @Test
    void anAvailableLookupKeepsACopyOfItsIdsThatCannotBeChanged() {
        List<String> ids = new ArrayList<>(List.of("spawn", "market"));

        RegionLookup found = RegionLookup.available(ids);
        ids.add("harbour");

        assertThat(found.status()).isEqualTo(RegionLookup.Status.AVAILABLE);
        assertThat(found.ids()).containsExactly("spawn", "market");
        assertThatThrownBy(() -> found.ids().add("other")).isInstanceOf(UnsupportedOperationException.class);
    }

    @Test
    void anAvailableLookupMayHoldNoIds() {
        assertThat(RegionLookup.available(List.of()).ids()).isEmpty();
    }

    @Test
    void theUnavailableAndFailedResultsHoldNoIds() {
        assertThat(RegionLookup.unavailable()).isEqualTo(new RegionLookup(RegionLookup.Status.UNAVAILABLE, List.of()));
        assertThat(RegionLookup.failed()).isEqualTo(new RegionLookup(RegionLookup.Status.FAILED, List.of()));
    }

    @Test
    void aLookupThatDidNotAnswerRefusesIds() {
        assertThatThrownBy(() -> new RegionLookup(RegionLookup.Status.FAILED, List.of("spawn")))
            .isInstanceOf(IllegalArgumentException.class)
            .hasMessage("a lookup with status FAILED holds no region ids");
        assertThatThrownBy(() -> new RegionLookup(RegionLookup.Status.UNAVAILABLE, List.of("spawn")))
            .isInstanceOf(IllegalArgumentException.class)
            .hasMessage("a lookup with status UNAVAILABLE holds no region ids");
    }

    @Test
    void aLookupRefusesAMissingStatusIdListOrId() {
        assertThatThrownBy(() -> new RegionLookup(null, List.of()))
            .isInstanceOf(NullPointerException.class)
            .hasMessage("status");
        assertThatThrownBy(() -> RegionLookup.available(null))
            .isInstanceOf(NullPointerException.class)
            .hasMessage("ids");
        assertThatThrownBy(() -> RegionLookup.available(Arrays.asList("spawn", null)))
            .isInstanceOf(NullPointerException.class);
    }
}
