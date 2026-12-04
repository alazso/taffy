package so.alaz.taffy.storage;

import org.jetbrains.annotations.Nullable;

import java.math.BigDecimal;
import java.sql.PreparedStatement;
import java.sql.SQLException;
import java.sql.Types;
import java.time.Instant;
import java.util.UUID;

/**
 * Binds the values of a statement's {@code ?} placeholders in order, the first call binding the first
 * placeholder. Every binder that takes an object binds SQL {@code NULL} for {@code null}, and every binder
 * returns this instance so calls chain.
 *
 * <p>An instance belongs to one statement; it is not thread-safe.
 */
public final class Params {

    private final PreparedStatement statement;
    private final Dialect dialect;
    private int index;

    Params(PreparedStatement statement, Dialect dialect) {
        this.statement = statement;
        this.dialect = dialect;
    }

    /**
     * Binds a UUID: as its 16 bytes, most significant first, on SQLite, MySQL and MariaDB, and as a native
     * {@code uuid} value on PostgreSQL.
     *
     * @param value the UUID, or {@code null}
     * @return this instance
     * @throws SQLException if the driver refuses the value
     */
    public Params uuid(@Nullable UUID value) throws SQLException {
        dialect.bindUuid(statement, ++index, value);
        return this;
    }

    /**
     * Binds a string.
     *
     * @param value the string, or {@code null}
     * @return this instance
     * @throws SQLException if the driver refuses the value
     */
    public Params text(@Nullable String value) throws SQLException {
        if (value == null) {
            statement.setNull(++index, Types.VARCHAR);
        } else {
            statement.setString(++index, value);
        }
        return this;
    }

    /**
     * Binds a whole number.
     *
     * @param value the number
     * @return this instance
     * @throws SQLException if the driver refuses the value
     */
    public Params integer(long value) throws SQLException {
        statement.setLong(++index, value);
        return this;
    }

    /**
     * Binds a whole number, or {@code NULL} typed as {@code BIGINT}.
     *
     * @param value the number, or {@code null}
     * @return this instance
     * @throws SQLException if the driver refuses the value
     */
    public Params integer(@Nullable Long value) throws SQLException {
        return value == null ? nullBigint() : integer(value.longValue());
    }

    /**
     * Binds a whole number that fits an {@code int}, for a column declared {@code INTEGER} or {@code INT}.
     * {@link Row#intValue} reads it.
     *
     * @param value the number
     * @return this instance
     * @throws SQLException if the driver refuses the value
     */
    public Params intValue(int value) throws SQLException {
        statement.setInt(++index, value);
        return this;
    }

    /**
     * Binds a whole number that fits an {@code int}, or {@code NULL} typed as {@code INTEGER}.
     *
     * @param value the number, or {@code null}
     * @return this instance
     * @throws SQLException if the driver refuses the value
     */
    public Params intValue(@Nullable Integer value) throws SQLException {
        if (value == null) {
            statement.setNull(++index, Types.INTEGER);
            return this;
        }
        return intValue(value.intValue());
    }

    /**
     * Binds a boolean as the driver binds one: the whole number 1 for {@code true} and 0 for {@code false} on
     * SQLite, MySQL and MariaDB, and a native {@code boolean} value on PostgreSQL. {@link Row#bool} reads it.
     *
     * <p>The column is declared in the migration script of each database. {@code BOOLEAN} fits all four: on MySQL
     * and MariaDB it is {@code TINYINT(1)}, and on SQLite it holds the whole number. On SQLite, MySQL and MariaDB
     * any whole-number column holds the value as well. PostgreSQL refuses a boolean for a whole-number column, so
     * a PostgreSQL column that holds 0 and 1 as numbers is bound with {@link #intValue(int)}.
     *
     * @param value the boolean
     * @return this instance
     * @throws SQLException if the driver refuses the value
     */
    public Params bool(boolean value) throws SQLException {
        statement.setBoolean(++index, value);
        return this;
    }

    /**
     * Binds a boolean as {@link #bool(boolean)} does, or {@code NULL} typed as {@code BOOLEAN}.
     *
     * @param value the boolean, or {@code null}
     * @return this instance
     * @throws SQLException if the driver refuses the value
     */
    public Params bool(@Nullable Boolean value) throws SQLException {
        if (value == null) {
            statement.setNull(++index, Types.BOOLEAN);
            return this;
        }
        return bool(value.booleanValue());
    }

    /**
     * Binds an amount of money as a whole number at {@value MoneyColumn#SCALE} decimal places, encoded by
     * {@link MoneyColumn#toStored}. An amount whose magnitude is below {@code 0.0001} is bound as 0 whatever its
     * sign.
     *
     * @param value the amount, between 0 and {@link MoneyColumn#MAX}, or {@code null}
     * @return this instance
     * @throws MoneyOutOfRangeException if the amount is {@code -0.0001} or less, or above {@link MoneyColumn#MAX}
     * @throws SQLException if the driver refuses the value
     */
    public Params money(@Nullable BigDecimal value) throws SQLException {
        return value == null ? nullBigint() : integer(MoneyColumn.toStored(value));
    }

