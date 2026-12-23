package so.alaz.taffy.hooks;

import java.util.List;
import java.util.Objects;

/**
 * What {@link RegionProvider#lookup(org.bukkit.Location)} found at a location: whether the region plugin answered,
 * and the ids of the regions it gave.
 *
 * @param status whether the region plugin answered, or why it did not
 * @param ids the ids of every region covering the location, as the region plugin stores them, in an unmodifiable
 *     list; empty for every status other than {@link Status#AVAILABLE}
 * @since 0.4.24
 */
public record RegionLookup(Status status, List<String> ids) {

    private static final RegionLookup UNAVAILABLE = new RegionLookup(Status.UNAVAILABLE, List.of());
    private static final RegionLookup FAILED = new RegionLookup(Status.FAILED, List.of());

    /**
     * Whether the region plugin answered a lookup. A later version may add statuses, so a {@code switch} over them
     * keeps a {@code default} branch.
     *
     * @since 0.4.24
     */
    public enum Status {
        /**
         * The region plugin answered, or there was nothing to ask it. The ids are empty when no region covers the
         * location and when the region plugin keeps no regions for that world, and also when the location has no
         * world or its world has unloaded, in which case the region plugin is not asked.
         */
        AVAILABLE,
        /** The region plugin is not enabled, and was not asked. */
        UNAVAILABLE,
        /**
         * The lookup threw. The WorldGuard provider logs the failure as a warning, at most once a minute, and reports
         * it under {@code hook.worldguard}, as it does for a failed {@link RegionProvider#regionsAt}.
         */
        FAILED
    }

    /**
     * Creates a lookup result, copying the ids into an unmodifiable list.
     *
     * @throws NullPointerException if {@code status}, {@code ids} or one of the ids is {@code null}
     * @throws IllegalArgumentException if a result whose status is not {@link Status#AVAILABLE} has ids
     * @since 0.4.24
     */
    public RegionLookup {
        Objects.requireNonNull(status, "status");
        ids = List.copyOf(Objects.requireNonNull(ids, "ids"));
        if (status != Status.AVAILABLE && !ids.isEmpty()) {
            throw new IllegalArgumentException("a lookup with status " + status + " holds no region ids");
        }
    }

    /**
     * The region plugin answered with these ids.
     *
     * @param ids the ids of every region covering the location, empty when none does
     * @return the result
     * @throws NullPointerException if {@code ids} or one of the ids is {@code null}
     * @since 0.4.24
     */
    public static RegionLookup available(List<String> ids) {
        return new RegionLookup(Status.AVAILABLE, ids);
    }

    /**
     * The region plugin is not enabled.
     *
     * @return the result, with no ids
     * @since 0.4.24
     */
    public static RegionLookup unavailable() {
        return UNAVAILABLE;
    }

    /**
     * The lookup threw.
     *
     * @return the result, with no ids
     * @since 0.4.24
     */
    public static RegionLookup failed() {
        return FAILED;
    }
}
