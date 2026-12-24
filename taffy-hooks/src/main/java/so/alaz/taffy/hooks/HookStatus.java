package so.alaz.taffy.hooks;

import org.jetbrains.annotations.Nullable;

import java.util.Collection;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Objects;
import java.util.Set;

/**
 * The state of one integration, for a plugin to show to the server owner. {@link #describe()} names the state;
 * {@link #reason()}, when there is one, says what is missing or what went wrong, and what the owner can do when there
 * is something to do. {@link #line()} joins the two. {@link #summary(String, List)} joins the states of a group of
 * integrations into one line for the log, and {@link #active(Collection)} names the integrations that work.
 *
 * @param plugin the name of the integration plugin, such as {@code Vault}
 * @param state what became of the integration
 * @param version the version of the integration plugin, or {@code null} when it was not read: a status gives
 *     {@code null} with {@link HookState#SWITCHED_OFF}, {@link HookState#NOT_INSTALLED} and
 *     {@link HookState#NOT_ENABLED}, and a version, possibly {@code unknown}, with every other state,
 *     {@link HookState#NOT_REGISTERED} included
 * @param reason one or more full sentences for the server owner on what is missing or what went wrong, and what to
 *     do when there is something to do, each ending with a full stop, or {@code null} when {@link #describe()}
 *     says enough. It is given for every {@link HookState#NOT_VISIBLE} status, for every
 *     {@link HookState#FAILED} of a class lookup that threw, for the Vault economy's {@link HookState#NOT_INSTALLED},
 *     {@link HookState#NOT_REGISTERED}, {@link HookState#API_MISSING} and {@link HookState#FAILED}, for the same
 *     four states of {@link EconomyProvider#vaultUnlocked}, for the {@link HookState#NOT_REGISTERED} of
 *     {@link EconomyProvider#coinsEngine} and its {@link HookState#NOT_INSTALLED} while a plugin named
 *     {@code CoinsEngine} is installed, for a placeholder backend's {@link HookState#FAILED}, for a
 *     {@link HookState#NOT_ENABLED} read after detection while another instance of the plugin is enabled, and for
 *     the {@link HookState#FAILED} that {@link RelationProvider#statuses} gives a source whose status throws or is
 *     {@code null}
 */
public record HookStatus(String plugin, HookState state, @Nullable String version, @Nullable String reason) {

    /**
     * Checks the plugin name, the state and the reason.
     *
     * @throws NullPointerException if {@code plugin} or {@code state} is {@code null}
     * @throws IllegalArgumentException if {@code reason} is blank
     */
    public HookStatus {
        Objects.requireNonNull(plugin, "plugin");
        Objects.requireNonNull(state, "state");
        if (reason != null && reason.isBlank()) {
            throw new IllegalArgumentException("reason is blank");
        }
    }

    /**
     * Describes the state in a few words that start with the plugin name, such as {@code Nexo not installed} or
     * {@code Nexo 1.0 lacks the API that is read}. A version that was not read shows as {@code unknown}. The reason
     * is never included.
     *
     * @return one of {@code <plugin> switched off}, {@code <plugin> not installed},
     *     {@code <plugin> installed but not enabled}, {@code <plugin> <version> not visible to this plugin},
     *     {@code <plugin> <version> lacks the API that is read},
     *     {@code <plugin> <version> has nothing registered with it}, {@code <plugin> <version> could not be hooked},
     *     {@code <plugin> on} and {@code <plugin> on, waiting for its items to load}
     */
    public String describe() {
        String shown = version == null ? "unknown" : version;
        return switch (state) {
            case SWITCHED_OFF -> plugin + " switched off";
            case NOT_INSTALLED -> plugin + " not installed";
            case NOT_ENABLED -> plugin + " installed but not enabled";
            case NOT_VISIBLE -> plugin + " " + shown + " not visible to this plugin";
            case API_MISSING -> plugin + " " + shown + " lacks the API that is read";
            case NOT_REGISTERED -> plugin + " " + shown + " has nothing registered with it";
            case FAILED -> plugin + " " + shown + " could not be hooked";
            case ON -> plugin + " on";
            case LOADING -> plugin + " on, waiting for its items to load";
        };
    }

    /**
     * The owner's line: {@link #describe()} alone when there is no reason, and otherwise {@link #describe()}, a
     * full stop, one space and {@link #reason()}, such as
     * {@code Vault 1.7.3 has nothing registered with it. Install an economy plugin.} The line has no line break
     * unless the reason holds one, and ends with a full stop only when there is a reason.
     *
     * @return {@code <describe()>} or {@code <describe()>. <reason()>}
     */
    public String line() {
        return reason == null ? describe() : describe() + ". " + reason;
    }

    /**
     * Joins the states of a group of integrations into one line for the log: the label, a colon and one space, then
     * the {@link #describe()} of each status in the order of the list, joined with a semicolon and one space, then
     * a full stop, such as {@code Economy: Vault on; PlayerPoints not installed.} An empty list gives
     * {@code <label>: none.} The line is built from {@link #describe()} alone and never includes a
     * {@link #reason()}, which can quote an exception, so it holds only the label, the plugin names, the versions
     * the integration plugins declare and the words of each state, and is safe to log.
     *
     * <p>May be called from any thread, with a list that no other thread changes during the call.
     *
     * @param label what the statuses are, such as {@code Economy} or {@code Custom item plugins}
     * @param statuses the statuses, possibly empty
     * @return {@code <label>: <describe() of the first>; <describe() of the second>.}, or {@code <label>: none.}
     *     when {@code statuses} is empty
     * @throws NullPointerException if {@code label}, {@code statuses} or one of its elements is {@code null}
     */
    public static String summary(String label, List<HookStatus> statuses) {
        Objects.requireNonNull(label, "label");
        Objects.requireNonNull(statuses, "statuses");
        StringBuilder line = new StringBuilder(label).append(": ");
        if (statuses.isEmpty()) {
            return line.append("none.").toString();
        }
        String separator = "";
        for (HookStatus status : statuses) {
            line.append(separator).append(Objects.requireNonNull(status, "status").describe());
            separator = "; ";
        }
        return line.append('.').toString();
    }

    /**
     * Names the integrations that work: the {@link #plugin()} of every status whose state is {@link HookState#ON} or
     * {@link HookState#LOADING}, in the order of the collection, with a name held by more than one of those statuses
     * kept once, where it first occurs. It is meant for a chart of the integrations that work, such as
     * {@code MetricChart.stringList("integrations_active", () -> HookStatus.active(statuses()))} of
     * {@code taffy-metrics}, where {@code statuses()} is the plugin's own method that reads every status again. The
     * values are plugin names, which in the statuses this module gives are constants of this module that name each
     * integration, such as {@code Vault}, {@code VaultUnlocked} or {@code ItemsAdder}, so they hold no personal
     * data.
     *
     * <p>May be called from any thread, with a collection that no other thread changes during the call.
     *
     * @param statuses the statuses, possibly empty
     * @return the names, unmodifiable, and empty when no status is {@link HookState#ON} or {@link HookState#LOADING}
     * @throws NullPointerException if {@code statuses} or one of its elements is {@code null}
     */
    public static List<String> active(Collection<HookStatus> statuses) {
        Objects.requireNonNull(statuses, "statuses");
        Set<String> names = new LinkedHashSet<>();
        for (HookStatus status : statuses) {
            HookState state = Objects.requireNonNull(status, "status").state();
            if (state == HookState.ON || state == HookState.LOADING) {
                names.add(status.plugin());
            }
        }
        return List.copyOf(names);
    }
}
