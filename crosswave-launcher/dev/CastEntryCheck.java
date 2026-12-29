package dev.crosswave.launcher;

/**
 * Asks the player's cast entry with nothing connected. The player has not published a session,
 * which is the same report as no Chromecast on the network.
 */
public final class CastEntryCheck {
    public static void main(String[] args) {
        String line = CastEntry.report();
        System.out.println(line);
        if (!"no active cast session".equals(line)) System.exit(2);
    }
}
