package com.icesolutions.tools.trendanalyser.model;

/** A server service with a thread pool (e.g. the web server). */
public final class ServiceInfo {
    public String name;
    public int count, idle, queued, max;
    /** Busy threads as a part (0–1) of those that can serve requests, as the server reports it; -1 when not logged. */
    public double utilization = -1;
    /**
     * Jetty's own split of the pool; -1 when not logged. Utilized threads serve requests, ready ones can take one now,
     * leased ones (acceptors, selectors) never serve requests.
     */
    public int utilized = -1, ready = -1, leased = -1;
    /**
     * Jetty request statistics (&lt;statistics&gt;), counted since the server started; -1 when not logged.
     * {@code requests} counts requests when they start. Request time is in ms, summed over all completed requests;
     * dispatch time is what they spent on a thread. {@code maxActive} and {@code maxTimeMs} are the highest so far.
     */
    public long requests = -1, active = -1, maxActive = -1, requestTimeMs = -1, maxTimeMs = -1, dispatchTimeMs = -1, responses = -1, responses4xx = -1, responses5xx = -1, thrown = -1;

    public boolean hasRequestStats() { return requests >= 0; }

    /** Requests completed: started minus in flight, or the responses sent when the file does not say how many are in flight. */
    public long completed() { return active >= 0 ? requests - active : responses >= 0 ? responses : requests; }

    /** Threads serving requests. Threads minus idle ones also counts acceptors, selectors and reserved threads, so the server's own numbers are better. */
    public int busy() { return utilized >= 0 ? utilized : utilization >= 0 && max > 0 ? (int) Math.round(utilization * capacity()) : count - idle; }

    /** The most threads that can serve requests at once: the maximum without the leased ones (Jetty's utilization is busy / this). */
    public int capacity() { return leased >= 0 && max > leased ? max - leased : max; }
}
