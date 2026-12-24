package so.alaz.taffy.hooks;

import org.bukkit.Bukkit;
import org.bukkit.entity.LivingEntity;
import org.bukkit.entity.Player;
import org.bukkit.scoreboard.Scoreboard;
import org.bukkit.scoreboard.ScoreboardManager;
import org.bukkit.scoreboard.Team;
import org.jetbrains.annotations.Nullable;

import java.util.Objects;
import java.util.function.Supplier;

/**
 * Scoreboard teams as a {@link RelationSource}. The teams are read from the actor's scoreboard:
 * {@link Player#getScoreboard()} for a player, which is the main scoreboard unless a plugin set another, and the
 * main scoreboard for any other entity. Two entities on one counted team are {@link Relation#FRIENDLY}, two entities
 * each on a different counted team are {@link Relation#HOSTILE}, and every other pair, such as one with an entity on
 * no team, is {@link Relation#NEUTRAL}. Which teams count is the {@link Counted} rule. Before the server has a main
 * scoreboard, which it has once its first world has loaded, a pair whose actor is not a player is
 * {@link Relation#UNKNOWN}.
 *
 * <p>An entity's team is the team of its scoreboard entry, also for a non-player entity while Paper's world setting
 * {@code scoreboards.allow-non-player-entities-on-scoreboards} is off. The server's own friendly fire reads the
 * attacker's scoreboard for a direct hit and the target's for an arrow, a tamed wolf or an explosion, so the two can
 * differ while players have scoreboards of their own. Folia does not support the scoreboard API: there a team change
 * made on another thread may not be seen at once, and a read that throws makes the answer unknown.
 *
 * <p>Its status is always {@link HookState#ON}, with the server's Minecraft version. Thread-safe; {@link #between}
 * runs on a thread that owns both entities.
 *
 * @since 0.4.27
 */
public final class ScoreboardTeams implements RelationSource {

    /** Which scoreboard teams put their members on one side. */
    public enum Counted {
        /** Only a team whose members cannot hurt each other, with friendly fire off. */
        FRIENDLY_FIRE_OFF,
        /** Every team. */
        ALL
    }

    /** The name of the source. */
    public static final String NAME = "Scoreboard teams";

    private final Counted counted;
    private final Supplier<@Nullable Scoreboard> main;
    private final Supplier<String> version;

    /**
     * Teams of the running server. The server is read only when the source is asked, so it may be built before
     * the server has loaded its worlds.
     *
     * @param counted which teams count
     * @throws NullPointerException if {@code counted} is {@code null}
     */
    public ScoreboardTeams(Counted counted) {
        this(Objects.requireNonNull(counted, "counted"), () -> {
            ScoreboardManager manager = Bukkit.getScoreboardManager();
            return manager == null ? null : manager.getMainScoreboard();
        }, Bukkit::getMinecraftVersion);
    }

    ScoreboardTeams(Counted counted, Supplier<@Nullable Scoreboard> main, Supplier<String> version) {
        this.counted = Objects.requireNonNull(counted, "counted");
        this.main = main;
        this.version = version;
    }

    /**
     * Which teams this source counts.
     *
     * @return the rule
     */
    public Counted counted() {
        return counted;
    }

    @Override
    public String name() {
        return NAME;
    }

    @Override
    public HookStatus status() {
        return new HookStatus(NAME, HookState.ON, version.get(), null);
    }

    @Override
    public Relation between(LivingEntity actor, LivingEntity other) {
        Scoreboard board = actor instanceof Player player ? player.getScoreboard() : main.get();
        if (board == null) {
            return Relation.UNKNOWN;
        }
        Team mine = board.getEntityTeam(actor);
        if (mine == null || !counts(mine)) {
            return Relation.NEUTRAL;
        }
        Team theirs = board.getEntityTeam(other);
        if (theirs == null) {
            return Relation.NEUTRAL;
        }
        if (mine.getName().equals(theirs.getName())) {
            return Relation.FRIENDLY;
        }
        return counts(theirs) ? Relation.HOSTILE : Relation.NEUTRAL;
    }

    private boolean counts(Team team) {
        return counted == Counted.ALL || !team.allowFriendlyFire();
    }
}
