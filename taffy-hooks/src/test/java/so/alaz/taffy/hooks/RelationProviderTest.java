package so.alaz.taffy.hooks;

import org.bukkit.entity.LivingEntity;
import org.bukkit.plugin.Plugin;
import org.junit.jupiter.api.Test;
import so.alaz.taffy.platform.ErrorReports;
import so.alaz.taffy.test.CapturedLog;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.function.BiFunction;
import java.util.function.Supplier;
import java.util.logging.Level;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

final class RelationProviderTest {

    private record Report(String source, Throwable error) {
    }

    private static final class Source implements RelationSource {

        private final String name;
        private final Supplier<HookStatus> status;
        private final BiFunction<LivingEntity, LivingEntity, Relation> answer;
        private int asked;

        Source(String name, HookState state, Relation answer) {
            this(name, () -> new HookStatus(name, state, "1.0", null), (actor, other) -> answer);
        }

        Source(String name, Supplier<HookStatus> status, BiFunction<LivingEntity, LivingEntity, Relation> answer) {
            this.name = name;
            this.status = status;
            this.answer = answer;
        }

        @Override
        public String name() {
            return name;
        }

        @Override
        public HookStatus status() {
            return status.get();
        }

        @Override
        public Relation between(LivingEntity actor, LivingEntity other) {
            asked++;
            return answer.apply(actor, other);
        }
    }

    private final CapturedLog log = new CapturedLog();
    private final ErrorReports errors = new ErrorReports();
    private final List<Report> reports = new ArrayList<>();
    private final LivingEntity actor = mock(LivingEntity.class);
    private final LivingEntity other = mock(LivingEntity.class);

    RelationProviderTest() {
        errors.install((source, error) -> reports.add(new Report(source, error)));
    }

    private RelationProvider provider(RelationSource... sources) {
        Plugin owner = mock(Plugin.class);
        when(owner.getLogger()).thenReturn(log.logger);
        return RelationProvider.combine(owner, errors, Arrays.asList(sources));
    }

    private static Source on(String name, Relation answer) {
        return new Source(name, HookState.ON, answer);
    }

    @Test
    void aFriendlyAnswerWinsAndTheSourcesAfterItAreNotAsked() {
        Source hostile = on("Factions", Relation.HOSTILE);
        Source friendly = on("Parties", Relation.FRIENDLY);
        Source after = on("Towns", Relation.UNKNOWN);

        assertThat(provider(hostile, friendly, after).between(actor, other)).isEqualTo(Relation.FRIENDLY);
        assertThat(hostile.asked).isEqualTo(1);
        assertThat(after.asked).isZero();
    }

    @Test
    void aFriendlyAnswerWinsOverAFailureBeforeIt() {
        Source broken = new Source("Factions", () -> new HookStatus("Factions", HookState.ON, "1.0", null),
            (a, o) -> {
                throw new IllegalStateException("database gone");
            });

        assertThat(provider(broken, on("Parties", Relation.FRIENDLY)).between(actor, other))
            .isEqualTo(Relation.FRIENDLY);
    }

    @Test
    void anUnknownAnswerWinsOverHostileAndNeutral() {
        assertThat(provider(on("Teams", Relation.HOSTILE), on("Parties", Relation.UNKNOWN), on("Towns",
            Relation.NEUTRAL)).between(actor, other)).isEqualTo(Relation.UNKNOWN);
        assertThat(log.records).isEmpty();
        assertThat(reports).isEmpty();
    }

    @Test
    void aHostileAnswerWinsOverNeutral() {
        assertThat(provider(on("Teams", Relation.NEUTRAL), on("Factions", Relation.HOSTILE)).between(actor, other))
            .isEqualTo(Relation.HOSTILE);
    }

    @Test
    void neutralAnswersAndNoSourceAreNeutral() {
        assertThat(provider(on("Teams", Relation.NEUTRAL)).between(actor, other)).isEqualTo(Relation.NEUTRAL);
        assertThat(provider().between(actor, other)).isEqualTo(Relation.NEUTRAL);
        assertThat(provider().statuses()).isEmpty();
    }

