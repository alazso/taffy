package so.alaz.taffy.platform;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.NullSource;
import org.junit.jupiter.params.provider.ValueSource;
import so.alaz.taffy.test.RaceRunner;

import java.math.BigDecimal;
import java.text.DecimalFormatSymbols;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Random;
import java.util.concurrent.Callable;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

final class AmountFormatTest {

    private static final Locale TURKISH = Locale.forLanguageTag("tr-TR");

    private static final AmountFormat DOLLARS = new AmountFormat("$", null, 2);

    private static final AmountFormat PLAIN = new AmountFormat("", null, 2);

    private static final BigDecimal THOUSAND = BigDecimal.valueOf(1_000);

    private static String number(AmountFormat format, String amount) {
        return format.number(new BigDecimal(amount), Locale.US);
    }

    private static String compact(String amount, Locale locale) {
        return PLAIN.compactNumber(new BigDecimal(amount), locale);
    }

    private static String compact(String amount) {
        return compact(amount, Locale.US);
    }

    @Test
    void withoutAPatternTheNumberIsGroupedWithExactlyScaleDecimals() {
        assertThat(number(DOLLARS, "1234567.5")).isEqualTo("1,234,567.50");
        assertThat(number(DOLLARS, "0")).isEqualTo("0.00");
        assertThat(number(DOLLARS, "5")).isEqualTo("5.00");
        assertThat(number(new AmountFormat("", null, 0), "1234567")).isEqualTo("1,234,567");
        assertThat(number(new AmountFormat("", null, 4), "0.5")).isEqualTo("0.5000");
    }

    @Test
    void theSeparatorsAreThoseOfTheLocaleNotOfTheDefaultLocale() {
        BigDecimal amount = new BigDecimal("1234567.5");

        assertThat(Locale.getDefault().getLanguage()).isEqualTo("tr");
        assertThat(DOLLARS.number(amount, Locale.US)).isEqualTo("1,234,567.50");
        assertThat(DOLLARS.number(amount, Locale.ROOT)).isEqualTo("1,234,567.50");
        assertThat(DOLLARS.number(amount, Locale.GERMANY)).isEqualTo("1.234.567,50");
        assertThat(DOLLARS.number(amount, TURKISH)).isEqualTo("1.234.567,50");
        assertThat(DOLLARS.number(amount, Locale.FRANCE)).isEqualTo("1 234 567,50");
        assertThat(DOLLARS.number(amount, Locale.forLanguageTag("de-CH"))).isEqualTo("1’234’567.50");
    }

    @Test
    void theDigitsAreThoseOfTheLocale() {
        assertThat(DOLLARS.number(new BigDecimal("1234.5"), Locale.forLanguageTag("ar-SA")))
            .isEqualTo("١٬٢٣٤٫٥٠");
    }

    @Test
    void anAmountWithMoreDecimalsThanTheScaleIsRoundedHalfEven() {
        assertThat(number(DOLLARS, "0.125")).isEqualTo("0.12");
        assertThat(number(DOLLARS, "0.135")).isEqualTo("0.14");
        assertThat(number(DOLLARS, "0.1250001")).isEqualTo("0.13");
        assertThat(number(DOLLARS, "-0.125")).isEqualTo("-0.12");
        assertThat(number(DOLLARS, "-0.135")).isEqualTo("-0.14");
        assertThat(number(new AmountFormat("", null, 0), "1234566.5")).isEqualTo("1,234,566");
        assertThat(number(new AmountFormat("", null, 0), "1234567.5")).isEqualTo("1,234,568");
    }

    @Test
    void aPatternWithFewerDecimalsThanTheScaleStillShowsTheDecimalsTheAmountHoldsUpToTheScale() {
        AmountFormat format = new AmountFormat("", "#,##0.##", 4);

        assertThat(number(format, "1")).isEqualTo("1");
        assertThat(number(format, "1.5")).isEqualTo("1.5");
        assertThat(number(format, "1.50")).isEqualTo("1.5");
        assertThat(number(format, "1.2345")).isEqualTo("1.2345");
        assertThat(number(format, "1.23456")).isEqualTo("1.2346");
        assertThat(number(format, "1.23445")).isEqualTo("1.2344");
        assertThat(number(new AmountFormat("", "#,##0", 2), "1500.25")).isEqualTo("1,500.25");
        assertThat(number(new AmountFormat("", "#,##0", 2), "1500")).isEqualTo("1,500");
    }

