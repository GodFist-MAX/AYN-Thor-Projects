package dev.thorfiles.view;

import java.math.BigDecimal;
import java.math.MathContext;
import java.math.RoundingMode;
import java.text.DateFormat;
import java.text.DateFormatSymbols;
import java.text.DecimalFormatSymbols;
import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

/** Writes the numbers in a sheet the way their format says: money, percent, dates, times. */
final class Figures {
    private static final class Part {
        /** What kind of sign it is: one of 0 # ? . , % / E, a date's letter, '"' for plain text, '@' for the cell's text. */
        final char kind;
        final String text;

        Part(char kind, String text) {
            this.kind = kind;
            this.text = text;
        }
    }

    private static final class Section {
        final List<Part> parts = new ArrayList<>();
        String compare;
        double with;
        boolean date, twelve, general;
    }

    private final List<Section> sections = new ArrayList<>();
    private final Locale locale;
    private final char point, group;
    private final boolean since1904;

    private Figures(String code, Locale locale, boolean since1904) {
        this.locale = locale;
        this.since1904 = since1904;
        DecimalFormatSymbols s = DecimalFormatSymbols.getInstance(locale);
        point = s.getDecimalSeparator();
        group = s.getGroupingSeparator();
        for (String p : split(code)) if (sections.size() < 4) sections.add(section(p));
    }

    static Figures of(String code, Locale locale, boolean since1904) {
        return new Figures(code == null || code.isEmpty() ? "General" : code.length() > 1000 ? code.substring(0, 1000) : code, locale, since1904);
    }

    /** The formats that a file names only by their number. */
    static String code(int id, Locale locale) {
        switch (id) {
            case 1:
                return "0";
            case 2:
                return "0.00";
            case 3:
                return "#,##0";
            case 4:
                return "#,##0.00";
            case 9:
                return "0%";
            case 10:
                return "0.00%";
            case 11:
                return "0.00E+00";
            case 12:
                return "# ?/?";
            case 13:
                return "# ??/??";
            case 14: case 27: case 30: case 31: case 36: case 50: case 57:
                return day(locale);
            case 15:
                return "d-mmm-yy";
            case 16:
                return "d-mmm";
            case 17:
                return "mmm-yy";
            case 18:
                return "h:mm AM/PM";
            case 19:
                return "h:mm:ss AM/PM";
            case 20:
                return "h:mm";
            case 21:
                return "h:mm:ss";
            case 22:
                return day(locale) + " h:mm";
            case 37: case 38:
                return "#,##0 ;(#,##0)";
            case 39: case 40: case 43: case 44:
                return "#,##0.00 ;(#,##0.00)";
            case 41: case 42:
                return "#,##0 ;(#,##0)";
            case 45:
                return "mm:ss";
            case 46:
                return "[h]:mm:ss";
            case 47:
                return "mm:ss.0";
            case 48:
                return "##0.0E+0";
            case 49:
                return "@";
            default:
                return "General";
        }
    }

    /** The short date of the country, with all four digits of the year. */
    private static String day(Locale locale) {
        DateFormat f = DateFormat.getDateInstance(DateFormat.SHORT, locale);
        String p = f instanceof SimpleDateFormat ? ((SimpleDateFormat) f).toPattern() : "yyyy-MM-dd";
        StringBuilder b = new StringBuilder();
        for (int i = 0; i < p.length(); i++) {
            char c = p.charAt(i);
            if (c == 'y' || c == 'u') {
                while (i + 1 < p.length() && p.charAt(i + 1) == c) i++;
                b.append("yyyy");
            } else if (c == 'M' || c == 'L') {
                b.append('m');
            } else if (c == 'd' || "./- ,".indexOf(c) >= 0) {
                b.append(c);
            }
        }
        return b.toString();
    }

    private static List<String> split(String code) {
        List<String> out = new ArrayList<>();
        StringBuilder b = new StringBuilder();
        boolean quoted = false;
        for (int i = 0; i < code.length(); i++) {
            char c = code.charAt(i);
            if (c == '"') quoted = !quoted;
            if (c == '\\' && !quoted && i + 1 < code.length()) b.append(c).append(code.charAt(++i));
            else if (c == ';' && !quoted) {
                out.add(b.toString());
                b.setLength(0);
            } else {
                b.append(c);
            }
        }
        out.add(b.toString());
        return out;
    }

