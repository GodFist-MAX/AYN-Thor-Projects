package dev.thor.livewallpaper;

import dev.thor.lkd.FrameSource;
import dev.thor.lkd.LkdDecoder;

import java.io.IOException;

/** Opens a stored wallpaper as frames. Video stays a file and uses {@link VideoRenderer}. */
final class Sources {
    private Sources() {
    }

    static FrameSource open(Library.Item item, int fps) throws IOException {
        return switch (item.kind) {
            case LKD -> LkdDecoder.decode(Library.readAll(item.media()));
            case GIF -> new GifSource(Library.readAll(item.media()), fps);
            case STILL, SEQUENCE -> new SequenceSource(item.root, Math.max(1, item.frames), item.width, item.height);
            case VIDEO -> throw new IOException("video plays through MediaCodec");
        };
    }
}
