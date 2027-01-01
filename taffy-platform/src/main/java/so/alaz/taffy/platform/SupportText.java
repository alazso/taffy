package so.alaz.taffy.platform;

import org.bukkit.plugin.Plugin;

import java.io.IOException;
import java.io.InputStream;
import java.nio.ByteBuffer;
import java.nio.CharBuffer;
import java.nio.charset.CharacterCodingException;
import java.nio.charset.CharsetDecoder;
import java.nio.charset.CoderResult;
import java.nio.charset.CodingErrorAction;
import java.nio.charset.MalformedInputException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.ZonedDateTime;
import java.time.format.DateTimeFormatter;
import java.util.List;
import java.util.Locale;
import java.util.StringJoiner;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * The lines of a support text, the form {@link DiagnosticFile} writes to a file and {@link PasteDocument} uploads:
 * a header, then titled parts whose text follows behind two spaces, each part passed whole through
 * {@link Redaction#hide}, and the entries of a {@link RecentLog}, each passed whole through it with the date, time
 * and level at its start kept.
 */
final class SupportText {

    /** The most bytes of a config file or a text part a support text holds. */
    static final int MAX_PART_BYTES = 256 * 1024;

    /** The line that follows a part cut at {@link #MAX_PART_BYTES}, behind {@link #INDENT}. */
    static final String CUT = "cut after the first 256 KiB";

    static final String INDENT = "  ";

    private static final DateTimeFormatter HEADER_TIME =
        DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm:ss xxx", Locale.ROOT);

    /** The date, time and level at the start of a {@link RecentLog} entry, up to the space after the level. */
    private static final Pattern ENTRY_HEAD =
        Pattern.compile("\\+?\\d{4,}-\\d{2}-\\d{2} \\d{2}:\\d{2}:\\d{2} [^ \\n]+ ");

    /**
     * A key at the start of a line: a name of up to 128 letters, digits, {@code _}, {@code .} and {@code -}, quoted or
     * not, then spaces and tabs and a colon before a blank, a line break or the end.
     */
    private static final Pattern KEY_START =
        Pattern.compile("[\"']?[\\w.-]{1,128}[\"']?[ \\t]*+:(?![^ \\t\\r\\n\\u0085\\u2028\\u2029])");

    private SupportText() {
    }

    /** The line {@code Diagnostics of <plugin> <version> at <yyyy-MM-dd HH:mm:ss> <offset>}. */
    static String header(Plugin plugin, ZonedDateTime now) {
        return "Diagnostics of " + plugin.getName() + " " + plugin.getPluginMeta().getVersion() + " at "
            + HEADER_TIME.format(now);
    }

    /**
     * Adds the line {@code Config <shown>} and the text of {@code file} as {@link Redaction#hide} returns it, or the
     * line {@code could not be read: <exception class>} when the file cannot be read or is not UTF-8.
     */
    static void config(List<String> lines, Path file, String shown) {
        lines.add("Config " + shown);
        try {
            part(lines, read(file));
        } catch (IOException | RuntimeException failure) {
            lines.add(INDENT + "could not be read: " + failure.getClass().getName());
        }
    }

    /** Adds the line {@code Config <shown>} and the line {@code could not be read: <class of failure>}. */
    static void unreadable(List<String> lines, String shown, Exception failure) {
        lines.add("Config " + shown);
        lines.add(INDENT + "could not be read: " + failure.getClass().getName());
    }

    /** Adds {@code title} and {@code text} as {@link Redaction#hide} returns it, cut as a config file is. */
    static void text(List<String> lines, String title, String text) {
        lines.add(title);
        try {
            part(lines, decode(text.getBytes(StandardCharsets.UTF_8)));
        } catch (CharacterCodingException unreachable) {
            // String.getBytes writes a lone surrogate as '?', so its bytes are always UTF-8.
            throw new IllegalStateException(unreachable);
        }
    }

    private static void part(List<String> lines, Text text) {
        indent(lines, Redaction.hide(text.text()), INDENT, INDENT);
        if (text.cut()) {
            lines.add(INDENT + CUT);
        }
    }

    /**
     * Adds the line {@code Recent log} and each entry of {@code log}, the oldest first, or the line {@code none}
     * behind two spaces when it holds none.
     */
    static void log(List<String> lines, RecentLog log) {
        lines.add("Recent log");
        List<String> entries = log.entries();
        if (entries.isEmpty()) {
            lines.add(INDENT + "none");
        }
        for (String entry : entries) {
            indent(lines, hidden(entry), INDENT, INDENT + INDENT);
        }
    }

    /** Adds each line of {@code text}, the first behind {@code first} and the others behind {@code rest}. */
    private static void indent(List<String> lines, String text, String first, String rest) {
        String indent = first;
        for (String line : text.lines().toList()) {
            lines.add(line.isEmpty() ? "" : indent + line);
            indent = rest;
        }
    }

    /** {@code entry} as {@link Redaction#hide} returns it, with the date, time and level at its start kept. */
    private static String hidden(String entry) {
        String text = unified(entry);
        Matcher head = ENTRY_HEAD.matcher(text);
        int start = head.lookingAt() ? head.end() : 0;
        return text.substring(0, start) + Redaction.hide(text.substring(start));
    }

    /** {@code text} with its line breaks written as {@code \n}, as {@link #unified(String, boolean)} reads them. */
    static String unified(String text) {
        return unified(text, true);
    }

    /**
     * {@code text} with each line break it reads written as {@code \n}. Each {@code \n} and {@code \r\n} is one. A lone
     * {@code \r}, U+0085, U+2028 or U+2029 outside a quoted value is one when the line before it holds only spaces and
     * tabs; when what follows it, past spaces, tabs and line breaks, is the end of the text, a {@code #}, a list item
     * or a key; or when text indented by a space or a tab follows it that way and the line before it, or the last line
     * before it that holds more than blanks and a {@code #} comment, ends in a key with no value or a block scalar
     * header. A quoted value opens with {@code "} or {@code '} where a YAML value can start, at the start of a line's
     * text, past {@code :}, {@code =} or {@code =>}, past the {@code -} of a list item, or past {@code [},
     * <code>&#123;</code> or {@code ,} in a flow collection, and closes before the next {@code \n} or {@code \r\n}, or
     * before the end of a text that is not whole; a quote that does not close is read as other text. Any other lone
     * {@code \r}, U+0085, U+2028 or U+2029 stays part of its line, a lone {@code \r} written as U+2028, so that
     * {@link Redaction#hide}, which reads U+0085, U+2028 and U+2029 as part of a value, reads the value that holds it
     * whole. The time taken grows linearly with the length of the text.
     *
     * @param whole whether the text ends where its source does; when it does not, a decision that depends on what
     *     follows the end reads no line break
     */
    static String unified(String text, boolean whole) {
        return new LineReader(text, whole, -1).read();
    }

    /** The reading of one text for {@link #unified(String, boolean)}. */
    private static final class LineReader {

        private static final int PLAIN = 0;
        private static final int LINE = 1;
        private static final int NO_LINE = 2;

        private final String text;
        private final boolean whole;
        private final StringBuilder out;
        private final Matcher key;
        /** An index of {@link #text}, or -1. */
        private final int mark;
        /** The index in {@link #out} where the character at {@link #mark} is written, or -1. */
        private int marked = -1;
        /** The index in {@link #out} where the current line starts. */
        private int lineBegin;
        /** The index in {@link #out} of the first character of the line that is no blank, or -1. */
        private int contentStart = -1;
        /** The index in {@link #out} after the last character of the line that is no blank, line break or comment. */
        private int contentEnd;
        private boolean comment;
        private char quote;
        private boolean valueStart = true;
        private boolean blankBefore = true;
        /** The index in {@link #text} of the first character after the blanks and line breaks last skipped. */
        private int next = -1;
        private int nextKind;
        /** The index in {@link #out} of the last line before this one that holds more than blanks and a comment. */
        private int lastBegin = -1;
        /** {@link #contentStart} of that line. */
        private int lastStart = -1;
        /** {@link #contentEnd} of that line. */
        private int lastEnd = -1;
        /** The depth of the flow collections open on the current line. */
        private int flow;
        private int headerEnd = -1;
        private boolean header;

        LineReader(String text, boolean whole, int mark) {
            this.text = text;
            this.whole = whole;
            this.mark = mark;
            this.out = new StringBuilder(text.length());
            this.key = KEY_START.matcher(text);
        }

        /** The index in the text {@link #read} returned where the character at the mark was written, or -1. */
        int marked() {
            return marked;
        }

        String read() {
            int length = text.length();
            for (int i = 0; i < length; i++) {
                if (marked < 0 && mark >= 0 && i >= mark) {
                    marked = out.length();
                }
                char c = text.charAt(i);
                boolean hard = c == '\n' || c == '\r' && i + 1 < length && text.charAt(i + 1) == '\n';
                boolean soft = !hard && breakChar(c);
                if (hard || soft && quote == 0 && breaks(i)) {
                    out.append('\n');
                    if (c == '\r' && hard) {
                        i++;
                    }
                    if (contentStart >= 0) {
                        lastBegin = lineBegin;
                        lastStart = contentStart;
                        lastEnd = contentEnd;
                    }
                    lineBegin = out.length();
                    contentStart = -1;
                    contentEnd = lineBegin;
                    comment = false;
                    quote = 0;
                    flow = 0;
                    valueStart = true;
                    blankBefore = true;
                    continue;
                }
                out.append(c == '\r' ? '\u2028' : c);
                if (soft || comment) {
                    continue;
                }
                if (quote == '"') {
                    if (c == '\\' && i + 1 < length && !breakChar(text.charAt(i + 1))) {
                        out.append(text.charAt(++i));
                    } else if (c == '"') {
                        quote = 0;
                        valueStart = false;
                    }
                } else if (quote == '\'') {
                    if (c == '\'' && i + 1 < length && text.charAt(i + 1) == '\'') {
                        out.append(text.charAt(++i));
                    } else if (c == '\'') {
                        quote = 0;
                        valueStart = false;
                    }
                } else if (c == '#' && blankBefore) {
                    comment = true;
                    continue;
                } else if ((c == '"' || c == '\'') && valueStart && closes(i, c)) {
                    quote = c;
                } else if (!blank(c)) {
                    valueStart = valueAfter(c, i);
                }
                blankBefore = blank(c);
                if (!blank(c) || quote != 0) {
                    if (contentStart < 0) {
                        contentStart = out.length() - 1;
                    }
                    contentEnd = out.length();
                }
            }
            if (marked < 0 && mark >= 0) {
                marked = out.length();
            }
            return out.toString();
        }

        /**
         * Whether a value can start after the character {@code c} at {@code at} of the text, past blanks: after
         * {@code :}, {@code =} and {@code =>}, after a {@code -} that starts a list item, after a {@code [} or
         * <code>&#123;</code> that starts a flow collection, and after a {@code ,} inside one. Tracks the depth of the
         * flow collections of the line.
         */
        private boolean valueAfter(char c, int at) {
            return switch (c) {
                case ':', '=' -> true;
                case '>' -> at > 0 && text.charAt(at - 1) == '=';
                case '-' -> valueStart && (at + 1 == text.length() || blank(text.charAt(at + 1))
                    || breakChar(text.charAt(at + 1)));
                case '[', '{' -> {
                    if (valueStart) {
                        flow++;
                    }
                    yield valueStart;
                }
                case ',' -> flow > 0;
                case ']', '}' -> {
                    if (flow > 0) {
                        flow--;
                    }
                    yield false;
                }
                default -> false;
            };
        }

        /**
         * Whether the quote {@code q} at {@code at} of the text closes before the next {@code \n} or {@code \r\n},
         * or before the end of a text that is not whole, with the escapes a quoted value has.
         */
        private boolean closes(int at, char q) {
            int length = text.length();
            for (int j = at + 1; j < length; j++) {
                char c = text.charAt(j);
                if (c == '\n' || c == '\r' && j + 1 < length && text.charAt(j + 1) == '\n') {
                    return false;
                }
                if (breakChar(c)) {
                    continue;
                }
                if (q == '"' && c == '\\' && j + 1 < length && !breakChar(text.charAt(j + 1))) {
                    j++;
                } else if (q == '\'' && c == '\'' && j + 1 < length && text.charAt(j + 1) == '\'') {
                    j++;
                } else if (c == q) {
                    return true;
                }
            }
            return !whole;
        }

        /** Whether the lone {@code \r}, U+0085, U+2028 or U+2029 at {@code at} of the text is a line break. */
        private boolean breaks(int at) {
            if (contentEnd == lineBegin && !comment) {
                return true;
            }
            if (next <= at) {
                next = at + 1;
                while (next < text.length() && (blank(text.charAt(next)) || breakChar(text.charAt(next)))) {
                    next++;
                }
                nextKind = next == text.length() ? (whole ? LINE : NO_LINE) : kind(next);
            }
            if (nextKind != PLAIN) {
                return nextKind == LINE;
            }
            if (!blank(text.charAt(next - 1))) {
                return false;
            }
            if (contentStart >= 0) {
                return header(lineBegin, contentStart, contentEnd);
            }
            return lastStart >= 0 && header(lastBegin, lastStart, lastEnd);
        }

        /** What a line that starts at {@code start} of the text begins with, as {@link #breaks} reads it. */
        private int kind(int start) {
            char c = text.charAt(start);
            if (c == '#') {
                return LINE;
            }
            if (c == '-') {
                if (start + 1 == text.length()) {
                    return whole ? LINE : NO_LINE;
                }
                if (blank(text.charAt(start + 1)) || breakChar(text.charAt(start + 1))) {
                    return LINE;
                }
            }
            key.region(start, text.length());
            if (key.lookingAt()) {
                return whole || !key.hitEnd() ? LINE : NO_LINE;
            }
            return !whole && key.hitEnd() ? NO_LINE : PLAIN;
        }

        /**
         * Whether the line of {@link #out} that starts at {@code begin}, with its first character that is no blank at
         * {@code start} and its content ending at {@code end}, ends in a key with no value or a block scalar header,
         * such as {@code key: |-}.
         */
        private boolean header(int begin, int start, int end) {
            if (headerEnd == end) {
                return header;
            }
            headerEnd = end;
            int last = end;
            int indicators = 0;
            while (indicators < 2 && last > begin && "123456789+-".indexOf(out.charAt(last - 1)) >= 0) {
                last--;
                indicators++;
            }
            int colon = end - 1;
            if (last > begin && (out.charAt(last - 1) == '|' || out.charAt(last - 1) == '>')) {
                int blanks = last - 1;
                while (blanks > begin && blank(out.charAt(blanks - 1))) {
                    blanks--;
                }
                if (blanks < last - 1) {
                    colon = blanks - 1;
                }
            }
            header = colon > begin && start < colon && out.charAt(colon) == ':';
            return header;
        }
    }

    private static boolean blank(char c) {
        return c == ' ' || c == '\t';
    }

    private static boolean breakChar(char c) {
        return c == '\n' || c == '\r' || c == '\u0085' || c == '\u2028' || c == '\u2029';
    }

    /** Whether {@code text} holds a {@code \n}, a {@code \r}, U+0085, U+2028 or U+2029. */
    static boolean holdsLineBreak(String text) {
        for (int i = 0; i < text.length(); i++) {
            if (breakChar(text.charAt(i))) {
                return true;
            }
        }
        return false;
    }

    /**
     * The path of {@code file} inside {@code dataFolder} with {@code /} between its names, or the name of
     * {@code file} alone when it is outside.
     */
    static String shown(Path file, Path dataFolder) {
        Path absolute = file.toAbsolutePath().normalize();
        Path base = dataFolder.toAbsolutePath().normalize();
        if (absolute.startsWith(base) && !absolute.equals(base)) {
            StringJoiner relative = new StringJoiner("/");
            base.relativize(absolute).forEach(name -> relative.add(name.toString()));
            return relative.toString();
        }
        Path name = absolute.getFileName();
        return name == null ? "" : name.toString();
    }

    private record Text(String text, boolean cut) {
    }

    /** The text of {@code file}, as {@link #decode} returns its first bytes. */
    private static Text read(Path file) throws IOException {
        byte[] bytes;
        try (InputStream in = Files.newInputStream(file)) {
            bytes = in.readNBytes(MAX_PART_BYTES + 1);
        }
        return decode(bytes);
    }

    /**
     * The text of {@code bytes} without a byte order mark, with its line breaks written as {@link #unified} reads
     * them, and, when there are more than {@value #MAX_PART_BYTES} bytes, cut after the last of those line breaks
     * among the first {@value #MAX_PART_BYTES}, without the blank lines and lines that hold only a {@code #} comment
     * before that cut. Only the bytes up to the last {@code \n}, {@code \r}, U+0085, U+2028 or U+2029 among the
     * first {@value #MAX_PART_BYTES} are decoded then, and a byte that is not UTF-8 among them fails the decoding only
     * when it lies before the cut.
     */
    private static Text decode(byte[] bytes) throws CharacterCodingException {
        boolean cut = bytes.length > MAX_PART_BYTES;
        int kept = Math.min(bytes.length, MAX_PART_BYTES);
        if (cut) {
            // A line break is an ASCII byte or a whole UTF-8 sequence that starts with a lead byte, so no match of
            // one is part of another character.
            while (kept > 0 && (!breakBefore(bytes, kept) || bytes[kept - 1] == '\r' && bytes[kept] == '\n')) {
                kept--;
            }
        }
        CharsetDecoder decoder = StandardCharsets.UTF_8.newDecoder()
            .onMalformedInput(CodingErrorAction.REPORT)
            .onUnmappableCharacter(CodingErrorAction.REPORT);
        ByteBuffer in = ByteBuffer.wrap(bytes, 0, kept);
        // A UTF-8 sequence gives at most as many chars as it has bytes, and one that is not UTF-8 gives one U+FFFD.
        CharBuffer chars = CharBuffer.allocate(kept);
        int malformed = -1;
        int malformedLength = 0;
        CoderResult result = decoder.decode(in, chars, true);
        while (result.isError()) {
            if (malformed < 0) {
                malformed = chars.position();
                malformedLength = result.length();
            }
            in.position(in.position() + result.length());
            chars.put('\uFFFD');
            result = decoder.decode(in, chars, true);
        }
        decoder.flush(chars);
        if (malformed >= 0 && !cut) {
            throw new MalformedInputException(malformedLength);
        }
        String decoded = chars.flip().toString();
        int start = decoded.startsWith("\uFEFF") ? 1 : 0;
        LineReader reader = new LineReader(decoded.substring(start), !cut, malformed < 0 ? -1 : malformed - start);
        String text = reader.read();
        if (cut) {
            int end = text.lastIndexOf('\n') + 1;
            while (end > 0) {
                int lineStart = text.lastIndexOf('\n', end - 2) + 1;
                if (!blankOrComment(text, lineStart, end - 1)) {
                    break;
                }
                end = lineStart;
            }
            if (malformed >= 0 && reader.marked() < end) {
                throw new MalformedInputException(malformedLength);
            }
            text = text.substring(0, end);
        }
        return new Text(text, cut);
    }

    /** Whether a {@code \n}, a {@code \r}, U+0085, U+2028 or U+2029 ends just before {@code end} of {@code bytes}. */
    private static boolean breakBefore(byte[] bytes, int end) {
        if (end < 1) {
            return false;
        }
        byte last = bytes[end - 1];
        if (last == '\n' || last == '\r') {
            return true;
        }
        if (last == (byte) 0x85) {
            return end >= 2 && bytes[end - 2] == (byte) 0xC2;
        }
        return (last == (byte) 0xA8 || last == (byte) 0xA9) && end >= 3 && bytes[end - 2] == (byte) 0x80
            && bytes[end - 3] == (byte) 0xE2;
    }

    /** Whether the characters from {@code start} to {@code end} are only spaces and tabs, or a {@code #} after them. */
    private static boolean blankOrComment(String text, int start, int end) {
        for (int i = start; i < end; i++) {
            char c = text.charAt(i);
            if (c == '#') {
                return true;
            }
            if (c != ' ' && c != '\t') {
                return false;
            }
        }
        return true;
    }
}
