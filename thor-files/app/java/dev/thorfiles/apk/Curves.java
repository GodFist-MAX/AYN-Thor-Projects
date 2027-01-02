package dev.thorfiles.apk;

import dev.thorfiles.fs.SourceException;

/** Reads the lines and curves of a picture that is written as text, such as "M30,74h48v6a4,4 0 0 1 -4,4z". */
final class Curves {
    /** What draws them. All places are measured from the same corner. */
    interface Pen {
        void move(float x, float y);

        void line(float x, float y);

        void quad(float ax, float ay, float x, float y);

        void cubic(float ax, float ay, float bx, float by, float x, float y);

        void close();
    }

    private static final int MOST = 400_000;
    private final String s;
    private final Pen pen;
    private int at;
    /** Where the pen is, where this piece started, and the last handle of a curve, which the next one can mirror. */
    private float x, y, startX, startY, handleX, handleY;

    private Curves(String s, Pen pen) {
        this.s = s;
        this.pen = pen;
    }

    static void read(String s, Pen pen) throws SourceException {
        if (s.length() > MOST) throw Raw.damaged();
        new Curves(s, pen).read();
    }

    private void space() {
        while (at < s.length() && (s.charAt(at) <= ' ' || s.charAt(at) == ',')) at++;
    }

    private float next() throws SourceException {
        space();
        int from = at;
        boolean point = false, power = false;
        for (; at < s.length(); at++) {
            char c = s.charAt(at);
            boolean sign = c == '-' || c == '+';
            if (sign && at > from && Character.toLowerCase(s.charAt(at - 1)) != 'e') break;
            if (c == '.') {
                if (point || power) break;
                point = true;
            } else if (c == 'e' || c == 'E') {
                if (power) break;
                power = true;
            } else if (!sign && (c < '0' || c > '9')) {
                break;
            }
        }
        try {
            float f = Float.parseFloat(s.substring(from, at));
            if (Float.isFinite(f)) return f;
        } catch (NumberFormatException e) {
            // The same as one that is too large.
        }
        throw Raw.damaged();
    }

    /** The flags of an arc can stand without anything between them. */
    private boolean flag() throws SourceException {
        space();
        if (at >= s.length() || s.charAt(at) != '0' && s.charAt(at) != '1') throw Raw.damaged();
        return s.charAt(at++) == '1';
    }

    private void read() throws SourceException {
        char last = 0;
        for (space(); at < s.length(); space()) {
            char c = s.charAt(at);
            if (Character.isLetter(c)) at++;
            // Without a letter the last one counts again, and after a move come lines. The end of a piece has nothing that could go on.
            else if (last == 0 || last == 'z' || last == 'Z') throw Raw.damaged();
            else c = last == 'M' ? 'L' : last == 'm' ? 'l' : last;
            step(c, last);
            last = c;
        }
    }

    private void step(char c, char last) throws SourceException {
        boolean near = Character.isLowerCase(c);
        float ox = near ? x : 0, oy = near ? y : 0;
        switch (Character.toUpperCase(c)) {
            case 'M':
                x = startX = ox + next();
                y = startY = oy + next();
                pen.move(x, y);
                break;
            case 'L':
                x = ox + next();
                y = oy + next();
                pen.line(x, y);
                break;
            case 'H':
                x = ox + next();
                pen.line(x, y);
                break;
            case 'V':
                y = oy + next();
                pen.line(x, y);
                break;
            case 'C': {
                float ax = ox + next(), ay = oy + next();
                cubic(ax, ay, ox, oy);
                break;
            }
            case 'S': {
                boolean mirror = "CcSs".indexOf(last) >= 0 && last != 0;
                cubic(mirror ? 2 * x - handleX : x, mirror ? 2 * y - handleY : y, ox, oy);
                break;
            }
            case 'Q': {
                float ax = ox + next(), ay = oy + next();
                quad(ax, ay, ox, oy);
                break;
            }
            case 'T': {
                boolean mirror = "QqTt".indexOf(last) >= 0 && last != 0;
                quad(mirror ? 2 * x - handleX : x, mirror ? 2 * y - handleY : y, ox, oy);
                break;
            }
            case 'A': {
                float rx = next(), ry = next(), turn = next();
                boolean large = flag(), sweep = flag();
                float ex = ox + next(), ey = oy + next();
                arc(rx, ry, turn, large, sweep, ex, ey);
                x = ex;
                y = ey;
                break;
            }
            case 'Z':
                pen.close();
                x = startX;
                y = startY;
                break;
            default:
                throw Raw.damaged();
        }
    }

    private void cubic(float ax, float ay, float ox, float oy) throws SourceException {
        handleX = ox + next();
        handleY = oy + next();
        x = ox + next();
        y = oy + next();
        pen.cubic(ax, ay, handleX, handleY, x, y);
    }

    private void quad(float ax, float ay, float ox, float oy) throws SourceException {
        handleX = ax;
        handleY = ay;
        x = ox + next();
        y = oy + next();
        pen.quad(ax, ay, x, y);
    }

    /** As the standard for such pictures works it out: from the two ends to the middle, and from there in curves of a quarter at most. */
    private void arc(float rx, float ry, float turn, boolean large, boolean sweep, float ex, float ey) {
        double a = Math.abs(rx), b = Math.abs(ry);
        if (x == ex && y == ey) return;
        if (a == 0 || b == 0) {
            pen.line(ex, ey);
            return;
        }
        double t = Math.toRadians(turn % 360), cos = Math.cos(t), sin = Math.sin(t), dx = (x - ex) / 2.0, dy = (y - ey) / 2.0;
        double px = cos * dx + sin * dy, py = -sin * dx + cos * dy, fit = px * px / (a * a) + py * py / (b * b);
        if (fit > 1) {
            a *= Math.sqrt(fit);
            b *= Math.sqrt(fit);
        }
        double below = a * a * py * py + b * b * px * px, f = Math.sqrt(Math.max(0, (a * a * b * b - below) / below)) * (large == sweep ? -1 : 1);
        double mx = f * a * py / b, my = -f * b * px / a, cx = cos * mx - sin * my + (x + ex) / 2.0, cy = sin * mx + cos * my + (y + ey) / 2.0;
        double from = Math.atan2((py - my) / b, (px - mx) / a), way = Math.atan2((-py - my) / b, (-px - mx) / a) - from;
        if (sweep && way < 0) way += 2 * Math.PI;
        if (!sweep && way > 0) way -= 2 * Math.PI;
        int n = (int) Math.max(1, Math.ceil(Math.abs(way) / (Math.PI / 2) - 1e-6));
        double step = way / n, k = 4 / 3.0 * Math.tan(step / 4);
        for (int i = 0; i < n; i++) {
            double u = from + i * step, v = u + step;
            double x1 = Math.cos(u) - k * Math.sin(u), y1 = Math.sin(u) + k * Math.cos(u), x2 = Math.cos(v) + k * Math.sin(v), y2 = Math.sin(v) - k * Math.cos(v);
            boolean end = i == n - 1;
            pen.cubic((float) (cx + a * cos * x1 - b * sin * y1), (float) (cy + a * sin * x1 + b * cos * y1), (float) (cx + a * cos * x2 - b * sin * y2),
                    (float) (cy + a * sin * x2 + b * cos * y2), end ? ex : (float) (cx + a * cos * Math.cos(v) - b * sin * Math.sin(v)),
                    end ? ey : (float) (cy + a * sin * Math.cos(v) + b * cos * Math.sin(v)));
        }
    }
}
