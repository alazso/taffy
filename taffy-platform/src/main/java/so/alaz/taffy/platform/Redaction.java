package so.alaz.taffy.platform;

import java.util.List;
import java.util.Objects;
import java.util.regex.Pattern;

/**
 * Hides secrets and personal data in free text, such as the message of an exception, before the text is shown
 * where others can read it. {@link #hide} applies these rules, in this order:
 *
 * <ol>
 *   <li>a whole jdbc URL, up to the next whitespace or quote. A jdbc URL whose third part is an absolute path,
 *       also behind {@code file:}, such as {@code jdbc:sqlite:C:\Users\John Smith\server\data.db} or
 *       {@code jdbc:sqlite:/home/john/My Server/data.db}, is read with the folder names of rule 12, spaces
 *       included;</li>
 *   <li>the user name and password before the {@code @} of a URI of any scheme, such as
 *       {@code redis://default:hunter2@cache:6379}, when both are present. The password runs to the last
 *       {@code @} before the next whitespace when that {@code @} is at most 128 characters in and no
 *       {@code ://} comes before it, a {@code /} included, and otherwise to the last {@code @} before the next
 *       {@code /}. What follows the {@code :} is read as a port when it is 1 to 5 digits that end the text or
 *       that whitespace or one of {@code / ? # [ ] { } "} follows, as in
 *       {@code http://localhost:8080/users/a@b} or {@code [redis://cache-1:6379]}, so a password of that shape
 *       stays;</li>
 *   <li>an email address whose last label has two or more characters, with a {@code +} in the name before the
 *       {@code @}, as in {@code john+tag@example.org};</li>
 *   <li>a bearer token, and what follows {@code Authorization: Basic} in either letter case and 1 to 4 spaces,
 *       also with a {@code =} or {@code ,} for the {@code :}, a quote after the key, up to four spaces around that
 *       sign and up to two quotes or opening brackets before {@code Basic}, as in
 *       {@code {Authorization=[Basic dXNlcjpwYXNz]}} or {@code setHeader("Authorization", "Basic dXNlcjpwYXNz")}.
 *       One word of letters with no upper case letter after its first stays, so
 *       {@code Authorization: Basic authentication is not supported} reads as written;</li>
 *   <li>an AWS access key id;</li>
 *   <li>a UUID in either letter case, with its dashes, also inside a longer word such as
 *       {@code data_<uuid>}, or as 32 hex digits without them that no further hex digit touches;</li>
 *   <li>the quoted user and host of a MySQL or MariaDB account, as in {@code 'mc_prod'@'db.example.net'};</li>
 *   <li>the double-quoted name after the word {@code user} or {@code role} in either letter case, as PostgreSQL
 *       writes it in {@code password authentication failed for user "mc_prod"}, when the name is 1 to 64
 *       characters without whitespace;</li>
 *   <li>an {@code api_key}, {@code apikey}, {@code token} or {@code secret} query value;</li>
 *   <li>the value after {@code =} or {@code :} of a key that holds {@code password}, {@code passwd},
 *       {@code pwd}, {@code passphrase}, {@code secret}, {@code token}, {@code api_key}, {@code access_key},
 *       {@code private_key}, {@code license_key} or {@code licence_key} in either letter case, with {@code -} or
 *       nothing in place of the {@code _}, and the value after the {@code =} of a key that ends in {@code pass}
 *       with no letter before it, such as {@code pass=} or {@code db_pass=}, or in {@code Pass} after a lower
 *       case letter, such as {@code dbPass=}. Such a key in quotes is a key before a {@code :} too, as in
 *       {@code "db_pass": "x"}, and its value of 1 to 3 digits stays before either sign, so
 *       {@code pass=3 fail=2} reads as written. A {@code =>} counts as the {@code =}. The value is one word or a
 *       quoted text on the key's line. It is the rest of the line when a key that ends in {@code password},
 *       {@code passwd}, {@code pwd} or {@code passphrase} starts its line with up to 64 characters before that
 *       word, also after the {@code -} of a list item, and the value starts with neither a quote nor the
 *       carriage return of a {@code \r\n} line break, as in {@code password: my pass word}. That value runs to the
 *       next {@code \n}, so in a text whose lines end in a lone carriage return it holds the rest of the text. A
 *       value that starts with {@code -} and a space is a list.
 *       The list may also start on a line below the key when only blank lines stand between them, so the items
 *       below {@code tokens:} are hidden as one value. The list is the rest of its first line and every following
 *       line that starts with {@code -} and a space after any spaces and tabs, that starts with the indentation
 *       of the first {@code -} of a list below its key and then a space or tab, such as a line below a
 *       {@code - token:} in that list, or whose indentation holds a tab when the line before it ends in a
 *       {@code :}, also with a block indicator or a {@code #} comment after the {@code :}, together with the blank
 *       lines and lines that hold only a {@code #} comment between them. A
 *       comment line in which one of the words of the first sentence or {@code pass}, up to 20 letters, digits,
 *       {@code _} and {@code -}, a quote or none, whitespace, a {@code :}, {@code =} or {@code =>}, spaces and
 *       tabs, and {@code -} and a space follow each other, as in {@code # tokens: - abc}, continues the list too,
 *       also when no line that continues it follows. A key that starts its line, also in quotes and after the
 *       {@code -} of a list item, with up to 64 letters, digits, {@code _}, {@code .} and {@code -} before one of
 *       the words of the first sentence but {@code pass} and up to 20 after it, and whose {@code :} only a
 *       {@code |} or {@code >} with up to two of {@code 1} to {@code 9}, {@code +} and {@code -}, a {@code #}
 *       comment or nothing follows on its line, is a block key, unless the part of its name after the last
 *       {@code .} starts with an upper case letter and ends in {@code Exception}, {@code Error} or
 *       {@code Throwable}, as in the class name {@code so.alaz.shop.TokenException} that starts a stack trace. So
 *       {@code Bot.Token:} and {@code Jwt.PrivateKey: |} are block keys. The value of a block key is the block
 *       below it: the text of a YAML block scalar, as below {@code private-key: |}, or a section, as below
 *       {@code token:}. For a block key and its block, a line starts at the start of the text or after a
 *       {@code \n}, so a key after a lone carriage return, U+0085, U+2028 or U+2029 on its line is no block key.
 *       When the first line below a block key, past blank lines and lines that hold only a {@code #} comment, is a
 *       list item at the key's indentation, where the {@code -} of a list item before the key counts as a space or
 *       tab, the value is that list as above, from the first of those comment lines or from a {@code #} comment on
 *       the key's line, as below {@code tokens:} with {@code # retired} above {@code - abc}. A line is deeper than
 *       the key when its indentation starts with the key's and then a space or tab, where the {@code -} of a list
 *       item counts as a space or tab. The key has a block when, past blank lines and
 *       {@code #} comment lines that are not deeper than the key, the first line below it is deeper than the key.
 *       The block is that line, the comment lines above it, and each later line that is deeper than the key,
 *       that is a list item at any indentation when that first deeper line is a list item, or whose indentation
 *       holds a tab when the line of the block before it ends in a {@code :}, also with a block indicator or a
 *       {@code #} comment after the {@code :}, as in a tab-indented {@code token: |} inside the block, with the
 *       blank lines and comment lines between these lines. Any other line ends the block, also one whose
 *       indentation mixes tabs and spaces with the key's so that it looks deeper. The block is hidden as one, from
 *       the first character after the indentation of its first line to the end of its last. When a block key has
 *       no block and the first
 *       line below it that is neither blank nor a comment line has an indentation that is no start of the key's,
 *       with a space in place of the {@code -} of a list item, and is neither a list item nor a key that a space or
 *       the end of its line follows, that line is the value and is hidden with the comment lines above it, as
 *       below a {@code token:} indented with spaces and a line indented with a tab. The value of a block key that
 *       ends in {@code password}, {@code passwd}, {@code pwd} or {@code passphrase} starts at a {@code #} comment
 *       on the key's line, so that comment is hidden too. Any other key that ends its line has no value, and the
 *       line below it is read on its own, so an empty {@code password:} above {@code username: root} hides
 *       nothing.
 *       The value {@code YES} or {@code NO} on the key's line stays, so {@code (using password: YES)}
 *       reads as the driver wrote it. The plain word {@code token}, {@code tokens}, {@code secret} or
 *       {@code secrets} before a {@code :} is no key when a letter, a digit or a {@code _} and whitespace come
 *       before it, so {@code Invalid token: expected ;} stays. It is a key when it is quoted, when it starts its
 *       line, also after the {@code -} of a list item, after any other character and up to 8 spaces or tabs, as
 *       in {@code Loaded {token: abc}}, {@code login failed, token: abc} or {@code discord: token: abc}, and when
 *       its value has 6 or more characters with a digit among the first 65, as in {@code Bot token: abc123}. Such
 *       a word is a key before a {@code =}, and so is a longer name around it before either sign, such as
 *       {@code bot-token}, {@code discord.token}, {@code tokenValue} or {@code secretKey};</li>
 *   <li>an SQL statement that starts with {@code SELECT ... FROM}, {@code INSERT INTO} (also with
 *       {@code IGNORE} or {@code OR} and a word between the two), {@code UPDATE ... SET},
 *       {@code DELETE FROM}, {@code REPLACE INTO}, {@code MERGE INTO}, {@code CREATE TABLE},
 *       {@code ALTER TABLE} or {@code DROP TABLE} in either letter case, with what follows that start on the
 *       line, up to 200 characters. One of these verbs without the rest, as in
 *       {@code Failed to update balance for shop 12}, stays, and so does a statement of another shape. A
 *       {@code FROM} or {@code INTO} that {@code the}, {@code an}, {@code this}, {@code that}, {@code these},
 *       {@code those}, {@code your}, {@code my}, {@code our} or {@code their} follows starts no statement, so
 *       {@code Could not delete from the cache} stays, when spaces and a letter come after that word and none of
 *       these stands in the 200 characters after it, on its line or a later one and before the next of the verbs
 *       above: {@code WHERE}, {@code VALUES (}, {@code DEFAULT VALUES}, {@code RETURNING}, {@code ORDER BY},
 *       {@code GROUP BY}, {@code HAVING}, {@code LIMIT} and a digit, {@code SET} with a name and a {@code =},
 *       {@code JOIN} or {@code USING} with {@code ON} at most three words later, {@code --} or the start of a
 *       block comment. After {@code SELECT} this holds only when 1 to 8 words of letters stand between it and
 *       {@code FROM}, so {@code Please select a kit from the list} stays and {@code SELECT * FROM the list} is
 *       hidden. A statement whose table has one of the ten words as its name and that holds none of those, such
 *       as {@code SELECT name FROM the t}, stays as well. Any other sentence that holds one of these starts,
 *       such as {@code Could not delete from disk cache}, is hidden from that word on;</li>
 *   <li>a {@code file:} URL that no letter or digit precedes, up to the next whitespace or quote, and a Windows
 *       path that starts with a drive letter and a backslash, or with a drive letter that no letter or digit
 *       precedes and one {@code /}, with two backslashes, a server name of letters, digits, {@code _},
 *       {@code .}, {@code $} and {@code -} and a backslash, as in
 *       {@code \\files\share\John\x.yml}, or with {@code Users} in either letter case that no letter or digit
 *       precedes and a backslash, as in {@code ..\Users\John\x.yml}, which is hidden from {@code Users} on.
 *       Each of the first 64 folder names of the path holds up to three single
 *       spaces, as in {@code C:\Users\John Smith\Desktop\x.yml}. A space ends the path when no {@code \} or
 *       {@code /} follows within three more words, and when the word before it ends in a file extension (a dot,
 *       a letter and up to four more letters or digits), so {@code C:\srv\x.yml is not valid/readable} keeps
 *       its words. A path without such an extension takes the words up to that slash with it, as in
 *       {@code C:\srv\data and logs/x};</li>
 *   <li>an absolute Unix path of one segment and a further slash or more, such as {@code /home/} or
 *       {@code /etc/hosts}. {@code /home} alone stays. Each of the next 64 folder names holds up to three single
 *       spaces between words of letters, digits, {@code _}, {@code .} and {@code -}, as in
 *       {@code /home/john smith/server/x}, and a space ends the path as it does in the rule before. A space
 *       also ends it before the lower case word {@code to}, {@code at}, {@code in}, {@code is}, {@code on},
 *       {@code from}, {@code after}, {@code with}, {@code uses}, {@code has}, {@code was} or {@code not}, so
 *       {@code Failed to save /srv/world after 3 attempts/retries} keeps the words after the path;</li>
 *   <li>the id and token of a Discord webhook URL that starts with {@code https://} or {@code http://} on
 *       {@code discord.com} or {@code discordapp.com}, also with a {@code canary} or {@code ptb} label or an API
 *       version, and its query;</li>
 *   <li>a host name of two or more labels that ends in {@code com}, {@code net}, {@code org}, {@code io},
 *       {@code gg}, {@code dev}, {@code me}, {@code co}, {@code xyz}, {@code eu}, {@code de}, {@code uk},
 *       {@code us}, {@code fr}, {@code nl}, {@code ca}, {@code au}, {@code ru}, {@code br}, {@code pl},
 *       {@code internal}, {@code local} or {@code lan}. A name that a further label follows, such as the class
 *       name {@code org.apache.commons.io.FileUtils}, stays. So does a name whose first label is
 *       {@code java}, {@code javax}, {@code jdk}, {@code sun}, {@code kotlin}, {@code com}, {@code org} or
 *       {@code net}, such as {@code java.io} or {@code com.example.Me}, and a name of two labels of two
 *       letters each, such as {@code pt.br}. Any other dotted name whose last label is one of these endings is
 *       hidden, a file name, a class name and a configuration key included, such as {@code messages.de},
 *       {@code me.john.Me} or {@code shop.me};</li>
 *   <li>the double-quoted name after the word {@code database} in either letter case, as PostgreSQL writes it
 *       in {@code no pg_hba.conf entry for host "10.0.0.5", user "mc_prod", database "survival_prod"}, or the
 *       single-quoted one, as MySQL and MariaDB write it in {@code Unknown database 'survival_prod'}, when the
 *       name is 1 to 64 characters without whitespace;</li>
 *   <li>the host after the {@code ://} of a URI of any scheme, with any ending and also of one label, such as
 *       {@code cache} in {@code redis://cache:6379}, together with a user name before an {@code @}. The host
 *       {@code localhost} stays;</li>
 *   <li>a dotted name of two or more labels with any ending that follows {@code UnknownHostException:},
 *       {@code connect to}, {@code connecting to}, {@code connection to}, {@code connected to},
 *       {@code route to}, {@code host} or {@code host is known} in either letter case and one space, also
 *       behind an opening quote or parenthesis, such as {@code db.myserver.host} in
 *       {@code Connection to db.myserver.host:5432 refused}. The same holds after a key that ends in
 *       {@code host}, {@code hostname} or {@code address} and a {@code =} or {@code :}, also with a quote
 *       around the key, one space on either side of the sign and up to two opening quotes or brackets, as in
 *       {@code address=(host=db.myserver.host)}, {@code No route to host: db.myserver.host} or
 *       {@code "host":"db.myserver.host"}, after {@code refused:}, {@code timed out:} or
 *       {@code timed out after 30000 ms:} and one space, and after the {@code .} and space that end the
 *       {@code address=(host=...)(port=...)(type=...)} of a MariaDB driver message, which repeats the host
 *       there. A name stays when it starts with digits, a dot and a digit, such as {@code 1.21.4}, when its
 *       last label starts with an upper case letter, such as {@code so.alaz.shop.Sync}, when a {@code (}
 *       follows it, such as {@code player.getName()}, and when its last label is {@code yml}, {@code yaml},
 *       {@code json}, {@code properties}, {@code toml}, {@code conf}, {@code cfg}, {@code xml}, {@code txt},
 *       {@code log}, {@code csv}, {@code sql}, {@code db}, {@code sqlite}, {@code dat}, {@code jar},
 *       {@code class}, {@code java}, {@code lock}, {@code tmp} or {@code bak}, such as {@code config.yml}. Any
 *       other dotted name after these words is hidden, such as {@code shop.balance} in
 *       {@code host shop.balance};</li>
 *   <li>a token that no letter, digit, {@code _} or {@code -} precedes and that starts with {@code ghp_},
 *       {@code gho_}, {@code ghu_}, {@code ghs_}, {@code ghr_}, {@code github_pat_}, {@code xoxa-}, {@code xoxb-},
 *       {@code xoxe-}, {@code xoxo-}, {@code xoxp-}, {@code xoxr-} or {@code xoxs-} and 8 or more further
 *       characters, or with {@code sk_live_} or {@code rk_live_} and 16 or more, and a JSON Web Token: two parts
 *       that each start with {@code eyJ} and a third part, which may be empty, with a {@code .} between them.</li>
 * </ol>
 *
 * <p>Outside a URI and those words, a host name of one label, such as {@code cache} or {@code localhost}, stays,
 * and so does a host name with another ending.
 *
 * <p>After the rules, {@link #hide} hides what the Unix path rule left of a path: the text behind
 * {@code [path hidden]} up to the next whitespace or quote, when it holds a {@code /} or a backslash. The rule reads
 * only letters, digits, {@code _}, {@code .} and {@code -} in a folder name, so it ends at the {@code +} of
 * {@code /home/john+smith/server/data.db}. What follows a space in such a folder name stays.
 *
 * <p>Then {@link #hide} replaces each IPv4 and IPv6 address with {@code [address hidden]}. Four numbers of up to
 * three digits with dots between them read as an IPv4 address, also before the full stop of a sentence and as the
 * version {@code 5.4.0.1}; a fifth number, as in {@code 1.2.3.4.5}, makes it none. A run of two or more groups of up
 * to four hex digits that each end in a colon reads as an IPv6 address when it holds a hex digit, a time of day such
 * as {@code 12:34:56} and a short word such as {@code a::b} included. A {@code ::} alone stays.
 *
 * <p>The rules read text written by a JDBC driver, a connection pool, an HTTP client and the like. They are no proof
 * that nothing personal is left: a name in a sentence of its own, such as a player name, stays.
 *
 * <p>Every rule runs in time linear in the length of the text. Thread-safe: every method may be called from any
 * thread.
 */
