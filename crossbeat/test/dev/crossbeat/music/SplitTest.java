package dev.crossbeat.music;

import java.util.ArrayList;
import java.util.List;

/** The lyrics beside the song, in windows of every shape. The short side of each has 1080 design pixels. */
final class SplitTest extends Test {
    private static final int[][] WINDOWS = {{1920, 1080}, {1240, 1080}, {1080, 1080}, {1080, 1240}, {1080, 1920}, {1080, 2400}, {1566, 1080}, {1565, 1080}, {2400, 1080}, {2700, 1080}};

    private static Split split(int mode, int w, int h, boolean video, int least, int below) {
        return new Split(mode, w, h, video, least, below, room -> Split.column(mode, w, h, video) ? 170 : 100);
    }

    /** What the buttons in the corner take, from the left one's edge on. */
    private static Split.Box corner(int mode, int w) {
        int n = mode == NowView.FULL ? 2 : 1, wide = n * Split.CORNER + (n - 1) * Split.BETWEEN;
        return new Split.Box(w - Split.EDGE - wide, Split.EDGE, w - Split.EDGE, Split.EDGE + Split.CORNER);
    }

    private static void holds(String where, boolean ok) {
        if (!ok) throw new AssertionError(where);
    }

    private static void apart(String where, Split.Box a, Split.Box b) {
        holds(where, a == null || b == null || !a.meets(b));
    }

    private static void every(Check c) {
        for (int[] s : WINDOWS) for (int mode : new int[]{NowView.TOP, NowView.FULL}) for (int least : new int[]{212, 424, 600, 848}) {
            for (int below : new int[]{0, 400}) for (boolean video : new boolean[]{false, true}) {
                if (below > 0 && mode != NowView.TOP) continue;
                c.check(s[0] + "x" + s[1] + " mode " + mode + (video ? " video of " : " least ") + least + " below " + below, mode, s[0], s[1], split(mode, s[0], s[1], video, least, below), video, least);
            }
        }
        for (int w : new int[]{560, 680, 1160}) for (int least : new int[]{212, 424, 480}) for (boolean video : new boolean[]{false, true}) {
            c.check("panel of " + w + (video ? " with a video of " : " least ") + least, NowView.SIDE, w, 1080, split(NowView.SIDE, w, 1080, video, least, 0), video, least);
        }
    }

    private interface Check {
        void check(String where, int mode, int w, int h, Split s, boolean video, int least);
    }

    void nothingGetsOntoTheVideo() {
        every((where, mode, w, h, s, video, least) -> {
            if (!video || !s.fits) return;
            for (Split.Box b : new Split.Box[]{s.text, s.lyrics, s.seek, s.buttons}) apart(where, s.picture, b);
            if (mode == NowView.SIDE) return;
            apart(where + ", corner", s.picture, corner(mode, w));
            // Messages come at the top of the full view, and the button that brings the deck back is up there too.
            atLeast(Split.MESSAGES, s.picture.top, where);
        });
    }

    void aVideoIsNeverSmallerThanYouTubeAllows() {
        every((where, mode, w, h, s, video, least) -> {
            if (!video || !s.fits) return;
            holds(where, s.picture.width() >= least && s.picture.height() >= least);
        });
    }

    void everythingHasAPlaceOfItsOwnInTheWindow() {
        every((where, mode, w, h, s, video, least) -> {
            if (!s.fits) return;
            List<Split.Box> all = new ArrayList<>();
            for (Split.Box b : new Split.Box[]{s.picture, s.text, s.lyrics, s.seek, s.buttons}) if (b != null) all.add(b);
            for (int i = 0; i < all.size(); i++) {
                Split.Box b = all.get(i);
                holds(where + ", inside", b.left >= 0 && b.top >= 0 && b.right <= w && b.bottom <= h && b.width() > 0 && b.height() > 0);
                for (int k = 0; k < i; k++) apart(where + ", " + k + " and " + i, b, all.get(k));
            }
            if (mode == NowView.SIDE) return;
            Split.Box corner = corner(mode, w);
            for (Split.Box b : all) if (b != s.lyrics) apart(where + ", corner", b, corner);
            // The first line of the lyrics either ends before the buttons in the corner or is below them.
            holds(where + ", first line", s.lyrics.right - s.corner <= corner.left || s.lyrics.top >= corner.bottom);
        });
    }

    void bothOfTheThorsScreensHaveRoom() {
        for (int mode : new int[]{NowView.TOP, NowView.FULL}) for (boolean video : new boolean[]{false, true}) {
            holds("the top one", split(mode, 1920, 1080, video, 424, 0).fits);
            holds("the bottom one", split(mode, 1240, 1080, video, 424, 0).fits);
        }
        holds("beside the deck", split(NowView.SIDE, 680, 1080, true, 424, 0).fits);
        atLeast(700, split(NowView.TOP, 1920, 1080, true, 424, 0).lyrics.width(), "beside a video on the top screen");
    }

    /** A small window on a dense display: the video needs all of it. */
    void withoutEnoughRoomThereAreNone() {
        no(split(NowView.FULL, 1080, 1080, true, 848, 0).fits);
    }
}
