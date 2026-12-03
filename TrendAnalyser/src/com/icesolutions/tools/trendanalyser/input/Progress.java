package com.icesolutions.tools.trendanalyser.input;

import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicLong;
import com.icesolutions.tools.trendanalyser.util.Fmt;

/** "12/340 files, 1.20 GB of 5.40 GB" on stderr while reading. */
public final class Progress {
    private final int files;
    private final long bytes;
    private final AtomicInteger doneFiles = new AtomicInteger();
    private final AtomicLong doneBytes = new AtomicLong();

    public Progress(int files, long bytes) { this.files = files; this.bytes = bytes; }

    public void fileDone(long size) {
        int f = doneFiles.incrementAndGet();
        long b = doneBytes.addAndGet(size);
        synchronized (this) { System.err.printf("\r  %d/%d files, %s of %s   ", f, files, Fmt.bytes(b), Fmt.bytes(bytes)); }
    }

    public void done() { System.err.println(); }
}