public final class Redaction {

    /**
     * One rule: a regular expression of {@link Pattern} and the replacement for each match, in the form
     * {@link java.util.regex.Matcher#replaceAll(String)} reads.
     *
     * @param pattern the regular expression
     * @param replacement the replacement, which may name groups of the pattern as {@code $1} or {@code ${name}}
     */
    public record Rule(String pattern, String replacement) {

        /**
         * Checks both parts.
         *
         * @throws NullPointerException if {@code pattern} or {@code replacement} is {@code null}
         */
        public Rule {
            Objects.requireNonNull(pattern, "pattern");
            Objects.requireNonNull(replacement, "replacement");
        }
    }

    /** What {@link #hide} puts in place of an IPv4 or IPv6 address. */
    public static final String ADDRESS = "[address hidden]";

    private static final String HOST_ENDINGS =
        "com|net|org|io|gg|dev|me|co|xyz|eu|de|uk|us|fr|nl|ca|au|ru|br|pl|internal|local|lan";

    private static final String PACKAGE_ROOTS = "java|javax|jdk|sun|kotlin|com|org|net";

    private static final String SECRET_NAMES =
        "password|passwd|pwd|passphrase|api[_-]?key|access[_-]?key|private[_-]?key|licen[sc]e[_-]?key";

    private static final String SECRET_WORDS = "secret|token";

