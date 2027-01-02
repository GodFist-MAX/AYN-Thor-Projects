package dev.thorfiles.edit;

/** The ways in which text files end a line. */
public enum LineEnd {
    LF("\n", "Unix (LF)"), CRLF("\r\n", "Windows (CRLF)"), CR("\r", "Old Mac (CR)");

    public final String text, label;

    LineEnd(String text, String label) {
        this.text = text;
        this.label = label;
    }

    /** The one that a file uses most; new lines get it too. */
    static LineEnd most(long[] count) {
        LineEnd best = LF;
        for (LineEnd e : values()) if (count[e.ordinal()] > count[best.ordinal()]) best = e;
        return best;
    }

    /** Gives every line break in a text this form. */
    public String in(CharSequence s) {
        int n = s.length();
        StringBuilder out = null;
        int done = 0;
        for (int i = 0; i < n; i++) {
            char c = s.charAt(i);
            if (c != '\n' && c != '\r') continue;
            int len = c == '\r' && i + 1 < n && s.charAt(i + 1) == '\n' ? 2 : 1;
            boolean same = len == text.length() && c == text.charAt(0);
            if (!same) {
                if (out == null) out = new StringBuilder(n + 16);
                out.append(s, done, i).append(text);
                done = i + len;
            }
            i += len - 1;
        }
        if (out == null) return s.toString();
        return out.append(s, done, n).toString();
    }
}
