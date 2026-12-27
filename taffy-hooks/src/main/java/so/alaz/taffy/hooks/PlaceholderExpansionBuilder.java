package so.alaz.taffy.hooks;

import org.bukkit.OfflinePlayer;
import org.bukkit.entity.Player;
import org.bukkit.plugin.Plugin;
import org.jetbrains.annotations.Nullable;
import so.alaz.taffy.platform.ErrorReports;
import so.alaz.taffy.platform.Leaderboard;
import so.alaz.taffy.platform.ThrowLog;

import java.math.BigDecimal;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.function.BiFunction;
import java.util.function.Function;
import java.util.function.Supplier;
import java.util.logging.Level;
import java.util.logging.Logger;

/**
 * Collects a plugin's own placeholders and registers them with PlaceholderAPI and MiniPlaceholders, each when it is
 * enabled and its API classes are present. With the identifier {@code shop}, the name {@code balance} is reachable as
 * {@code %shop_balance%} in PlaceholderAPI and {@code <shop_balance>} in MiniPlaceholders.
 *
 * <p>A name holds only the lower case letters a to z, the digits, {@code _} and {@code -}, the characters a
 * MiniMessage tag allows, so every player and global placeholder resolves in both backends. In MiniPlaceholders a
 * player and a global placeholder of the same name collide, and which one answers is unspecified. A handler that
 * returns {@code null} gives no value. A handler that throws a {@link RuntimeException} gives no value either, and
 * the failure is logged as a warning, at most once per minute for each placeholder. MiniPlaceholders inserts a value
 * as plain text, so markup in it is shown as written. Offline placeholders are registered with PlaceholderAPI only,
 * since MiniPlaceholders resolves against an online audience.
 *
 * <p>A prefix placeholder answers every name that starts with its prefix and a {@code _}, and its handler takes the
 * rest of the name: with the prefix {@code keys}, {@code %shop_keys_vote%} gives the handler {@code vote}. In
 * PlaceholderAPI a placeholder registered by its whole name answers first, then the longest prefix that fits, and
 * no shorter prefix is asked when that one gives no value. The rest is passed as written, in the case it was typed
 * in, and is empty for {@code %shop_keys_%}. In MiniPlaceholders the prefix is the tag and the rest is its
 * argument, {@code <shop_keys:vote>}, with several arguments joined by {@code :}; the tag without an argument
 * goes to the placeholder of that whole name, when there is one, and otherwise gives no value. The rest is text a
 * player may have typed, so a handler treats it as untrusted.
 *
 * <p>{@link #leaderboard} adds the standard placeholders of a {@link Leaderboard}.
 *
 * <p>Registering replaces any PlaceholderAPI expansion that already uses the identifier. MiniPlaceholders refuses an
 * identifier another expansion already uses, which gives it {@link HookState#FAILED}.
 *
 * <p>The plugin that registers lists PlaceholderAPI and MiniPlaceholders in its {@code paper-plugin.yml} under
 * {@code dependencies.server}, with {@code load: BEFORE} and {@code required: false}, so their APIs are visible to it
 * and they are enabled first when they are installed. The plugin that owns the placeholders is given to
 * {@link #register(Plugin, ErrorReports, boolean)}: its name gives the default identifier, and its authors and
 * version describe the expansion.
 *
 * <p>The builder is not thread-safe. PlaceholderAPI may call a handler from any thread, so handlers must be
 * thread-safe.
 */
public final class PlaceholderExpansionBuilder {

    private static final String PLACEHOLDERAPI = "PlaceholderAPI";

    private static final String MINIPLACEHOLDERS = "MiniPlaceholders";

    private static final String PLACEHOLDERAPI_PROBE = "me.clip.placeholderapi.expansion.PlaceholderExpansion";

    private static final String MINIPLACEHOLDERS_PROBE = "io.github.miniplaceholders.api.Expansion";

    private @Nullable String identifier;
    private final Map<String, Function<Player, @Nullable String>> players = new LinkedHashMap<>();
    private final Map<String, Function<OfflinePlayer, @Nullable String>> offline = new LinkedHashMap<>();
    private final Map<String, Supplier<@Nullable String>> globals = new LinkedHashMap<>();
    private final Map<String, BiFunction<Player, String, @Nullable String>> playerPrefixes = new LinkedHashMap<>();
    private final Map<String, BiFunction<OfflinePlayer, String, @Nullable String>> offlinePrefixes =
        new LinkedHashMap<>();
    private final Map<String, Function<String, @Nullable String>> globalPrefixes = new LinkedHashMap<>();