    private static final String SPACED_SECRET_NAMES = "password|passwd|pwd|passphrase";

    /**
     * The start of the text or the position after a {@code \n}. A lone carriage return, U+0085, U+2028 and U+2029
     * start no line here, as they do for {@code ^} in {@link Pattern#MULTILINE} mode.
     */
    private static final String LINE_START = "(?<![^\\n])";

    /** Blank lines, each with its line break. */
    private static final String BLANK_LINES = "(?:[ \\t]*+\\r?\\n)*+";

    /** Blank lines and lines that hold only a {@code #} comment, each with its line break. */
    private static final String SKIPPED_LINES = "(?:[ \\t]*+(?:#[^\\n]*+)?\\r?\\n)*+";

    /** A {@code #} comment, up to its line break. */
    private static final String COMMENT = "#[^\\n]*+";

    /**
     * A {@code #} comment, up to its line break, that holds no key that a list value of rule 10 may follow on that
     * line. A comment line that holds one continues a list of rule 10 as an item does, so the lines a list skips
     * hold no start of another list, and no line is read by two lists.
     */
    private static final String LIST_COMMENT = "#(?:(?!(?:" + SECRET_NAMES + "|" + SECRET_WORDS
        + "|pass)[\\w-]{0,20}+[\"']?[^\\S\\n]*+(?::|=>?)[ \\t]*+-[ \\t])[^\\n])*+";

