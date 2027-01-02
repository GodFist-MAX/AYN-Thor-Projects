package dev.thorfiles.ui;

import android.graphics.Path;

/** Reads the path texts of SVG, with all their commands. */
public final class PathText {
    private final String s;
    private final Path out = new Path();
    private int at;
    private float x, y, startX, startY, lastX, lastY;

    private PathText(String s) {
        this.s = s;
    }

    public static Path read(String text) {
        PathText p = new PathText(text);
        p.run();
        return p.out;
    }

    private void run() {
        char command = 0, before = 0;
        while (skip()) {
            char c = s.charAt(at);
            if (Character.isLetter(c)) {
                command = c;
                at++;
            } else if (command == 'M') {
                command = 'L';
            } else if (command == 'm') {
                command = 'l';
            }
            step(command, before);
            before = Character.toUpperCase(command);
        }
    }

    private void step(char c, char before) {
        boolean rel = Character.isLowerCase(c);
        float ox = rel ? x : 0, oy = rel ? y : 0;
        switch (Character.toUpperCase(c)) {
            case 'M':
                x = ox + number();
                y = oy + number();
                startX = x;
                startY = y;
                out.moveTo(x, y);
                break;
            case 'L':
                line(ox + number(), oy + number());
                break;
            case 'H':
                line(ox + number(), y);
                break;
            case 'V':
                line(x, oy + number());
                break;
            case 'C':
                cubic(ox + number(), oy + number(), ox + number(), oy + number(), ox + number(), oy + number());
                break;
            case 'S': {
                boolean smooth = before == 'C' || before == 'S';
                cubic(smooth ? 2 * x - lastX : x, smooth ? 2 * y - lastY : y, ox + number(), oy + number(), ox + number(), oy + number());
                break;
            }
            case 'Q':
                quad(ox + number(), oy + number(), ox + number(), oy + number());
                break;
            case 'T': {
                boolean smooth = before == 'Q' || before == 'T';
                quad(smooth ? 2 * x - lastX : x, smooth ? 2 * y - lastY : y, ox + number(), oy + number());
                break;
            }
            case 'A':
                arc(number(), number(), number(), flag(), flag(), ox + number(), oy + number());
                break;
            case 'Z':
                out.close();
                x = startX;
                y = startY;
                break;
            default:
                throw new IllegalArgumentException("no path command: " + c);
        }
    }

    private void line(float nx, float ny) {
        out.lineTo(nx, ny);
        x = nx;
        y = ny;
    }

    private void cubic(float x1, float y1, float x2, float y2, float nx, float ny) {
        out.cubicTo(x1, y1, x2, y2, nx, ny);
        lastX = x2;
        lastY = y2;
        x = nx;
        y = ny;
    }

    private void quad(float x1, float y1, float nx, float ny) {
        out.quadTo(x1, y1, nx, ny);
        lastX = x1;
        lastY = y1;
        x = nx;
        y = ny;
    }

    /** As in the SVG standard's notes on arcs: find the center, then go around it in pieces of up to a quarter. */
    private void arc(double rx, double ry, double turn, boolean large, boolean sweep, float nx, float ny) {
        if (rx == 0 || ry == 0 || x == nx && y == ny) {
            line(nx, ny);
            return;
        }
        rx = Math.abs(rx);
        ry = Math.abs(ry);
        double phi = Math.toRadians(turn), cos = Math.cos(phi), sin = Math.sin(phi);
        double dx = (x - nx) / 2, dy = (y - ny) / 2;
        double px = cos * dx + sin * dy, py = -sin * dx + cos * dy;
        double grow = px * px / (rx * rx) + py * py / (ry * ry);
        if (grow > 1) {
            rx *= Math.sqrt(grow);
            ry *= Math.sqrt(grow);
        }
        double part = (rx * rx * ry * ry - rx * rx * py * py - ry * ry * px * px) / (rx * rx * py * py + ry * ry * px * px);
        double k = (large == sweep ? -1 : 1) * Math.sqrt(Math.max(0, part));
        double qx = k * rx * py / ry, qy = -k * ry * px / rx;
        double cx = cos * qx - sin * qy + (x + nx) / 2, cy = sin * qx + cos * qy + (y + ny) / 2;
        double from = Math.atan2((py - qy) / ry, (px - qx) / rx), to = Math.atan2((-py - qy) / ry, (-px - qx) / rx);
        double all = to - from;
        if (sweep && all < 0) all += 2 * Math.PI;
        if (!sweep && all > 0) all -= 2 * Math.PI;
        int pieces = (int) Math.ceil(Math.abs(all) / (Math.PI / 2) - 1e-9);
        double step = all / pieces, t = 4.0 / 3 * Math.tan(step / 4);
        for (int i = 0; i < pieces; i++) {
            double a = from + i * step, b = a + step;
            double x1 = rx * (Math.cos(a) - t * Math.sin(a)), y1 = ry * (Math.sin(a) + t * Math.cos(a));
            double x2 = rx * (Math.cos(b) + t * Math.sin(b)), y2 = ry * (Math.sin(b) - t * Math.cos(b));
            double ex = rx * Math.cos(b), ey = ry * Math.sin(b);
            boolean last = i == pieces - 1;
            out.cubicTo((float) (cos * x1 - sin * y1 + cx), (float) (sin * x1 + cos * y1 + cy),
                    (float) (cos * x2 - sin * y2 + cx), (float) (sin * x2 + cos * y2 + cy),
                    last ? nx : (float) (cos * ex - sin * ey + cx), last ? ny : (float) (sin * ex + cos * ey + cy));
        }
        x = nx;
        y = ny;
    }

    private boolean skip() {
        while (at < s.length() && (s.charAt(at) == ' ' || s.charAt(at) == ',')) at++;
        return at < s.length();
    }

    private boolean flag() {
        skip();
        return s.charAt(at++) == '1';
    }

    private float number() {
        skip();
        int from = at;
        if (at < s.length() && (s.charAt(at) == '-' || s.charAt(at) == '+')) at++;
        boolean dot = false;
        while (at < s.length() && (Character.isDigit(s.charAt(at)) || s.charAt(at) == '.' && !dot)) {
            if (s.charAt(at) == '.') dot = true;
            at++;
        }
        return Float.parseFloat(s.substring(from, at));
    }
}