    /**
     * Starts an empty set of placeholders. Unless {@link #identifier(String)} sets one, the identifier is the name of
     * the plugin given to {@link #register(Plugin, ErrorReports, boolean)} in lower case, keeping only the letters
     * {@code a} to {@code z} and the digits.
     */
    public PlaceholderExpansionBuilder() {
    }

    static String defaultIdentifier(String name) {
        StringBuilder kept = new StringBuilder();
        for (char c : name.toLowerCase(Locale.ROOT).toCharArray()) {
            if ((c >= 'a' && c <= 'z') || (c >= '0' && c <= '9')) {
                kept.append(c);
            }
        }
        return kept.toString();
    }

    /**
     * Sets the identifier that prefixes every placeholder. It is kept in lower case, as PlaceholderAPI keeps it.
     *
     * @param identifier the identifier, in any case
     * @return this builder
     * @throws IllegalArgumentException if {@code identifier} is empty or holds a character other than the letters
     *     {@code a} to {@code z} in either case, the digits and {@code -}; PlaceholderAPI reads {@code _} as the end
     *     of the identifier, and a MiniMessage tag allows no other character
     */
    public PlaceholderExpansionBuilder identifier(String identifier) {
        Objects.requireNonNull(identifier, "identifier");
        if (identifier.isEmpty() || !identifier.chars().allMatch(PlaceholderExpansionBuilder::identifierChar)) {
            throw new IllegalArgumentException("invalid identifier '" + identifier + "': expected one or more of the"
                + " letters a to z in either case, the digits and '-'");
        }
        this.identifier = identifier.toLowerCase(Locale.ROOT);
        return this;
    }

    private static boolean identifierChar(int c) {
        return (c >= 'a' && c <= 'z') || (c >= 'A' && c <= 'Z') || (c >= '0' && c <= '9') || c == '-';
    }

    private static String checkedName(String name) {
        return checked("name", name);
    }

    private static String checkedPrefix(String prefix) {
        checked("prefix", prefix);
        if (prefix.endsWith("_")) {
            throw new IllegalArgumentException("invalid placeholder prefix '" + prefix + "': expected no '_' at the"
                + " end, since the '_' between the prefix and the rest of the name is added");
        }
        return prefix;
    }

    private static String checked(String kind, String name) {
        Objects.requireNonNull(name, kind);
        if (name.isEmpty() || !name.chars().allMatch(PlaceholderExpansionBuilder::nameChar)) {
            throw new IllegalArgumentException("invalid placeholder " + kind + " '" + name + "': expected one or more"
                + " of the letters a to z in lower case, the digits, '_' and '-'");
        }
        return name;
    }

    private static boolean nameChar(int c) {
        return (c >= 'a' && c <= 'z') || (c >= '0' && c <= '9') || c == '_' || c == '-';
    }

    /**
     * Adds a placeholder resolved for an online player. In PlaceholderAPI it gives no value for a player who is not
     * online. A later placeholder of the same kind and name replaces this one.
     *
     * @param name the name after the identifier
     * @param handler gives the value for the player, or {@code null} for no value
     * @return this builder
     * @throws IllegalArgumentException if {@code name} is empty or holds a character other than the letters
     *     {@code a} to {@code z} in lower case, the digits, {@code _} and {@code -}
     */
    public PlaceholderExpansionBuilder player(String name, Function<Player, @Nullable String> handler) {
        players.put(checkedName(name), Objects.requireNonNull(handler, "handler"));
        return this;
    }

    /**
     * Adds a placeholder resolved for a player who may be offline. It is registered with PlaceholderAPI only. A later
     * placeholder of the same kind and name replaces this one.
     *
     * @param name the name after the identifier
     * @param handler gives the value for the player, or {@code null} for no value
     * @return this builder
     * @throws IllegalArgumentException if {@code name} is empty or holds a character other than the letters
     *     {@code a} to {@code z} in lower case, the digits, {@code _} and {@code -}
     */
    public PlaceholderExpansionBuilder offline(String name, Function<OfflinePlayer, @Nullable String> handler) {
        offline.put(checkedName(name), Objects.requireNonNull(handler, "handler"));
        return this;
    }

