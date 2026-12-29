package so.alaz.taffy.gui;

import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.minimessage.tag.resolver.Placeholder;
import net.kyori.adventure.text.serializer.plain.PlainTextComponentSerializer;
import org.bukkit.entity.Player;
import org.bukkit.event.Listener;
import org.bukkit.event.inventory.InventoryCloseEvent;
import org.bukkit.event.inventory.InventoryType;
import org.bukkit.inventory.InventoryView;
import org.jetbrains.annotations.ApiStatus;
import org.jetbrains.annotations.Nullable;
import so.alaz.taffy.platform.EntityThread;
import so.alaz.taffy.platform.EntityUnavailableException;
import so.alaz.taffy.platform.ErrorReports;

import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.UUID;
import java.util.concurrent.CancellationException;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionException;
import java.util.concurrent.atomic.AtomicLong;
import java.util.function.BiConsumer;
import java.util.function.BooleanSupplier;
import java.util.function.Consumer;
import java.util.function.Function;
import java.util.function.LongSupplier;
import java.util.function.Predicate;
import java.util.logging.Level;
import java.util.logging.Logger;

/**
 * Asks a player for one line of text in place of a menu, and opens a menu with the answer.
 *
 * <p>A player types the answer into chat, or, for {@link PromptMode#ANVIL}, into the name field of an anvil the
 * prompts build, or, for {@link PromptMode#DIALOG}, into the text field of a dialog. Bedrock players always type into
 * chat. Each ask has a token; the chat line, the anvil's submit, the dialog's buttons, the confirm and cancel links and
 * the timer each take the pending ask by its token in one atomic step, so only one of them acts on it. Typing the
 * cancel word cancels. An answer is stripped of surrounding whitespace and cut to {@link #MAX_LENGTH} characters. A
 * refused answer keeps the ask waiting until its first deadline, {@link #TIMEOUT} after it was asked. Submit, cancel
 * and timeout open a menu again unless the player is dead or offline, has another plugin's inventory open, or the
 * plugin is stopping; an ask ended by another menu, another plugin's inventory, a newer ask or a quit opens nothing. An
 * ask that ends with no menu opened for it calls {@link PromptRequest#abandoned()} once with a {@link PromptEnd}, also
 * when the menu it was to open did not open because the server refused its inventory or opening it failed.
 *
 * <p>The plugin's lang files hold the text under these keys: {@link #QUESTION} (the question, with the
 * {@code <question>} value), {@link #HINT} (the chat hint, with the cancel word as {@code <word>}),
 * {@link #CANCEL_BUTTON} (the clickable cancel link put after the hint), {@link #CANCEL_WORD} (the word that cancels,
 * {@link #DEFAULT_CANCEL_WORD} when the key is absent or blank; the English word always works too),
 * {@link #CANCELLED}, {@link #TIMED_OUT}, {@link #REFUSED} (with the refusal as {@code <reason>} and the typed text as
 * {@code <answer>}) and {@link Menus#ERROR}; {@link #KEYS} lists them. No prefix is put in front of these messages:
 * a message carries the plugin's prefix only where its text writes {@code <prefix>}. A dialog ask sends no question
 * and no hint: the dialog's title is the question, the {@link #REFUSED} text shows above its field, and its two
 * buttons carry the client's own text for {@code gui.done} and {@code gui.cancel}, or for {@code gui.yes} and
 * {@code gui.no} in the confirmation dialog of a {@link ConfirmRequest}.
 *
 * <p>An answer function that throws a {@link RuntimeException} or returns {@code null} is logged, reported to
 * {@link ErrorReports} under {@code gui.prompt}, and the player is told {@link Menus#ERROR} and taken back to the
 * origin. A failure while running work on the player's entity thread is logged and reported under {@code gui.prompt}
 * as well, except that the player having left is not a failure.
 *
 * <p>An answer function returns an {@link Answer.Later} to decide off the player's entity thread. The ask then waits
 * for the future, which completes on any thread, and its result is applied on the player's entity thread. Until then
 * no chat line, no anvil submit and no dialog submit is taken; the timer, the cancel link, a closed anvil, another
 * menu, a newer ask, a quit and {@link Menus#shutdown()} still end the ask, and the result of a future that completes
 * after that is dropped. A future that fails or completes with {@code null} is handled as an answer function that
 * throws, and a cancelled future opens the origin again with no message.
 *
 * <p>The prompts read the text source, the locale function, the entity-thread seams, the thread-ownership check, the
 * logger and the {@link ErrorReports} of the menus they are built over. Building the prompts makes them the prompts
 * of those menus, so opening a menu ends a pending ask; a second {@code Prompts} over the same menus, or prompts over
 * menus that were shut down, are refused. Building the prompts also registers their listener, which reads the chat
 * answers and guards the prompt anvil, as a listener of the menus' plugin, so the plugin registers nothing.
 *
 * <p>A {@link TextRequest} asks for text that opens no menu: {@link #ask(Player, TextRequest)} shows the question in
 * the same chat, anvil or dialog, with the same cancel word, cancel link, deadline and Bedrock rule, and ends in
 * {@link TextRequest#accepted()} or {@link TextRequest#ended()}. Prompts built with
 * {@link #Prompts(Menus.Parts, PromptMode, BedrockPlayers, BiConsumer)} need no {@link Menus}: they ask with no
 * {@link PromptRequest}, no menu ends their asks, and the plugin calls {@link #shutdown()} at disable.
 *
 * <p>From 0.6.1 a {@link ConfirmRequest} asks the player to confirm, through {@link #ask(Player, ConfirmRequest)}
 * on prompts built over menus or over none: a confirmation dialog under {@link PromptMode#DIALOG}, and in chat
 * otherwise, with the {@link #CONFIRM_HINT} and {@link #CONFIRM_BUTTON} text and the {@link #CONFIRM_WORD} word
 * ({@link #DEFAULT_CONFIRM_WORD} when the key is absent or blank; the English word always works too), as
 * {@link ConfirmRequest} describes. From 0.6.1 the prompts render each message for the player they ask, through the
 * forms of the {@link TextSource} that take a {@link Player}, so a source from
 * {@link TextSource#of(so.alaz.taffy.platform.Messages, so.alaz.taffy.platform.Text)} fills its placeholders for
 * that player.
 *
 * <p>A plugin with more than one {@code Menus} may build a {@code Prompts} over each. The prompts of one
 * {@link Menus.Parts#plugin()} share the ask of a player, whether they are built over menus or over none: an ask
 * ends the ask another of them still holds for the
 * player, pending or waiting for its {@link Answer.Later}, as {@link PromptEnd#REPLACED}, and one chat line answers
 * one ask, judged by the prompts that asked it. Opening a menu ends only an ask of the prompts built over its menus,
 * and {@link Menus#shutdown()} ends only the asks of the prompts built over those menus. The prompts of one plugin
 * are built on one thread, as in {@code onEnable}: prompts built on two threads at the same moment may not share.
 *
 * <p>At disable, {@link Menus#shutdown()} ends every ask, in the order the {@code so.alaz.taffy.platform} package
 * states.
 */
