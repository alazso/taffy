package so.alaz.taffy.platform;

import net.kyori.adventure.key.InvalidKeyException;
import net.kyori.adventure.key.Key;
import net.kyori.adventure.sound.Sound;
import org.bukkit.entity.Player;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import so.alaz.taffy.test.JvmDefaults;

import java.util.Set;
import java.util.function.Predicate;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.assertj.core.api.Assertions.within;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;

class SoundsTest {

    private static final Predicate<Key> NO_REGISTRY = key -> {
        throw new AssertionError("the registry was read for " + key);
    };

    @Test
    void blankSpecIsAValidNoOp() {
        assertThat(Sounds.isValid("")).isTrue();
        assertThat(Sounds.isValid("   ")).isTrue();
    }

    @Test
    void aNullSpecIsReadAsBlank() {
        Player player = mock(Player.class);

        assertThat(Sounds.isValid(null)).isTrue();
        Sounds.play(player, null);

        verifyNoInteractions(player);
    }

    @Test
    void keyIsCheckedInLowerCase() {
        assertThat(Sounds.isValid("minecraft:entity.player.levelup")).isTrue();
        assertThat(Sounds.isValid("MINECRAFT:ENTITY.PLAYER.LEVELUP 1 1")).isTrue();
        assertThat(Sounds.isValid("entity.player.levelup")).isTrue();   // the namespace defaults to minecraft
    }

    @Test
    void keyIsLowerCasedTheSameUnderATurkishDefaultLocale() throws Exception {
        Player player = mock(Player.class);

        JvmDefaults.withLocale(JvmDefaults.TURKISH, () -> {
            assertThat(Sounds.isValid("MINECRAFT:ENTITY.ITEM.PICKUP")).isTrue();
            Sounds.play(player, "ENTITY.ITEM.PICKUP");
        });

        assertThat(played(player).name()).isEqualTo(Key.key("minecraft", "entity.item.pickup"));
    }

    @Test
    void unparseableKeyIsInvalid() {
        assertThat(Sounds.isValid("bad$key")).isFalse();
        assertThat(Sounds.isValid("minecraft:a:b 1 1")).isFalse();
    }

    @Test
    void volumeAndPitchAreNotChecked() {
        assertThat(Sounds.isValid("minecraft:block.note_block.pling loud high")).isTrue();
    }

    @Test
    void playingABlankSpecSendsNothing() {
        Player player = mock(Player.class);

        Sounds.play(player, "");
        Sounds.play(player, "   ");

        verifyNoInteractions(player);
    }

    @Test
    void playSendsTheLowerCasedKeyWithTheParsedVolumeAndPitch() {
        Player player = mock(Player.class);

        Sounds.play(player, "  MINECRAFT:ENTITY.PLAYER.LEVELUP   0.5 2 ");

        Sound sound = played(player);
        assertThat(sound.name()).isEqualTo(Key.key("minecraft", "entity.player.levelup"));
        assertThat(sound.source()).isEqualTo(Sound.Source.MASTER);
        assertThat(sound.volume()).isEqualTo(0.5f);
        assertThat(sound.pitch()).isEqualTo(2f);
    }

    @Test
    void aVolumeOrPitchThatIsMissingOrNotANumberIsOne() {
        Player words = mock(Player.class);
        Player keyOnly = mock(Player.class);
        Player volumeOnly = mock(Player.class);

        Sounds.play(words, "block.note_block.pling loud high");
        Sounds.play(keyOnly, "block.note_block.pling");
        Sounds.play(volumeOnly, "block.note_block.pling 0.25");

        assertThat(played(words).volume()).isEqualTo(1f);
        assertThat(played(words).pitch()).isEqualTo(1f);
        assertThat(played(words).name()).isEqualTo(Key.key("minecraft", "block.note_block.pling"));
        assertThat(played(keyOnly).volume()).isEqualTo(1f);
        assertThat(played(keyOnly).pitch()).isEqualTo(1f);
        assertThat(played(volumeOnly).volume()).isEqualTo(0.25f);
        assertThat(played(volumeOnly).pitch()).isEqualTo(1f);
    }

    @Test
    void playingAnUnparseableKeyThrowsAndSendsNothing() {
        Player player = mock(Player.class);

        assertThatThrownBy(() -> Sounds.play(player, "bad$key 1 1")).isInstanceOf(InvalidKeyException.class);
        assertThatThrownBy(() -> Sounds.play(player, "minecraft:a:b")).isInstanceOf(InvalidKeyException.class);

        verifyNoInteractions(player);
    }

