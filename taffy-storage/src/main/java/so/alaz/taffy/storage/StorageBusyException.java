package so.alaz.taffy.storage;

/**
 * The failure of a write that storage refused before queuing it, because {@link Storage#queuedWrites()} was at the
 * {@link StorageSettings#maxQueuedWrites()} limit. The work never ran, so nothing of it was written, and the same
 * work can be submitted again once fewer writes wait.
 *
 * <p>It is not a {@link java.util.concurrent.RejectedExecutionException}, which means that storage is closed.
 *
 * @since 0.5.1
 */
public final class StorageBusyException extends RuntimeException {

    private final int limit;

    /**
     * A refusal at the given limit.
     *
     * @param limit the {@link StorageSettings#maxQueuedWrites()} limit that was reached, 1 or more
     */
    public StorageBusyException(int limit) {
        super(limit + " writes already wait to start, the limit of maxQueuedWrites, so this write was refused before"
            + " it ran");
        this.limit = limit;
    }

    /**
     * Gives the limit that was reached.
     *
     * @return the {@link StorageSettings#maxQueuedWrites()} limit
     */
    public int limit() {
        return limit;
    }
}