public final class Prompts {

    /** How long an ask waits for its answer. */
    public static final Duration TIMEOUT = Duration.ofSeconds(30);
    /** The most characters of an answer that are kept. */
    public static final int MAX_LENGTH = 256;
    /** The cancel word, used when the lang files give none, and accepted in every locale. */
    public static final String DEFAULT_CANCEL_WORD = "cancel";
    /** The raw slot of an anvil's result, whose click submits the name field. */
    static final int ANVIL_RESULT_SLOT = 2;
    /** The lang key of the question message. */
    public static final String QUESTION = "gui.prompt.question";
    /** The lang key of the chat hint. */
    public static final String HINT = "gui.prompt.hint";
    /** The lang key of the cancel link's text. */
    public static final String CANCEL_BUTTON = "gui.prompt.cancel-button";
    /** The lang key of the word that cancels a chat ask. */
    public static final String CANCEL_WORD = "gui.prompt.cancel-word";
    /** The lang key of the message sent when an ask is cancelled. */
    public static final String CANCELLED = "gui.prompt.cancelled";
    /** The lang key of the message sent when an ask times out. */
    public static final String TIMED_OUT = "gui.prompt.timed-out";
    /** The lang key of the message sent when an answer is refused. */
    public static final String REFUSED = "gui.prompt.refused";
    /**
     * The lang key of the chat hint of a {@link ConfirmRequest}, with the confirm word as {@code <word>} and the
     * cancel word as {@code <cancel>}.
     *
     * @since 0.6.1
     */
    public static final String CONFIRM_HINT = "gui.prompt.confirm-hint";
    /**
     * The lang key of the clickable confirm link of a {@link ConfirmRequest} asked in chat.
     *
     * @since 0.6.1
     */
    public static final String CONFIRM_BUTTON = "gui.prompt.confirm-button";
    /**
     * The lang key of the word that confirms a {@link ConfirmRequest} asked in chat.
     *
     * @since 0.6.1
     */
    public static final String CONFIRM_WORD = "gui.prompt.confirm-word";
    /**
     * The confirm word, used when the lang files give none, and accepted in every locale.
     *
     * @since 0.6.1
     */
    public static final String DEFAULT_CONFIRM_WORD = "confirm";
    /**
     * Every lang key prompts read for a {@link PromptRequest} and a {@link TextRequest}, {@link Menus#ERROR} included.
     * A {@link ConfirmRequest} also reads {@link #CONFIRM_KEYS}.
     */
    public static final List<String> KEYS = List.of(QUESTION, HINT, CANCEL_BUTTON, CANCEL_WORD, CANCELLED, TIMED_OUT,
        REFUSED, Menus.ERROR);
    /**
     * The lang keys prompts read for a {@link ConfirmRequest} besides {@link #KEYS}: {@link #CONFIRM_HINT},
     * {@link #CONFIRM_BUTTON} and {@link #CONFIRM_WORD}.
     *
     * @since 0.6.1
     */
    public static final List<String> CONFIRM_KEYS = List.of(CONFIRM_HINT, CONFIRM_BUTTON, CONFIRM_WORD);

    private final @Nullable Menus menus;
    private final TextSource source;
    private final Function<Player, Locale> locales;
    private final BiConsumer<Player, Runnable> tasks;
    private final EntityThread entity;
    private final Predicate<Player> ownedHere;
    private final Logger logger;
    private final ErrorReports errors;
    private final PromptMode mode;
    private final BedrockPlayers bedrock;
    private final BiConsumer<Runnable, Duration> timer;
    private final @Nullable AnvilInput anvil;
    private final @Nullable DialogPrompt dialog;
    private final CancelLink cancelLink;
    private final Predicate<Player> ownScreen;
    private final LongSupplier nanos;
    private final Asks asks;
    private final Map<UUID, Pending> pending;
    private final Map<UUID, Pending> judging;
    private final AtomicLong tokens = new AtomicLong();
    private volatile boolean stopping;
    private final PaperPromptListener listener;

    /**
     * Creates the prompts with no ask pending, registers their listener as a listener of the menus' plugin and makes
     * them the prompts that opening one of {@code menus} ends. For {@link PromptMode#ANVIL} the prompts build their
     * anvil, whose paper carries the menus' preview key.
     *
     * @param menus the plugin's menus, whose text source, locale function, entity-thread seams, thread-ownership
     *     check, logger and error reports the prompts use
     * @param mode where players type their answers. It holds for the life of the prompts, so a changed mode takes
     *     effect only in prompts built anew
     * @param bedrock which players joined from Bedrock Edition, or {@link BedrockPlayers#NONE}
     * @param timer runs a task on any thread after a delay, such as {@code scheduler::delayedAsync}; a task it refuses
     *     at disable is not needed, since {@link Menus#shutdown()} ends every ask
     * @throws NullPointerException if an argument is {@code null}
     * @throws IllegalStateException if prompts were already built over {@code menus}, or {@link Menus#shutdown()} ran
     */
    public Prompts(Menus menus, PromptMode mode, BedrockPlayers bedrock, BiConsumer<Runnable, Duration> timer) {
        this(menus, mode, bedrock, timer, anvilFor(menus, mode), dialogFor(mode, menus.logger()),
            new PaperCancelLink(), Prompts::ownScreen, System::nanoTime);
    }