    /**
     * The end of a line, before its line break, after a {@code :} that only up to 64 spaces and tabs, a block
     * indicator with up to 64 spaces and tabs after it, and a {@code #} comment of up to 256 characters follow.
     */
    private static final String AFTER_COLON =
        "(?<=:[ \\t]{0,64}(?:[|>][1-9+-]{0,2}[ \\t]{0,64})?(?:#[^\\n]{0,256})?\\r?)";

    /** The spaces after the {@code :} of a block key, and a block indicator with the spaces after it. */
    private static final String BLOCK_INDICATOR = "[ \\t]*+(?:[|>][1-9+-]{0,2}[ \\t]*+)?";

    /**
     * The line of a secret key whose value is the block below it, after its indentation and the {@code -} of a
     * list item, with its line break. A key whose part after its last {@code .} starts with an upper case letter
     * and ends in {@code Exception}, {@code Error} or {@code Throwable} is the class name of a throwable.
     */
    private static final String BLOCK_KEY = "[\"']?(?![\\w.-]*\\.(?-i:[A-Z][\\w-]*(?:Exception|Error|Throwable))"
        + "[\"']?[ \\t]*+:)[\\w.-]{0,64}?(?:" + SECRET_NAMES + "|" + SECRET_WORDS + ")[\\w.-]{0,20}[\"']?[ \\t]*+:"
        + BLOCK_INDICATOR + "(?:#[^\\n]*+)?\\r?\\n";

