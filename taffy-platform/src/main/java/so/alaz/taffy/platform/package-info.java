/**
 * The classes every other Taffy module builds on: scheduling, shutdown and a stack of the steps of a disable, text,
 * items and a guard that keeps a plugin's own items out of vanilla recipes, time, cooldowns and counts that run out,
 * amounts of money, a leaderboard fed after commit, logging, a diagnostics report and its file form with recent log
 * lines, a paste link for a support text, command helpers, the shape of an import from another plugin, an update
 * check, a Discord webhook, weighted random picks and world-name patterns.
 *
 * <p>The shutdown classes assume one order while the owning plugin disables, with each step run through
 * {@link so.alaz.taffy.platform.Shutdown#closeQuietly} so that a failing step does not stop the next:
 * <ol>
 *   <li>the close of the plugin's ComfiConf connection, {@code ComfiConfConnection.close} of
 *       {@code taffy-comficonf}, which unregisters the plugin's settings from the bridge;</li>
 *   <li>the unregistering of the plugin's placeholders, {@code PlaceholderRegistration.unregister} of
 *       {@code taffy-hooks};</li>
 *   <li>the close of the plugin's menus, {@code Menus.shutdown} of {@code taffy-gui}, which ends every prompt and
 *       then closes the open menus of the players the disabling thread owns;</li>
 *   <li>the removal of the plugin's holograms, {@code HologramProvider.close} of {@code taffy-hooks}, which
 *       removes every hologram the plugin placed, on the disabling thread, and stops the provider;</li>
 *   <li>{@link so.alaz.taffy.platform.Scheduler#close()}, which stops the repeating tasks and completes the
 *       futures of unstarted dispatches as refused;</li>
 *   <li>{@link so.alaz.taffy.platform.TaskGate#close}, which refuses new async tasks and waits for the
 *       admitted ones;</li>
 *   <li>{@link so.alaz.taffy.platform.PendingSettlements#settleAll}, which settles the work no callback
 *       started;</li>
 *   <li>the close of whatever the settlements write to, such as storage;</li>
 *   <li>{@link so.alaz.taffy.platform.DiscordWebhook#close()}, which waits up to 5 seconds for the posts still in
 *       flight, and {@link so.alaz.taffy.platform.PasteService#close()}, which waits up to 5 seconds for the uploads
 *       and deletes still in flight to end and their futures to complete;</li>
 *   <li>the shutdown of the plugin's metrics, {@code Metrics.shutdown} of {@code taffy-metrics}, which stops
 *       reporting and makes the final send, so the reports raised by the steps before it are sent.</li>
 * </ol>
 *
 * <p>A {@link so.alaz.taffy.platform.ShutdownStack} runs its steps in this order when a plugin adds them in the
 * reverse order, with the metrics shutdown added through {@link so.alaz.taffy.platform.ShutdownStack#addLast}.
 *
 * <p>A {@link so.alaz.taffy.platform.Leaderboard} needs no step of its own: {@code Scheduler.close()} at step 5 ends
 * its task.
 */
package so.alaz.taffy.platform;