    /**
     * Creates prompts built over no menus, with no ask pending, for a plugin that asks from a command or from a
     * screen of its own, and registers their listener as a listener of {@link Menus.Parts#plugin()}. The listener
     * reads the chat answers, guards the prompt anvil and ends the ask of a player who quits. These prompts ask with
     * a {@link TextRequest} or, from 0.6.1, a {@link ConfirmRequest}, never with a {@link PromptRequest}, and the
     * plugin calls {@link #shutdown()} at disable. They share a player's ask with
     * the other prompts of the plugin, as prompts built over menus do. Call while the plugin is enabled, such as in
     * {@code onEnable}.
     *
     * @param parts what the prompts are built from: {@link Menus.Parts#plugin()}, {@link Menus.Parts#text()},
     *     {@link Menus.Parts#locales()}, {@link Menus.Parts#server()}, which registers the listener and tells whether
     *     the calling thread owns a player, {@link Menus.Parts#preview()}, the key the paper of the prompt anvil
     *     carries, {@link Menus.Parts#tasks()}, {@link Menus.Parts#entity()}, {@link Menus.Parts#logger()} and
     *     {@link Menus.Parts#errors()}. The layouts, the settings, the sounds and the home menu are not read
     * @param mode where players type their answers. It holds for the life of the prompts
     * @param bedrock which players joined from Bedrock Edition, or {@link BedrockPlayers#NONE}
     * @param timer runs a task on any thread after a delay, such as {@code scheduler::delayedAsync}; a task it refuses
     *     at disable is not needed, since {@link #shutdown()} ends every ask
     * @throws NullPointerException if an argument is {@code null}
     * @throws org.bukkit.plugin.IllegalPluginAccessException if the plugin is not enabled, as the server refuses a
     *     listener of such a plugin
     */
    public Prompts(Menus.Parts parts, PromptMode mode, BedrockPlayers bedrock,
                   BiConsumer<Runnable, Duration> timer) {
        this(parts, mode, bedrock, timer, anvilFor(parts, mode), dialogFor(mode, parts.logger()),
            new PaperCancelLink(), Prompts::ownScreen, System::nanoTime,
            player -> parts.server().isOwnedByCurrentRegion(player),
            listener -> parts.server().getPluginManager().registerEvents(listener, parts.plugin()));
    }

    Prompts(Menus menus, PromptMode mode, BedrockPlayers bedrock, BiConsumer<Runnable, Duration> timer,
            @Nullable AnvilInput anvil, CancelLink cancelLink, Predicate<Player> ownScreen, LongSupplier nanos) {
        this(menus, mode, bedrock, timer, anvil, null, cancelLink, ownScreen, nanos);
    }

    Prompts(Menus menus, PromptMode mode, BedrockPlayers bedrock, BiConsumer<Runnable, Duration> timer,
            @Nullable AnvilInput anvil, CancelLink cancelLink, Predicate<Player> ownScreen, LongSupplier nanos,
            Asks asks) {
        this(menus, mode, bedrock, timer, anvil, null, cancelLink, ownScreen, nanos, asks);
    }

    Prompts(Menus menus, PromptMode mode, BedrockPlayers bedrock, BiConsumer<Runnable, Duration> timer,
            @Nullable AnvilInput anvil, @Nullable DialogPrompt dialog, CancelLink cancelLink,
            Predicate<Player> ownScreen, LongSupplier nanos) {
        this(menus, mode, bedrock, timer, anvil, dialog, cancelLink, ownScreen, nanos,
            Asks.of(Objects.requireNonNull(menus, "menus").plugin()));
    }

    Prompts(Menus menus, PromptMode mode, BedrockPlayers bedrock, BiConsumer<Runnable, Duration> timer,
            @Nullable AnvilInput anvil, @Nullable DialogPrompt dialog, CancelLink cancelLink,
            Predicate<Player> ownScreen, LongSupplier nanos, Asks asks) {
        this(Objects.requireNonNull(menus, "menus"), menus.source(), menus.locales(), menus.tasks(), menus.entity(),
            menus.ownedHere(), menus.logger(), menus.errors(), menus::register, mode, bedrock, timer, anvil, dialog,
            cancelLink, ownScreen, nanos, asks);
    }

    Prompts(Menus.Parts parts, PromptMode mode, BedrockPlayers bedrock, BiConsumer<Runnable, Duration> timer,
            @Nullable AnvilInput anvil, @Nullable DialogPrompt dialog, CancelLink cancelLink,
            Predicate<Player> ownScreen, LongSupplier nanos, Predicate<Player> ownedHere,
            Consumer<Listener> registrar) {
        this(parts, mode, bedrock, timer, anvil, dialog, cancelLink, ownScreen, nanos, ownedHere, registrar,
            Asks.of(Objects.requireNonNull(parts, "parts").plugin()));
    }

    Prompts(Menus.Parts parts, PromptMode mode, BedrockPlayers bedrock, BiConsumer<Runnable, Duration> timer,
            @Nullable AnvilInput anvil, @Nullable DialogPrompt dialog, CancelLink cancelLink,
            Predicate<Player> ownScreen, LongSupplier nanos, Predicate<Player> ownedHere,
            Consumer<Listener> registrar, Asks asks) {
        this(null, Objects.requireNonNull(parts, "parts").text(), parts.locales(), parts.tasks(), parts.entity(),
            ownedHere, parts.logger(), parts.errors(), registrar, mode, bedrock, timer, anvil, dialog, cancelLink,
            ownScreen, nanos, asks);
    }

    private Prompts(@Nullable Menus menus, TextSource source, Function<Player, Locale> locales,
                    BiConsumer<Player, Runnable> tasks, EntityThread entity, Predicate<Player> ownedHere,
                    Logger logger, ErrorReports errors, Consumer<Listener> registrar, PromptMode mode,
                    BedrockPlayers bedrock, BiConsumer<Runnable, Duration> timer, @Nullable AnvilInput anvil,
                    @Nullable DialogPrompt dialog, CancelLink cancelLink, Predicate<Player> ownScreen,
                    LongSupplier nanos, Asks asks) {
        Objects.requireNonNull(mode, "mode");
        Objects.requireNonNull(bedrock, "bedrock");
        Objects.requireNonNull(timer, "timer");
        Objects.requireNonNull(cancelLink, "cancelLink");
        Objects.requireNonNull(ownScreen, "ownScreen");
        if (menus != null && menus.stopping()) {
            throw new IllegalStateException("the menus were shut down");
        }
        if (menus != null && menus.prompts() instanceof Link) {
            throw new IllegalStateException("the menus already have prompts");
        }
        this.menus = menus;
        this.source = source;
        this.locales = locales;
        this.tasks = tasks;
        this.entity = entity;
        this.ownedHere = ownedHere;
        this.logger = logger;
        this.errors = errors;
        this.mode = mode;
        this.bedrock = bedrock;
        this.timer = timer;
        this.anvil = anvil;
        this.dialog = dialog;
        this.cancelLink = cancelLink;
        this.ownScreen = ownScreen;
        this.nanos = nanos;
        this.asks = asks;
        this.pending = asks.pending();
        this.judging = asks.judging();
        this.listener = new PaperPromptListener(this);
        registrar.accept(listener);
        if (menus != null) {
            menus.prompts(new Link());
        }
    }

    private static @Nullable AnvilInput anvilFor(Menus menus, PromptMode mode) {
        Objects.requireNonNull(menus, "menus");
        return Objects.requireNonNull(mode, "mode") == PromptMode.ANVIL ? new AnvilInput(menus.marker()) : null;
    }