    private static Section section(String s) {
        Section out = new Section();
        int n = s.length();
        boolean number = false;
        for (int i = 0; i < n; i++) {
            char c = s.charAt(i), low = Character.toLowerCase(c);
            if (c == '"') {
                int end = s.indexOf('"', i + 1);
                if (end < 0) end = n;
                out.parts.add(new Part('"', s.substring(i + 1, end)));
                i = end;
            } else if (c == '\\' && i + 1 < n) {
                out.parts.add(new Part('"', s.substring(i + 1, i + 2)));
                i++;
            } else if (c == '_' && i + 1 < n) {
                // As much room as the next letter takes.
                out.parts.add(new Part('"', " "));
                i++;
            } else if (c == '*' && i + 1 < n) {
                i++;
            } else if (c == '[') {
                int end = s.indexOf(']', i);
                if (end < 0) break;
                String in = s.substring(i + 1, end), l = in.toLowerCase(Locale.ROOT);
                if (l.matches("h+|m+|s+")) {
                    out.parts.add(new Part(l.charAt(0) == 'h' ? 'H' : l.charAt(0) == 'm' ? 'M' : 'S', l));
                    out.date = true;
                } else if (l.startsWith("$")) {
                    int dash = in.indexOf('-');
                    String money = in.substring(1, dash < 0 ? in.length() : dash);
                    if (!money.isEmpty()) out.parts.add(new Part('"', money));
                } else if (l.matches("[<>=]{1,2}-?[0-9.]+")) {
                    int k = l.charAt(1) == '=' || l.charAt(1) == '>' ? 2 : 1;
                    out.compare = l.substring(0, k);
                    try {
                        out.with = Double.parseDouble(l.substring(k));
                    } catch (NumberFormatException e) {
                        out.compare = null;
                    }
                }
                i = end;
            } else if (s.regionMatches(true, i, "general", 0, 7)) {
                out.general = true;
                out.parts.add(new Part('G', ""));
                i += 6;
            } else if (s.regionMatches(true, i, "am/pm", 0, 5) || s.regionMatches(true, i, "a/p", 0, 3)) {
                out.twelve = true;
                out.date = true;
                int l = s.regionMatches(true, i, "am/pm", 0, 5) ? 5 : 3;
                out.parts.add(new Part('A', s.substring(i, i + l)));
                i += l - 1;
            } else if (low == 'y' || low == 'm' || low == 'd' || low == 'h' || low == 's' || low == 'e' && !number) {
                int k = i;
                while (k + 1 < n && Character.toLowerCase(s.charAt(k + 1)) == low) k++;
                out.parts.add(new Part(low == 'e' ? 'y' : low, s.substring(i, k + 1)));
                out.date = true;
                i = k;
            } else if (c == '0' || c == '#' || c == '?' || c == '.' || c == ',' || c == '%' || c == '/' || c == '@') {
                if (c == '0' || c == '#' || c == '?') number = true;
                out.parts.add(new Part(c, s.substring(i, i + 1)));
            } else if (low == 'e' && i + 1 < n && (s.charAt(i + 1) == '+' || s.charAt(i + 1) == '-')) {
                out.parts.add(new Part('E', s.substring(i, i + 2)));
                i++;
            } else {
                out.parts.add(new Part('"', s.substring(i, i + 1)));
            }
        }
        // An m behind hours or in front of seconds means minutes.
        for (int i = 0; i < out.parts.size(); i++) {
            if (out.parts.get(i).kind != 'm' || out.parts.get(i).text.length() > 2) continue;
            char before = near(out.parts, i, -1), after = near(out.parts, i, 1);
            if (before == 'h' || before == 'H' || after == 's' || after == 'S') out.parts.set(i, new Part('n', out.parts.get(i).text));
        }
        return out;
    }

    private static char near(List<Part> parts, int i, int step) {
        for (int k = i + step; k >= 0 && k < parts.size(); k += step) {
            char c = parts.get(k).kind;
            if ("ymdhsHMSn".indexOf(c) >= 0) return c;
        }
        return 0;
    }

    String text(String s) {
        Section last = sections.get(sections.size() - 1);
        boolean has = false;
        for (Part p : last.parts) has |= p.kind == '@';
        if (!has || sections.size() != 4 && sections.size() != 1) return s;
        StringBuilder b = new StringBuilder();
        for (Part p : last.parts) b.append(p.kind == '@' ? s : p.kind == '"' ? p.text : "");
        return b.toString();
    }