    @Test
    void aMinecraftKeyIsKnownOnlyWhenTheSoundRegistryHoldsIt() {
        Predicate<Key> registered = Set.of(Key.key("minecraft", "entity.player.levelup"))::contains;

        assertThat(Sounds.isKnown("minecraft:entity.player.levelup", registered)).isTrue();
        assertThat(Sounds.isKnown("  ENTITY.PLAYER.LEVELUP 0.5 2", registered)).isTrue();
        assertThat(Sounds.isKnown("minecraft:entity.player.levelup loud high", registered)).isTrue();
        assertThat(Sounds.isKnown("minecraft:entity.player.level_up", registered)).isFalse();
    }

    @Test
    void aBukkitEnumNameIsValidButNotKnown() {
        Predicate<Key> registered = Set.of(Key.key("minecraft", "entity.player.levelup"))::contains;

        assertThat(Sounds.isValid("ENTITY_PLAYER_LEVELUP")).isTrue();
        assertThat(Sounds.isKnown("ENTITY_PLAYER_LEVELUP", registered)).isFalse();
    }

    @Test
    void aKeyOutsideTheMinecraftNamespaceIsKnownWithoutReadingTheRegistry() {
        assertThat(Sounds.isKnown("mypack:shop.open 1 1", NO_REGISTRY)).isTrue();
        assertThat(Sounds.isKnown("mypack:shop.open 1 1")).isTrue();
    }

    @Test
    void aBlankOrNullSpecIsKnownAndAnUnparseableKeyIsNotWithoutReadingTheRegistry() {
        assertThat(Sounds.isKnown(null, NO_REGISTRY)).isTrue();
        assertThat(Sounds.isKnown("", NO_REGISTRY)).isTrue();
        assertThat(Sounds.isKnown("   ", NO_REGISTRY)).isTrue();
        assertThat(Sounds.isKnown("bad$key", NO_REGISTRY)).isFalse();
        assertThat(Sounds.isKnown("minecraft:a:b 1 1", NO_REGISTRY)).isFalse();
        assertThat(Sounds.isKnown(null)).isTrue();
        assertThat(Sounds.isKnown("bad$key")).isFalse();
    }

    @Test
    void aProgressOfZeroPlaysTheSpecPitchAndOnePlaysThePitchPlusTheRise() {
        Player start = mock(Player.class);
        Player middle = mock(Player.class);
        Player end = mock(Player.class);

        Sounds.play(start, "BLOCK.NOTE_BLOCK.HAT 0.6 0.8 0.8", 0);
        Sounds.play(middle, "BLOCK.NOTE_BLOCK.HAT 0.6 0.8 0.8", 0.5);
        Sounds.play(end, "BLOCK.NOTE_BLOCK.HAT 0.6 0.8 0.8", 1);

        assertThat(played(start).pitch()).isCloseTo(0.8f, within(1e-6f));
        assertThat(played(middle).pitch()).isCloseTo(1.2f, within(1e-6f));
        assertThat(played(end).pitch()).isCloseTo(1.6f, within(1e-6f));
        assertThat(played(end).name()).isEqualTo(Key.key("minecraft", "block.note_block.hat"));
        assertThat(played(end).source()).isEqualTo(Sound.Source.MASTER);
        assertThat(played(end).volume()).isEqualTo(0.6f);
    }

    @Test
    void aNegativeRiseLowersThePitch() {
        assertThat(rampedPitch("x 1 1.5 -0.5", 1)).isCloseTo(1.0f, within(1e-6f));
        assertThat(rampedPitch("x 1 1.5 -0.5", 0.5)).isCloseTo(1.25f, within(1e-6f));
    }

    @Test
    void theRampedPitchIsClampedToTheClientRange() {
        assertThat(rampedPitch("x 1 1.8 0.8", 1)).isEqualTo(2.0f);
        assertThat(rampedPitch("x 1 0.8 -0.8", 1)).isEqualTo(0.5f);
        assertThat(rampedPitch("x 1 3", 0)).isEqualTo(2.0f);
        assertThat(rampedPitch("x 1 0.1", 0)).isEqualTo(0.5f);
    }

    @Test
    void aProgressOutsideZeroToOneOrNaNIsClamped() {
        assertThat(rampedPitch("x 1 1 0.5", -1)).isEqualTo(1.0f);
        assertThat(rampedPitch("x 1 1 0.5", 2)).isEqualTo(1.5f);
        assertThat(rampedPitch("x 1 1 0.5", Double.POSITIVE_INFINITY)).isEqualTo(1.5f);
        assertThat(rampedPitch("x 1 1 0.5", Double.NEGATIVE_INFINITY)).isEqualTo(1.0f);
        assertThat(rampedPitch("x 1 1.2 0.5", Double.NaN)).isCloseTo(1.2f, within(1e-6f));
    }

