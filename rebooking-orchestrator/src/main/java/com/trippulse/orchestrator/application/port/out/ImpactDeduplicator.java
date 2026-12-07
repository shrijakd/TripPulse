package com.trippulse.orchestrator.application.port.out;

/**
 * A fast "have we seen this impact?" check in front of the database's unique constraint, so a
 * replay storm (consumer rewind, redelivery) costs Redis lookups, not database inserts.
 */
public interface ImpactDeduplicator {

    boolean alreadySeen(String impactId);

    /** Called only after the saga is committed, so a failed insert is never remembered as done. */
    void remember(String impactId);
}
