package so.alaz.taffy.metrics;

import org.bukkit.plugin.Plugin;
import org.junit.jupiter.api.Test;
import so.alaz.taffy.platform.ErrorReports;

import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.util.logging.Logger;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatIllegalArgumentException;
import static org.assertj.core.api.Assertions.assertThatIllegalStateException;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

class DownloadSourceTest {

    private static Plugin owner(String channel) {
        Plugin owner = mock(Plugin.class);
        when(owner.getLogger()).thenReturn(Logger.getAnonymousLogger());
        when(owner.getResource(MetricsBuilder.CHANNEL))
            .thenReturn(new ByteArrayInputStream(channel.getBytes(StandardCharsets.UTF_8)));
        return owner;
    }

    @Test
    void theChartReportsTheFirstLineOfTheMarkerInLowercaseWithoutItsSpaces() {
        MetricsBuilder builder = new MetricsBuilder(owner("  Modrinth \nhangar\n"), new ErrorReports(), false)
            .downloadSource();

        MetricChart chart = builder.charts().getFirst();

        assertThat(chart.id).isEqualTo("download_source");
        assertThat(chart.type).isEqualTo(MetricChart.Type.STRING);
        assertThat(chart.stringSupplier).isNotNull();
        assertThat(chart.stringSupplier.get()).isEqualTo("modrinth");
    }

    @Test
    void aJarWithoutTheMarkerOrWithABlankOneReportsOther() {
        Plugin none = mock(Plugin.class);

        assertThat(MetricsBuilder.channel(none)).isEqualTo("other");
        assertThat(MetricsBuilder.channel(owner(""))).isEqualTo("other");
        assertThat(MetricsBuilder.channel(owner("   \n"))).isEqualTo("other");
    }

    @Test
    void aLongPlaceIsCutAtThirtyTwoCharacters() {
        assertThat(MetricsBuilder.channel(owner("a".repeat(40)))).isEqualTo("a".repeat(32));
        assertThat(MetricsBuilder.channel(owner("b".repeat(32)))).isEqualTo("b".repeat(32));
    }

    @Test
    void aMarkerThatCannotBeReadReportsOther() {
        Plugin owner = mock(Plugin.class);
        when(owner.getResource(MetricsBuilder.CHANNEL)).thenReturn(new InputStream() {
            @Override
            public int read() throws IOException {
                throw new IOException("unreadable");
            }
        });

        assertThat(MetricsBuilder.channel(owner)).isEqualTo("other");
    }

    @Test
    void theChartIsAddedOnceAndNotAfterStart() {
        MetricsBuilder builder = new MetricsBuilder(owner("hangar"), new ErrorReports(), false).downloadSource();

        assertThatIllegalArgumentException().isThrownBy(builder::downloadSource)
            .withMessage("duplicate chart id 'download_source'");

        builder.start();

        assertThatIllegalStateException().isThrownBy(builder::downloadSource);
    }
}