    /**
     * Binds a signed amount of money as a whole number at {@value MoneyColumn#SCALE} decimal places, encoded by
     * {@link MoneyColumn#toStoredOrNull}. An amount whose magnitude is below {@code 0.0001} is bound as 0 whatever
     * its sign, and one whose magnitude is above {@link MoneyColumn#MAX} is bound as {@code NULL}.
     * {@link #signedMoney} throws for that amount instead, and {@link #decimal} binds an amount of any magnitude
     * for a column that is declared for it.
     *
     * @param value the amount, which may be negative, or {@code null}
     * @return this instance
     * @throws SQLException if the driver refuses the value
     */
    public Params moneyOrNull(@Nullable BigDecimal value) throws SQLException {
        return integer(value == null ? null : MoneyColumn.toStoredOrNull(value));
    }

    /**
     * Binds a signed amount of money as a whole number at {@value MoneyColumn#SCALE} decimal places, encoded by
     * {@link MoneyColumn#toStoredSigned}. An amount whose magnitude is below {@code 0.0001} is bound as 0 whatever
     * its sign.
     *
     * @param value the amount, which may be negative, or {@code null}
     * @return this instance
     * @throws MoneyOutOfRangeException if the magnitude of the amount is above {@link MoneyColumn#MAX}
     * @throws SQLException if the driver refuses the value
     */
    public Params signedMoney(@Nullable BigDecimal value) throws SQLException {
        return value == null ? nullBigint() : integer(MoneyColumn.toStoredSigned(value));
    }

    /**
     * Binds a decimal number without scaling or rounding it, for an amount that may pass {@link MoneyColumn#MAX}:
     * as a {@code DECIMAL} value on MySQL and MariaDB and a {@code NUMERIC} value on PostgreSQL, and on SQLite as
     * the text {@link BigDecimal#toString} gives, which keeps every digit and the scale.
     *
     * <p>The column is declared in the migration script of each database: {@code DECIMAL(precision, scale)} on
     * MySQL and MariaDB, which hold up to 65 digits, {@code NUMERIC} on PostgreSQL and {@code TEXT} on SQLite. The
     * database rounds the value to the declared scale and decides what happens to one with more digits than the
     * declared precision. A SQLite column declared {@code NUMERIC} or {@code DECIMAL} converts the text to a
     * floating-point number and loses digits beyond the 15th.
     *
     * <p>On SQLite the stored values compare as text, so {@code ORDER BY}, {@code <}, {@code >}, {@code MIN} and
     * {@code MAX} over the column are not numeric there: {@code 10} sorts before {@code 9}. Arithmetic in SQL,
     * {@code SUM} included, converts the text to a floating-point number there and loses digits beyond the 15th.
     * A column that is sorted, compared or summed in SQL on every database is a {@link #money} column.
     *
     * <p>The value is unbounded: this method sets no limit on its precision, its scale or its magnitude and hands
     * it to the driver as it is. On MySQL, MariaDB and PostgreSQL a value with a huge exponent, such as
     * {@code 1e999999999} read from player input, reaches the driver's {@code setBigDecimal}, which may expand it
     * to all of its digits. A plugin that binds a value it did not compute itself checks its magnitude first.
     *
     * @param value the number, of any precision and magnitude, or {@code null}
     * @return this instance
     * @throws SQLException if the driver refuses the value
     */
    public Params decimal(@Nullable BigDecimal value) throws SQLException {
        dialect.bindDecimal(statement, ++index, value);
        return this;
    }

    /**
     * Binds an instant as its milliseconds since the epoch, in a {@code BIGINT}. Precision below a millisecond is
     * dropped. The instant must be one whose milliseconds since the epoch fit a {@code long}, which is every
     * instant within about 292 million years of 1970 and neither {@link Instant#MAX} nor {@link Instant#MIN}: a
     * plugin stores "never" as {@code null}.
     *
     * @param value the instant, or {@code null}
     * @return this instance
     * @throws ArithmeticException if the milliseconds since the epoch of the instant do not fit a {@code long}
     * @throws SQLException if the driver refuses the value
     */
    public Params time(@Nullable Instant value) throws SQLException {
        return value == null ? nullBigint() : integer(value.toEpochMilli());
    }

    /**
     * Binds a JSON document: as {@link Types#OTHER} on PostgreSQL, so it fits a {@code json} or {@code jsonb}
     * column, and as a string on the other databases.
     *
     * @param value the JSON text, or {@code null}
     * @return this instance
     * @throws SQLException if the driver refuses the value
     */
    public Params json(@Nullable String value) throws SQLException {
        dialect.bindJson(statement, ++index, value);
        return this;
    }

    /**
     * Binds a byte array.
     *
     * @param value the bytes, or {@code null}
     * @return this instance
     * @throws SQLException if the driver refuses the value
     */
    public Params bytes(byte @Nullable [] value) throws SQLException {
        if (value == null) {
            statement.setNull(++index, Types.VARBINARY);
        } else {
            statement.setBytes(++index, value);
        }
        return this;
    }

    /** The number of placeholders bound so far. */
    int bound() {
        return index;
    }

    private Params nullBigint() throws SQLException {
        statement.setNull(++index, Types.BIGINT);
        return this;
    }
}