    /**
     * The rest of the line of a block key, from its text on, that stays: up to a comment of a key that ends in
     * one of {@code SPACED_SECRET_NAMES}, which starts the hidden value, and otherwise the whole line, the blank
     * lines below it and the indentation of the first line that is not blank.
     */
    private static final String BLOCK_KEY_KEPT = "(?:(?=[\"']?[\\w.-]{0,64}?(?:" + SPACED_SECRET_NAMES
        + ")[\"']?[ \\t]*+:" + BLOCK_INDICATOR + "#)[^#\\r\\n]*+"
        + "|[^#\\r\\n]*+(?:#[^\\n]*+)?\\r?\\n" + BLANK_LINES + "[ \\t]*+)";

    /**
     * Of the first line below a block key that is neither blank nor a comment, the start of its text when that
     * text is neither a list item nor a key followed by a space or the end of its line.
     */
    private static final String PLAIN_LINE = "(?!-[ \\t])(?![\"']?[\\w.-]{1,64}[\"']?[ \\t]*+:(?![^ \\t\\r\\n]))";

    /**
     * The hidden value of a block key whose first line below it, past blank lines and lines that hold only a
     * comment, mixes spaces and tabs with the key's indentation: that line, after the comment lines above it.
     */
    private static final String MIXED_LINE = "(?:#[^\\n]*+\\r?\\n" + SKIPPED_LINES + "[ \\t]*+)?[^\\n]*+";

    /**
     * Of the line of a block key whose list is its value, what stays: up to a {@code #} comment on that line, and
     * otherwise the whole line, the blank lines below it and the indentation of the first line that is not blank.
     */
    private static final String LIST_KEY_KEPT = "[^#\\r\\n]*+(?:\\r?\\n" + BLANK_LINES + "[ \\t]*+)?";

    /**
     * A secret key of {@link #TOP_BLOCK} whose first line below it, past blank lines and lines that hold only a
     * comment, is a list item at the key's indentation, and the list, as the class description states them. The
     * group {@code list} holds what stays. The lookahead reads the key's indentation ({@code lk}).
     */
    private static final String TOP_LIST = "(?<list>" + LINE_START + "(?=(?<lk>[ \\t]*+)" + BLOCK_KEY + SKIPPED_LINES
        + "\\k<lk>-[ \\t])\\k<lk>" + LIST_KEY_KEPT + ")" + listLines("\\k<lk>[ \\t]");

    /**
     * As {@link #TOP_LIST}, for a key after the {@code -} of a list item, whose indentation is read with a space or
     * tab in place of the {@code -}. The group {@code itemlist} holds what stays. The lookahead reads the
     * indentation before the {@code -} ({@code jk}) and the spaces after it ({@code jm}).
     */
    private static final String ITEM_LIST = "(?<itemlist>" + LINE_START + "(?=(?<jk>[ \\t]*+)-(?<jm>[ \\t]++)"
        + BLOCK_KEY + SKIPPED_LINES + "\\k<jk>[ \\t]\\k<jm>-[ \\t])\\k<jk>-\\k<jm>" + LIST_KEY_KEPT + ")"
        + listLines("\\k<jk>[ \\t]\\k<jm>[ \\t]");

    /**
     * A secret key that starts its line and ends it, and the block below it, as the class description states
     * them. The group {@code block} holds what stays before the hidden value. The lookahead reads the key's
     * indentation ({@code bk}) and a {@code -} when the first line below it that is deeper than the key is a list
     * item ({@code bi}). Every group in a lookahead of a rule is set on each path through it, since
     * {@link java.util.regex.Matcher} keeps what a lookahead captured in a failed attempt at an earlier position.
     */
    private static final String TOP_BLOCK = "(?<block>" + LINE_START + "(?=(?<bk>[ \\t]*+)" + BLOCK_KEY
        + firstLine("\\k<bk>[ \\t]") + "\\k<bk>[ \\t]++(?<bi>-(?=[ \\t])|))\\k<bk>" + BLOCK_KEY_KEPT + ")"
        + blockLines("\\k<bk>[ \\t]", "\\k<bi>");

    /**
     * As {@link #TOP_BLOCK}, for a key after the {@code -} of a list item. The group {@code item} holds what stays.
     * The lookahead reads the indentation before the {@code -} ({@code ik}), the spaces after it ({@code im}) and
     * a {@code -} when the first line below that is deeper than the key is a list item ({@code ii}).
     */
    private static final String ITEM_BLOCK = "(?<item>" + LINE_START + "(?=(?<ik>[ \\t]*+)-(?<im>[ \\t]++)" + BLOCK_KEY
        + firstLine("\\k<ik>[ \\t]\\k<im>[ \\t]") + "\\k<ik>[ \\t]\\k<im>[ \\t]++(?<ii>-(?=[ \\t])|))\\k<ik>-\\k<im>"
        + BLOCK_KEY_KEPT + ")" + blockLines("\\k<ik>[ \\t]\\k<im>[ \\t]", "\\k<ii>");