    boolean isText() {
        return sections.size() == 1 && sections.get(0).parts.size() == 1 && sections.get(0).parts.get(0).kind == '@';
    }

    String number(double v) {
        if (Double.isNaN(v) || Double.isInfinite(v)) return String.valueOf(v);
        Section s = pick(v);
        // A section of its own for numbers below zero says itself how the minus looks.
        boolean own = s != sections.get(0) && (s.compare == null || sections.indexOf(s) == 1) && v < 0;
        double a = own ? -v : v;
        if (s.date) return date(s, a);
        if (s.general) {
            StringBuilder b = new StringBuilder();
            for (Part p : s.parts) b.append(p.kind == 'G' ? general(a) : p.kind == '"' ? p.text : "");
            return b.toString();
        }
        return figure(s, a);
    }

    private Section pick(double v) {
        int n = Math.min(3, sections.size());
        boolean compares = false;
        for (int i = 0; i < n; i++) {
            Section s = sections.get(i);
            if (s.compare == null) continue;
            compares = true;
            boolean fits = s.compare.equals(">") ? v > s.with : s.compare.equals("<") ? v < s.with : s.compare.equals(">=") ? v >= s.with : s.compare.equals("<=") ? v <= s.with : s.compare.equals("=") ? v == s.with : v != s.with;
            if (fits) return s;
        }
        if (compares) {
            for (int i = 0; i < n; i++) if (sections.get(i).compare == null) return sections.get(i);
            return sections.get(n - 1);
        }
        if (v < 0 && n > 1) return sections.get(1);
        if (v == 0 && n > 2) return sections.get(2);
        return sections.get(0);
    }

    /** As many digits as fit into a usual cell. */
    String general(double v) {
        double a = Math.abs(v);
        if (v == Math.rint(v) && a < 1e11) return String.valueOf((long) v);
        String s;
        if (a >= 1e11 || a < 1e-4) {
            BigDecimal d = new BigDecimal(v).round(new MathContext(6, RoundingMode.HALF_UP)).stripTrailingZeros();
            String digits = d.unscaledValue().abs().toString();
            int e = d.precision() - d.scale() - 1;
            s = (v < 0 ? "-" : "") + digits.charAt(0) + (digits.length() > 1 ? point + digits.substring(1) : "") + "E" + (e < 0 ? "-" : "+") + (Math.abs(e) < 10 ? "0" : "") + Math.abs(e);
            return s;
        }
        int before = a < 1 ? 1 : (int) Math.floor(Math.log10(a)) + 1;
        s = new BigDecimal(v).setScale(Math.max(0, 10 - before), RoundingMode.HALF_UP).stripTrailingZeros().toPlainString();
        return s.replace('.', point);
    }