    /**
     * Adds a placeholder with no player. In PlaceholderAPI a global placeholder wins over an offline or player
     * placeholder of the same name, and an offline one over a player one. A later placeholder of the same kind and
     * name replaces this one.
     *
     * @param name the name after the identifier
     * @param handler gives the value, or {@code null} for no value
     * @return this builder
     * @throws IllegalArgumentException if {@code name} is empty or holds a character other than the letters
     *     {@code a} to {@code z} in lower case, the digits, {@code _} and {@code -}
     */
    public PlaceholderExpansionBuilder global(String name, Supplier<@Nullable String> handler) {
        globals.put(checkedName(name), Objects.requireNonNull(handler, "handler"));
        return this;
    }

    /**
     * Adds a prefix placeholder resolved for an online player, as the class description states. In PlaceholderAPI
     * it gives no value for a player who is not online. A later prefix placeholder of the same kind and prefix
     * replaces this one.
     *
     * @param prefix the start of the name after the identifier, without the {@code _} that ends it
     * @param handler gives the value for the player and the rest of the name, or {@code null} for no value
     * @return this builder
     * @throws IllegalArgumentException if {@code prefix} is empty, ends with {@code _} or holds a character other
     *     than the letters {@code a} to {@code z} in lower case, the digits, {@code _} and {@code -}
     */
    public PlaceholderExpansionBuilder playerPrefix(String prefix,
                                                    BiFunction<Player, String, @Nullable String> handler) {
        playerPrefixes.put(checkedPrefix(prefix), Objects.requireNonNull(handler, "handler"));
        return this;
    }

    /**
     * Adds a prefix placeholder resolved for a player who may be offline, as the class description states. It is
     * registered with PlaceholderAPI only. A later prefix placeholder of the same kind and prefix replaces this one.
     *
     * @param prefix the start of the name after the identifier, without the {@code _} that ends it
     * @param handler gives the value for the player and the rest of the name, or {@code null} for no value
     * @return this builder
     * @throws IllegalArgumentException if {@code prefix} is empty, ends with {@code _} or holds a character other
     *     than the letters {@code a} to {@code z} in lower case, the digits, {@code _} and {@code -}
     */
    public PlaceholderExpansionBuilder offlinePrefix(String prefix,
                                                     BiFunction<OfflinePlayer, String, @Nullable String> handler) {
        offlinePrefixes.put(checkedPrefix(prefix), Objects.requireNonNull(handler, "handler"));
        return this;
    }

    /**
     * Adds a prefix placeholder with no player, as the class description states. In PlaceholderAPI a global prefix
     * placeholder wins over an offline or player one of the same prefix, and an offline one over a player one. A
     * later prefix placeholder of the same kind and prefix replaces this one.
     *
     * @param prefix the start of the name after the identifier, without the {@code _} that ends it
     * @param handler gives the value for the rest of the name, or {@code null} for no value
     * @return this builder
     * @throws IllegalArgumentException if {@code prefix} is empty, ends with {@code _} or holds a character other
     *     than the letters {@code a} to {@code z} in lower case, the digits, {@code _} and {@code -}
     */
    public PlaceholderExpansionBuilder globalPrefix(String prefix, Function<String, @Nullable String> handler) {
        globalPrefixes.put(checkedPrefix(prefix), Objects.requireNonNull(handler, "handler"));
        return this;
    }

