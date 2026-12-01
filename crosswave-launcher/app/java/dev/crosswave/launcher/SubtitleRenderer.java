package dev.crosswave.launcher;

import android.graphics.BlurMaskFilter;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.MaskFilter;
import android.graphics.Paint;
import android.graphics.RectF;
import android.graphics.Typeface;
import android.text.Layout;
import android.text.SpannableStringBuilder;
import android.text.Spanned;
import android.text.StaticLayout;
import android.text.TextPaint;
import android.text.style.MetricAffectingSpan;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/**
 * Draws ASS subtitle lines (Subs.Event) into the picture's area of a canvas, in the script's coordinates
 * scaled to the picture: style fonts, colors, outline, shadow, opaque boxes, wrapping and stacking, plus the
 * override tags fansubs use most (the TAGS below, minus the ones tag() leaves out). Animated transforms (t),
 * karaoke (k), vector clips and drawings aren't drawn; drawings are skipped rather than shown as text.
 */
final class SubtitleRenderer {
    private static final int SHADOW = 0, OUTLINE = 1, FILL = 2;
    /** Longest names first, so \bord isn't read as \b and \fscx isn't read as \fs. */
    private static final String[] TAGS = {
            "xbord", "ybord", "xshad", "yshad", "bord", "shad", "blur", "be",
            "iclip", "clip", "fscx", "fscy", "fsp", "fs", "fn", "fe", "frx", "fry", "frz", "fr",
            "fade", "fad", "fax", "fay", "1c", "2c", "3c", "4c", "1a", "2a", "3a", "4a", "alpha",
            "an", "pos", "pbo", "org", "move", "kf", "ko", "k", "K",
            "b", "i", "u", "s", "c", "a", "p", "q", "r", "t"};
    private static final Map<String, Typeface> FACES = new HashMap<>();
    private static final Map<Typeface, Float> CELL = new HashMap<>();

    private final Map<Subs.Event, Line> lines = new HashMap<>();
    private final List<RectF> bottoms = new ArrayList<>(), tops = new ArrayList<>();
    private final Paint box = new Paint(Paint.ANTI_ALIAS_FLAG);
    private Subs.Script laidFor;
    private int laidW, laidH, laidVideoH;

    void clear() {
        lines.clear();
        laidFor = null;
    }

    /**
     * Draws the lines showing at pos (us) into a w x h picture whose video is videoH pixels tall (for scripts
     * whose borders don't scale with the canvas). Returns true while one of them fades or moves.
     */
    boolean draw(Canvas c, Subs.Script sc, List<Subs.Event> events, long pos, int w, int h, int videoH) {
        if (sc == null || w <= 0 || h <= 0) return false;
        if (sc != laidFor || w != laidW || h != laidH || videoH != laidVideoH) {
            lines.clear();
            laidFor = sc;
            laidW = w;
            laidH = h;
            laidVideoH = videoH;
        }
        lines.keySet().retainAll(events);
        float sx = w / (float) sc.resX, sy = h / (float) sc.resY;
        float bscale = sc.scaledBorder || videoH <= 0 ? sy : h / (float) videoH;
        bottoms.clear();
        tops.clear();
        boolean moving = false;
        for (Subs.Event e : events) {
            Line l = lines.get(e);
            if (l == null) {
                l = layout(sc, e, sx, sy, bscale);
                lines.put(e, l);
            }
            if (l.layout != null) moving |= draw(c, sc, l, pos, sx, sy);
        }
        return moving;
    }

    // ---------- laying out a line ----------

    /** One line's text, laid out once for the current picture size, and its placement. */
    private static final class Line {
        final Subs.Event e;
        StaticLayout layout;
        float left, width, height;
        int align, wrap, borderStyle;
        boolean alignSet, hasPos, hasMove, hasOrg;
        float x1, y1, x2, y2, ox, oy, frz;
        long t1, t2;
        long[] fade;
        RectF clip;
        boolean clipInverse;
        float shadPx, bordPx;
        boolean hasShadow, hasBorder;
        int boxOutline, boxBack;
        // Read by the spans while drawing.
        int pass = FILL;
        float alpha = 1;

        Line(Subs.Event e) {
            this.e = e;
        }
    }

    /** The text attributes override tags change as a line goes along. */
    private static final class Run {
        String font;
        float size, scaleX, scaleY, spacing, bord, shad, blur;
        boolean bold, italic, underline, strike, drawing;
        int primary, outline, back;

