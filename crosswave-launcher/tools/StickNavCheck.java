package dev.crosswave.launcher;

/** Feeds stick axes through the Digivice mapping with no Android device. */
public class StickNavCheck {
    public static void main(String[] args) {
        float dead = StickNav.DEADZONE;
        line("left-stick-x", 0.80f, 0f, StickNav.digivice(0.80f, 0f, dead));
        line("left-stick-x", -0.50f, 0f, StickNav.digivice(-0.50f, 0f, dead));
        line("left-stick-diagonal-x", 0.40f, 0f, StickNav.digivice(0.40f, 0f, dead));
        line("right-stick-x", 0f, 0.70f, StickNav.digivice(0f, 0.70f, dead));
        line("right-stick-x", 0f, -0.61f, StickNav.digivice(0f, -0.61f, dead));
        line("both-x-right-stronger", 0.30f, -0.80f, StickNav.digivice(0.30f, -0.80f, dead));
        line("inside-deadzone", 0.20f, -0.10f, StickNav.digivice(0.20f, -0.10f, dead));
        // Y is not an argument. A stick pushed only on Y arrives as X = 0.
        System.out.println("left-stick-y 0.95 ignored -> " + word(StickNav.digivice(0f, 0f, dead)));
        System.out.println("right-stick-y -0.90 ignored -> " + word(StickNav.digivice(0f, 0f, dead)));

        float mag = 0.80f;
        long t = 0;
        String dir = StickNav.digivice(mag, 0f, dead);
        System.out.println("repeat 0ms " + dir);
        t = StickNav.firstRepeatMs(mag);
        for (int i = 0; i < 4; i++) {
            System.out.println("repeat " + t + "ms " + dir);
            t += StickNav.heldRepeatMs(t, mag);
        }
        long first = StickNav.firstRepeatMs(mag);
        long later = StickNav.heldRepeatMs(2000, mag);
        System.out.println("repeat-faster " + (later < first));
    }

    private static void line(String name, float leftX, float rightX, String dir) {
        System.out.println(name + " leftX=" + leftX + " rightX=" + rightX + " -> " + word(dir));
    }

    private static String word(String dir) {
        return dir == null ? "none" : dir;
    }
}
