package so.alaz.taffy.hooks;

import org.bukkit.entity.LivingEntity;
import org.bukkit.entity.Player;
import org.bukkit.scoreboard.Scoreboard;
import org.bukkit.scoreboard.Team;
import org.junit.jupiter.api.Test;
import so.alaz.taffy.hooks.ScoreboardTeams.Counted;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

final class ScoreboardTeamsTest {

    private final Scoreboard main = mock(Scoreboard.class);
    private final LivingEntity actor = mock(LivingEntity.class);
    private final LivingEntity other = mock(LivingEntity.class);

    private ScoreboardTeams source(Counted counted) {
        return new ScoreboardTeams(counted, () -> main, () -> "26.1.2");
    }

    private static Team team(String name, boolean friendlyFire) {
        Team team = mock(Team.class);
        when(team.getName()).thenReturn(name);
        when(team.allowFriendlyFire()).thenReturn(friendlyFire);
        return team;
    }

    private void on(Scoreboard board, LivingEntity entity, Team team) {
        when(board.getEntityTeam(entity)).thenReturn(team);
    }

    @Test
    void twoMembersOfOneTeamWithFriendlyFireOffAreFriendly() {
        Team red = team("red", false);
        on(main, actor, red);
        on(main, other, team("red", false));

        assertThat(source(Counted.FRIENDLY_FIRE_OFF).between(actor, other)).isEqualTo(Relation.FRIENDLY);
    }

    @Test
    void membersOfTwoCountedTeamsAreHostile() {
        on(main, actor, team("red", false));
        on(main, other, team("blue", false));

        assertThat(source(Counted.FRIENDLY_FIRE_OFF).between(actor, other)).isEqualTo(Relation.HOSTILE);
    }

    @Test
    void aTeamWithFriendlyFireOnCountsOnlyUnderAll() {
        on(main, actor, team("red", true));
        on(main, other, team("red", true));

        assertThat(source(Counted.FRIENDLY_FIRE_OFF).between(actor, other)).isEqualTo(Relation.NEUTRAL);
        assertThat(source(Counted.ALL).between(actor, other)).isEqualTo(Relation.FRIENDLY);
    }

    @Test
    void anOtherOnAnUncountedTeamIsNeutral() {
        on(main, actor, team("red", false));
        on(main, other, team("blue", true));

        assertThat(source(Counted.FRIENDLY_FIRE_OFF).between(actor, other)).isEqualTo(Relation.NEUTRAL);
        assertThat(source(Counted.ALL).between(actor, other)).isEqualTo(Relation.HOSTILE);
    }

    @Test
    void anEntityOnNoTeamIsNeutral() {
        on(main, other, team("red", false));
        assertThat(source(Counted.ALL).between(actor, other)).isEqualTo(Relation.NEUTRAL);

        on(main, actor, team("red", false));
        assertThat(source(Counted.ALL).between(actor, mock(LivingEntity.class))).isEqualTo(Relation.NEUTRAL);
    }

    @Test
    void aPlayerActorIsReadOnTheirOwnScoreboard() {
        Player player = mock(Player.class);
        Scoreboard own = mock(Scoreboard.class);
        when(player.getScoreboard()).thenReturn(own);
        on(own, player, team("red", false));
        on(own, other, team("red", false));
        on(main, player, team("red", false));
        on(main, other, team("blue", false));

        assertThat(source(Counted.FRIENDLY_FIRE_OFF).between(player, other)).isEqualTo(Relation.FRIENDLY);
    }

    @Test
    void noMainScoreboardIsUnknownForAnEntityThatIsNotAPlayer() {
        ScoreboardTeams early = new ScoreboardTeams(Counted.ALL, () -> null, () -> "26.1.2");

        assertThat(early.between(actor, other)).isEqualTo(Relation.UNKNOWN);
    }

    @Test
    void itIsAlwaysOnWithTheServerVersion() {
        ScoreboardTeams teams = source(Counted.ALL);

        assertThat(teams.name()).isEqualTo("Scoreboard teams");
        assertThat(teams.status()).isEqualTo(new HookStatus("Scoreboard teams", HookState.ON, "26.1.2", null));
        assertThat(teams.counted()).isEqualTo(Counted.ALL);
    }

    @Test
    void aNullRuleThrows() {
        assertThatThrownBy(() -> new ScoreboardTeams(null)).isInstanceOf(NullPointerException.class)
            .hasMessage("counted");
    }
}