    /**
     * Adds the standard placeholders of a leaderboard, under names that start with its
     * {@linkplain Leaderboard#name() name}. With the identifier {@code ledger} and a board named {@code baltop}:
     * <ul>
     *   <li>{@code %ledger_baltop_rank%}, {@code <ledger_baltop_rank>}: the player's rank in the digits 0 to 9, such
     *       as {@code 17}, when the board ranks the player at its exact ranks or better, otherwise empty text;</li>
     *   <li>{@code %ledger_baltop_rank_display%}, {@code <ledger_baltop_rank_display>}: the same digits, or the exact
     *       ranks followed by {@code +}, such as {@code 10000+}, for a player ranked past them, or {@code none} for a
     *       player the board does not rank;</li>
     *   <li>{@code %ledger_baltop_tracked%}, {@code <ledger_baltop_tracked>}: {@code true} when the board ranks the
     *       player at any depth, otherwise {@code false};</li>
     *   <li>{@code %ledger_baltop_top_<N>_name%}, {@code <ledger_baltop_top:<N>:name>}: the name of place {@code N},
     *       or the first 8 characters of its id when the board holds no name;</li>
     *   <li>{@code %ledger_baltop_top_<N>_value%}, {@code <ledger_baltop_top:<N>:value>}: the text {@code value}
     *       gives for the value of place {@code N};</li>
     *   <li>{@code %ledger_baltop_top_<N>_rank%}, {@code <ledger_baltop_top:<N>:rank>}: the rank of place {@code N}
     *       in digits, which is {@code N} unless ties share a rank.</li>
     * </ul>
     * {@code N} is written in the digits 0 to 9 with no sign and no leading zero, from 1 to the board's
     * {@link so.alaz.taffy.platform.LeaderboardSettings#topSize() top size}, followed by {@code _} or {@code :} and
     * then {@code name}, {@code value} or {@code rank} in lower case, in either backend. A place {@code N} the ranking
     * does not reach gives {@code none} for each of the three. Any other rest gives no value, so the placeholder
     * shows as written: a place above the top size, another field, an upper case letter, a sign or a leading zero,
     * and so does the prefix alone, {@code <ledger_baltop_top>}.
     *
     * <p>The rank, rank display and tracked placeholders are added in the player and the offline form under one
     * name. PlaceholderAPI answers them through the offline form for any player, online or not, and gives no value
     * when asked without a player. MiniPlaceholders answers them through the player form for a player audience. The
     * top placeholders are one global prefix placeholder, {@code <board>_top}, which needs no player. Each
     * placeholder reads {@link Leaderboard#snapshot()} once when it is asked, never waits and never reads storage;
     * while the board's snapshot is not {@linkplain Leaderboard.Snapshot#loaded() loaded}, as before its first
     * reconcile and after it is closed, it answers as for an empty ranking, and
     * {@link #leaderboard(Leaderboard, Function, String, String)} gives a text of its own for that case. Digits are
     * written with {@link Integer#toString(int)}, the same in every locale. A name and a value resolved for one line
     * can come from two snapshots when a sort ran between them.
     *
     * <p>{@code value} is called on the thread that asks for the placeholder, often the server thread or a Folia
     * region thread, with the value as recorded, its scale kept, so it is thread-safe and does not block, as
     * {@link so.alaz.taffy.platform.AmountFormat#format} with a locale the plugin chose is. A {@code null} from it
     * gives no value; a {@link RuntimeException} gives no value and is logged as for any prefix placeholder. A later
     * placeholder of the same kind and name replaces one of these, as for any placeholder.
     *
     * @param board the leaderboard whose snapshot the placeholders read
     * @param value gives the text of a value, such as {@code amount -> format.format(amount, locale)}
     * @param none the text for a player the board does not rank and for a place the ranking does not reach, such as
     *     {@code "-"} or {@code ""}, passed on as written
     * @return this builder
     * @throws NullPointerException if an argument is {@code null}, with the message {@code board}, {@code value} or
     *     {@code none}; nothing is added then
     * @since 0.4.22
     */
    public PlaceholderExpansionBuilder leaderboard(Leaderboard board, Function<BigDecimal, @Nullable String> value,
                                                   String none) {
        Objects.requireNonNull(board, "board");
        Objects.requireNonNull(value, "value");
        Objects.requireNonNull(none, "none");
        return leaderboard(board, value, none, none);
    }

    /**
     * {@link #leaderboard(Leaderboard, Function, String)} with a text of its own for a board whose snapshot is not
     * {@linkplain Leaderboard.Snapshot#loaded() loaded}: until its first sort, so before its first reconcile is
     * applied, while a first reconcile keeps failing or the filter throws at every sort, and after it is closed.
     * The rank display placeholder and every top placeholder whose rest is valid then give {@code loading}, and
     * {@code none} keeps its meaning of a ranking that does not reach the player or the place. The rank placeholder
     * still gives empty text and the tracked placeholder {@code false}.
     *
     * @param board the leaderboard whose snapshot the placeholders read
     * @param value gives the text of a value
     * @param none the text for a player the loaded ranking does not rank and for a place it does not reach
     * @param loading the text while the board has not loaded, such as {@code "..."} or {@code "loading"}, passed on
     *     as written
     * @return this builder
     * @throws NullPointerException if an argument is {@code null}, with the message {@code board}, {@code value},
     *     {@code none} or {@code loading}; nothing is added then
     * @since 0.5.3
     */
    public PlaceholderExpansionBuilder leaderboard(Leaderboard board, Function<BigDecimal, @Nullable String> value,
                                                   String none, String loading) {
        Objects.requireNonNull(board, "board");
        Objects.requireNonNull(value, "value");
        Objects.requireNonNull(none, "none");
        Objects.requireNonNull(loading, "loading");
        String name = board.name();
        player(name + "_rank", player -> LeaderboardPlaceholders.rank(board, player.getUniqueId()));
        offline(name + "_rank", player -> LeaderboardPlaceholders.rank(board, player.getUniqueId()));
        player(name + "_rank_display",
            player -> LeaderboardPlaceholders.rankDisplay(board, player.getUniqueId(), none, loading));
        offline(name + "_rank_display",
            player -> LeaderboardPlaceholders.rankDisplay(board, player.getUniqueId(), none, loading));
        player(name + "_tracked", player -> LeaderboardPlaceholders.tracked(board, player.getUniqueId()));
        offline(name + "_tracked", player -> LeaderboardPlaceholders.tracked(board, player.getUniqueId()));
        globalPrefix(name + "_top", rest -> LeaderboardPlaceholders.top(board, value, none, loading, rest));
        return this;
    }

