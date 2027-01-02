package dev.thorfiles.view;

import android.media.MediaDataSource;

import java.io.IOException;

/** A file for the parts of Android that play films and music or look into them. Whoever made the feed closes it. */
final class FeedSource extends MediaDataSource {
    private final Feed feed;

    FeedSource(Feed feed) {
        this.feed = feed;
    }

    @Override
    public int readAt(long position, byte[] buffer, int offset, int n) throws IOException {
        return n == 0 ? 0 : feed.read(position, buffer, offset, n);
    }

    @Override
    public long getSize() throws IOException {
        return feed.size();
    }

    @Override
    public void close() {
    }
}
