package so.alaz.taffy.hooks;

import org.bukkit.entity.LivingEntity;

/**
 * One place that knows which side an entity is on, such as scoreboard teams or a party, faction or claim plugin. A
 * {@link RelationProvider} asks its sources and combines their answers. {@link ScoreboardTeams} is the source Taffy
 * ships, and a plugin may implement one over its own data.
 *
 * @since 0.4.27
 */
public interface RelationSource {

    /**
     * The name of the source as the server owner sees it in the log and in diagnostics, such as
     * {@code Scoreboard teams}.
     *
     * @return the name
     */
    String name();

    /**
     * The state of the source now. A {@link RelationProvider} asks a source only while its state is
     * {@link HookState#ON}, and a source whose state is {@link HookState#LOADING}, {@link HookState#NOT_VISIBLE},
     * {@link HookState#API_MISSING} or {@link HookState#FAILED} makes its answer unknown. Called from any thread.
     *
     * @return the state
     */
    HookStatus status();

    /**
     * How {@code actor} stands to {@code other}. Called on a thread that owns both entities, and never with an
     * entity and itself. It may throw: a {@link RelationProvider} counts that as a failure.
     *
     * @param actor the entity that acts, such as the attacker or the caster
     * @param other the entity it acts on
     * @return the relation, {@link Relation#UNKNOWN} when the source cannot tell
     */
    Relation between(LivingEntity actor, LivingEntity other);
}
