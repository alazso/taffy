package so.alaz.taffy.hooks;

import org.jetbrains.annotations.Nullable;
import so.alaz.taffy.platform.Leaderboard;

import java.math.BigDecimal;
import java.util.List;
import java.util.OptionalInt;
import java.util.UUID;
import java.util.function.Function;

/** The handlers of the placeholders {@link PlaceholderExpansionBuilder#leaderboard} adds. */
final class LeaderboardPlaceholders {

    // MAX_TOP_SIZE of LeaderboardSettings is 1000, so a place has at most four digits.
    private static final int MAX_PLACE_DIGITS = 4;

    private LeaderboardPlaceholders() {
    }

    static String rank(Leaderboard board, UUID id) {
        OptionalInt rank = board.snapshot().rank(id);
        return rank.isPresent() ? Integer.toString(rank.getAsInt()) : "";
    }

    static String rankDisplay(Leaderboard board, UUID id, String none, String loading) {
        Leaderboard.Snapshot snapshot = board.snapshot();
        if (!snapshot.loaded()) {
            return loading;
        }
        OptionalInt rank = snapshot.rank(id);
        if (rank.isPresent()) {
            return Integer.toString(rank.getAsInt());
        }
        return snapshot.tracked(id) ? snapshot.exactRanks() + "+" : none;
    }

    static String tracked(Leaderboard board, UUID id) {
        return Boolean.toString(board.snapshot().tracked(id));
    }

    static @Nullable String top(Leaderboard board, Function<BigDecimal, @Nullable String> value, String none,
                                String loading, String rest) {
        int split = -1;
        for (int index = 0; index < rest.length(); index++) {
            char c = rest.charAt(index);
            if (c == '_' || c == ':') {
                split = index;
                break;
            }
        }
        if (split < 1 || split > MAX_PLACE_DIGITS || rest.charAt(0) == '0') {
            return null;
        }
        int place = 0;
        for (int index = 0; index < split; index++) {
            char c = rest.charAt(index);
            if (c < '0' || c > '9') {
                return null;
            }
            place = place * 10 + (c - '0');
        }
        String field = rest.substring(split + 1);
        if (!field.equals("name") && !field.equals("value") && !field.equals("rank")) {
            return null;
        }
        if (place > board.settings().topSize()) {
            return null;
        }
        Leaderboard.Snapshot snapshot = board.snapshot();
        if (!snapshot.loaded()) {
            return loading;
        }
        List<Leaderboard.Entry> top = snapshot.top();
        if (place > top.size()) {
            return none;
        }
        Leaderboard.Entry entry = top.get(place - 1);
        return switch (field) {
            case "name" -> entry.name() != null ? entry.name() : entry.id().toString().substring(0, 8);
            case "value" -> value.apply(entry.value());
            default -> Integer.toString(snapshot.rank(entry.id()).getAsInt());
        };
    }
}