    /**
     * Registers the placeholders added so far with PlaceholderAPI and MiniPlaceholders, PlaceholderAPI first, each
     * when the owner switched placeholders on, it is installed and enabled, and its API classes are visible to the
     * owner. Placeholders added afterwards are not registered. A backend that refuses the placeholders or throws is
     * {@link HookState#FAILED}: it is logged as a warning, reported to {@code errors} under
     * {@code hook.placeholderapi} or {@code hook.miniplaceholders}, its status carries the warning's text as its
     * reason, and the other backend is still registered. One that is installed but not enabled, not visible to the
     * owner, or lacking the API is skipped with a warning; one that is not installed is skipped silently. Call on the
     * server thread, in {@code onEnable}: PlaceholderAPI fires a synchronous event when it registers.
     *
     * @param owner the plugin that owns the placeholders: its server's plugin manager is searched, its logger receives
     *     every warning, its name gives the default identifier, and its authors and version describe the expansion
     * @param errors receives a backend that refused the placeholders or threw while registering them
     * @param switchedOn whether the owner switched placeholders on; {@code false} gives both backends
     *     {@link HookState#SWITCHED_OFF} and looks at neither
     * @return the registration, which the plugin unregisters when it disables
     * @throws IllegalStateException if no identifier was set and the owner's name holds no letter {@code a} to
     *     {@code z} and no digit, also when switched off
     * @throws NullPointerException if {@code owner} or {@code errors} is {@code null}
     */
    public PlaceholderRegistration register(Plugin owner, ErrorReports errors, boolean switchedOn) {
        Objects.requireNonNull(owner, "owner");
        Objects.requireNonNull(errors, "errors");
        Logger logger = owner.getLogger();
        return register(owner, errors, switchedOn, new PluginPresence(owner.getServer().getPluginManager()),
            logger);
    }