    @Test
    void aRiseThatIsMissingOrNotAFiniteNumberIsZero() {
        for (String spec : new String[] {"x 1 1.2", "x 1 1.2 high", "x 1 1.2 NaN", "x 1 1.2 Infinity"}) {
            assertThat(rampedPitch(spec, 1)).as(spec).isCloseTo(1.2f, within(1e-6f));
        }
    }

    @Test
    void aPitchThatIsMissingOrNotANumberIsOneAndAnInfiniteOneIsClampedInTheRampedForm() {
        Player keyOnly = mock(Player.class);
        Player volumeOnly = mock(Player.class);

        Sounds.play(keyOnly, "x", 1);
        Sounds.play(volumeOnly, "x 0.5", 1);

        assertThat(played(keyOnly).pitch()).isEqualTo(1f);
        assertThat(played(keyOnly).volume()).isEqualTo(1f);
        assertThat(played(volumeOnly).pitch()).isEqualTo(1f);
        assertThat(played(volumeOnly).volume()).isEqualTo(0.5f);
        assertThat(rampedPitch("x 1 NaN 0.5", 1)).isEqualTo(1.5f);
        assertThat(rampedPitch("x 1 high 0.5", 1)).isEqualTo(1.5f);
        assertThat(rampedPitch("x 1 Infinity 0.5", 1)).isEqualTo(2.0f);
        assertThat(rampedPitch("x 1 -Infinity", 0)).isEqualTo(0.5f);
    }

    @Test
    void playWithoutProgressIgnoresTheRiseAndDoesNotClamp() {
        Player high = mock(Player.class);
        Player rising = mock(Player.class);

        Sounds.play(high, "x 1 3 0.5");
        Sounds.play(rising, "x 1 0.8 0.8");

        assertThat(played(high).pitch()).isEqualTo(3f);
        assertThat(played(rising).pitch()).isEqualTo(0.8f);
    }

    @Test
    void aNullOrBlankSpecPlaysNothingInTheRampedForm() {
        Player player = mock(Player.class);

        Sounds.play(player, null, 0.5);
        Sounds.play(player, "", 0.5);
        Sounds.play(player, "   ", 0.5);

        verifyNoInteractions(player);
    }

    @Test
    void anUnparseableKeyThrowsInTheRampedFormAndSendsNothing() {
        Player player = mock(Player.class);

        assertThatThrownBy(() -> Sounds.play(player, "bad$key 1 1 0.5", 1)).isInstanceOf(InvalidKeyException.class);

        verifyNoInteractions(player);
    }

    @Test
    void aRiseTokenDoesNotChangeIsValidOrIsKnown() {
        Predicate<Key> registered = Set.of(Key.key("minecraft", "entity.player.levelup"))::contains;

        assertThat(Sounds.isValid("minecraft:entity.player.levelup 1 1 0.5")).isTrue();
        assertThat(Sounds.isValid("minecraft:entity.player.levelup 1 1 high")).isTrue();
        assertThat(Sounds.isValid("bad$key 1 1 0.5")).isFalse();
        assertThat(Sounds.isKnown("ENTITY.PLAYER.LEVELUP 1 1 0.5", registered)).isTrue();
        assertThat(Sounds.isKnown("mypack:x 1 1 0.5", NO_REGISTRY)).isTrue();
    }

    @Test
    void pitchAtHandlesNonFiniteAndHugeInputs() {
        assertThat(Sounds.pitchAt(Float.NaN, 0.5f, 1)).isEqualTo(1.5f);
        assertThat(Sounds.pitchAt(Float.POSITIVE_INFINITY, 0f, 0)).isEqualTo(2.0f);
        assertThat(Sounds.pitchAt(1f, Float.NEGATIVE_INFINITY, 1)).isEqualTo(1.0f);
        assertThat(Sounds.pitchAt(1f, Float.MAX_VALUE, 1)).isEqualTo(2.0f);
        assertThat(Sounds.pitchAt(1f, -Float.MAX_VALUE, 1)).isEqualTo(0.5f);
        assertThat(Sounds.pitchAt(Float.POSITIVE_INFINITY, Float.NEGATIVE_INFINITY, 1)).isEqualTo(2.0f);
    }

    private static float rampedPitch(String spec, double progress) {
        Player player = mock(Player.class);
        Sounds.play(player, spec, progress);
        return played(player).pitch();
    }

    private static Sound played(Player player) {
        ArgumentCaptor<Sound> sound = ArgumentCaptor.forClass(Sound.class);
        verify(player).playSound(sound.capture());
        return sound.getValue();
    }
}
