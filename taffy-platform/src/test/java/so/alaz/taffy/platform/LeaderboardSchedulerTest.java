package so.alaz.taffy.platform;

import io.papermc.paper.threadedregions.scheduler.AsyncScheduler;
import io.papermc.paper.threadedregions.scheduler.ScheduledTask;
import org.bukkit.Server;
import org.bukkit.plugin.Plugin;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import so.alaz.taffy.platform.Leaderboard.Entry;
import so.alaz.taffy.test.CapturedLog;

import java.math.BigDecimal;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.TimeUnit;
import java.util.function.Consumer;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

final class LeaderboardSchedulerTest {

    private static final UUID ANN = UUID.fromString("00000000-0000-0000-0000-000000000001");

    private final Plugin plugin = mock(Plugin.class);
    private final Server server = mock(Server.class);
    private final AsyncScheduler async = mock(AsyncScheduler.class);
    private final ScheduledTask paperTask = mock(ScheduledTask.class);
    private final ErrorReports errors = new ErrorReports();
    private final CapturedLog log = new CapturedLog();
    private final Scheduler scheduler;

    LeaderboardSchedulerTest() {
        when(plugin.getServer()).thenReturn(server);
        when(plugin.getName()).thenReturn("Host");
        when(plugin.isEnabled()).thenReturn(true);
        when(server.getAsyncScheduler()).thenReturn(async);
        when(async.runAtFixedRate(eq(plugin), any(), anyLong(), anyLong(), any())).thenReturn(paperTask);
        errors.install((source, error) -> {
        });
        scheduler = new Scheduler(plugin, errors);
    }

    private Leaderboard start() {
        return Leaderboard.start(scheduler, errors, log.logger, "baltop", LeaderboardSettings.DEFAULTS,
            (id, value) -> true,
            () -> CompletableFuture.completedFuture(List.of(new Entry(ANN, "Ann", BigDecimal.TEN))));
    }

    @SuppressWarnings("unchecked")
    private Consumer<ScheduledTask> scheduledRun() {
        ArgumentCaptor<Consumer<ScheduledTask>> run = ArgumentCaptor.forClass(Consumer.class);
        verify(async).runAtFixedRate(eq(plugin), run.capture(), eq(0L), eq(1_000L), eq(TimeUnit.MILLISECONDS));
        return run.getValue();
    }

    @Test
    void startSchedulesOneFixedRateAsyncTaskOfOneSecond() {
        Leaderboard board = start();

        Consumer<ScheduledTask> run = scheduledRun();
        assertThat(board.snapshot().top()).isEmpty();
        run.accept(paperTask);
        assertThat(board.snapshot().top()).containsExactly(new Entry(ANN, "Ann", BigDecimal.TEN));
    }

    @Test
    void startBeforeThePluginIsEnabledThrowsAndSchedulesNothing() {
        when(plugin.isEnabled()).thenReturn(false);

        assertThatThrownBy(this::start)
            .isExactlyInstanceOf(IllegalStateException.class)
            .hasMessage("the scheduler refused the task of the leaderboard baltop; start it while the plugin is "
                + "enabled");
        verify(async, never()).runAtFixedRate(any(), any(), anyLong(), anyLong(), any());
    }

    @Test
    void closeCancelsThePaperTask() {
        Leaderboard board = start();

        board.close();

        verify(paperTask).cancel();
        assertThat(board.snapshot().top()).isEmpty();
    }

    @Test
    void schedulerCloseEndsTheTaskAndTheBoardKeepsItsLastSnapshot() {
        Leaderboard board = start();
        scheduledRun().accept(paperTask);

        scheduler.close();

        verify(paperTask).cancel();
        assertThat(board.snapshot().top()).containsExactly(new Entry(ANN, "Ann", BigDecimal.TEN));
    }
}