    PlaceholderRegistration register(Plugin owner, ErrorReports errors, boolean switchedOn, Presence presence,
                                     Logger logger) {
        String id = identifier != null ? identifier : defaultIdentifier(owner.getName());
        if (id.isEmpty()) {
            throw new IllegalStateException("no identifier: the plugin name holds no letter a to z and no digit,"
                + " so set one with identifier(String)");
        }
        ThrowLog failures = new ThrowLog(logger);
        Map<String, Function<Player, @Nullable String>> playerHandlers = new LinkedHashMap<>();
        players.forEach((name, handler) -> playerHandlers.put(name,
            player -> guarded(failures, id, name, () -> handler.apply(player))));
        Map<String, Function<OfflinePlayer, @Nullable String>> offlineHandlers = new LinkedHashMap<>();
        offline.forEach((name, handler) -> offlineHandlers.put(name,
            player -> guarded(failures, id, name, () -> handler.apply(player))));
        Map<String, Supplier<@Nullable String>> globalHandlers = new LinkedHashMap<>();
        globals.forEach((name, handler) -> globalHandlers.put(name, () -> guarded(failures, id, name, handler)));
        Map<String, BiFunction<Player, String, @Nullable String>> playerPrefixHandlers = new LinkedHashMap<>();
        playerPrefixes.forEach((prefix, handler) -> playerPrefixHandlers.put(prefix,
            (player, rest) -> guardedPrefix(failures, id, prefix, () -> handler.apply(player, rest))));
        Map<String, BiFunction<OfflinePlayer, String, @Nullable String>> offlinePrefixHandlers = new LinkedHashMap<>();
        offlinePrefixes.forEach((prefix, handler) -> offlinePrefixHandlers.put(prefix,
            (player, rest) -> guardedPrefix(failures, id, prefix, () -> handler.apply(player, rest))));
        Map<String, Function<String, @Nullable String>> globalPrefixHandlers = new LinkedHashMap<>();
        globalPrefixes.forEach((prefix, handler) -> globalPrefixHandlers.put(prefix,
            rest -> guardedPrefix(failures, id, prefix, () -> handler.apply(rest))));
        PlaceholderPrefixes prefixes = new PlaceholderPrefixes(Map.copyOf(playerPrefixHandlers),
            Map.copyOf(offlinePrefixHandlers), Map.copyOf(globalPrefixHandlers));

        Detected<Runnable> placeholderApi = backend(PLACEHOLDERAPI, PLACEHOLDERAPI_PROBE, id, switchedOn, presence,
            logger, errors, () -> PapiExpansion.register(id, author(owner), owner.getPluginMeta().getVersion(),
                Map.copyOf(playerHandlers), Map.copyOf(offlineHandlers), Map.copyOf(globalHandlers), prefixes, logger));
        Detected<Runnable> miniPlaceholders = backend(MINIPLACEHOLDERS, MINIPLACEHOLDERS_PROBE, id, switchedOn,
            presence, logger, errors, () -> MiniExpansion.register(id, author(owner),
                owner.getPluginMeta().getVersion(), Map.copyOf(playerHandlers), Map.copyOf(globalHandlers), prefixes));
        return new PlaceholderRegistration(placeholderApi, miniPlaceholders, logger);
    }

    // A register action that returns null was refused; the backend has already logged the refusal.
    private static Detected<Runnable> backend(String backend, String probe, String id, boolean switchedOn,
                                              Presence presence, Logger logger, ErrorReports errors,
                                              Supplier<@Nullable Runnable> register) {
        if (!switchedOn) {
            return new Detected<>(new HookStatus(backend, HookState.SWITCHED_OFF, null, null), null);
        }
        HookStatus stopped = Detection.check(backend, probe, presence, logger, errors);
        if (stopped != null) {
            if (stopped.state() == HookState.NOT_ENABLED) {
                logger.warning(backend + " is installed but not enabled, so the placeholders are not registered with"
                    + " it.");
            }
            return new Detected<>(stopped, null);
        }
        String version = presence.version(backend);
        Runnable action;
        try {
            action = register.get();
        } catch (Exception | LinkageError failure) {
            String reason = backend + " could not register the placeholders (" + failure + ").";
            logger.log(Level.WARNING, reason, failure);
            errors.report(Detection.source(backend), failure);
            return new Detected<>(new HookStatus(backend, HookState.FAILED, version, reason), null);
        }
        if (action == null) {
            String reason = backend + " refused the placeholders under the identifier " + id + ".";
            errors.report(Detection.source(backend), new IllegalStateException(reason));
            return new Detected<>(new HookStatus(backend, HookState.FAILED, version, reason), null);
        }
        return new Detected<>(new HookStatus(backend, HookState.ON, version, null), action, presence.plugin(backend),
            () -> presence.plugin(backend));
    }

    private static String author(Plugin owner) {
        List<String> authors = owner.getPluginMeta().getAuthors();
        return authors.isEmpty() ? owner.getName() : String.join(", ", authors);
    }

    private static @Nullable String guarded(ThrowLog failures, String identifier, String name,
                                            Supplier<@Nullable String> handler) {
        try {
            return handler.get();
        } catch (RuntimeException failure) {
            failures.warn(identifier + "_" + name, "The placeholder " + identifier + "_" + name
                + " failed, so it gives no value (" + failure + ").", failure);
            return null;
        }
    }

    // The source ends in '*', which no name holds, so a prefix and a whole name never share one.
    private static @Nullable String guardedPrefix(ThrowLog failures, String identifier, String prefix,
                                                  Supplier<@Nullable String> handler) {
        try {
            return handler.get();
        } catch (RuntimeException failure) {
            failures.warn(identifier + "_" + prefix + "_*", "The prefix placeholder " + identifier + "_" + prefix
                + "_ failed, so it gives no value (" + failure + ").", failure);
            return null;
        }
    }
}
