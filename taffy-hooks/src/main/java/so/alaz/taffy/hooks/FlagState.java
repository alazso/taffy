package so.alaz.taffy.hooks;

/**
 * What a region plugin answers for a flag at a place, or for a player attacking another player. Each method of
 * {@link RegionProvider} that gives one states which of these it can give. A later version may add values, so a
 * {@code switch} over them keeps a {@code default} branch.
 *
 * @since 0.4.25
 */
public enum FlagState {
    /** The flag allows it. */
    ALLOW,
    /** The flag denies it. */
    DENY,
    /**
     * No region sets the flag and the flag has no default of its own. WorldGuard itself reads this as allowed for
     * some flags and as denied for others.
     */
    UNSET,
    /**
     * The region plugin has no flag of that name that the query reads: none, one that holds something other than
     * allow or deny, or one whose default comes from membership, as WorldGuard's {@code build} flag, which
     * {@link RegionProvider#canBuild} reads.
     */
    UNKNOWN_FLAG,
    /** The region plugin is not enabled, or the provider has no such query, and nothing was asked. */
    UNAVAILABLE,
    /**
     * The query threw. The WorldGuard provider logs the failure as a warning, at most once a minute, and reports it.
     */
    FAILED
}