    /**
     * A key of {@link #TOP_BLOCK} that has no block and whose first line below it that is neither blank nor a
     * comment has an indentation that is no start of the key's and holds plain text. The group {@code mixed}
     * holds what stays. The lookahead reads the key's indentation ({@code mk}) and that line's ({@code ml}).
     */
    private static final String TOP_MIXED = "(?<mixed>" + LINE_START + "(?=(?<mk>[ \\t]*+)" + BLOCK_KEY + SKIPPED_LINES
        + "(?=(?<ml>[ \\t]++)[^ \\t\\r\\n])[ \\t]*+" + PLAIN_LINE + ")(?!\\k<ml>)\\k<mk>" + BLOCK_KEY_KEPT + ")"
        + MIXED_LINE;

    /**
     * As {@link #TOP_MIXED}, for a key after the {@code -} of a list item, whose indentation is read with a space
     * in place of the {@code -}. The group {@code mixeditem} holds what stays. The lookahead reads the indentation
     * before the {@code -} ({@code nk}), the spaces after it ({@code nm}), that line's indentation ({@code nl}),
     * the indentation before the {@code -} with a space when that line's starts with them ({@code ns}) and the rest
     * of that line's indentation ({@code nc}).
     */
    private static final String ITEM_MIXED = "(?<mixeditem>" + LINE_START + "(?=(?<nk>[ \\t]*+)-(?<nm>[ \\t]++)"
        + BLOCK_KEY + SKIPPED_LINES + "(?=(?<nl>[ \\t]++)[^ \\t\\r\\n])(?<ns>\\k<nk> |)(?<nc>[ \\t]*+)" + PLAIN_LINE
        + ")"
        + "(?!\\k<nl>)(?:(?=\\k<ns>)|(?=\\k<nk>-(?!\\k<nc>)))\\k<nk>-\\k<nm>" + BLOCK_KEY_KEPT + ")" + MIXED_LINE;

    private static final String DETERMINERS = "(?:the|an|this|that|these|those|your|my|our|their)(?=[ \\t]+[a-z])"
        + "(?!(?:(?!\\b(?:select|insert|update|delete|replace|merge|create|alter|drop)\\b)[\\s\\S]){0,200}?"
        + "(?:--|/\\*|\\b(?:where\\b|values\\s*\\(|default\\s+values\\b|returning\\b|(?:order|group)\\s+by\\b"
        + "|having\\b|limit\\s+\\d|set\\s+[\\w.`\"\\[\\]]{1,64}\\s*="
        + "|(?:join|using)\\s+\\S{1,64}(?:\\s+\\S{1,64}){0,2}\\s+on\\b)))";

    private static final String PASS_KEY = "(?:(?<![a-z])pass|(?<=(?-i:[a-z]))(?-i:Pass))";

    private static final String NO_COUNT = "(?!\\s*\\d{1,3}(?![\\w.-]))";

    private static final String FOLDER_END = "to|at|in|is|on|from|after|with|uses|has|was|not";

    private static final String PATH_NAME = "[^\\s\"'\\\\/:]+";

    private static final String PATH_FOLDERS = "(?:(?:(?![^\\s\"'\\\\/:]*\\.[A-Za-z][A-Za-z0-9]{0,4} )" + PATH_NAME
        + " ){0,3}" + PATH_NAME + "[\\\\/]){0,64}";

    private static final String UNIX_FOLDERS = "(?:(?:(?![\\w.-]*\\.[A-Za-z][A-Za-z0-9]{0,4} )[\\w.-]+ "
        + "(?!(?:" + FOLDER_END + ")(?![\\w.-]))){0,3}[\\w.-]+/){0,64}";

    private static final String FILE_ENDINGS =
        "yml|yaml|json|properties|toml|conf|cfg|xml|txt|log|csv|sql|db|sqlite|dat|jar|class|java|lock|tmp|bak";

    private static final String NAME_END = "(?![\\w-]|\\.[\\w-])";