    @Test
    void anEntityAndItselfAreNeutralWithoutAskingASource() {
        Source friendly = on("Parties", Relation.FRIENDLY);

        assertThat(provider(friendly).between(actor, actor)).isEqualTo(Relation.NEUTRAL);
        assertThat(friendly.asked).isZero();
    }

    @Test
    void aSourceThatIsNotOnIsNotAsked() {
        for (HookState state : List.of(HookState.SWITCHED_OFF, HookState.NOT_INSTALLED, HookState.NOT_ENABLED,
            HookState.NOT_REGISTERED)) {
            Source off = new Source("Parties", state, Relation.FRIENDLY);

            assertThat(provider(off, on("Teams", Relation.HOSTILE)).between(actor, other)).as(state.name())
                .isEqualTo(Relation.HOSTILE);
            assertThat(off.asked).isZero();
        }
        assertThat(reports).isEmpty();
    }

    @Test
    void aLoadingOrBrokenSourceMakesTheAnswerUnknownWithoutBeingAsked() {
        for (HookState state : List.of(HookState.LOADING, HookState.NOT_VISIBLE, HookState.API_MISSING,
            HookState.FAILED)) {
            Source broken = new Source("Parties", state, Relation.HOSTILE);

            assertThat(provider(broken, on("Teams", Relation.HOSTILE)).between(actor, other)).as(state.name())
                .isEqualTo(Relation.UNKNOWN);
            assertThat(broken.asked).isZero();
        }
        assertThat(reports).isEmpty();
    }

    @Test
    void anAnswerThatThrowsIsLoggedReportedAndUnknown() {
        IllegalStateException gone = new IllegalStateException("database gone");
        Source broken = new Source("Factions", () -> new HookStatus("Factions", HookState.ON, "1.0", null),
            (a, o) -> {
                throw gone;
            });

        assertThat(provider(broken, on("Teams", Relation.HOSTILE)).between(actor, other))
            .isEqualTo(Relation.UNKNOWN);
        assertThat(reports).containsExactly(new Report("hook.relations", gone));
        assertThat(log.records).singleElement().satisfies(record -> {
            assertThat(record.getLevel()).isEqualTo(Level.WARNING);
            assertThat(record.getMessage()).isEqualTo("The relation source Factions could not tell how two entities"
                + " stand to each other (" + gone + ").");
            assertThat(record.getThrown()).isSameAs(gone);
        });
    }

    @Test
    void aLinkageErrorIsAFailure() {
        Source broken = new Source("Factions", () -> new HookStatus("Factions", HookState.ON, "1.0", null),
            (a, o) -> {
                throw new NoSuchMethodError("Faction.getRelationTo");
            });

        assertThat(provider(broken).between(actor, other)).isEqualTo(Relation.UNKNOWN);
        assertThat(reports).singleElement().satisfies(report ->
            assertThat(report.error()).isInstanceOf(NoSuchMethodError.class));
    }

    @Test
    void aNullAnswerIsAFailure() {
        Source empty = new Source("Parties", () -> new HookStatus("Parties", HookState.ON, "1.0", null),
            (a, o) -> null);

        assertThat(provider(empty).between(actor, other)).isEqualTo(Relation.UNKNOWN);
        assertThat(reports).singleElement().satisfies(report -> {
            assertThat(report.source()).isEqualTo("hook.relations");
            assertThat(report.error()).isInstanceOf(IllegalStateException.class).hasMessage("Parties answered null");
        });
        assertThat(log.records).singleElement().satisfies(record -> assertThat(record.getMessage())
            .isEqualTo("The relation source Parties answered null for how two entities stand to each other."));
    }

    @Test
    void aStatusThatThrowsOrIsNullIsAFailureAndReadsAsFailed() {
        IllegalStateException broken = new IllegalStateException("not loaded");
        Source throwing = new Source("Parties", () -> {
            throw broken;
        }, (a, o) -> Relation.FRIENDLY);
        Source empty = new Source("Towns", () -> null, (a, o) -> Relation.FRIENDLY);
        RelationProvider provider = provider(throwing, empty);

        assertThat(provider.between(actor, other)).isEqualTo(Relation.UNKNOWN);
        assertThat(throwing.asked).isZero();
        assertThat(empty.asked).isZero();
        assertThat(provider.statuses()).extracting(HookStatus::line).containsExactly(
            "Parties unknown could not be hooked. Its status could not be read.",
            "Towns unknown could not be hooked. Its status could not be read.");
        assertThat(reports).extracting(Report::source).containsOnly("hook.relations");
        assertThat(reports.getFirst().error()).isSameAs(broken);
        assertThat(reports.get(1).error()).hasMessage("Towns gave no status");
    }