    private String figure(Section s, double v) {
        int whole = 0, after = 0, least = 0, leastAfter = 0, percent = 0, thousand = 0, expDigits = 0, over = -1;
        boolean dot = false, groups = false, exp = false, slash = false;
        int lastDigit = -1;
        for (int i = 0; i < s.parts.size(); i++) if ("0#?".indexOf(s.parts.get(i).kind) >= 0) lastDigit = i;
        for (int i = 0; i < s.parts.size(); i++) {
            char k = s.parts.get(i).kind;
            if (k == '/' && lastDigit > i) {
                slash = true;
                over = i;
            }
        }
        for (int i = 0; i < s.parts.size(); i++) {
            char k = s.parts.get(i).kind;
            if (k == '0' || k == '#' || k == '?') {
                if (exp) {
                    expDigits++;
                } else if (dot) {
                    after++;
                    if (k == '0') leastAfter = after;
                } else {
                    whole++;
                    if (k == '0') least++;
                }
            } else if (k == '.') {
                dot = true;
            } else if (k == ',') {
                boolean more = false;
                for (int j = i + 1; j < s.parts.size(); j++) {
                    char x = s.parts.get(j).kind;
                    if (x == '0' || x == '#' || x == '?') more = true;
                    if (x == '.') break;
                }
                if (more) groups = true;
                else if (whole > 0) thousand++;
            } else if (k == '%') {
                percent++;
            } else if (k == 'E') {
                exp = true;
            }
        }
        if (slash) return fraction(s, v, over);
        boolean minus = v < 0;
        // What the number is in the file counts, not the last digits that its storage adds.
        BigDecimal d = new BigDecimal(Double.toString(Math.abs(v)));
        d = d.movePointRight(2 * percent).movePointLeft(3 * thousand);
        int e = 0;
        if (exp && d.signum() != 0) {
            e = d.precision() - d.scale() - 1;
            int step = Math.max(1, whole);
            e = step > 1 ? Math.floorDiv(e, step) * step : e - Math.max(0, least - 1);
            d = d.movePointLeft(e);
            BigDecimal r = d.setScale(after, RoundingMode.HALF_UP);
            if (r.precision() - r.scale() > step) {
                e += step;
                d = d.movePointLeft(step);
            }
        }
        d = d.setScale(Math.min(after, 30), RoundingMode.HALF_UP);
        String plain = d.toPlainString();
        int p = plain.indexOf('.');
        StringBuilder front = new StringBuilder(p < 0 ? plain : plain.substring(0, p));
        String back = p < 0 ? "" : plain.substring(p + 1);
        if (front.toString().equals("0")) front.setLength(0);
        while (front.length() < least) front.insert(0, '0');
        int keep = back.length();
        while (keep > leastAfter && back.charAt(keep - 1) == '0') keep--;
        back = back.substring(0, keep);
        if (groups) for (int i = front.length() - 3; i > 0; i -= 3) front.insert(i, group);
        boolean zero = d.signum() == 0;
        StringBuilder out = new StringBuilder();
        if (minus && !zero) out.append('-');
        boolean shownFront = false, shownBack = false, shownExp = false, in = false;
        for (Part x : s.parts) {
            switch (x.kind) {
                case '0': case '#': case '?':
                    if (in) {
                        if (!shownExp) {
                            String digits = String.valueOf(Math.abs(e));
                            out.append("0".repeat(Math.max(0, expDigits - digits.length()))).append(digits);
                            shownExp = true;
                        }
                    } else if (!shownFront) {
                        out.append(front);
                        shownFront = true;
                    }
                    break;
                case '.':
                    if (!shownFront) out.append(front);
                    shownFront = true;
                    if (!shownBack && (after > 0 || whole > 0)) {
                        if (!back.isEmpty() || leastAfter > 0) out.append(point).append(back);
                    }
                    shownBack = true;
                    break;
                case '%':
                    out.append('%');
                    break;
                case 'E':
                    in = true;
                    out.append('E').append(e < 0 ? "-" : x.text.endsWith("+") ? "+" : "");
                    break;
                case '"':
                    out.append(x.text);
                    break;
                case '/':
                    out.append('/');
                    break;
                default:
            }
        }
        return out.toString();
    }

    private String fraction(Section s, double v, int over) {
        double a = Math.abs(v);
        boolean whole = false;
        int digits = 0;
        StringBuilder fixed = new StringBuilder();
        boolean gap = false;
        for (int i = over - 1; i >= 0; i--) {
            char k = s.parts.get(i).kind;
            if (k == '"') gap = true;
            else if (gap && "0#?".indexOf(k) >= 0) whole = true;
        }
        for (int i = over + 1; i < s.parts.size(); i++) {
            Part p = s.parts.get(i);
            if ("0#?".indexOf(p.kind) >= 0) digits++;
            if (p.kind == '0' || p.kind == '"' && p.text.length() == 1 && Character.isDigit(p.text.charAt(0))) fixed.append(p.kind == '0' ? '0' : p.text.charAt(0));
        }
        long front = whole ? (long) a : 0;
        double rest = a - front;
        long below = 1, above = Math.round(rest);
        int set = fixed.length() > 0 ? Tags.parse(fixed.toString(), 0) : 0;
        if (set > 0) {
            below = set;
            above = Math.round(rest * set);
        } else {
            double best = Math.abs(rest - above);
            long most = (long) Math.pow(10, Math.min(3, Math.max(1, digits))) - 1;
            for (long q = 2; q <= most && best > 1e-12; q++) {
                long n = Math.round(rest * q);
                double off = Math.abs(rest - (double) n / q);
                if (off < best - 1e-12) {
                    best = off;
                    below = q;
                    above = n;
                }
            }
        }
        if (whole && above == below) {
            front++;
            above = 0;
        }
        String minus = v < 0 ? "-" : "";
        if (whole && above == 0) return minus + front;
        return minus + (whole && front > 0 ? front + " " : "") + above + "/" + below;
    }

    private static final int DAY = 86_400;