    /**
     * Each rule, applied in this order.
     *
     * <p>The jdbc rule reads to the next whitespace and the placeholders hold a space, so it runs before the rules
     * that match inside a jdbc URL. The named host rule reads the text before a match, which a replacement of the
     * same rule leaves as it was. The Discord webhook rule needs the host name, so it runs before the host name
     * rules. The file URL and Windows path rule runs before the Unix path rule and the URI host rule, which
     * match inside what it hides.
     */
    private static final List<Rule> RULES = List.of(
        new Rule("jdbc:\\w+:(?:(?i:file):)?(?:[A-Za-z]:[\\\\/]|/(?!/))" + PATH_FOLDERS + "[^\\s\"']*|jdbc:[^\\s\"']+",
            "jdbc:[redacted]"),
        new Rule("(?i)([a-z][a-z0-9+.-]{0,31}://)[^/\\s:@]*:(?!\\d{1,5}(?![^\\s/?#\\[\\]{}\"]))"
            + "(?:(?:(?!://)\\S){0,128}|[^\\s/]*)@", "$1[credentials hidden]@"),
        new Rule("(?<![\\w.+-])[\\w.+-]+@[\\w-][\\w.-]*\\.[\\w-]{2,}(?![\\w-])", "[email hidden]"),
        new Rule("(?:(Bearer) |((?i:Authorization[\"']?\\s{0,4}[:=,]\\s{0,4}[\\[({\"']{0,2}Basic))[ \\t]{1,4}"
            + "(?![A-Za-z][a-z]*+(?![A-Za-z0-9._~+/=-])))[A-Za-z0-9._~+/=-]+", "$1$2 [token hidden]"),
        new Rule("AKIA[0-9A-Z]{16}", "[aws-key hidden]"),
        new Rule("(?i)[0-9a-f]{8}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{12}"
            + "|(?<![0-9a-f])[0-9a-f]{32}(?![0-9a-f])", "[uuid hidden]"),
        new Rule("'[^'\\s]*'@'[^'\\s]*'", "[user hidden]@[host hidden]"),
        new Rule("(?i)(\\b(?:user|role)\\s+)\"[^\"\\s]{1,64}\"", "$1[user hidden]"),
        new Rule("([?&](?:api_?key|token|secret)=)[^&\\s]+", "$1[redacted]"),
        new Rule("(?im)" + TOP_LIST + "|" + ITEM_LIST + "|" + TOP_BLOCK + "|" + ITEM_BLOCK + "|" + TOP_MIXED + "|"
            + ITEM_MIXED
            + "|(?<spaced>^[ \\t]*(?:-[ \\t]+)?[\"']?[\\w.-]{0,64}?(?:" + SPACED_SECRET_NAMES + ")[\"']?[ \\t]*"
            + "(?::|=>?+)[ \\t]*+)(?!(?:yes|no)\\b)(?![\"']|\\r\\n)[^\\n]+"
            + "|(?<key>(?:(?:" + SECRET_NAMES + "|" + SECRET_WORDS + ")[\\w-]{0,20}[\"']?\\s*=>?+"
            + "|" + PASS_KEY + "[\"']?\\s*=>?+" + NO_COUNT
            + "|[\"'][\\w.-]{0,20}?" + PASS_KEY + "[\"']\\s*:" + NO_COUNT
            + "|(?:" + SECRET_NAMES + ")[\\w-]{0,20}[\"']?\\s*:"
            + "|(?<=[\\w.-])(?:" + SECRET_WORDS + ")[\\w-]{0,20}[\"']?\\s*:"
            + "|(?:" + SECRET_WORDS + ")(?!s?(?![\\w-]))[\\w-]{1,20}[\"']?\\s*:"
            + "|[\"'](?:" + SECRET_WORDS + ")s?[\"']\\s*:"
            + "|^[ \\t]*(?:-[ \\t]+)?(?:" + SECRET_WORDS + ")s?\\s*:"
            + "|(?<=[^\\w\\s][ \\t]{0,8})(?:" + SECRET_WORDS + ")s?\\s*:"
            + "|(?:" + SECRET_WORDS + ")s?:(?=[ \\t]{0,8}[\"']?(?=[^\\s\"'&,;)]{6})[^\\s\"'&,;)\\d]{0,64}\\d))"
            + "[ \\t]*+(?:\\r?\\n" + BLANK_LINES + "(?<li>[ \\t]*+)(?=-[ \\t]))?)"
            + "(?!(?:yes|no)\\b)(?:-[ \\t]" + listLines("\\k<li>[ \\t]")
            + "|\"[^\"\\n]*\"|'[^'\\n]*'|[^\\s\"'&,;)]+)",
            "${list}${itemlist}${block}${item}${mixed}${mixeditem}${spaced}${key}[redacted]"),
        new Rule("(?i)\\b(?:SELECT\\s(?!(?:[a-z]+\\s){1,8}FROM\\s" + DETERMINERS + ")[^\\n]{0,200}?\\sFROM\\s"
            + "|(?:INSERT\\s+(?:OR\\s+\\w+\\s+|IGNORE\\s+)?INTO|DELETE\\s+FROM|REPLACE\\s+INTO|MERGE\\s+INTO)\\s"
            + "(?!" + DETERMINERS + ")"
            + "|UPDATE\\s+\\S+\\s+SET\\s|(?:CREATE|ALTER|DROP)\\s+TABLE\\s)[^\\n]{0,200}", "[sql hidden]"),
        new Rule("(?<![A-Za-z0-9])(?i:file):/+[^\\s\"']+|(?:[A-Za-z]:\\\\|(?<![A-Za-z0-9])[A-Za-z]:/(?!/)"
            + "|(?<!\\\\)\\\\\\\\[\\w.$-]+\\\\|(?<![A-Za-z0-9])(?i:Users)\\\\)"
            + PATH_FOLDERS + "[^\\s\"']*", "[path hidden]"),
        new Rule("(?<![\\w./:-])/[\\w.-]+/" + UNIX_FOLDERS + "[\\w./-]*", "[path hidden]"),
        new Rule("(?i)(https?://(?:(?:canary|ptb)\\.)?discord(?:app)?\\.com/api/(?:v\\d+/)?webhooks/)"
            + "\\d+/[\\w-]+(?:\\?\\S*)?",
            "$1[id hidden]/[token hidden]"),
        new Rule("(?i)(?<![\\w.-])(?!(?:" + PACKAGE_ROOTS + ")\\.)(?![a-z]{2}\\.[a-z]{2}(?![\\w-]|\\.[\\w-]))"
            + "[\\w.-]+\\.(?:" + HOST_ENDINGS + ")" + NAME_END, "[host hidden]"),
        new Rule("(?i)(\\bdatabase\\s+)(?:\"[^\"\\s]{1,64}\"|'[^'\\s]{1,64}')", "$1[database hidden]"),
        new Rule("(?i)(://(?:\\[credentials hidden\\]@)?)(?:[\\w.~%+-]{0,64}@)?(?!localhost(?![\\w.-]))[\\w.-]+",
            "$1[host hidden]"),
        new Rule("(?i)((?:UnknownHostException:|\\b(?:connect|connecting|connection|connected|route) to"
            + "|\\bhost(?: is known)?) [\"'(]?"
            + "|(?:host(?:name)?|address)[\"']?\\s?[=:]\\s?[\"'(\\[{]{0,2}"
            + "|\\b(?:refused|timed out(?: after \\d{1,9} ?ms)?): "
            + "|\\. (?<=address=\\(host=[^()\\s]{1,255}\\)" + "(?:\\([^()\\s]{0,64}\\))?".repeat(4) + "\\. ))"
            + "(?!\\d+\\.\\d)(?![\\w.-]*\\.(?-i:[A-Z])[\\w-]*" + NAME_END + ")"
            + "(?![\\w.-]*\\.(?:" + FILE_ENDINGS + ")" + NAME_END + ")(?![\\w.-]*\\()"
            + "[\\w-]+\\.[\\w.-]*[\\w-]", "$1[host hidden]"),
        new Rule("(?<![\\w-])(?:gh[pousr]_[A-Za-z0-9]{8,}|github_pat_\\w{8,}|xox[abeoprs]-[A-Za-z0-9-]{8,}"
            + "|[sr]k_live_[A-Za-z0-9]{16,}|eyJ[\\w-]{5,}\\.eyJ[\\w-]{5,}\\.[\\w-]*)", "[token hidden]")
    );

