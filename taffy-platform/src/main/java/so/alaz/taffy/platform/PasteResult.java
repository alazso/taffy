package so.alaz.taffy.platform;

import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.event.ClickEvent;
import net.kyori.adventure.text.minimessage.tag.resolver.Placeholder;
import net.kyori.adventure.text.minimessage.tag.resolver.TagResolver;
import org.jetbrains.annotations.Nullable;

import java.net.URI;
import java.time.Instant;
import java.util.Objects;

/**
 * A paste a {@link PasteService} stored, as the service's answer gave it.
 *
 * <p>Anyone who has the {@link #url()} can read the paste, and nothing marks its page against search indexing. Send
 * the link through {@link Messages}, or in a {@link DiagnosticReport.Line} made with its constructor or with
 * {@link DiagnosticReport.Line#of(String)}: {@link Redaction#hide}, and with it
 * {@link DiagnosticReport.Line#redacted(String, String)}, writes the host of any URL as {@code [host hidden]}.
 *
 * <p>{@link #toString()} leaves the delete token out. Keep the token where only the plugin reads it, and never write
 * it to a log: {@link Redaction#hide} does not hide it.
 *
 * <p>{@link PasteService#upload} gives a result whose id is 1 to 32 ASCII letters and digits and whose URIs are
 * absolute {@code https} or {@code http} URIs with a host. The constructor checks only that no part but the expiry
 * and the token is null, so a result a plugin builds holds what it passed.
 *
 * @param id the paste's id
 * @param url the paste's page
 * @param raw the paste's text alone
 * @param expires when the service deletes the paste unless its page is viewed before, as the service gave it at the
 *     upload, or null when the answer gave none or one that is not a JSON integer of seconds, written without a
 *     fraction or an exponent, within the range of {@link Instant}. On mclo.gs only a view of the page moves this
 *     time on, 90 days past the view, so the paste can outlive it
 * @param deleteToken the token that deletes the paste, which the service gives once, or null when the answer gave
 *     none or one that is not 64 hex digits
 * @since 0.6.5
 */
public record PasteResult(String id, URI url, URI raw, @Nullable Instant expires, @Nullable String deleteToken) {

    /**
     * Checks the parts that cannot be null.
     *
     * @throws NullPointerException if {@code id}, {@code url} or {@code raw} is {@code null}
     */
    public PasteResult {
        Objects.requireNonNull(id, "id");
        Objects.requireNonNull(url, "url");
        Objects.requireNonNull(raw, "raw");
    }

    /**
     * A MiniMessage placeholder {@code <name>} that writes {@link #url()} as plain text, opens it on a click and puts
     * it in the chat box on a shift-click, so the reader can open or copy it. The tags around the placeholder style
     * it.
     *
     * @param name the placeholder's name
     * @return the placeholder
     * @throws IllegalArgumentException if {@code name} is not a name MiniMessage accepts for a tag
     * @throws NullPointerException if {@code name} is {@code null}
     */
    public TagResolver link(String name) {
        Objects.requireNonNull(name, "name");
        String shown = url.toString();
        return Placeholder.component(name,
            Component.text(shown).clickEvent(ClickEvent.openUrl(shown)).insertion(shown));
    }

    /**
     * The id, the two URIs and the expiry, without the delete token.
     *
     * @return the text
     */
    @Override
    public String toString() {
        return "PasteResult[id=" + id + ", url=" + url + ", raw=" + raw + ", expires=" + expires + "]";
    }
}
