package dev.thorfiles.share;

import dev.thorfiles.nav.Order;
import java.net.InetAddress;
import java.security.SecureRandom;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/** A browser or an FTP program that gave the right code. */
public final class Guest {
    private static final SecureRandom RANDOM = new SecureRandom();
    private static final Pattern BROWSER = Pattern.compile("(EdgA?|OPR|SamsungBrowser|Firefox|FxiOS|CriOS|Chrome|Safari)/");
    private static final Pattern SYSTEM = Pattern.compile("(Windows|Android|iPhone|iPad|Mac OS X|CrOS|PlayStation|Xbox|Nintendo|Linux)");

    final InetAddress address;
    /** What the browser sends back to show who it is. */
    final String token = random();
    /** Stands in every form of the page, so that no other page can send one in the guest's name. */
    final String form = random();
    private final String program;
    volatile long seen = System.currentTimeMillis();
    /** How this guest wants to see lists. */
    volatile Order order = Order.NORMAL;
    /** What the next page tells about the last step. */
    private String note;
    private boolean bad;

    Guest(InetAddress address, String program) {
        this.address = address;
        this.program = program;
    }

    private static String random() {
        byte[] b = new byte[16];
        RANDOM.nextBytes(b);
        StringBuilder s = new StringBuilder(32);
        for (byte x : b) s.append(Character.forDigit(x >> 4 & 15, 16)).append(Character.forDigit(x & 15, 16));
        return s.toString();
    }

    /** Such as "192.168.1.20". */
    public String address() {
        return address.getHostAddress();
    }

    /** Such as "Firefox on Windows" or "FTP". */
    public String program() {
        return program;
    }

    /** When it asked for something the last time. */
    public long seen() {
        return seen;
    }

    synchronized void say(String s, boolean problem) {
        note = s;
        bad = problem;
    }

    /** Takes the note: as a line for the page, or null. */
    synchronized Page.Note note() {
        Page.Note n = note == null ? null : new Page.Note(note, bad);
        note = null;
        return n;
    }

    /** Makes "Firefox on Windows" from what a browser says about itself. That can be any text, so only known words stay. */
    static String program(String agent) {
        if (agent == null) return "Unknown program";
        String name = null;
        Matcher b = BROWSER.matcher(agent);
        // Most browsers name others as well. Chrome is what is left when no other name is there, and Safari comes last.
        while (b.find()) if (name == null || (name.equals("Chrome") || name.equals("Safari")) && !b.group(1).equals("Safari")) name = b.group(1);
        if (name == null) {
            String word = agent.replaceAll("[/\\s(].*", "");
            return word.matches("[A-Za-z0-9 ._-]{1,24}") ? word : "Unknown program";
        }
        if (name.startsWith("Edg")) name = "Edge";
        else if (name.equals("OPR")) name = "Opera";
        else if (name.equals("SamsungBrowser")) name = "Samsung Internet";
        else if (name.equals("FxiOS")) name = "Firefox";
        else if (name.equals("CriOS")) name = "Chrome";
        Matcher s = SYSTEM.matcher(agent);
        if (!s.find()) return name;
        String system = s.group(1);
        // An Android device says "Linux; Android".
        if (system.equals("Linux") && agent.contains("Android")) system = "Android";
        else if (system.equals("Mac OS X")) system = "Mac";
        else if (system.equals("CrOS")) system = "ChromeOS";
        return name + " on " + system;
    }
}