    private static @Nullable AnvilInput anvilFor(Menus.Parts parts, PromptMode mode) {
        Objects.requireNonNull(parts, "parts");
        return Objects.requireNonNull(mode, "mode") == PromptMode.ANVIL
            ? new AnvilInput(new PreviewMarker(parts.preview())) : null;
    }

    private static @Nullable DialogPrompt dialogFor(PromptMode mode, Logger logger) {
        return mode == PromptMode.DIALOG ? DialogPrompt.paper(PaperDialogs.API, logger) : null;
    }

    // Whether the player sees their own crafting or creative screen, and no other inventory. InventoryType loads only
    // on a running server.
    static boolean ownScreen(Player player) {
        InventoryType type = player.getOpenInventory().getType();
        return type == InventoryType.CRAFTING || type == InventoryType.CREATIVE;
    }

    PaperPromptListener promptListener() {
        return listener;
    }

    Asks asks() {
        return asks;
    }

    /**
     * Asks the player in place of the menu they have open. Replaces any ask still pending for the player, of these
     * prompts or of other prompts of the same plugin, without a message, which tells that ask's
     * {@link PromptRequest#abandoned()} {@link PromptEnd#REPLACED}. Nothing happens once {@link Menus#shutdown()}
     * ran, or when the server refused to open the anvil. Under {@link PromptMode#DIALOG} a
     * {@link RuntimeException} of the server that fails to show the dialog is thrown on, and no ask is left behind.
     * Call on the player's entity thread, outside an inventory event; a {@link ClickHandler} calls
     * {@link #askLater(Player, PromptRequest)} instead.
     *
     * @param player the player to ask
     * @param request the question
     * @throws NullPointerException if {@code request} is {@code null}; nothing is closed or replaced then
     * @throws IllegalStateException if the calling thread does not own the player and {@link Menus#shutdown()} did
     *     not run; nothing is closed or replaced then, and {@link #askLater(Player, PromptRequest)} asks from any
     *     thread. Also if these prompts are built over no menus, which have no menu to open
     */
    public void ask(Player player, PromptRequest request) {
        Objects.requireNonNull(request, "request");
        if (menus == null) {
            throw new IllegalStateException("these prompts are built over no menus; ask with a TextRequest");
        }
        start(player, Ask.of(request));
    }

    /**
     * Asks the player for text that opens no menu, in the chat, anvil or dialog of these prompts. The inventory the
     * player has open is closed first, and a menu of the menus these prompts are built over closes as left by its
     * viewer. Replaces any ask still pending for the player, of these prompts or of other prompts of the same
     * plugin, without a message, which tells that ask {@link PromptEnd#REPLACED}. Nothing happens once the prompts
     * were shut down, or when the server refused to open the anvil. Under {@link PromptMode#DIALOG} a
     * {@link RuntimeException} of the server that fails to show the dialog is thrown on, and no ask is left behind.
     * Call on the player's entity thread, outside an inventory event; a click handler calls
     * {@link #askLater(Player, TextRequest)} instead.
     *
     * @param player the player to ask
     * @param request the question
     * @throws NullPointerException if {@code request} is {@code null}; nothing is closed or replaced then
     * @throws IllegalStateException if the calling thread does not own the player and the prompts were not shut
     *     down; nothing is closed or replaced then, and {@link #askLater(Player, TextRequest)} asks from any thread
     */
    public void ask(Player player, TextRequest request) {
        Objects.requireNonNull(request, "request");
        start(player, Ask.of(request));
    }

    /**
     * Asks the player to confirm, as {@link ConfirmRequest} describes, in a dialog under {@link PromptMode#DIALOG} and
     * in chat otherwise. The inventory the player has open is closed first, and a menu of the menus these prompts
     * are built over closes as left by its viewer. Replaces any ask still pending for the player, of these prompts or
     * of other prompts of the same plugin, without a message, which tells that ask {@link PromptEnd#REPLACED}.
     * Nothing happens once the prompts were shut down. Under {@link PromptMode#DIALOG} a {@link RuntimeException} of
     * the server that fails to show the dialog is thrown on, and no ask is left behind. Call on the player's entity
     * thread, outside an inventory event; a click handler calls {@link #askLater(Player, ConfirmRequest)} instead.
     *
     * @param player the player to ask
     * @param request the question
     * @throws NullPointerException if {@code request} is {@code null}; nothing is closed or replaced then
     * @throws IllegalStateException if the calling thread does not own the player and the prompts were not shut
     *     down; nothing is closed or replaced then, and {@link #askLater(Player, ConfirmRequest)} asks from any
     *     thread
     * @since 0.6.1
     */
    @ApiStatus.Experimental
    public void ask(Player player, ConfirmRequest request) {
        Objects.requireNonNull(request, "request");
        start(player, Ask.of(request));
    }

    private void start(Player player, Ask ask) {
        if (stopping) {
            return;
        }
        if (!ownedHere.test(player)) {
            throw new IllegalStateException(
                "Prompts.ask must run on the player's entity thread; use Prompts.askLater");
        }
        UUID id = player.getUniqueId();
        boolean onBedrock = bedrock.bedrock(id);
        replace(id);
        Pending entry = new Pending(tokens.incrementAndGet(), shown(onBedrock, ask), ask,
            nanos.getAsLong() + TIMEOUT.toNanos(), player, this);
        pending.put(id, entry);
        Pending[] presented = new Pending[1];
        if (!handoff(player, entry, () -> (presented[0] = present(player, entry)) != null)) {
            pending.remove(id, entry);
            return;
        }
        Pending asked = presented[0];
        timer.accept(() -> expire(id, asked.token()), TIMEOUT);
        if (asked.mode() != PromptMode.CHAT) {
            return;
        }
        Locale locale = locales.apply(player);
        player.sendMessage(source.render(player, locale, QUESTION, Placeholder.component("question", ask.question())));
        if (ask.confirm() != null) {
            Component hint = confirmHint(player, locale);
            if (!onBedrock) {
                hint = hint.append(Component.space()).append(source.render(player, locale, CONFIRM_BUTTON)
                    .clickEvent(cancelLink.link(() -> confirm(id, asked.token()))));
                hint = hint.append(Component.space()).append(source.render(player, locale, CANCEL_BUTTON)
                    .clickEvent(cancelLink.link(() -> cancel(id, asked.token()))));
            }
            player.sendMessage(hint);
            return;
        }
        Component hint = source.render(player, locale, HINT, Placeholder.unparsed("word", cancelWord(locale)));
        if (!onBedrock) {
            hint = hint.append(Component.space()).append(source.render(player, locale, CANCEL_BUTTON)
                .clickEvent(cancelLink.link(() -> cancel(id, asked.token()))));
        }
        player.sendMessage(hint);
    }

