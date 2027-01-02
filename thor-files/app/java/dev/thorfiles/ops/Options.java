package dev.thorfiles.ops;

/** The user's settings for the engine. They can change while it runs. */
public final class Options {
    /** Before a move deletes an original, read its copy back and compare the content. Otherwise only the size. */
    public volatile boolean checkContent = true;
    /** How many long jobs run at the same time. Short ones never wait. */
    public volatile int transfers = 1;
    /** How many small files one job copies at the same time. */
    volatile int threads = 4;
    /** Undo compares a copy of up to this many bytes with its original before it deletes it. A bigger one goes to the trash unread. */
    volatile long compared = 64 << 20;
    /** How many finished jobs can still be undone. */
    public volatile int remembered = 50;
    /** How long a job waits for a card or a server that is gone before it gives up for now. In milliseconds. */
    public volatile long patience = 30 * 60_000;
    /** How long it watches a place that fails in an odd way, because that is how a card fails just before it is gone. */
    volatile long watch = 5000;
    /** The first pause before it looks whether the place is back. Each one is twice as long as the one before. */
    volatile long firstWait = 1000;
}