    @Test
    void aSourceThatKeepsFailingIsLoggedOnceAMinuteAndReportedEachTime() {
        Source broken = new Source("Factions", () -> new HookStatus("Factions", HookState.ON, "1.0", null),
            (a, o) -> {
                throw new IllegalStateException("database gone");
            });
        RelationProvider provider = provider(broken);

        provider.between(actor, other);
        provider.between(actor, other);
        provider.between(actor, other);

        assertThat(log.records).hasSize(1);
        assertThat(reports).hasSize(3);
    }

    @Test
    void aSourceWhoseNameThrowsOrIsBlankIsNamedByItsClass() {
        RelationSource nameless = new RelationSource() {
            @Override
            public String name() {
                throw new IllegalStateException("no name");
            }

            @Override
            public HookStatus status() {
                return null;
            }

            @Override
            public Relation between(LivingEntity a, LivingEntity o) {
                return Relation.NEUTRAL;
            }
        };
        Source blank = new Source(" ", () -> null, (a, o) -> Relation.NEUTRAL);

        assertThat(provider(nameless, blank).statuses()).extracting(HookStatus::plugin)
            .containsExactly(nameless.getClass().getName(), Source.class.getName());
    }

    @Test
    void aNullAnswerFromASourceWhoseNameThrowsIsNamedByItsClass() {
        RelationSource nameless = new RelationSource() {
            @Override
            public String name() {
                throw new IllegalStateException("no name");
            }

            @Override
            public HookStatus status() {
                return new HookStatus("Parties", HookState.ON, "1.0", null);
            }

            @Override
            public Relation between(LivingEntity a, LivingEntity o) {
                return null;
            }
        };

        assertThat(provider(nameless).between(actor, other)).isEqualTo(Relation.UNKNOWN);
        assertThat(reports).singleElement().satisfies(report -> assertThat(report.error())
            .hasMessage(nameless.getClass().getName() + " answered null"));
    }

    @Test
    void anErrorThatIsNotALinkageErrorPropagates() {
        Source broken = new Source("Factions", () -> new HookStatus("Factions", HookState.ON, "1.0", null),
            (a, o) -> {
                throw new AssertionError("bug");
            });

        assertThatThrownBy(() -> provider(broken).between(actor, other)).isInstanceOf(AssertionError.class);
    }

    @Test
    void statusesListEachSourceInOrder() {
        HookStatus teams = new HookStatus("Scoreboard teams", HookState.ON, "26.1", null);
        HookStatus parties = new HookStatus("Parties", HookState.NOT_INSTALLED, null, null);

        assertThat(provider(new Source("Scoreboard teams", () -> teams, (a, o) -> Relation.NEUTRAL),
            new Source("Parties", () -> parties, (a, o) -> Relation.NEUTRAL)).statuses())
            .containsExactly(teams, parties);
    }

    @Test
    void aNullArgumentThrows() {
        RelationProvider provider = provider();
        Plugin owner = mock(Plugin.class);
        when(owner.getLogger()).thenReturn(log.logger);

        assertThatThrownBy(() -> provider.between(null, other)).isInstanceOf(NullPointerException.class)
            .hasMessage("actor");
        assertThatThrownBy(() -> provider.between(actor, null)).isInstanceOf(NullPointerException.class)
            .hasMessage("other");
        assertThatThrownBy(() -> RelationProvider.combine(owner, null, List.of()))
            .isInstanceOf(NullPointerException.class).hasMessage("errors");
        assertThatThrownBy(() -> RelationProvider.combine(owner, errors, Arrays.asList((RelationSource) null)))
            .isInstanceOf(NullPointerException.class);
        assertThatThrownBy(() -> RelationProvider.combine(null, errors, List.of()))
            .isInstanceOf(NullPointerException.class);
    }
}