    private String date(Section s, double v) {
        if (v < 0 || v > 2_958_466) return general(v);
        int parts = 0;
        for (int i = 0; i < s.parts.size(); i++) if (s.parts.get(i).kind == '.' && i > 0 && (s.parts.get(i - 1).kind == 's' || s.parts.get(i - 1).kind == 'S')) while (i + 1 + parts < s.parts.size() && s.parts.get(i + 1 + parts).kind == '0') parts++;
        long scale = (long) Math.pow(10, Math.min(parts, 6));
        // A time is stored as a part of a day, so a whole second is never quite one.
        long all = Math.round(v * DAY * scale), seconds = all / scale, small = all % scale;
        long days = seconds / DAY;
        int of = (int) (seconds % DAY), h = of / 3600, m = of / 60 % 60, sec = of % 60;
        int[] ymd = ymd(days);
        int week = (int) ((days + (since1904 ? 5 : 6)) % 7);
        DateFormatSymbols names = DateFormatSymbols.getInstance(locale);
        StringBuilder out = new StringBuilder();
        for (int i = 0; i < s.parts.size(); i++) {
            Part p = s.parts.get(i);
            int l = p.text.length();
            switch (p.kind) {
                case 'y':
                    out.append(l <= 2 ? two(ymd[0] % 100) : String.valueOf(ymd[0]));
                    break;
                case 'm':
                    if (l == 1) out.append(ymd[1]);
                    else if (l == 2) out.append(two(ymd[1]));
                    else if (l == 3) out.append(names.getShortMonths()[ymd[1] - 1]);
                    else if (l == 5) out.append(names.getMonths()[ymd[1] - 1], 0, 1);
                    else out.append(names.getMonths()[ymd[1] - 1]);
                    break;
                case 'd':
                    if (l == 1) out.append(ymd[2]);
                    else if (l == 2) out.append(two(ymd[2]));
                    else out.append((l == 3 ? names.getShortWeekdays() : names.getWeekdays())[week + 1]);
                    break;
                case 'h':
                    int x = s.twelve ? (h + 11) % 12 + 1 : h;
                    out.append(l == 1 ? String.valueOf(x) : two(x));
                    break;
                case 'n':
                    out.append(l == 1 ? String.valueOf(m) : two(m));
                    break;
                case 's':
                    out.append(l == 1 ? String.valueOf(sec) : two(sec));
                    break;
                case 'H':
                    out.append(wide(seconds / 3600, l));
                    break;
                case 'M':
                    out.append(wide(seconds / 60, l));
                    break;
                case 'S':
                    out.append(wide(seconds, l));
                    break;
                case 'A':
                    out.append(l == 3 ? h < 12 ? "A" : "P" : names.getAmPmStrings()[h < 12 ? 0 : 1]);
                    break;
                case '.':
                    if (parts > 0 && i > 0 && (s.parts.get(i - 1).kind == 's' || s.parts.get(i - 1).kind == 'S')) {
                        out.append(point).append(wide(small, Math.min(parts, 6)));
                        i += parts;
                    } else {
                        out.append('.');
                    }
                    break;
                case '"': case '/': case ',':
                    out.append(p.text);
                    break;
                default:
            }
        }
        return out.toString();
    }

    private static String two(int v) {
        return v < 10 ? "0" + v : String.valueOf(v);
    }

    private static String wide(long v, int least) {
        String s = String.valueOf(v);
        return "0".repeat(Math.max(0, least - s.length())) + s;
    }

    /** Year, month and day for a number of days. Day 60 of the older count is 29 February 1900, which never was. */
    private int[] ymd(long days) {
        if (!since1904) {
            if (days == 60) return new int[]{1900, 2, 29};
            if (days == 0) return new int[]{1900, 1, 0};
            if (days < 60) days++;
        } else {
            days += 1462;
        }
        // Days since 1 March of the year 0, in years that start in March, so that the day too many comes last.
        long z = days + 693_899;
        long era = z / 146_097, doe = z - era * 146_097, yoe = (doe - doe / 1460 + doe / 36_524 - doe / 146_096) / 365, doy = doe - (365 * yoe + yoe / 4 - yoe / 100), mp = (5 * doy + 2) / 153;
        int d = (int) (doy - (153 * mp + 2) / 5 + 1), m = (int) (mp < 10 ? mp + 3 : mp - 9);
        return new int[]{(int) (yoe + era * 400 + (m <= 2 ? 1 : 0)), m, d};
    }
}