    @Test
    void aPatternWithMoreDecimalsThanTheScaleKeepsItsOwn() {
        AmountFormat format = new AmountFormat("", "0.000", 2);

        assertThat(number(format, "1.5")).isEqualTo("1.500");
        assertThat(number(format, "1.2345")).isEqualTo("1.234");
        assertThat(number(format, "1.2355")).isEqualTo("1.236");
    }

    @Test
    void aPatternMayHoldQuotedTextAndANegativeForm() {
        assertThat(number(new AmountFormat("", "#,##0.00 'coins'", 2), "1500")).isEqualTo("1,500.00 coins");
        assertThat(number(new AmountFormat("", "#,##0.00;(#)", 2), "-12.5")).isEqualTo("(12.50)");
        assertThat(number(new AmountFormat("", "#,##,##0.00", 2), "1234567")).isEqualTo("1,234,567.00");
    }

    @Test
    void aNegativeAmountKeepsItsMinusSign() {
        assertThat(number(DOLLARS, "-12.5")).isEqualTo("-12.50");
        assertThat(number(DOLLARS, "-0.01")).isEqualTo("-0.01");
        assertThat(DOLLARS.number(new BigDecimal("-12.5"), Locale.forLanguageTag("nb-NO"))).isEqualTo("−12,50");
    }

    @Test
    void anAmountThatRoundsToZeroHasNoMinusSign() {
        assertThat(number(DOLLARS, "-0.004")).isEqualTo("0.00");
        assertThat(number(DOLLARS, "-0.005")).isEqualTo("0.00");
        assertThat(number(DOLLARS, "-0.0051")).isEqualTo("-0.01");
        assertThat(number(DOLLARS, "-0.00")).isEqualTo("0.00");
        assertThat(number(new AmountFormat("", "#,##0.##", 2), "-0.004")).isEqualTo("0");
        assertThat(number(new AmountFormat("", "#,##0.00;(#)", 2), "-0.004")).isEqualTo("0.00");
        assertThat(number(new AmountFormat("", null, 0), "-0.4")).isEqualTo("0");
    }

    @Test
    void anAmountNoDoubleHoldsIsWrittenExactly() {
        assertThat(number(DOLLARS, "9007199254740993")).isEqualTo("9,007,199,254,740,993.00");
        assertThat(number(DOLLARS, "123456789012345678901234567890.125"))
            .isEqualTo("123,456,789,012,345,678,901,234,567,890.12");
        assertThat(number(DOLLARS, "0.3")).isEqualTo("0.30");
        assertThat(number(new AmountFormat("", null, 18), "0.100000000000000001")).isEqualTo("0.100000000000000001");
        assertThat(number(DOLLARS, "1E+3")).isEqualTo("1,000.00");
    }

    @Test
    void formatWritesTheSymbolDirectlyBeforeTheNumber() {
        assertThat(DOLLARS.format(new BigDecimal("1250.5"), Locale.US)).isEqualTo("$1,250.50");
        assertThat(DOLLARS.format(new BigDecimal("1250.5"), Locale.GERMANY)).isEqualTo("$1.250,50");
        assertThat(DOLLARS.format(new BigDecimal("-5"), Locale.US)).isEqualTo("$-5.00");
        assertThat(new AmountFormat("", null, 2).format(new BigDecimal("1250.5"), Locale.US)).isEqualTo("1,250.50");
    }

    @ParameterizedTest
    @ValueSource(strings = {"#,##0.00", "#,##0", "0", "#", "#.##", "0.000", "#,##0.00;(#)", "'$'#,##0",
        "#,##0.00 'coins'", "#,##,##0.0#"})
    void checkPatternReturnsAnAcceptedPattern(String pattern) {
        assertThat(AmountFormat.checkPattern(pattern)).isSameAs(pattern);
        assertThat(new AmountFormat("", pattern, 2).pattern()).isSameAs(pattern);
    }