    private static final Pattern[] PATTERNS = RULES.stream().map(rule -> Pattern.compile(rule.pattern()))
        .toArray(Pattern[]::new);

    private static final Pattern PATH_REST =
        Pattern.compile("\\[path hidden\\][^\\s\"'/\\\\]*[/\\\\][^\\s\"']*");

    private static final Pattern IPV4 = Pattern.compile("(?<![\\w.])\\d{1,3}(?:\\.\\d{1,3}){3}(?!\\w|\\.\\d)");

    private static final Pattern IPV6 = Pattern.compile(
        "(?i)(?<![\\w:.])(?=[0-9a-f:]{0,39}[0-9a-f])(?:[0-9a-f]{0,4}:){2,7}[0-9a-f]{0,4}(?![\\w:])");

    private Redaction() {
    }

    /**
     * The hidden value of a block key or a list: the rest of the line it starts on and each later line that
     * continues it, which is a line that {@code deeper} starts, a line that spaces and tabs, the {@code -} that
     * {@code item} matches and a space or tab start, and a line whose indentation holds a tab when the line of the
     * value before it ends as {@link #AFTER_COLON} reads. The lines that {@link #shallowLines} reads are part of
     * the value when a line that continues it follows them.
     */
    private static String blockLines(String deeper, String item) {
        String skipped = shallowLines(deeper, COMMENT);
        return "[^\\n]*+(?:(?:\\r?\\n" + skipped + "(?:" + deeper + "|[ \\t]*+" + item + "[ \\t])"
            + "|" + AFTER_COLON + "\\r?\\n" + skipped + " *+\\t)[^\\n]*+)*+";
    }

    /**
     * The hidden value of a list of rule 10 that starts with {@code -} and a space: the lines of
     * {@link #blockLines} with {@code -} as the item, and also a comment line that {@link #LIST_COMMENT} does not
     * match, which holds a key that a list value may follow.
     */
    private static String listLines(String deeper) {
        String skipped = shallowLines(deeper, LIST_COMMENT);
        return "[^\\n]*+(?:(?:\\r?\\n" + skipped + "(?:" + deeper + "|[ \\t]*+(?:-[ \\t]|#))"
            + "|" + AFTER_COLON + "\\r?\\n" + skipped + " *+\\t)[^\\n]*+)*+";
    }

    /**
     * In the lookahead of a block key, after the key's line: the lines that {@link #shallowLines} reads, up to a
     * line that {@code deeper} starts and that is not blank.
     */
    private static String firstLine(String deeper) {
        return shallowLines(deeper, COMMENT) + "(?=" + deeper + "[ \\t]*+[^ \\t\\r\\n])";
    }

    /**
     * Blank lines and lines that hold only a {@code #} comment that {@code comment} matches whole and that
     * {@code deeper} does not start, each with its line break.
     */
    private static String shallowLines(String deeper, String comment) {
        return "(?:(?!" + deeper + "[ \\t]*+#)[ \\t]*+(?:" + comment + ")?\\r?\\n)*+";
    }

    /**
     * The rules of the class description, in the order they apply, without the address rule of {@link #hide}. For
     * code that hands them to something that applies regular expressions itself.
     *
     * @return the rules, unmodifiable
     */
    public static List<Rule> rules() {
        return RULES;
    }

    /**
     * {@code text} with every rule applied, the rest of a path behind {@code [path hidden]} hidden with it, and
     * each IPv4 and IPv6 address replaced by {@value #ADDRESS}.
     *
     * @param text the text to hide in
     * @return the hidden form of {@code text}
     * @throws NullPointerException if {@code text} is {@code null}
     */
    public static String hide(String text) {
        Objects.requireNonNull(text, "text");
        String result = text;
        for (int i = 0; i < PATTERNS.length; i++) {
            result = PATTERNS[i].matcher(result).replaceAll(RULES.get(i).replacement());
        }
        result = PATH_REST.matcher(result).replaceAll("[path hidden]");
        result = IPV4.matcher(result).replaceAll(ADDRESS);
        return IPV6.matcher(result).replaceAll(ADDRESS);
    }
}
