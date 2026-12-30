package dev.crossbeat.music;

import java.util.function.IntUnaryOperator;

/**
 * Where everything goes on Now Playing while the lyrics show beside the song. YouTube allows nothing over its player,
 * so the lyrics, the buttons, and the app's messages all have places of their own. Plain Java, so the tests can try
 * every window.
 */
final class Split {
    /** A rectangle, in design pixels. */
    static final class Box {
        final int left, top, right, bottom;

        Box(int left, int top, int right, int bottom) {
            this.left = left;
            this.top = top;
            this.right = right;
            this.bottom = bottom;
        }

        int width() {
            return right - left;
        }

        int height() {
            return bottom - top;
        }

        boolean meets(Box b) {
            return left < b.right && b.left < right && top < b.bottom && b.top < bottom;
        }
    }

    /** The round buttons in the corner: their size, and how far they are from the edge and from each other. */
    static final int CORNER = 84, EDGE = 36, BETWEEN = 16;
    /** Down to here, the full view shows its messages over whatever is there. */
    static final int MESSAGES = 140;
    /** How high the title and the artist are in a line at the top. */
    static final int LINE = 100;
    /** Lyrics with less room than this aren't worth it. */
    private static final int WIDE = 360, HIGH = 240;
    private static final int SEEK = 72, BUTTONS = 136, GAP = 40;

    /** The picture or the video, and the title with the artist. Null where the deck next to it has them. */
    final Box picture, text;
    final Box lyrics;
    /** The position, and the five buttons. Null where they don't show. */
    final Box seek, buttons;
    /** What the buttons in the corner take of the lyrics' first line. */
    final int corner;
    final boolean fits;

    /** Whether the song has a column of its own beside the lyrics, and not just a line above them. */
    static boolean column(int mode, int w, int h, boolean video) {
        return mode != NowView.SIDE && !video && w >= h * 1.45f;
    }

    /**
     * @param least how large YouTube's player has to be, each way
     * @param below how wide the button that brings the deck back is, or 0 when it doesn't show
     * @param words how high the title and the artist are at this width
     */
    Split(int mode, int w, int h, boolean video, int least, int below, IntUnaryOperator words) {
        boolean full = mode == NowView.FULL;
        int corners = (full ? 2 : 1) * (CORNER + BETWEEN);
        if (mode == NowView.SIDE) {
            int side = 24, y = 28, vh = Math.max(least, (w - 2 * side) * 9 / 16);
            picture = video ? new Box(side, y, w - side, y + vh) : null;
            lyrics = new Box(side, video ? y + vh + 20 : y, w - side, h - 28);
            text = seek = buttons = null;
            corner = 0;
        } else if (column(mode, w, h, video)) {
            int left = Math.round(w * 0.05f), column = Math.min(640, Math.round(w * 0.32f)), right = left + column, high = words.applyAsInt(column);
            int from = below > 0 ? EDGE + 76 + 20 : EDGE, under = 30 + high + 18 + SEEK + (full ? 14 + BUTTONS : 0);
            int size = Math.min(column, h - EDGE - from - under), x = left + (column - size) / 2, y = from + (h - EDGE - from - under - size) / 2;
            picture = new Box(x, y, x + size, y + size);
            y += size + 30;
            text = new Box(left, y, right, y + high);
            y += high + 18;
            seek = new Box(left, y, right, y + SEEK);
            y += SEEK + 14;
            buttons = full ? new Box(left, y, right, y + BUTTONS) : null;
            lyrics = new Box(right + 64, EDGE + 4, w - 48, h - EDGE);
            corner = corners + EDGE - 48;
        } else {
            int side = w >= h * 1.45f ? 56 : 36, top = MESSAGES + 12, y = h - EDGE - SEEK - (full ? 14 + BUTTONS : 0), bottom = y - 16;
            // The options of the lyrics come right below the button in the corner.
            int right = w - EDGE - (CORNER - 76) / 2;
            seek = new Box(side, y, w - side, y + SEEK);
            buttons = full ? new Box(side, y + SEEK + 14, w - side, y + SEEK + 14 + BUTTONS) : null;
            text = new Box(video ? side : side + LINE + 24, EDGE, w - EDGE - corners - (below > 0 ? below + BETWEEN : 0), EDGE + LINE);
            words.applyAsInt(text.width());
            int room = w - 2 * side, vw = room, vh = Math.max(least, vw * 9 / 16);
            if (!video) {
                picture = new Box(side, EDGE, side + LINE, EDGE + LINE);
                lyrics = new Box(side, top, right, bottom);
            } else if (w < h && bottom - top - vh - 20 >= 480) {
                picture = new Box(side, top, w - side, top + vh);
                lyrics = new Box(side, top + vh + 20, right, bottom);
            } else {
                // The video gives way to the lyrics, but only down to what YouTube asks for.
                vw = Math.max(least, Math.min(Math.round(room * 0.56f), room - GAP - 440));
                if (vw * 9 / 16 > bottom - top) vw = Math.max(least, (bottom - top) * 16 / 9);
                vh = Math.max(least, vw * 9 / 16);
                y = Math.max(top, top + (bottom - top - vh) / 2);
                picture = new Box(side, y, side + vw, y + vh);
                lyrics = new Box(side + vw + GAP, top, right, bottom);
            }
            corner = 0;
        }
        fits = lyrics.width() >= WIDE && lyrics.height() >= HIGH && (seek == null || picture.bottom <= seek.top);
    }
}
