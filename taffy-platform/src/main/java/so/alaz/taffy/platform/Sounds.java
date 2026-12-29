package so.alaz.taffy.platform;

import io.papermc.paper.registry.RegistryAccess;
import io.papermc.paper.registry.RegistryKey;
import net.kyori.adventure.key.Key;
import net.kyori.adventure.sound.Sound;
import org.bukkit.entity.Player;
import org.jetbrains.annotations.Nullable;

import java.util.Locale;
import java.util.function.Predicate;

/**
 * Plays a sound from its config form, {@code "key [volume] [pitch] [rise]"}. The key is read in lower
 * case, since Minecraft keys are lower case. A volume or pitch that is absent or not a number is
 * {@code 1}. From 0.6.2 the {@code rise} is read only by {@link #play(Player, String, double)}, which raises the
 * pitch by the rise times a progress the caller gives, for a sound that climbs over the steps of an animation. The
 * tokens are read in order, so a rise needs a volume and a pitch written before it.
 */
public final class Sounds {

    static final float MIN_PITCH = 0.5f;
    static final float MAX_PITCH = 2.0f;

    private Sounds() {
    }

    /**
     * Parses and plays {@code spec} for {@code player}; a {@code null} or blank spec is a no-op. Keeps no
     * state: the sound is sent on the calling thread through {@code Player.playSound}. Reads no rise and does not
     * clamp the pitch; {@link #play(Player, String, double)} does both.
     *
     * @throws net.kyori.adventure.key.InvalidKeyException if the key does not parse once lower-cased;
     *     {@link #isValid(String)} tells beforehand
     */
    public static void play(Player player, @Nullable String spec) {
        String[] parts = parts(spec);
        if (parts == null) {
            return;
        }
        Key key = Key.key(key(parts[0]));
        player.playSound(Sound.sound(key, Sound.Source.MASTER, number(parts, 1, 1f), number(parts, 2, 1f)));
    }

    /**
     * Parses and plays {@code spec} for {@code player} at {@code progress} through its rise; a {@code null} or blank
     * spec is a no-op. The pitch played is {@code pitch + rise * progress}, clamped to {@code 0.5} to {@code 2.0},
     * the range a client plays, so a progress of {@code 0} plays the spec's pitch and {@code 1} plays the pitch plus
     * the whole rise. A negative rise lowers the pitch. The volume is read as {@link #play(Player, String)} reads it
     * and is not clamped.
     *
     * <p>A rise that is absent or not a finite number is {@code 0}, so the spec's pitch plays, clamped. A pitch that
     * is absent or not a number is {@code 1}, and an infinite one is clamped. A progress below {@code 0} or
     * {@code NaN} is {@code 0}, and one above {@code 1} is {@code 1}.
     *
     * <p>Keeps no state: the caller works out the progress of each step, such as the frame of a
     * {@code Menus.animate} step over the number of frames. The sound is sent on the calling thread through
     * {@code Player.playSound}.
     *
     * @throws net.kyori.adventure.key.InvalidKeyException if the key does not parse once lower-cased;
     *     {@link #isValid(String)} tells beforehand
     * @since 0.6.2
     */
    public static void play(Player player, @Nullable String spec, double progress) {
        String[] parts = parts(spec);
        if (parts == null) {
            return;
        }
        Key key = Key.key(key(parts[0]));
        float pitch = pitchAt(number(parts, 2, 1f), number(parts, 3, 0f), progress);
        player.playSound(Sound.sound(key, Sound.Source.MASTER, number(parts, 1, 1f), pitch));
    }

    /** The pitch {@link #play(Player, String, double)} plays for {@code pitch} and {@code rise} at {@code progress}. */
    static float pitchAt(float pitch, float rise, double progress) {
        double base = Float.isNaN(pitch) ? 1 : pitch;
        double at = progress > 0 ? Math.min(progress, 1) : 0;
        double climbed = at > 0 && Float.isFinite(rise) ? base + rise * at : base;
        return (float) Math.clamp(climbed, MIN_PITCH, MAX_PITCH);
    }

    /**
     * Whether {@code spec} can be played: it is {@code null} or blank (a no-op), or its key parses once
     * lower-cased. Volume, pitch and rise are not checked, since a token that is not a number falls back to its
     * default. A key that parses may still name no sound, such as the Bukkit enum form
     * {@code ENTITY_PLAYER_LEVELUP}, and then plays nothing: {@link #isKnown(String)} tells.
     */
    public static boolean isValid(@Nullable String spec) {
        if (spec == null) {
            return true;
        }
        String[] parts = spec.trim().split("\\s+");
        return parts.length == 0 || parts[0].isEmpty() || Key.parseable(key(parts[0]));
    }

    /**
     * Whether {@code spec} names a sound the server knows, for a warning while config loads. It is {@code true}
     * for a {@code null} or blank spec (a no-op) and for a key outside the {@code minecraft} namespace, which
     * only a resource pack can define and the server cannot check. A {@code minecraft} key is looked up in the
     * server's sound registry, once lower-cased. It is {@code false} for a key that does not parse.
     *
     * <p>A sound a resource pack adds under the {@code minecraft} namespace is not in the registry and reads as
     * unknown, though a client with the pack plays it. Reads the registry of the running server, so it cannot
     * be called without one.
     */
    public static boolean isKnown(@Nullable String spec) {
        return isKnown(spec,
            key -> RegistryAccess.registryAccess().getRegistry(RegistryKey.SOUND_EVENT).get(key) != null);
    }

    /** {@link #isKnown(String)} with {@code registered} standing for the server's sound registry. */
    static boolean isKnown(@Nullable String spec, Predicate<Key> registered) {
        if (spec == null) {
            return true;
        }
        String[] parts = spec.trim().split("\\s+");
        if (parts.length == 0 || parts[0].isEmpty()) {
            return true;
        }
        String name = key(parts[0]);
        if (!Key.parseable(name)) {
            return false;
        }
        Key key = Key.key(name);
        return !key.namespace().equals(Key.MINECRAFT_NAMESPACE) || registered.test(key);
    }

    private static String key(String token) {
        return token.toLowerCase(Locale.ROOT);
    }

    // The tokens of spec, or null for a null or blank spec.
    private static String @Nullable [] parts(@Nullable String spec) {
        if (spec == null) {
            return null;
        }
        String[] parts = spec.trim().split("\\s+");
        return parts.length == 0 || parts[0].isEmpty() ? null : parts;
    }

    // The number at index of parts, or absent when it is missing or not a number.
    private static float number(String[] parts, int index, float absent) {
        if (index >= parts.length) {
            return absent;
        }
        try {
            return Float.parseFloat(parts[index]);
        } catch (NumberFormatException ex) {
            return absent;
        }
    }
}
