package so.alaz.taffy.hooks;

import org.bukkit.entity.LivingEntity;
import org.bukkit.plugin.Plugin;
import so.alaz.taffy.platform.ErrorReports;

import java.util.List;

/**
 * Whether two entities are on the same side, combined from the {@link RelationSource}s a plugin names, for a plugin
 * with ally effects or area effects that spare friends. {@link #combine} builds one; a test may implement it.
 *
 * @since 0.4.27
 */
public interface RelationProvider {

    /**
     * How {@code actor} stands to {@code other}. An entity and itself are {@link Relation#NEUTRAL}: an entity is
     * never its own friend. Otherwise each source whose state is {@link HookState#ON} is asked in order, and:
     * <ol>
     *     <li>the first source that answers {@link Relation#FRIENDLY} gives the answer, and the sources after it are
     *     not asked;</li>
     *     <li>otherwise, when a source failed or answered {@link Relation#UNKNOWN}, the answer is
     *     {@link Relation#UNKNOWN};</li>
     *     <li>otherwise, when a source answered {@link Relation#HOSTILE}, the answer is {@link Relation#HOSTILE};</li>
     *     <li>otherwise, also with no source on, it is {@link Relation#NEUTRAL}.</li>
     * </ol>
     * A source fails when its status or its answer throws an exception or a {@link LinkageError} or is {@code null},
     * and a source whose state is {@link HookState#LOADING}, {@link HookState#NOT_VISIBLE},
     * {@link HookState#API_MISSING} or {@link HookState#FAILED} makes the answer unknown without being asked. A
     * source in any other state is not asked and changes nothing. An {@link Error} other than a {@link LinkageError}
     * propagates; nothing else is thrown but the {@link NullPointerException} below.
     *
     * <p>Call it on a thread that owns both entities: on Folia, the thread of their region.
     *
     * @param actor the entity that acts, such as the attacker or the caster
     * @param other the entity it acts on
     * @return the relation
     * @throws NullPointerException if {@code actor} or {@code other} is {@code null}
     */
    Relation between(LivingEntity actor, LivingEntity other);

    /**
     * The status of each source, in the order they are asked, read when called, for the startup log through
     * {@link HookStatus#summary} and for diagnostics. A source whose status throws or is {@code null} reads as
     * {@link HookState#FAILED}, with the version {@code unknown} and the reason {@code Its status could not be read.},
     * and the failure is logged and reported as for {@link #between}. Callable from any thread.
     *
     * @return the statuses
     */
    List<HookStatus> statuses();

    /**
     * A provider over {@code sources}, asked in that order. Each time a source's status or answer throws an
     * exception or a {@link LinkageError} or is {@code null}, the failure is reported to {@code errors} under {@code hook.relations} and logged to the owner's
     * logger as a warning, at most once a minute per source. The provider is thread-safe.
     *
     * @param owner the plugin that asks, whose logger takes the warnings
     * @param errors receives each failure of a source
     * @param sources the sources, asked in this order; none gives a provider that answers
     *     {@link Relation#NEUTRAL} for every pair
     * @return the provider
     * @throws NullPointerException if an argument or a source is {@code null}
     */
    static RelationProvider combine(Plugin owner, ErrorReports errors, List<? extends RelationSource> sources) {
        return new CombinedRelations(owner.getLogger(), errors, sources);
    }
}