        Run(Subs.Style s) {
            reset(s);
        }

        void reset(Subs.Style s) {
            font = s.font;
            size = s.size;
            scaleX = s.scaleX;
            scaleY = s.scaleY;
            spacing = s.spacing;
            bord = s.outlineW;
            shad = s.shadow;
            blur = 0;
            bold = s.bold;
            italic = s.italic;
            underline = s.underline;
            strike = s.strike;
            drawing = false;
            primary = s.primary;
            outline = s.outline;
            back = s.back;
        }

        Run copy() {
            Run r = new Run(new Subs.Style());
            r.font = font;
            r.size = size;
            r.scaleX = scaleX;
            r.scaleY = scaleY;
            r.spacing = spacing;
            r.bord = bord;
            r.shad = shad;
            r.blur = blur;
            r.bold = bold;
            r.italic = italic;
            r.underline = underline;
            r.strike = strike;
            r.drawing = drawing;
            r.primary = primary;
            r.outline = outline;
            r.back = back;
            return r;
        }
    }

    private Line layout(Subs.Script sc, Subs.Event e, float sx, float sy, float bscale) {
        Line l = new Line(e);
        Subs.Style st = e.style;
        l.align = st.align;
        l.wrap = sc.wrap;
        l.frz = st.angle;
        l.borderStyle = st.borderStyle;

        SpannableStringBuilder text = new SpannableStringBuilder();
        List<Run> runs = new ArrayList<>();
        List<int[]> spans = new ArrayList<>();
        Run cur = new Run(st);
        String s = e.text;
        int runStart = 0;
        for (int i = 0; i < s.length(); ) {
            char ch = s.charAt(i);
            if (ch == '{') {
                int close = s.indexOf('}', i);
                if (close > i) {
                    if (text.length() > runStart) {
                        runs.add(cur);
                        spans.add(new int[]{runStart, text.length()});
                    }
                    cur = cur.copy();
                    tags(s.substring(i + 1, close), cur, l, sc);
                    runStart = text.length();
                    i = close + 1;
                    continue;
                }
            }
            if (ch == '\\' && i + 1 < s.length()) {
                char n = s.charAt(i + 1);
                if (n == 'N' || n == 'n' || n == 'h') {
                    if (!cur.drawing) text.append(n == 'N' || (n == 'n' && l.wrap == 2) ? '\n' : n == 'h' ? '\u00A0' : ' ');
                    i += 2;
                    continue;
                }
            }
            if (!cur.drawing) text.append(ch);
            i++;
        }
        if (text.length() > runStart) {
            runs.add(cur);
            spans.add(new int[]{runStart, text.length()});
        }
        if (text.toString().trim().isEmpty()) return l;

        // ASS scripts are drawn on their own canvas and stretched to the picture, as VSFilter does. Plain formats
        // have no canvas of their own, so their letters keep their shape on a 4:3 picture.
        float stretch = sc.ass ? sx / sy : 1f;
        for (int k = 0; k < runs.size(); k++) {
            Run r = runs.get(k);
            RunSpan span = new RunSpan(l, r, sx, sy, stretch, bscale);
            text.setSpan(span, spans.get(k)[0], spans.get(k)[1], Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
            l.shadPx = Math.max(l.shadPx, span.shadPx);
            l.bordPx = Math.max(l.bordPx, span.bordPx);
            l.hasShadow |= span.shadPx > 0 && Color.alpha(r.back) > 0;
            l.hasBorder |= span.bordPx > 0 && Color.alpha(r.outline) > 0;
        }
        l.boxOutline = runs.get(0).outline;
        l.boxBack = runs.get(0).back;

        int h = (l.align - 1) % 3;
        int mL = e.marginL > 0 ? e.marginL : st.marginL, mR = e.marginR > 0 ? e.marginR : st.marginR;
        TextPaint base = new TextPaint(Paint.ANTI_ALIAS_FLAG | Paint.SUBPIXEL_TEXT_FLAG);
        float avail = l.wrap == 2 ? Layout.getDesiredWidth(text, base) + 2 : (sc.resX - mL - mR) * sx;
        int width = (int) Math.ceil(Math.max(avail, 32));
        l.layout = StaticLayout.Builder.obtain(text, 0, text.length(), base, width)
                .setAlignment(h == 0 ? Layout.Alignment.ALIGN_NORMAL : h == 1 ? Layout.Alignment.ALIGN_CENTER : Layout.Alignment.ALIGN_OPPOSITE)
                .setBreakStrategy(l.wrap == 1 ? Layout.BREAK_STRATEGY_SIMPLE : Layout.BREAK_STRATEGY_BALANCED)
                .setHyphenationFrequency(Layout.HYPHENATION_FREQUENCY_NONE)
                .setIncludePad(false)
                .build();
        float left = Float.MAX_VALUE, right = -Float.MAX_VALUE;
        for (int i = 0; i < l.layout.getLineCount(); i++) {
            if (l.layout.getLineEnd(i) - l.layout.getLineStart(i) <= 0 || l.layout.getLineWidth(i) <= 0) continue;
            left = Math.min(left, l.layout.getLineLeft(i));
            right = Math.max(right, l.layout.getLineRight(i));
        }
        if (left > right) left = right = 0;
        l.left = left;
        l.width = right - left;
        l.height = l.layout.getHeight();
        return l;
    }

    /** Applies one override block like "\i1\fs50\pos(1029,289)". */
    private static void tags(String block, Run r, Line l, Subs.Script sc) {
        int n = block.length();
        for (int i = block.indexOf('\\'); i >= 0 && i < n; ) {
            int j = i + 1, depth = 0;
            while (j < n) {
                char ch = block.charAt(j);
                if (ch == '(') depth++;
                else if (ch == ')' && depth > 0) depth--;
                else if (ch == '\\' && depth == 0) break;
                j++;
            }
            tag(block.substring(i + 1, j).trim(), r, l, sc);
            i = j;
        }
    }

    private static void tag(String raw, Run r, Line l, Subs.Script sc) {
        String name = null;
        for (String t : TAGS) {
            if (raw.startsWith(t)) {
                name = t;
                break;
            }
        }
        if (name == null) return;
        String arg = raw.substring(name.length()).trim();
        boolean none = arg.isEmpty();
        Subs.Style st = l.e.style;
        switch (name) {
            case "b": r.bold = none ? st.bold : Subs.bold(arg); break;
            case "i": r.italic = none ? st.italic : Subs.num(arg) != 0; break;
            case "u": r.underline = none ? st.underline : Subs.num(arg) != 0; break;
            case "s": r.strike = none ? st.strike : Subs.num(arg) != 0; break;
            case "bord": case "xbord": case "ybord": r.bord = none ? st.outlineW : Math.max(0, Subs.flt(arg, r.bord)); break;
            case "shad": case "xshad": case "yshad": r.shad = none ? st.shadow : Math.max(0, Subs.flt(arg, r.shad)); break;
            case "blur": case "be": r.blur = none ? 0 : Math.max(0, Subs.flt(arg, 0)); break;
            case "fn": r.font = none ? st.font : arg; break;
            case "fs":
                if (none) r.size = st.size;
                else if (arg.startsWith("+") || arg.startsWith("-")) r.size = Math.max(1, r.size * (1 + Subs.flt(arg, 0) / 10f));
                else r.size = Math.max(1, Subs.flt(arg, r.size));
                break;
            case "fscx": r.scaleX = none ? st.scaleX : Math.max(0, Subs.flt(arg, 100)); break;
            case "fscy": r.scaleY = none ? st.scaleY : Math.max(0, Subs.flt(arg, 100)); break;
            case "fsp": r.spacing = none ? st.spacing : Subs.flt(arg, 0); break;
            case "frz": case "fr": l.frz = none ? st.angle : Subs.flt(arg, 0); break;
            case "c": case "1c": r.primary = none ? st.primary : withRgb(r.primary, Subs.rgb(arg)); break;
            case "3c": r.outline = none ? st.outline : withRgb(r.outline, Subs.rgb(arg)); break;
            case "4c": r.back = none ? st.back : withRgb(r.back, Subs.rgb(arg)); break;
            case "alpha": {
                int a = Subs.alpha(arg);
                r.primary = withAlpha(r.primary, none || a < 0 ? Color.alpha(st.primary) : a);
                r.outline = withAlpha(r.outline, none || a < 0 ? Color.alpha(st.outline) : a);
                r.back = withAlpha(r.back, none || a < 0 ? Color.alpha(st.back) : a);
                break;
            }
            case "1a": r.primary = withAlpha(r.primary, none || Subs.alpha(arg) < 0 ? Color.alpha(st.primary) : Subs.alpha(arg)); break;
            case "3a": r.outline = withAlpha(r.outline, none || Subs.alpha(arg) < 0 ? Color.alpha(st.outline) : Subs.alpha(arg)); break;
            case "4a": r.back = withAlpha(r.back, none || Subs.alpha(arg) < 0 ? Color.alpha(st.back) : Subs.alpha(arg)); break;
            case "an": {
                int v = Subs.num(arg);
                if (!l.alignSet && v >= 1 && v <= 9) {
                    l.align = v;
                    l.alignSet = true;
                }
                break;
            }
            case "a": {
                int v = Subs.num(arg);
                if (!l.alignSet && v > 0) {
                    l.align = Subs.fromLegacy(v);
                    l.alignSet = true;
                }
                break;
            }
            case "pos": {
                float[] p = args(arg);
                if (!l.hasPos && !l.hasMove && p.length >= 2) {
                    l.x1 = p[0];
                    l.y1 = p[1];
                    l.hasPos = true;
                }
                break;
            }
            case "move": {
                float[] p = args(arg);
                if (!l.hasPos && !l.hasMove && p.length >= 4) {
                    l.x1 = p[0];
                    l.y1 = p[1];
                    l.x2 = p[2];
                    l.y2 = p[3];
                    if (p.length >= 6) {
                        l.t1 = (long) p[4];
                        l.t2 = (long) p[5];
                    }
                    l.hasMove = true;
                }
                break;
            }
            case "org": {
                float[] p = args(arg);
                if (!l.hasOrg && p.length >= 2) {
                    l.ox = p[0];
                    l.oy = p[1];
                    l.hasOrg = true;
                }
                break;
            }
            case "fad": {
                float[] p = args(arg);
                if (l.fade == null && p.length == 2) l.fade = new long[]{(long) p[0], (long) p[1]};
                break;
            }
            case "fade": {
                float[] p = args(arg);
                if (l.fade == null && p.length == 7) {
                    l.fade = new long[7];
                    for (int k = 0; k < 7; k++) l.fade[k] = (long) p[k];
                }
                break;
            }
            case "clip": case "iclip": {
                float[] p = args(arg);
                if (l.clip == null && p.length == 4) {
                    l.clip = new RectF(Math.min(p[0], p[2]), Math.min(p[1], p[3]), Math.max(p[0], p[2]), Math.max(p[1], p[3]));
                    l.clipInverse = name.equals("iclip");
                }
                break;
            }
            case "p": r.drawing = Subs.num(arg) > 0; break;
            case "q": {
                int v = Subs.num(arg);
                if (!none && v >= 0 && v <= 3) l.wrap = v;
                break;
            }
            case "r": r.reset(none ? st : sc.style(arg)); break;
            default: break; // \t \k \fe \fax \fay \frx \fry \pbo \2c \2a: not drawn
        }
    }

    /** "(x, y, ...)" to numbers; empty when any part isn't one, as with vector clips. */
    private static float[] args(String arg) {
        String a = arg.trim();
        if (!a.startsWith("(")) return new float[0];
        int close = a.lastIndexOf(')');
        String[] parts = a.substring(1, close > 0 ? close : a.length()).split(",");
        float[] out = new float[parts.length];
        for (int k = 0; k < parts.length; k++) {
            float v = Subs.flt(parts[k], Float.NaN);
            if (Float.isNaN(v)) return new float[0];
            out[k] = v;
        }
        return out;
    }

    // ---------- drawing ----------

    private boolean draw(Canvas c, Subs.Script sc, Line l, long pos, float sx, float sy) {
        Subs.Event e = l.e;
        long t = (pos - e.start) / 1000, dur = (e.end - e.start) / 1000;
        boolean moving = false;
        float a = 1;
        if (l.fade != null && l.fade.length == 2) {
            long in = l.fade[0], out = l.fade[1];
            if (in > 0 && t < in) {
                a = t / (float) in;
                moving = true;
            } else if (out > 0 && t > dur - out) {
                a = (dur - t) / (float) out;
                moving = true;
            }
        } else if (l.fade != null) {
            long[] f = l.fade;
            float a1 = f[0], a2 = f[1], a3 = f[2], v;
            if (t < f[3]) v = a1;
            else if (t < f[4]) {
                v = a1 + (a2 - a1) * (t - f[3]) / Math.max(1f, f[4] - f[3]);
                moving = true;
            } else if (t < f[5]) v = a2;
            else if (t < f[6]) {
                v = a2 + (a3 - a2) * (t - f[5]) / Math.max(1f, f[6] - f[5]);
                moving = true;
            } else v = a3;
            a = 1 - v / 255f;
        }
        a = Math.max(0, Math.min(1, a));
        if (a <= 0.004f) return moving;
        l.alpha = a;

        int hA = (l.align - 1) % 3, vA = (l.align - 1) / 3;
        Subs.Style st = e.style;
        int mL = e.marginL > 0 ? e.marginL : st.marginL, mR = e.marginR > 0 ? e.marginR : st.marginR;
        int mV = e.marginV > 0 ? e.marginV : st.marginV;
        float ax, ay;
        if (l.hasMove) {
            long t1 = l.t1, t2 = l.t2;
            if (t1 == 0 && t2 == 0) t2 = dur;
            float k = t <= t1 ? 0 : t >= t2 ? 1 : (t - t1) / (float) Math.max(1, t2 - t1);
            moving |= t > t1 && t < t2;
            ax = (l.x1 + (l.x2 - l.x1) * k) * sx;
            ay = (l.y1 + (l.y2 - l.y1) * k) * sy;
        } else if (l.hasPos) {
            ax = l.x1 * sx;
            ay = l.y1 * sy;
        } else {
            ax = hA == 0 ? mL * sx : hA == 1 ? (mL + sc.resX - mR) / 2f * sx : (sc.resX - mR) * sx;
            ay = vA == 0 ? (sc.resY - mV) * sy : vA == 1 ? sc.resY / 2f * sy : mV * sy;
        }
        float bx = ax - (hA == 0 ? 0 : hA == 1 ? l.width / 2 : l.width);
        float by = ay - (vA == 0 ? l.height : vA == 1 ? l.height / 2 : 0);
        if (!l.hasPos && !l.hasMove && vA != 1) {
            // Keep clear of the lines already placed on that edge: bottom lines stack upwards, top lines downwards.
            RectF r = new RectF(bx, by, bx + l.width, by + l.height);
            List<RectF> taken = vA == 0 ? bottoms : tops;
            for (int guard = 0; guard < 16; guard++) {
                RectF hit = null;
                for (RectF o : taken) {
                    if (RectF.intersects(o, r)) {
                        hit = o;
                        break;
                    }
                }
                if (hit == null) break;
                r.offset(0, vA == 0 ? hit.top - r.bottom : hit.bottom - r.top);
            }
            ay += r.top - by;
            by = r.top;
            taken.add(r);
        }

        c.save();
        if (l.clip != null) {
            RectF cr = new RectF(l.clip.left * sx, l.clip.top * sy, l.clip.right * sx, l.clip.bottom * sy);
            if (l.clipInverse) c.clipOutRect(cr);
            else c.clipRect(cr);
        }
        if (l.frz != 0) c.rotate(-l.frz, l.hasOrg ? l.ox * sx : ax, l.hasOrg ? l.oy * sy : ay);
        c.translate(bx - l.left, by);
        if (l.borderStyle == 3) {
            boxes(c, l);
        } else {
            if (l.hasShadow) {
                c.save();
                c.translate(l.shadPx, l.shadPx);
                l.pass = SHADOW;
                l.layout.draw(c);
                c.restore();
            }
            if (l.hasBorder) {
                l.pass = OUTLINE;
                l.layout.draw(c);
            }
        }
        l.pass = FILL;
        l.layout.draw(c);
        c.restore();
        return moving;
    }

    /** BorderStyle 3: an opaque box behind each row in the outline color, and its shadow in the back color. */
    private void boxes(Canvas c, Line l) {
        StaticLayout lay = l.layout;
        float pad = l.bordPx;
        for (int i = 0; i < lay.getLineCount(); i++) {
            float left = lay.getLineLeft(i), right = lay.getLineRight(i);
            if (right - left < 1) continue;
            float top = lay.getLineTop(i), bottom = lay.getLineBottom(i);
            if (l.shadPx > 0) {
                box.setColor(scaleAlpha(l.boxBack, l.alpha));
                c.drawRect(left - pad + l.shadPx, top - pad + l.shadPx, right + pad + l.shadPx, bottom + pad + l.shadPx, box);
            }
            box.setColor(scaleAlpha(l.boxOutline, l.alpha));
            c.drawRect(left - pad, top - pad, right + pad, bottom + pad, box);
        }
    }

    /**
     * One run's font and colors. The same layout is drawn three times (shadow, outline, fill); the span picks
     * the paint for the pass its line is on.
     */
    private static final class RunSpan extends MetricAffectingSpan {
        private final Line line;
        private final Run r;
        private final Typeface face;
        private final float size, scaleX, spacing;
        final float bordPx, shadPx;
        private final MaskFilter blur;

        RunSpan(Line line, Run r, float sx, float sy, float stretch, float bscale) {
            this.line = line;
            this.r = r;
            face = typeface(r.font, r.bold, r.italic);
            // An ASS font size is the height of a whole line (ascent + descent), as Windows measures it.
            float cell = r.size * sy * (r.scaleY / 100f);
            size = Math.max(1f, cell / cellRatio(face));
            scaleX = r.scaleY > 0 ? (r.scaleX / r.scaleY) * stretch : 1;
            spacing = r.spacing * sx / size;
            bordPx = r.bord * bscale;
            shadPx = r.shad * bscale;
            blur = r.blur > 0 ? new BlurMaskFilter(Math.max(0.5f, r.blur * bscale), BlurMaskFilter.Blur.NORMAL) : null;
        }

        @Override
        public void updateMeasureState(TextPaint p) {
            metrics(p);
        }

        @Override
        public void updateDrawState(TextPaint p) {
            metrics(p);
            p.setUnderlineText(r.underline);
            p.setStrikeThruText(r.strike);
            p.setStrokeJoin(Paint.Join.ROUND);
            p.setStrokeCap(Paint.Cap.ROUND);
            int color;
            switch (line.pass) {
                case SHADOW:
                    color = shadPx > 0 ? r.back : 0;
                    p.setStyle(bordPx > 0 ? Paint.Style.FILL_AND_STROKE : Paint.Style.FILL);
                    p.setStrokeWidth(bordPx * 2);
                    p.setMaskFilter(blur);
                    break;
                case OUTLINE:
                    color = bordPx > 0 ? r.outline : 0;
                    p.setStyle(Paint.Style.FILL_AND_STROKE);
                    p.setStrokeWidth(bordPx * 2);
                    p.setMaskFilter(blur);
                    break;
                default:
                    color = r.primary;
                    p.setStyle(Paint.Style.FILL);
                    p.setStrokeWidth(0);
                    // With no outline, the blur softens the letters themselves.
                    p.setMaskFilter(bordPx > 0 ? null : blur);
                    break;
            }
            p.setColor(scaleAlpha(color, line.alpha));
        }

        private void metrics(TextPaint p) {
            p.setTypeface(face);
            p.setTextSize(size);
            p.setTextScaleX(scaleX);
            p.setLetterSpacing(spacing);
        }
    }

    /** A style's font: Android maps names like Arial and Times New Roman to its own families; unknown names get the default. */
    private static synchronized Typeface typeface(String font, boolean bold, boolean italic) {
        String name = font == null || font.trim().isEmpty() ? "sans-serif" : font.trim().toLowerCase(Locale.ROOT);
        String key = name + (bold ? "|b" : "|") + (italic ? "i" : "");
        Typeface t = FACES.get(key);
        if (t == null) {
            // The system's aliases (arial, times new roman, courier new...) are lowercase.
            Typeface family = Typeface.create(name, Typeface.NORMAL);
            t = Typeface.create(family, bold ? 700 : 400, italic);
            FACES.put(key, t);
        }
        return t;
    }

    /** Line height (ascent + descent) per unit of text size, to turn ASS sizes into Android ones. */
    private static synchronized float cellRatio(Typeface t) {
        Float r = CELL.get(t);
        if (r == null) {
            Paint p = new Paint();
            p.setTypeface(t);
            p.setTextSize(100);
            Paint.FontMetrics fm = p.getFontMetrics();
            r = Math.max(0.8f, Math.min(1.6f, (fm.descent - fm.ascent) / 100f));
            CELL.put(t, r);
        }
        return r;
    }

    private static int withRgb(int argb, int rgb) {
        return rgb < 0 ? argb : (argb & 0xFF000000) | rgb;
    }

    private static int withAlpha(int argb, int a) {
        return (Math.max(0, Math.min(255, a)) << 24) | (argb & 0xFFFFFF);
    }

    private static int scaleAlpha(int argb, float f) {
        return (Math.round(Color.alpha(argb) * f) << 24) | (argb & 0xFFFFFF);
    }
}
