package dev.crosswave.launcher;

/**
 * When the next .lkd frame is due. A clip steps every {@link LkdFile#FRAME_MS} milliseconds at
 * speed 1 (about 16 fps), and never faster than the menu's 30 or 60 FPS preset. A still has one
 * frame and is not drawn again.
 */
final class LkdPace {
    private LkdPace() {
    }

    static long stepNs(float speed) {
        float sp = speed < 0.25f ? 0.25f : (speed > 4f ? 4f : speed);
        long step = (long) (LkdFile.FRAME_MS * 1_000_000d / sp);
        return step < 1 ? 1 : step;
    }

    static int frameAt(long elapsedNs, int count, float speed) {
        if (count <= 1 || elapsedNs <= 0) return 0;
        long step = stepNs(speed);
        return (int) ((elapsedNs / step) % count);
    }

    /** Milliseconds until the next draw, or -1 when the clip is a still and must not be redrawn. */
    static long redrawDelayMs(int count, float speed, int fpsCap) {
        if (count <= 1) return -1;
        long stepMs = Math.max(1L, stepNs(speed) / 1_000_000L);
        int cap = fpsCap <= 30 ? 30 : 60;
        long capMs = Math.max(1L, 1000L / cap);
        return Math.max(stepMs, capMs);
    }

    /** Prints a moving clip stepping on its own frame time, and a still that is not redrawn. */
    public static void main(String[] args) {
        long delay = redrawDelayMs(8, 1f, 60);
        StringBuilder frames = new StringBuilder();
        int last = -1;
        int redraws = 0;
        if (delay > 0) {
            for (long t = 0; t <= delay * 3; t += delay) {
                int frame = frameAt(t * 1_000_000L, 8, 1f);
                if (frame != last) {
                    if (frames.length() > 0) frames.append(',');
                    frames.append(frame);
                    last = frame;
                    redraws++;
                }
            }
        }
        long still = redrawDelayMs(1, 1f, 60);
        System.out.println("clip delayMs=" + delay + " frames=" + frames + " redraws=" + redraws);
        System.out.println("still delayMs=" + still + " redraws=" + (still < 0 ? 0 : 1));
        if (delay != LkdFile.FRAME_MS || redraws < 2 || still != -1) {
            System.out.println("pace wrong");
            System.exit(1);
        }
        System.out.println("clip advances on its 60 ms frame time; still does not redraw");
    }
}