    @ParameterizedTest
    @NullSource
    @ValueSource(strings = {"", "   ", "0%", "#,##0.00%", "0‰", "¤#,##0.00", "0.###E0", "'E'0", "0.0.0",
        "#,", ",", "'", ";", "0#"})
    void checkPatternRefusesAnythingElse(String pattern) {
        assertThatThrownBy(() -> AmountFormat.checkPattern(pattern))
            .isInstanceOf(IllegalArgumentException.class)
            .hasMessage("invalid number pattern '" + pattern + "': expected " + AmountFormat.EXPECTED);
    }

    @Test
    void theExpectedTextIsAsciiAndNamesWhatIsRefused() {
        assertThat(AmountFormat.EXPECTED)
            .isEqualTo("a number pattern such as #,##0.00 with no percent, per mille, currency sign or exponent")
            .matches("[ -~]+");
    }

    @Test
    void theConstructorRefusesAPatternCheckPatternRefuses() {
        assertThatThrownBy(() -> new AmountFormat("$", "0%", 2))
            .isInstanceOf(IllegalArgumentException.class)
            .hasMessage("invalid number pattern '0%': expected " + AmountFormat.EXPECTED);
        assertThatThrownBy(() -> new AmountFormat("$", " ", 2)).isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    void theConstructorRefusesAScaleOutsideItsRangeAndANullSymbol() {
        assertThat(new AmountFormat("", null, 0).scale()).isZero();
        assertThat(new AmountFormat("", null, AmountFormat.MAX_SCALE).scale()).isEqualTo(18);
        assertThatThrownBy(() -> new AmountFormat("", null, -1))
            .isInstanceOf(IllegalArgumentException.class)
            .hasMessage("scale must be from 0 to 18: -1");
        assertThatThrownBy(() -> new AmountFormat("", null, 19))
            .isInstanceOf(IllegalArgumentException.class)
            .hasMessage("scale must be from 0 to 18: 19");
        assertThatThrownBy(() -> new AmountFormat(null, null, 2))
            .isInstanceOf(NullPointerException.class)
            .hasMessage("symbol");
    }

    @Test
    void aNullAmountOrLocaleIsRefused() {
        assertThatThrownBy(() -> DOLLARS.number(null, Locale.US))
            .isInstanceOf(NullPointerException.class)
            .hasMessage("amount");
        assertThatThrownBy(() -> DOLLARS.format(BigDecimal.ONE, null))
            .isInstanceOf(NullPointerException.class)
            .hasMessage("locale");
    }

    @Test
    void oneFormatWritesTheSameTextFromManyThreads() throws Exception {
        AmountFormat format = new AmountFormat("$", "#,##0.00", 2);
        int threads = 8;
        ExecutorService pool = Executors.newFixedThreadPool(threads);
        try {
            List<Future<List<String>>> runs = new ArrayList<>();
            for (int thread = 0; thread < threads; thread++) {
                Locale locale = thread % 2 == 0 ? Locale.US : Locale.GERMANY;
                BigDecimal amount = new BigDecimal(thread % 2 == 0 ? "1234567.125" : "-7654321.135");
                Callable<List<String>> run = () -> {
                    List<String> written = new ArrayList<>();
                    for (int i = 0; i < 2_000; i++) {
                        written.add(format.format(amount, locale));
                    }
                    return written;
                };
                runs.add(pool.submit(run));
            }
            for (int thread = 0; thread < threads; thread++) {
                assertThat(runs.get(thread).get())
                    .containsOnly(thread % 2 == 0 ? "$1,234,567.12" : "$-7.654.321,14");
            }
        } finally {
            pool.shutdownNow();
        }
    }

    @ParameterizedTest(name = "{0}")
    @CsvSource({
        "0, 0", "999, 999", "12.5, 12.5",
        "1000, 1k", "1299, 1.2k", "25000, 25k", "999000, 999k",
        "1000000, 1m", "3450000, 3.4m",
        "1000000000, 1b", "1500000000, 1.5b", "999999999999, 999.9b",
        "1000000000000, 1000b", "1234500000000, 1234.5b",
        "999999999999999999, 999999999.9b", "9223372036854775807, 9223372036.8b"
    })
    void compactNumberWritesThousandsMillionsAndThousandMillionsWithALowerCaseSuffix(String amount, String text) {
        assertThat(compact(amount)).isEqualTo(text);
    }

    @ParameterizedTest(name = "{0}")
    @CsvSource({
        "1299, 1.2k", "1250, 1.2k", "1999, 1.9k",
        "999.99, 999.9", "12.55, 12.5", "0.19, 0.1",
        "3499999, 3.4m", "1999999999, 1.9b",
        "-1999, -1.9k", "-12.59, -12.5"
    })
    void theCompactNumberIsCutTowardZeroAndNeverRoundedUp(String amount, String text) {
        assertThat(compact(amount)).isEqualTo(text);
    }

    @ParameterizedTest(name = "{0}")
    @CsvSource({
        "999.95, 999.9", "999.9999, 999.9", "1000, 1k",
        "999950, 999.9k", "999999.999, 999.9k", "1000000, 1m",
        "999999999.99, 999.9m", "1000000000, 1b",
        "999999999999.99, 999.9b", "1000000000000, 1000b"
    })
    void anAmountJustBelowASuffixKeepsTheSmallerOneAndIsNeverPromoted(String amount, String text) {
        assertThat(compact(amount)).isEqualTo(text);
    }

    @ParameterizedTest(name = "{0}")
    @CsvSource({
        "1000, 1k", "1050, 1k", "1099.99, 1k", "1E+3, 1k", "1000.000, 1k",
        "2000000, 2m", "3E+9, 3b", "12.05, 12", "5.0, 5"
    })
    void aCompactDecimalPlaceOfZeroIsLeftOut(String amount, String text) {
        assertThat(compact(amount)).isEqualTo(text);
    }

    @Test
    void fromAThousandMillionTheCompactNumberKeepsBWithEveryDigitAndNoGrouping() {
        assertThat(compact("1234567890123", Locale.US)).isEqualTo("1234.5b");
        assertThat(compact("1234567890123", Locale.ROOT)).isEqualTo("1234.5b");
        assertThat(compact("1234567890123", Locale.GERMANY)).isEqualTo("1234,5b");
        assertThat(compact("1234567890123", TURKISH)).isEqualTo("1234,5b");
        assertThat(compact("999999999999999999", Locale.FRANCE))
            .isEqualTo("999999999,9b")
            .doesNotContain("\u202f", "\u00a0", ".", " ");
        assertThat(PLAIN.compactNumber(MinorUnits.max(0), Locale.US)).isEqualTo("9223372036.8b");
    }

    @Test
    void theCompactDecimalSeparatorIsThatOfTheLocaleAndTheDigitsAreAscii() {
        assertThat(Locale.getDefault().getLanguage()).isEqualTo("tr");
        assertThat(compact("1299", Locale.US)).isEqualTo("1.2k");
        assertThat(compact("1299", Locale.ROOT)).isEqualTo("1.2k");
        assertThat(compact("1299", Locale.GERMANY)).isEqualTo("1,2k");
        assertThat(compact("1299", TURKISH)).isEqualTo("1,2k");
        assertThat(compact("1299", Locale.FRANCE)).isEqualTo("1,2k");
        assertThat(compact("1299", Locale.forLanguageTag("de-CH"))).isEqualTo("1.2k");
        assertThat(compact("1299", Locale.forLanguageTag("ar-SA"))).isEqualTo("1\u066b2k");
        assertThat(compact("1299", Locale.forLanguageTag("fa-IR"))).isEqualTo("1\u066b2k");
        assertThat(compact("1299", Locale.forLanguageTag("th-TH-u-nu-thai"))).isEqualTo("1.2k");
        assertThat(compact("1234567", Locale.forLanguageTag("ar-SA"))).isEqualTo("1\u066b2m");
        assertThat(PLAIN.number(new BigDecimal("1234567"), Locale.forLanguageTag("ar-SA"))).contains("\u0661");
    }

    @Test
    void aNegativeCompactNumberStartsWithAHyphenMinusInEveryLocale() {
        Locale norwegian = Locale.forLanguageTag("nb-NO");

        assertThat(compact("-1299", Locale.US)).isEqualTo("-1.2k");
        assertThat(compact("-1299", norwegian)).isEqualTo("-1,2k");
        assertThat(compact("-1299", Locale.forLanguageTag("sv-SE"))).isEqualTo("-1,2k");
        assertThat(PLAIN.number(new BigDecimal("-12.5"), norwegian)).isEqualTo("\u221212,50");
        assertThat(compact("-1299", Locale.forLanguageTag("fa-IR"))).isEqualTo("-1\u066b2k");
        assertThat(compact("-12.5")).isEqualTo("-12.5");
        assertThat(compact("-0.1")).isEqualTo("-0.1");
        assertThat(compact("-1000")).isEqualTo("-1k");
        assertThat(compact("-1234500000000")).isEqualTo("-1234.5b");
    }

    @ParameterizedTest(name = "{0}")
    @ValueSource(strings = {"0", "-0", "-0.00", "0.05", "-0.05", "0.0999", "-0.0999"})
    void anAmountBelowATenthIsACompactZeroWithoutAMinusSign(String amount) {
        assertThat(compact(amount)).isEqualTo("0");
        assertThat(compact("0.1")).isEqualTo("0.1");
        assertThat(compact("-0.1")).isEqualTo("-0.1");
    }

    @Test
    @Timeout(5)
    void anAmountWithAHugeNegativeExponentIsACompactZeroWithoutExpandingIt() {
        assertThat(compact("1E-999999999")).isEqualTo("0");
        assertThat(compact("-1E-999999999")).isEqualTo("0");
        assertThat(DOLLARS.compactFormat(new BigDecimal("1E-999999999"), Locale.US)).isEqualTo("$0");
    }

    @ParameterizedTest(name = "{0}")
    @CsvSource({
        "999.99999999999999999, 999.9",
        "999999.99999999999999, 999.9k",
        "0.09999999999999999999, 0",
        "9007199254740993, 9007199.2b"
    })
    void anAmountNoDoubleHoldsIsCutExactly(String amount, String text) {
        assertThat(compact(amount)).isEqualTo(text);
    }

    @Test
    void thePatternAndTheScaleDoNotApplyToTheCompactForm() {
        List<AmountFormat> formats = List.of(
            new AmountFormat("", null, 0),
            new AmountFormat("", null, 18),
            new AmountFormat("", "#,##0.00 'coins'", 2),
            new AmountFormat("", "#,##0.00;(#)", 2),
            new AmountFormat("", "0.000", 4));

        for (AmountFormat format : formats) {
            String described = format.toString();
            assertThat(format.compactNumber(new BigDecimal("1299"), Locale.US)).as(described).isEqualTo("1.2k");
            assertThat(format.compactNumber(new BigDecimal("-1299"), Locale.US)).as(described).isEqualTo("-1.2k");
            assertThat(format.compactNumber(new BigDecimal("12.55"), Locale.US)).as(described).isEqualTo("12.5");
            assertThat(format.compactNumber(new BigDecimal("1000"), Locale.US)).as(described).isEqualTo("1k");
        }
    }

    @Test
    void compactFormatWritesTheSymbolDirectlyBeforeTheCompactNumber() {
        assertThat(DOLLARS.compactFormat(new BigDecimal("1299"), Locale.US)).isEqualTo("$1.2k");
        assertThat(DOLLARS.compactFormat(new BigDecimal("1299"), Locale.GERMANY)).isEqualTo("$1,2k");
        assertThat(DOLLARS.compactFormat(new BigDecimal("-1299"), Locale.US)).isEqualTo("$-1.2k");
        assertThat(DOLLARS.compactFormat(new BigDecimal("-0.05"), Locale.US)).isEqualTo("$0");
        for (String amount : List.of("1299", "-1299")) {
            assertThat(PLAIN.compactFormat(new BigDecimal(amount), Locale.US))
                .isEqualTo(PLAIN.compactNumber(new BigDecimal(amount), Locale.US));
        }
    }

    @Test
    void everyLocaleReadsTheCompactNumberBackAsTheValueItShows() {
        List<BigDecimal> amounts = new ArrayList<>();
        for (String fixed : List.of("0", "0.05", "0.1", "0.99", "1", "12.55", "999.99", "999.999", "1000", "1050",
            "1099", "1299", "999950", "999999.999", "1000000", "3450000", "999999999.99", "1000000000",
            "1234500000000", "999999999999999999")) {
            amounts.add(new BigDecimal(fixed));
        }
        amounts.add(MinorUnits.max(0));
        amounts.add(MinorUnits.max(4));
        amounts.add(MinorUnits.max(18));
        for (int exponent = 0; exponent < 70; exponent++) {
            BigDecimal power = BigDecimal.TEN.pow(exponent);
            amounts.add(power);
            amounts.add(power.subtract(BigDecimal.ONE));
            amounts.add(new BigDecimal("9.99").multiply(power));
        }
        amounts.add(new BigDecimal("9".repeat(70)));
        Random random = new Random(0x5eed);
        for (int i = 0; i < 200; i++) {
            amounts.add(BigDecimal.valueOf(random.nextLong() & Long.MAX_VALUE, random.nextInt(19)));
        }
        BigDecimal maximum = BigDecimal.TEN.pow(100);

        List<String> failures = new ArrayList<>();
        for (Locale locale : Locale.getAvailableLocales()) {
            char separator = DecimalFormatSymbols.getInstance(locale).getDecimalSeparator();
            for (BigDecimal amount : amounts) {
                String text = PLAIN.compactNumber(amount, locale);
                Amounts.Result read = Amounts.parse(text, locale, maximum);
                String failure = checkReadBack(amount, text, read, separator);
                if (failure != null) {
                    failures.add(failure + " " + locale.toLanguageTag() + " " + amount.toPlainString() + " '" + text
                        + "' " + read);
                }
            }
        }

        assertThat(failures).isEmpty();
    }

    private static String checkReadBack(BigDecimal amount, String text, Amounts.Result read, char separator) {
        BigDecimal unit;
        String suffix;
        if (amount.compareTo(THOUSAND) < 0) {
            unit = BigDecimal.ONE;
            suffix = "";
        } else if (amount.compareTo(BigDecimal.TEN.pow(6)) < 0) {
            unit = THOUSAND;
            suffix = "k";
        } else if (amount.compareTo(BigDecimal.TEN.pow(9)) < 0) {
            unit = BigDecimal.TEN.pow(6);
            suffix = "m";
        } else {
            unit = BigDecimal.TEN.pow(9);
            suffix = "b";
        }
        BigDecimal step = unit.movePointLeft(1);
        if (!(read instanceof Amounts.Amount(BigDecimal value))) {
            return "refused";
        }
        if (text.length() > Amounts.MAX_LENGTH) {
            return "length";
        }
        if (value.compareTo(amount) > 0 || amount.subtract(value).compareTo(step) >= 0) {
            return "value";
        }
        if (value.remainder(step).signum() != 0) {
            return "step";
        }
        String body;
        if (suffix.isEmpty()) {
            char last = text.charAt(text.length() - 1);
            if (last < '0' || last > '9') {
                return "ending";
            }
            body = text;
        } else {
            if (!text.endsWith(suffix)) {
                return "suffix";
            }
            body = text.substring(0, text.length() - 1);
        }
        for (int i = 0; i < body.length(); i++) {
            char ch = body.charAt(i);
            if ((ch < '0' || ch > '9') && ch != separator) {
                return "char";
            }
        }
        return null;
    }

    @Test
    void theCompactTextFitsTheLongestInputUpToSeventyWholeDigits() {
        BigDecimal huge = BigDecimal.TEN.pow(100);
        String seventy = compact("9".repeat(70));
        String seventyOne = compact("1".repeat(71));

        assertThat(seventy).hasSize(64);
        assertThat(Amounts.parse(seventy, Locale.US, huge)).isInstanceOf(Amounts.Amount.class);
        assertThat(seventyOne).hasSize(65);
        assertThat(Amounts.parse(seventyOne, Locale.US, huge))
            .isEqualTo(new Amounts.Refused(Amounts.Reason.TOO_LONG));
    }

    @Test
    void onlyTheCompactNumberOfAnAmountOfZeroOrMoreInItsOwnLocaleIsReadBack() {
        BigDecimal maximum = BigDecimal.TEN.pow(100);
        Locale norwegian = Locale.forLanguageTag("nb-NO");

        assertThat(Amounts.parse(compact("-1299", Locale.US), Locale.US, maximum))
            .isEqualTo(new Amounts.Refused(Amounts.Reason.NEGATIVE));
        assertThat(Amounts.parse(compact("-1299", norwegian), norwegian, maximum))
            .isEqualTo(new Amounts.Refused(Amounts.Reason.NEGATIVE));
        assertThat(Amounts.parse(compact("1299", Locale.GERMANY), Locale.US, maximum))
            .isEqualTo(new Amounts.Refused(Amounts.Reason.GROUPING_SEPARATOR));
        assertThat(Amounts.parse(compact("1299", Locale.US), Locale.GERMANY, maximum))
            .isEqualTo(new Amounts.Refused(Amounts.Reason.GROUPING_SEPARATOR));
        assertThat(Amounts.parse(compact("1299", Locale.US), TURKISH, maximum))
            .isEqualTo(new Amounts.Refused(Amounts.Reason.GROUPING_SEPARATOR));
        assertThat(Amounts.parse(DOLLARS.compactFormat(new BigDecimal("1299"), Locale.US), Locale.US, maximum))
            .isEqualTo(new Amounts.Refused(Amounts.Reason.NOT_A_NUMBER));
        assertThat(Amounts.parse(compact("1299", Locale.US), Locale.US, new BigDecimal("1200")))
            .isEqualTo(new Amounts.Amount(new BigDecimal("1200")));
        assertThat(Amounts.parse(compact("1299", Locale.US), Locale.US, new BigDecimal("1199.99")))
            .isEqualTo(new Amounts.Refused(Amounts.Reason.OVER_MAXIMUM));
    }

    @Test
    void aNullAmountOrLocaleIsRefusedByTheCompactForm() {
        assertThatThrownBy(() -> PLAIN.compactNumber(null, Locale.US))
            .isInstanceOf(NullPointerException.class).hasMessage("amount");
        assertThatThrownBy(() -> PLAIN.compactNumber(BigDecimal.ONE, null))
            .isInstanceOf(NullPointerException.class).hasMessage("locale");
        assertThatThrownBy(() -> PLAIN.compactNumber(BigDecimal.ZERO, null))
            .isInstanceOf(NullPointerException.class).hasMessage("locale");
        assertThatThrownBy(() -> PLAIN.compactNumber(null, null))
            .isInstanceOf(NullPointerException.class).hasMessage("amount");
        assertThatThrownBy(() -> DOLLARS.compactFormat(null, Locale.US))
            .isInstanceOf(NullPointerException.class).hasMessage("amount");
        assertThatThrownBy(() -> DOLLARS.compactFormat(BigDecimal.ONE, null))
            .isInstanceOf(NullPointerException.class).hasMessage("locale");
    }

    @Test
    void oneFormatWritesTheSameCompactTextFromManyThreads() throws Exception {
        AmountFormat format = new AmountFormat("$", "#,##0.00", 2);

        List<List<String>> runs = RaceRunner.race(8, contender -> {
            Locale locale = contender % 2 == 0 ? Locale.US : Locale.GERMANY;
            BigDecimal amount = new BigDecimal(contender % 2 == 0 ? "1299.99" : "-7654321.135");
            List<String> written = new ArrayList<>();
            for (int i = 0; i < 2_000; i++) {
                written.add(format.compactFormat(amount, locale));
            }
            return written;
        });

        for (int contender = 0; contender < runs.size(); contender++) {
            assertThat(runs.get(contender)).containsOnly(contender % 2 == 0 ? "$1.2k" : "$-7,6m");
        }
    }
}