    private Component confirmHint(Player player, Locale locale) {
        return source.render(player, locale, CONFIRM_HINT, Placeholder.unparsed("word", confirmWord(locale)),
            Placeholder.unparsed("cancel", cancelWord(locale)));
    }

    /**
     * Where a player answers: in chat on Bedrock, without the anvil or dialog of the mode, or with an unusable one,
     * and in chat for a question to confirm under {@link PromptMode#ANVIL}.
     */
    private PromptMode shown(boolean onBedrock, Ask ask) {
        if (!onBedrock && mode == PromptMode.ANVIL && anvil != null && ask.confirm() == null) {
            return PromptMode.ANVIL;
        }
        if (!onBedrock && mode == PromptMode.DIALOG && dialog != null && dialog.usable()) {
            return PromptMode.DIALOG;
        }
        return PromptMode.CHAT;
    }

    /**
     * Shows a new ask and gives it as shown: {@code entry}, or its chat twin under the same token when the dialog
     * could not be linked, which has closed the player's inventory already. Gives {@code null} when the server
     * refused to show it.
     */
    private @Nullable Pending present(Player player, Pending entry) {
        try {
            if (open(player, entry, entry.ask().initial(), null)) {
                return entry;
            }
        } catch (RuntimeException failure) {
            if (entry.mode() == PromptMode.DIALOG) {
                pending.remove(player.getUniqueId(), entry);
            }
            throw failure;
        }
        if (entry.mode() != PromptMode.DIALOG || dialogSurface().usable()) {
            return null;
        }
        Pending chat = new Pending(entry.token(), PromptMode.CHAT, entry.ask(), entry.deadline(), player, this);
        return pending.replace(player.getUniqueId(), entry, chat) ? chat : null;
    }

    /**
     * Asks the player as {@link #ask(Player, PromptRequest)} does, on the next tick on the player's entity thread. This
     * is how a {@link ClickHandler} asks from inside a click. Nothing happens when {@link Menus#shutdown()} ran by
     * then.
     *
     * @param player the player to ask
     * @param request the question
     * @throws NullPointerException if {@code request} is {@code null}
     * @throws IllegalStateException if these prompts are built over no menus, which have no menu to open; nothing is
     *     asked on the next tick then
     */
    public void askLater(Player player, PromptRequest request) {
        Objects.requireNonNull(request, "request");
        if (menus == null) {
            throw new IllegalStateException("these prompts are built over no menus; ask with a TextRequest");
        }
        tasks.accept(player, () -> ask(player, request));
    }

    /**
     * Asks the player as {@link #ask(Player, TextRequest)} does, on the next tick on the player's entity thread. This
     * is how the click handler of a plugin's own screen asks from inside an inventory event. Nothing happens when the
     * prompts were shut down by then.
     *
     * @param player the player to ask
     * @param request the question
     * @throws NullPointerException if {@code request} is {@code null}
     */
    public void askLater(Player player, TextRequest request) {
        Objects.requireNonNull(request, "request");
        tasks.accept(player, () -> ask(player, request));
    }

    /**
     * Asks the player to confirm as {@link #ask(Player, ConfirmRequest)} does, on the next tick on the player's
     * entity thread. This is how a click handler asks from inside an inventory event. Nothing happens when the
     * prompts were shut down by then.
     *
     * @param player the player to ask
     * @param request the question
     * @throws NullPointerException if {@code request} is {@code null}
     * @since 0.6.1
     */
    @ApiStatus.Experimental
    public void askLater(Player player, ConfirmRequest request) {
        Objects.requireNonNull(request, "request");
        tasks.accept(player, () -> ask(player, request));
    }

    /** The ask of these prompts that waits for the player's answer. */
    @Nullable Pending pending(UUID player) {
        Pending entry = pending.get(player);
        return entry != null && entry.owner() == this ? entry : null;
    }

    @Nullable AnvilInput anvil() {
        return anvil;
    }

    /** Tells whether these prompts are built over no menus, so that their own listener hears a quit for them. */
    boolean alone() {
        return menus == null;
    }

    /** The click on an anvil prompt's slot; the result slot submits the name field's text. */
    void anvilClick(UUID player, long token, int rawSlot, @Nullable String renameText) {
        if (rawSlot != ANVIL_RESULT_SLOT) {
            return;
        }
        submit(player, token, renameText == null ? "" : renameText);
    }

    /** Any thread: judges the text an anvil or a dialog submitted for the ask, while the ask waits for an answer. */
    private void submit(UUID player, long token, String text) {
        Pending taken = take(player, token);
        if (taken != null) {
            answer(player, taken, text);
        }
    }

    /**
     * A prompt's anvil closed while its ask may still be pending. Another inventory opening over it ends the ask
     * with no message and opens nothing; any other close cancels it.
     */
    void surfaceClosed(UUID player, long token, InventoryCloseEvent.Reason reason) {
        if (reason == InventoryCloseEvent.Reason.OPEN_NEW) {
            Pending taken = takeWaiting(player, token);
            if (taken != null) {
                abandon(taken, PromptEnd.REPLACED);
            }
            return;
        }
        cancel(player, token);
    }

    /** Any thread: confirms the question of the ask while it waits for an answer. */
    void confirm(UUID player, long token) {
        Pending taken = take(player, token);
        if (taken != null) {
            hop(player, taken, live -> confirmed(live, taken));
        }
    }

    /** Ends a confirmed ask the caller took: closes its dialog and runs its confirmed step. */
    private void confirmed(Player player, Pending taken) {
        closeSurface(player, taken);
        try {
            Objects.requireNonNull(taken.ask().confirm()).confirmed().run();
        } catch (RuntimeException thrown) {
            logger.log(Level.WARNING, "gui: the confirmed step of a prompt for " + player.getName() + " failed: "
                + thrown, thrown);
            errors.report("gui.prompt", thrown);
        }
    }

    /** Any thread: ends the ask with the cancelled message and opens its menu again. */
    void cancel(UUID player, long token) {
        Pending taken = takeWaiting(player, token);
        if (taken != null) {
            hop(player, taken, live -> finish(live, taken, CANCELLED, taken.ask().origin(), PromptEnd.CANCELLED));
        }
    }

    /** Any thread: ends the ask with the timed-out message and opens its menu again. */
    void expire(UUID player, long token) {
        Pending taken = takeWaiting(player, token);
        if (taken != null) {
            hop(player, taken, live -> finish(live, taken, TIMED_OUT, taken.ask().origin(), PromptEnd.TIMED_OUT));
        }
    }

