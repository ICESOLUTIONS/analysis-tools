package com.icesolutions.tools.trendanalyser.model;

/**
 * An object or connection pool of the application (commons-pool, DBCP), as the writer reads it over JMX; -1 for what
 * the file does not have.
 *
 * @param active          borrowed now
 * @param max             the most that can be borrowed at once
 * @param waiters         threads waiting to borrow one now
 * @param borrowed        borrowed since the pool was made
 * @param longestWaitMs   the longest a thread has waited to borrow one, since the pool was made
 */
public record ObjectPoolInfo(String name, long active, long max, long waiters, long borrowed, long longestWaitMs) {
    public boolean full() { return max > 0 && active >= max; }
}
