package so.alaz.taffy.hooks;

/**
 * How one entity stands to another, as a {@link RelationProvider} or a {@link RelationSource} answers it. A later
 * version may add values, so a {@code switch} over them keeps a {@code default} branch.
 *
 * @since 0.4.27
 */
public enum Relation {
    /** On the same side, such as two members of one team, party or town. */
    FRIENDLY,
    /** Neither friend nor foe, also when nothing puts either entity on a side. */
    NEUTRAL,
    /** On opposing sides, such as members of two different teams. */
    HOSTILE,
    /** Not known: a source failed or could not tell, and no source answered {@link #FRIENDLY}. */
    UNKNOWN
}