    /**
     * Ends the ask these prompts hold for the player, pending or waiting for its {@link Answer.Later}, as
     * {@link PromptEnd#REPLACED}, without a message, and opens nothing. Call on the player's entity thread.
     */
    void end(UUID player) {
        for (Map<UUID, Pending> asked : List.of(pending, judging)) {
            Pending entry = takeOwn(asked, player);
            if (entry != null) {
                closeSurface(entry.player(), entry);
                abandon(entry, PromptEnd.REPLACED);
            }
        }
    }

    /**
     * Ends the ask any prompts of the plugin hold for the player, as {@link #end(UUID)} ends an ask of these prompts.
     * Call on the player's entity thread.
     */
    private void replace(UUID player) {
        for (Map<UUID, Pending> asked : List.of(pending, judging)) {
            Pending entry = asked.remove(player);
            if (entry != null) {
                entry.owner().closeSurface(entry.player(), entry);
                entry.owner().abandon(entry, PromptEnd.REPLACED);
            }
        }
    }

    /** Takes the player's ask out of {@code asked} when these prompts asked it. */
    private @Nullable Pending takeOwn(Map<UUID, Pending> asked, UUID player) {
        Pending[] taken = new Pending[1];
        asked.computeIfPresent(player, (id, entry) -> {
            if (entry.owner() != this) {
                return entry;
            }
            taken[0] = entry;
            return null;
        });
        return taken[0];
    }

    /**
     * Ends the ask these prompts hold for a player who quit as {@link PromptEnd#LEFT}, and forgets what the anvil
     * and the dialog keep for them and the chat line taken from them.
     */
    void quit(UUID player) {
        Pending entry = takeOwn(pending, player);
        Pending judged = takeOwn(judging, player);
        asks.forgetLine(player);
        if (anvil != null) {
            anvil.forget(player);
        }
        if (dialog != null) {
            dialog.forget(player);
        }
        if (entry != null) {
            abandon(entry, PromptEnd.LEFT);
        }
        if (judged != null) {
            abandon(judged, PromptEnd.LEFT);
        }
    }

    /** Tells whether the anvil of these prompts opened the view and still shows it. */
    boolean owns(InventoryView view) {
        return anvil != null && anvil.owns(view);
    }

    /**
     * Ends every ask of these prompts without a message and opens nothing, then or later; nothing is asked
     * afterwards. An anvil or dialog still showing, including an anvil whose answer is still being judged, is taken
     * away from each online player the calling thread owns. The anvil of a player the calling thread does not own
     * is emptied from the calling thread, forgotten and stays open, as does the dialog of such a player, and once
     * the plugin is disabled no listener cancels the clicks of that anvil. Each ended ask of an online player the
     * calling thread owns ends as {@link PromptEnd#CANCELLED}.
     *
     * <p>{@link Menus#shutdown()} calls this for the prompts built over those menus. A plugin calls it at disable for
     * prompts built with {@link #Prompts(Menus.Parts, PromptMode, BedrockPlayers, BiConsumer)}. The listener of the
     * prompts stays registered.
     */
    public void shutdown() {
        stopping = true;
        List<Pending> ended = new ArrayList<>();
        for (Map<UUID, Pending> asked : List.of(pending, judging)) {
            for (UUID id : List.copyOf(asked.keySet())) {
                Pending entry = takeOwn(asked, id);
                if (entry != null) {
                    ended.add(entry);
                }
            }
        }
        Predicate<Player> here = player -> player.isOnline() && ownedHere.test(player);
        try {
            if (anvil != null) {
                anvil.shutdown(here);
            }
            if (dialog != null) {
                dialog.shutdown(here);
            }
        } finally {
            for (Pending entry : ended) {
                if (here.test(entry.player())) {
                    abandon(entry, PromptEnd.CANCELLED);
                }
            }
        }
    }

    /**
     * Tells whether the line a chat event carries was taken as an answer already, by the listener of any prompts of
     * the plugin.
     */
    boolean lineTaken(UUID player, Object event, boolean legacy) {
        return asks.taken(player, event, legacy);
    }

    /**
     * Tells whether the player's chat ask, of any prompts of the plugin, waits for its {@link Answer.Later}, and then
     * remembers the line {@code event} carries as taken, so the other event of the same line answers no ask either.
     */
    boolean swallowChat(UUID player, Object event, boolean legacy) {
        Pending waiting = judging.get(player);
        if (waiting == null || waiting.mode() != PromptMode.CHAT) {
            return false;
        }
        asks.took(player, event, legacy);
        return true;
    }

    /**
     * Takes the player's ask, of any prompts of the plugin, when it waits for a chat line, and remembers the line
     * {@code event} carries as taken.
     */
    @Nullable Pending takeChat(UUID player, Object event, boolean legacy) {
        Pending[] taken = new Pending[1];
        pending.computeIfPresent(player, (id, entry) -> {
            if (entry.mode() != PromptMode.CHAT) {
                return entry;
            }
            taken[0] = entry;
            return null;
        });
        if (taken[0] != null) {
            asks.took(player, event, legacy);
        }
        return taken[0];
    }

    /** Judges text for an ask the caller took, with the prompts that asked it, on the player's entity thread. */
    void answer(UUID player, Pending taken, String text) {
        String answer = clean(text);
        Prompts owner = taken.owner();
        owner.hop(player, taken, live -> owner.settle(live, taken, answer));
    }

    /** The text without surrounding whitespace, cut to {@link #MAX_LENGTH} characters. */
    static String clean(String text) {
        return cut(text.strip());
    }

    /** The first {@link #MAX_LENGTH} characters of the text, one fewer when that splits a surrogate pair. */
    static String cut(String text) {
        if (text.length() <= MAX_LENGTH) {
            return text;
        }
        int end = Character.isHighSurrogate(text.charAt(MAX_LENGTH - 1)) ? MAX_LENGTH - 1 : MAX_LENGTH;
        return text.substring(0, end);
    }

    private @Nullable Pending take(UUID player, long token) {
        Pending[] taken = new Pending[1];
        pending.computeIfPresent(player, (id, entry) -> {
            if (entry.owner() != this || entry.token() != token) {
                return entry;
            }
            taken[0] = entry;
            return null;
        });
        return taken[0];
    }

    /** Takes the ask of these prompts with the token, whether it waits for an answer or its {@link Answer.Later}. */
    private @Nullable Pending takeWaiting(UUID player, long token) {
        Pending taken = take(player, token);
        if (taken != null) {
            return taken;
        }
        Pending judged = judging.get(player);
        return judged != null && judged.owner() == this && judged.token() == token && judging.remove(player, judged)
            ? judged : null;
    }

    private boolean show(Player player, Pending entry, String initial, @Nullable Component note) {
        return handoff(player, entry, () -> open(player, entry, initial, note));
    }

