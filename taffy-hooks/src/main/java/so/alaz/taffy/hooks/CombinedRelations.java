package so.alaz.taffy.hooks;

import org.bukkit.entity.LivingEntity;
import so.alaz.taffy.platform.ErrorReports;
import so.alaz.taffy.platform.ThrowLog;

import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import java.util.Set;
import java.util.logging.Logger;

/** The {@link RelationProvider} of {@link RelationProvider#combine}. Thread-safe. */
final class CombinedRelations implements RelationProvider {

    static final String SOURCE = "hook.relations";

    private static final Set<HookState> UNANSWERED = Set.of(HookState.LOADING, HookState.NOT_VISIBLE,
        HookState.API_MISSING, HookState.FAILED);

    private final ErrorReports errors;
    private final ThrowLog throwLog;
    private final List<RelationSource> sources;

    CombinedRelations(Logger logger, ErrorReports errors, List<? extends RelationSource> sources) {
        this.errors = Objects.requireNonNull(errors, "errors");
        this.throwLog = new ThrowLog(Objects.requireNonNull(logger, "logger"));
        this.sources = List.copyOf(sources);
    }

    @Override
    public Relation between(LivingEntity actor, LivingEntity other) {
        Objects.requireNonNull(actor, "actor");
        Objects.requireNonNull(other, "other");
        if (actor.equals(other)) {
            return Relation.NEUTRAL;
        }
        boolean unknown = false;
        boolean hostile = false;
        for (RelationSource source : sources) {
            HookStatus status = status(source);
            if (status == null || UNANSWERED.contains(status.state())) {
                unknown = true;
                continue;
            }
            if (status.state() != HookState.ON) {
                continue;
            }
            Relation answer;
            try {
                answer = source.between(actor, other);
            } catch (Exception | LinkageError ex) {
                fail(source, "could not tell how two entities stand to each other (" + ex + ")", ex);
                unknown = true;
                continue;
            }
            if (answer == null) {
                fail(source, "answered null for how two entities stand to each other",
                    new IllegalStateException(name(source) + " answered null"));
                unknown = true;
            } else if (answer == Relation.FRIENDLY) {
                return Relation.FRIENDLY;
            } else if (answer == Relation.UNKNOWN) {
                unknown = true;
            } else if (answer == Relation.HOSTILE) {
                hostile = true;
            }
        }
        if (unknown) {
            return Relation.UNKNOWN;
        }
        return hostile ? Relation.HOSTILE : Relation.NEUTRAL;
    }

    @Override
    public List<HookStatus> statuses() {
        List<HookStatus> statuses = new ArrayList<>(sources.size());
        for (RelationSource source : sources) {
            HookStatus status = status(source);
            statuses.add(status != null ? status : new HookStatus(name(source), HookState.FAILED, "unknown",
                "Its status could not be read."));
        }
        return List.copyOf(statuses);
    }

    // A status that throws, or a null status, is logged and reported, and gives null.
    private HookStatus status(RelationSource source) {
        HookStatus status;
        try {
            status = source.status();
        } catch (Exception | LinkageError ex) {
            fail(source, "could not give its status (" + ex + ")", ex);
            return null;
        }
        if (status == null) {
            fail(source, "gave no status", new IllegalStateException(name(source) + " gave no status"));
        }
        return status;
    }

    private void fail(RelationSource source, String what, Throwable thrown) {
        String name = name(source);
        throwLog.warn("relations " + name, "The relation source " + name + " " + what + ".", thrown);
        errors.report(SOURCE, thrown);
    }

    private static String name(RelationSource source) {
        try {
            String name = source.name();
            return name == null || name.isBlank() ? source.getClass().getName() : name;
        } catch (Exception | LinkageError ex) {
            return source.getClass().getName();
        }
    }
}