    /**
     * Runs {@code replace}, which closes the player's inventory for an ask. For an ask that opens a menu when it
     * ends, a menu the player has open is handed off, as {@link Menus#handoff} does. For any other ask, a menu
     * session waiting to open again after {@link Menu#keepOpen} kept it ends first, as the viewer leaving it.
     */
    private boolean handoff(Player player, Pending entry, BooleanSupplier replace) {
        if (menus != null && entry.ask().menu() != null) {
            return menus.handoff(player, replace);
        }
        if (menus != null) {
            menus.leave(player);
        }
        return replace.getAsBoolean();
    }

    private boolean open(Player player, Pending entry, String initial, @Nullable Component note) {
        Ask ask = entry.ask();
        UUID id = player.getUniqueId();
        long token = entry.token();
        switch (entry.mode()) {
            case ANVIL:
                return anvilSurface().open(player, ask.question(), initial, token);
            case DIALOG:
                player.closeInventory(InventoryCloseEvent.Reason.PLUGIN);
                if (ask.confirm() != null) {
                    return dialogSurface().open(player, token, ask.question(), null, "", text -> confirm(id, token),
                        () -> cancel(id, token), false);
                }
                return dialogSurface().open(player, token, ask.question(), note, initial,
                    text -> submit(id, token, text), () -> cancel(id, token));
            default:
                player.closeInventory(InventoryCloseEvent.Reason.PLUGIN);
                return true;
        }
    }

    private void settle(Player player, Pending taken, String text) {
        Locale locale = locales.apply(player);
        if (text.equalsIgnoreCase(cancelWord(locale)) || text.equalsIgnoreCase(DEFAULT_CANCEL_WORD)) {
            finish(player, taken, CANCELLED, taken.ask().origin(), PromptEnd.CANCELLED);
            return;
        }
        if (taken.ask().confirm() != null) {
            if (text.equalsIgnoreCase(confirmWord(locale)) || text.equalsIgnoreCase(DEFAULT_CONFIRM_WORD)) {
                confirmed(player, taken);
            } else {
                refuse(player, taken, text, confirmHint(player, locale));
            }
            return;
        }
        PromptRequest request = taken.ask().menu();
        if (request == null) {
            check(player, taken, text);
            return;
        }
        Answer result;
        try {
            result = Objects.requireNonNull(request.answer().apply(text), "the answer function returned null");
        } catch (RuntimeException failure) {
            failed(player, taken, failure);
            return;
        }
        decide(player, taken, text, result);
    }

    private void decide(Player player, Pending taken, String text, Answer result) {
        switch (result) {
            case Answer.Accept accept -> finish(player, taken, null, accept.next(), null);
            case Answer.Retry retry -> refuse(player, taken, text, retry.reason());
            case Answer.Later later -> await(player.getUniqueId(), taken, later.answer(), (live, answer, failure) -> {
                Throwable cause = cause(failure);
                if (cause instanceof CancellationException) {
                    finish(live, taken, null, taken.ask().origin(), null);
                } else if (cause != null) {
                    failed(live, taken, cause);
                } else if (answer == null) {
                    failed(live, taken, new NullPointerException("the answer future completed with null"));
                } else {
                    decide(live, taken, text, answer);
                }
            });
        }
    }

    /**
     * Runs the refusal check of a {@link TextRequest}. A future that is complete is applied at once, and any other
     * as an {@link Answer.Later} is.
     */
    private void check(Player player, Pending taken, String text) {
        CompletableFuture<@Nullable Component> refusal;
        try {
            refusal = Objects.requireNonNull(Objects.requireNonNull(taken.ask().text()).check().apply(text),
                "the refusal check returned null");
        } catch (RuntimeException failure) {
            failed(player, taken, failure);
            return;
        }
        if (!refusal.isDone()) {
            await(player.getUniqueId(), taken, refusal,
                (live, reason, failure) -> checked(live, taken, text, reason, failure));
            return;
        }
        Component reason = null;
        Throwable failure = null;
        try {
            reason = refusal.join();
        } catch (CancellationException | CompletionException thrown) {
            failure = thrown;
        }
        checked(player, taken, text, reason, failure);
    }

    private void checked(Player player, Pending taken, String text, @Nullable Component reason,
                         @Nullable Throwable failure) {
        Throwable cause = cause(failure);
        if (cause instanceof CancellationException) {
            finish(player, taken, null, null, null);
        } else if (cause != null) {
            failed(player, taken, cause);
        } else if (reason != null) {
            refuse(player, taken, text, reason);
        } else {
            closeSurface(player, taken);
            try {
                Objects.requireNonNull(taken.ask().text()).accepted().accept(text);
            } catch (RuntimeException thrown) {
                logger.log(Level.WARNING, "gui: the accepted step of a prompt for " + player.getName() + " failed: "
                    + thrown, thrown);
                errors.report("gui.prompt", thrown);
            }
        }
    }

    private static @Nullable Throwable cause(@Nullable Throwable failure) {
        return failure instanceof CompletionException && failure.getCause() != null ? failure.getCause() : failure;
    }

    /**
     * Tells the player why the answer was refused, in the dialog shown again for a dialog ask and in chat for any
     * other, and keeps the ask waiting.
     */
    private void refuse(Player player, Pending taken, String text, Component reason) {
        Component told = source.render(player, locales.apply(player), REFUSED, Placeholder.component("reason", reason),
            Placeholder.unparsed("answer", text));
        if (taken.mode() != PromptMode.DIALOG) {
            player.sendMessage(told);
        }
        rearm(player, taken, text, told);
    }

    /** What a completed future of an ask is applied with, on the player's entity thread. */
    @FunctionalInterface
    private interface Applied<T> {

        void apply(Player live, @Nullable T result, @Nullable Throwable failure);
    }

    /**
     * Keeps the ask until {@code answer} completes, unless the prompts are stopping, a menu opened or a newer ask of
     * any prompts of the plugin took its place, which ends the ask, then applies the result on the player's entity
     * thread while the ask is still the one kept.
     */
    private <T> void await(UUID id, Pending taken, CompletableFuture<T> answer, Applied<T> applied) {
        if (stopping || inMenu(id) || pending.containsKey(id) || judging.putIfAbsent(id, taken) != null) {
            abandon(taken, stopping ? PromptEnd.CANCELLED : PromptEnd.REPLACED);
            return;
        }
        answer.whenComplete((result, failure) -> hop(id, null, live -> {
            if (judging.remove(id, taken)) {
                applied.apply(live, result, failure);
            }
        }));
    }

    /** Tells whether the player has a menu of the menus these prompts are built over open. */
    private boolean inMenu(UUID player) {
        return menus != null && menus.session(player).isPresent();
    }

    private void failed(Player player, Pending taken, Throwable failure) {
        logger.log(Level.WARNING, "gui: a prompt answer failed for " + player.getName() + ": " + failure, failure);
        errors.report("gui.prompt", failure);
        player.sendMessage(source.render(player, locales.apply(player), Menus.ERROR));
        finish(player, taken, null, taken.ask().origin(), null);
    }

    /**
     * Puts a refused ask back under its token with its first deadline, unless a newer ask or a menu took its place,
     * which ends the ask. An anvil no longer showing comes back on the next tick, and so does the dialog, with
     * {@code note} above its field and {@code text} in it; with another inventory open then, or when the server
     * refuses to show it, the ask ends. A {@link RuntimeException} of the server that fails to show the dialog is
     * thrown on after the ask ended.
     */
    private void rearm(Player player, Pending entry, String text, Component note) {
        UUID id = player.getUniqueId();
        if (stopping || inMenu(id) || judging.containsKey(id) || pending.putIfAbsent(id, entry) != null) {
            abandon(entry, stopping ? PromptEnd.CANCELLED : PromptEnd.REPLACED);
            return;
        }
        Duration left = Duration.ofNanos(entry.deadline() - nanos.getAsLong());
        if (!left.isPositive()) {
            expire(id, entry.token());
            return;
        }
        timer.accept(() -> expire(id, entry.token()), left);
        if (entry.mode() != PromptMode.CHAT && !showing(entry)) {
            boolean inDialog = entry.mode() == PromptMode.DIALOG;
            tasks.accept(player, () -> {
                if (pending.get(id) != entry || showing(entry)) {
                    return;
                }
                boolean shown;
                try {
                    shown = ownScreen.test(player)
                        && show(player, entry, inDialog ? text : entry.ask().initial(), inDialog ? note : null);
                } catch (RuntimeException failure) {
                    if (inDialog && pending.remove(id, entry)) {
                        abandon(entry, PromptEnd.REPLACED);
                    }
                    throw failure;
                }
                if (!shown && pending.remove(id, entry)) {
                    abandon(entry, PromptEnd.REPLACED);
                }
            });
        }
    }

    /**
     * Ends an ask the caller took: closes its anvil or dialog, tells the player {@code key} when one is given and
     * opens {@code next}. When no menu may open, or the menu does not open because the server refused its inventory
     * or opening it threw, the ask ends as {@code cause}, or without one as what keeps the menu from opening, which
     * is {@link PromptEnd#REPLACED} for a menu that does not open. A failure of the open is thrown on after the ask
     * ended. With no {@code next}, as for a {@link TextRequest}, the ask ends as {@code cause}, or without one as
     * {@link PromptEnd#CANCELLED}.
     */
    private void finish(Player player, Pending entry, @Nullable String key, @Nullable Route next,
                        @Nullable PromptEnd cause) {
        closeSurface(player, entry);
        if (key != null) {
            player.sendMessage(source.render(player, locales.apply(player), key));
        }
        if (menus == null || next == null) {
            abandon(entry, cause != null ? cause : PromptEnd.CANCELLED);
            return;
        }
        if (stopping || player.isDead() || !player.isOnline() || !ownScreen.test(player)) {
            abandon(entry, cause != null ? cause : stopping ? PromptEnd.CANCELLED
                : player.isDead() || !player.isOnline() ? PromptEnd.LEFT : PromptEnd.REPLACED);
            return;
        }
        UUID id = player.getUniqueId();
        MenuSession<?> before = menus.session(id).orElse(null);
        boolean opened = false;
        try {
            opened = menus.opens(player, next);
        } finally {
            // A menu whose opened step threw is open, and its session is the viewer's by then.
            if (!opened && menus.session(id).orElse(null) == before) {
                abandon(entry, cause != null ? cause : stopping ? PromptEnd.CANCELLED : PromptEnd.REPLACED);
            }
        }
    }

    private void abandon(Pending entry, PromptEnd end) {
        try {
            entry.ask().ended().accept(end);
        } catch (RuntimeException failure) {
            logger.log(Level.WARNING, "gui: the abandoned step of a prompt for " + entry.player().getName()
                + " failed: " + failure, failure);
            errors.report("gui.prompt", failure);
        }
    }

    private void closeSurface(Player player, Pending entry) {
        if (entry.mode() == PromptMode.ANVIL) {
            anvilSurface().close(player, entry.token());
        } else if (entry.mode() == PromptMode.DIALOG) {
            dialogSurface().close(player, entry.token());
        }
    }

    private boolean showing(Pending entry) {
        UUID id = entry.player().getUniqueId();
        return entry.mode() == PromptMode.ANVIL ? anvilSurface().showing(id, entry.token())
            : dialogSurface().showing(id, entry.token());
    }

    private AnvilInput anvilSurface() {
        return Objects.requireNonNull(anvil, "ANVIL");
    }

    private DialogPrompt dialogSurface() {
        return Objects.requireNonNull(dialog, "DIALOG");
    }

    private String cancelWord(Locale locale) {
        return word(locale, CANCEL_WORD, DEFAULT_CANCEL_WORD);
    }

    private String confirmWord(Locale locale) {
        return word(locale, CONFIRM_WORD, DEFAULT_CONFIRM_WORD);
    }

    private String word(Locale locale, String key, String fallback) {
        if (!source.has(locale, key)) {
            return fallback;
        }
        String word = PlainTextComponentSerializer.plainText().serialize(source.render(locale, key)).strip();
        return word.isEmpty() ? fallback : word;
    }

    /**
     * Runs {@code task} on the player's entity thread. When the player is gone, the ask {@code taken}, which the
     * caller took and nothing else holds, ends as {@link PromptEnd#LEFT} on the thread that found the player gone.
     */
    private void hop(UUID player, @Nullable Pending taken, Consumer<Player> task) {
        entity.call(player, live -> {
            task.accept(live);
            return null;
        }).whenComplete((done, failure) -> {
            Throwable cause = cause(failure);
            if (cause instanceof EntityUnavailableException) {
                if (taken != null) {
                    abandon(taken, PromptEnd.LEFT);
                }
            } else if (cause != null) {
                logger.log(Level.WARNING, "gui: a prompt for " + player + " failed: " + cause, cause);
                errors.report("gui.prompt", cause);
            }
        });
    }

    /** The link that makes these prompts the prompts of their menus. */
    private final class Link implements MenuPrompts {

        @Override
        public Asks asks() {
            return Prompts.this.asks;
        }

        @Override
        public void end(UUID player) {
            Prompts.this.end(player);
        }

        @Override
        public void quit(UUID player) {
            Prompts.this.quit(player);
        }

        @Override
        public boolean owns(InventoryView view) {
            return Prompts.this.owns(view);
        }

        @Override
        public void shutdown() {
            Prompts.this.shutdown();
        }
    }
}
