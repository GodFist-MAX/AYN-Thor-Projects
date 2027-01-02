package dev.thorfiles.view;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/** Turns Markdown into a web page, which {@link Html} then reads: what GitHub shows, apart from pictures and scripts from outside. */
final class MarkdownPage {
    private static final Pattern FENCE = Pattern.compile("^( {0,3})(`{3,}|~{3,})\\s*([^`]*)$"), HEADING = Pattern.compile("^ {0,3}(#{1,6})(?:[ \\t]+(.*?))?(?:[ \\t]+#+)?[ \\t]*$"),
            ITEM = Pattern.compile("^( {0,3})([-+*]|\\d{1,9}[.)])([ \\t]+.*|)$"), QUOTE = Pattern.compile("^ {0,3}> ?(.*)$"),
            SETEXT = Pattern.compile("^ {0,3}(=+|-+)[ \\t]*$"), COLUMN = Pattern.compile("^:?-+:?$"), DEFINITION = Pattern.compile("^[ \\t]*(?:<([^>]*)>|(\\S+))(?:[ \\t]+(?:\"[^\"]*\"|'[^']*'|\\([^)]*\\)))?[ \\t]*$"),
            NOTE = Pattern.compile("^ {0,3}\\[\\^([^\\]]+)\\]:[ \\t]*(.*)$"),
            ADDRESS = Pattern.compile("^<([a-zA-Z][a-zA-Z0-9+.-]{1,31}:[^\\s<>]*|[\\w.!#$%&'*+/=?^`{|}~-]+@[\\w-]+(?:\\.[\\w-]+)+)>"), BARE = Pattern.compile("^(?:https?://|www\\.)[^\\s<]+");
    private static final Set<String> HTML_BLOCKS = new HashSet<>(Arrays.asList(("address article aside base basefont blockquote body caption center col colgroup dd details dialog dir div dl dt fieldset figcaption figure footer form "
            + "frame frameset h1 h2 h3 h4 h5 h6 head header hr html iframe legend li link main menu menuitem nav noframes ol optgroup option p param pre script section style summary table tbody td template textarea tfoot th thead title tr track ul").split(" ")));
    private static final int MOST_DEEP = 60;

    private final Map<String, String> definitions = new HashMap<>();
    private final Map<String, List<String>> notes = new LinkedHashMap<>();
    private final List<String> used = new ArrayList<>();
    private final Map<String, Integer> names = new HashMap<>();

    private MarkdownPage() {
    }

    static String of(String text) {
        return new MarkdownPage().page(text);
    }

    private String page(String text) {
        List<String> lines = new ArrayList<>(Arrays.asList(text.replace("\uFEFF", "").split("\r\n|\r|\n", -1)));
        StringBuilder out = new StringBuilder(text.length() * 5 / 4);
        if (lines.get(0).trim().equals("---")) {
            for (int i = 1; i < lines.size() && i < 300; i++) {
                String l = lines.get(i).trim();
                if (!l.equals("---") && !l.equals("...")) continue;
                out.append("<pre><code class=\"language-yaml\">").append(escape(String.join("\n", lines.subList(1, i)))).append("</code></pre>\n");
                lines = lines.subList(i + 1, lines.size());
                break;
            }
        }
        lines = definitions(lines);
        blocks(lines, out, 0);
        if (!used.isEmpty()) {
            out.append("<hr><ol>");
            for (int i = 0; i < used.size(); i++) {
                out.append("<li id=\"fn-").append(escape(used.get(i))).append("\">");
                List<String> note = notes.get(used.get(i));
                blocks(note, out, 1);
                out.append("</li>");
            }
            out.append("</ol>");
        }
        return out.toString();
    }

    /** Takes out what only says where links lead, and the notes. */
    private List<String> definitions(List<String> lines) {
        List<String> out = new ArrayList<>(lines.size());
        String fence = null;
        for (int i = 0; i < lines.size(); i++) {
            String l = lines.get(i);
            Matcher f = FENCE.matcher(l);
            if (f.matches()) {
                String mark = f.group(2);
                if (fence == null) fence = mark;
                else if (mark.charAt(0) == fence.charAt(0) && mark.length() >= fence.length() && f.group(3).isEmpty()) fence = null;
            }
            if (fence == null && l.indexOf("]:") > 0) {
                Matcher n = NOTE.matcher(l);
                if (n.matches()) {
                    List<String> note = new ArrayList<>();
                    note.add(n.group(2));
                    while (i + 1 < lines.size() && (lines.get(i + 1).startsWith("    ") || lines.get(i + 1).startsWith("\t") || lines.get(i + 1).trim().isEmpty() && i + 2 < lines.size() && lines.get(i + 2).startsWith("    "))) {
                        note.add(strip(lines.get(++i), 4));
                    }
                    notes.putIfAbsent(key(n.group(1)), note);
                    continue;
                }
                int from = l.indexOf('['), to = indent(l) < 4 && from == l.length() - l.stripLeading().length() ? end(l, from + 1) : -1;
                Matcher d = to > from + 1 && l.startsWith("]:", to) ? DEFINITION.matcher(l).region(to + 2, l.length()) : null;
                if (d != null && d.matches()) {
                    definitions.putIfAbsent(key(l.substring(from + 1, to)), d.group(1) != null ? d.group(1) : d.group(2));
                    continue;
                }
            }
            out.add(l);
        }
        return out;
    }

    private static String key(String s) {
        return s.trim().replaceAll("\\s+", " ").toLowerCase(Locale.ROOT);
    }

    static String escape(String s) {
        StringBuilder b = null;
        for (int i = 0; i < s.length(); i++) {
            char c = s.charAt(i);
            String e = c == '&' ? "&amp;" : c == '<' ? "&lt;" : c == '>' ? "&gt;" : c == '"' ? "&quot;" : null;
            if (e != null && b == null) b = new StringBuilder(s.length() + 16).append(s, 0, i);
            if (b != null) {
                if (e != null) b.append(e);
                else b.append(c);
            }
        }
        return b == null ? s : b.toString();
    }

    private static int indent(String l) {
        int n = 0;
        for (int i = 0; i < l.length(); i++) {
            char c = l.charAt(i);
            if (c == ' ') n++;
            else if (c == '\t') n += 4 - n % 4;
            else return n;
        }
        return 1000;
    }

    /** Without the first columns, as far as they are empty. */
    private static String strip(String l, int columns) {
        int n = 0, i = 0;
        while (i < l.length() && n < columns) {
            char c = l.charAt(i);
            if (c == ' ') {
                n++;
            } else if (c == '\t') {
                int w = 4 - n % 4;
                if (n + w > columns) return " ".repeat(n + w - columns) + l.substring(i + 1);
                n += w;
            } else {
                break;
            }
            i++;
        }
        return l.substring(i);
    }

    // ---------- blocks ----------

    private void blocks(List<String> lines, StringBuilder out, int depth) {
        List<String> para = new ArrayList<>();
        for (int i = 0; i < lines.size(); i++) {
            String l = lines.get(i);
            int in = indent(l);
            if (in == 1000) {
                paragraph(para, out);
                continue;
            }
            if (in >= 4) {
                if (!para.isEmpty()) {
                    para.add(l.trim());
                    continue;
                }
                StringBuilder code = new StringBuilder();
                int last = i;
                for (int k = i; k < lines.size() && indent(lines.get(k)) >= 4; k++) if (!lines.get(k).trim().isEmpty()) last = k;
                for (int k = i; k <= last; k++) code.append(strip(lines.get(k), 4)).append('\n');
                out.append("<pre><code>").append(escape(code.toString())).append("</code></pre>\n");
                i = last;
                continue;
            }
            char first = l.charAt(l.length() - l.stripLeading().length());
            Matcher m;
            if ((first == '`' || first == '~') && (m = FENCE.matcher(l)).matches()) {
                paragraph(para, out);
                i = fence(lines, i, m, out);
                continue;
            }
            if (first == '#' && (m = HEADING.matcher(l)).matches()) {
                paragraph(para, out);
                heading(m.group(1).length(), m.group(2) == null ? "" : m.group(2), out);
                continue;
            }
            if ((first == '=' || first == '-') && !para.isEmpty() && (m = SETEXT.matcher(l)).matches()) {
                String t = String.join("\n", para);
                para.clear();
                heading(m.group(1).charAt(0) == '=' ? 1 : 2, t, out);
                continue;
            }
            if ((first == '-' || first == '*' || first == '_') && rule(l)) {
                paragraph(para, out);
                out.append("<hr>\n");
                continue;
            }
            if (first == '>' && depth < MOST_DEEP && QUOTE.matcher(l).matches()) {
                paragraph(para, out);
                i = quote(lines, i, out, depth);
                continue;
            }
            if ((first == '-' || first == '+' || first == '*' || first >= '0' && first <= '9') && depth < MOST_DEEP && (m = ITEM.matcher(l)).matches()) {
                boolean breaks = para.isEmpty() || !m.group(3).trim().isEmpty() && (first > '9' || first < '0' || m.group(2).startsWith("1") && m.group(2).length() == 2);
                if (breaks) {
                    paragraph(para, out);
                    i = list(lines, i, m, out, depth);
                    continue;
                }
            }
            if (first == '<' && htmlStarts(l.trim(), para.isEmpty())) {
                paragraph(para, out);
                i = html(lines, i, out);
                continue;
            }
            if (para.isEmpty() && l.indexOf('|') >= 0 && i + 1 < lines.size() && lines.get(i + 1).indexOf('-') >= 0 && columns(lines.get(i + 1)) && cells(l).size() == cells(lines.get(i + 1)).size()) {
                i = table(lines, i, out);
                continue;
            }
            para.add(l.stripLeading());
        }
        paragraph(para, out);
    }

    private static boolean rule(String l) {
        String t = l.trim();
        if (t.length() < 3 || indent(l) >= 4) return false;
        char c = t.charAt(0);
        int n = 0;
        for (int i = 0; i < t.length(); i++) {
            if (t.charAt(i) == c) n++;
            else if (t.charAt(i) != ' ' && t.charAt(i) != '\t') return false;
        }
        return n > 2 && (c == '-' || c == '*' || c == '_');
    }

    private static boolean columns(String l) {
        if (indent(l) >= 4) return false;
        for (String c : cells(l)) if (!COLUMN.matcher(c).matches()) return false;
        return true;
    }

    /** Where a tag ends that starts here; -1 if it isn't one. */
    private static int tag(String s, int i) {
        int n = s.length(), p = i + 1;
        if (p < n && s.charAt(p) == '/') p++;
        int from = p;
        while (p < n && (Character.isLetterOrDigit(s.charAt(p)) || s.charAt(p) == '-')) p++;
        if (p == from || !Character.isLetter(s.charAt(from))) return -1;
        while (p < n) {
            char c = s.charAt(p);
            if (c == '>') return p + 1;
            if (c == '<') return -1;
            if (c == '/' && p + 1 < n && s.charAt(p + 1) == '>') return p + 2;
            if (c != ' ' && c != '\n' && c != '\t') return -1;
            while (p < n && s.charAt(p) <= ' ') p++;
            from = p;
            while (p < n && (Character.isLetterOrDigit(s.charAt(p)) || "_:@.-".indexOf(s.charAt(p)) >= 0)) p++;
            if (p == from) continue;
            int q = p;
            while (q < n && s.charAt(q) <= ' ') q++;
            if (q >= n || s.charAt(q) != '=') continue;
            p = q + 1;
            while (p < n && s.charAt(p) <= ' ') p++;
            if (p >= n) return -1;
            char quote = s.charAt(p);
            if (quote == '"' || quote == '\'') {
                p = s.indexOf(quote, p + 1) + 1;
                if (p == 0) return -1;
            } else {
                from = p;
                while (p < n && s.charAt(p) > ' ' && "\"'=<>`".indexOf(s.charAt(p)) < 0) p++;
                if (p == from) return -1;
            }
        }
        return -1;
    }

    private void paragraph(List<String> para, StringBuilder out) {
        if (para.isEmpty()) return;
        out.append("<p>");
        inline(String.join("\n", para).stripTrailing(), out);
        out.append("</p>\n");
        para.clear();
    }

    private void heading(int level, String text, StringBuilder out) {
        StringBuilder in = new StringBuilder();
        inline(text.trim(), in);
        String name = in.toString().replaceAll("<[^>]*>", "").replaceAll("&[a-z]+;", "").toLowerCase(Locale.ROOT).replaceAll("[^\\p{L}\\p{N}\\p{M}_ -]", "").trim().replace(' ', '-');
        int n = names.merge(name, 1, Integer::sum);
        if (n > 1) name += "-" + (n - 1);
        out.append("<h").append(level).append(" id=\"").append(name).append("\">").append(in).append("</h").append(level).append(">\n");
    }

    private static int fence(List<String> lines, int i, Matcher m, StringBuilder out) {
        int in = m.group(1).length();
        String mark = m.group(2), info = m.group(3).trim();
        int space = 0;
        while (space < info.length() && !Character.isWhitespace(info.charAt(space)) && info.charAt(space) != '{' && info.charAt(space) != ',') space++;
        String language = info.substring(0, space);
        out.append("<pre><code");
        if (!language.isEmpty()) out.append(" class=\"language-").append(escape(language)).append('"');
        out.append('>');
        int k = i + 1;
        for (; k < lines.size(); k++) {
            String l = lines.get(k), t = l.trim();
            if (indent(l) < 4 && t.length() >= mark.length() && t.charAt(0) == mark.charAt(0) && t.chars().allMatch(c -> c == mark.charAt(0))) break;
            out.append(escape(strip(l, in))).append('\n');
        }
        out.append("</code></pre>\n");
        return k;
    }

    private int quote(List<String> lines, int i, StringBuilder out, int depth) {
        List<String> in = new ArrayList<>();
        int k = i;
        for (; k < lines.size(); k++) {
            Matcher m = QUOTE.matcher(lines.get(k));
            if (m.matches()) {
                in.add(m.group(1));
                continue;
            }
            // A paragraph in a quote may go on without the mark.
            String l = lines.get(k), last = in.get(in.size() - 1);
            if (l.trim().isEmpty() || last.trim().isEmpty() || starts(l) || indent(last) >= 4 || FENCE.matcher(last).matches()) break;
            in.add(l);
        }
        out.append("<blockquote>");
        Matcher alert = Pattern.compile("^\\s*\\[!(NOTE|TIP|IMPORTANT|WARNING|CAUTION)\\]\\s*$", Pattern.CASE_INSENSITIVE).matcher(in.get(0));
        if (alert.matches()) {
            String w = alert.group(1).toLowerCase(Locale.ROOT);
            out.append("<p><b>").append(Character.toUpperCase(w.charAt(0))).append(w.substring(1)).append("</b></p>");
            in.remove(0);
        }
        blocks(in, out, depth + 1);
        out.append("</blockquote>\n");
        return k - 1;
    }

    /** Whether a line starts a block of its own. */
    private static boolean starts(String l) {
        return HEADING.matcher(l).matches() || rule(l) || QUOTE.matcher(l).matches() || ITEM.matcher(l).matches() || FENCE.matcher(l).matches();
    }

    private int list(List<String> lines, int i, Matcher m, StringBuilder out, int depth) {
        String mark = m.group(2);
        char kind = mark.charAt(mark.length() - 1);
        boolean numbers = mark.length() > 1;
        List<List<String>> items = new ArrayList<>();
        boolean loose = false;
        int k = i;
        while (k < lines.size()) {
            Matcher x = ITEM.matcher(lines.get(k));
            if (!x.matches() || x.group(2).charAt(x.group(2).length() - 1) != kind || rule(lines.get(k))) break;
            int lead = x.group(1).length() + x.group(2).length();
            String rest = x.group(3);
            int space = rest.trim().isEmpty() ? 1 : indent(rest.replace("\t", "    "));
            if (space > 4) space = 1;
            int in = lead + space;
            List<String> item = new ArrayList<>();
            item.add(strip(rest.replace("\t", "    "), space));
            k++;
            boolean blank = false;
            String fence = null;
            for (; k < lines.size(); k++) {
                String l = lines.get(k);
                if (l.trim().isEmpty()) {
                    blank = true;
                    item.add("");
                    continue;
                }
                if (indent(l) >= in) {
                    String s = strip(l, in);
                    if (blank && fence == null) loose |= !ITEM.matcher(s).matches() || item.size() > 1 && indent(s) == 0 && item.get(item.size() - 1).isEmpty() && !hasItem(item);
                    Matcher f = FENCE.matcher(s);
                    if (f.matches()) fence = fence == null ? f.group(2) : null;
                    item.add(s);
                    blank = false;
                    continue;
                }
                if (blank || starts(l)) break;
                item.add(l.trim());
            }
            Matcher next = blank && k < lines.size() && !rule(lines.get(k)) ? ITEM.matcher(lines.get(k)) : null;
            if (next != null && next.matches() && next.group(2).charAt(next.group(2).length() - 1) == kind) loose = true;
            while (item.size() > 1 && item.get(item.size() - 1).isEmpty()) item.remove(item.size() - 1);
            items.add(item);
            if (k < lines.size() && indent(lines.get(k)) >= 4) break;
        }
        out.append(numbers ? "<ol start=\"" + mark.substring(0, mark.length() - 1) + "\">" : "<ul>");
        for (List<String> item : items) {
            out.append("<li>");
            String first = item.get(0);
            if (first.startsWith("[ ] ") || first.startsWith("[x] ") || first.startsWith("[X] ")) {
                item.set(0, (first.charAt(1) == ' ' ? "\u2610 " : "\u2611 ") + first.substring(4));
            }
            StringBuilder in = new StringBuilder();
            blocks(item, in, depth + 1);
            String s = in.toString();
            if (!loose && s.startsWith("<p>")) {
                // Without empty lines between the items, their text is no paragraph of its own.
                int e = s.indexOf("</p>");
                s = s.substring(3, e) + s.substring(e + 4);
            }
            out.append(s).append("</li>\n");
        }
        out.append(numbers ? "</ol>\n" : "</ul>\n");
        return k - 1;
    }

    private static boolean hasItem(List<String> item) {
        for (String s : item) if (ITEM.matcher(s).matches()) return true;
        return false;
    }

    private static boolean htmlStarts(String l, boolean alone) {
        if (l.startsWith("<!--") || l.startsWith("<?") || l.startsWith("<!")) return true;
        int n = l.startsWith("</") ? 2 : 1, e = n;
        while (e < l.length() && (Character.isLetterOrDigit(l.charAt(e)) || l.charAt(e) == '-')) e++;
        if (e == n) return false;
        String name = l.substring(n, e).toLowerCase(Locale.ROOT);
        if (HTML_BLOCKS.contains(name)) return e == l.length() || " \t/>".indexOf(l.charAt(e)) >= 0;
        if (!alone) return false;
        return tag(l, 0) == l.length();
    }

    private static int html(List<String> lines, int i, StringBuilder out) {
        String l = lines.get(i).trim().toLowerCase(Locale.ROOT), end = null;
        if (l.startsWith("<!--")) end = "-->";
        for (String n : new String[]{"pre", "script", "style", "textarea"}) if (l.startsWith("<" + n)) end = "</" + n + ">";
        int k = i;
        for (; k < lines.size(); k++) {
            String s = lines.get(k);
            if (end == null && s.trim().isEmpty()) break;
            out.append(s).append('\n');
            if (end != null && s.toLowerCase(Locale.ROOT).contains(end)) return k;
        }
        return k;
    }

    private static List<String> cells(String l) {
        List<String> out = new ArrayList<>();
        String t = l.trim();
        if (t.startsWith("|")) t = t.substring(1);
        StringBuilder b = new StringBuilder();
        boolean code = false;
        for (int i = 0; i < t.length(); i++) {
            char c = t.charAt(i);
            if (c == '\\' && i + 1 < t.length() && t.charAt(i + 1) == '|') {
                b.append('|');
                i++;
            } else if (c == '|' && !code) {
                out.add(b.toString().trim());
                b.setLength(0);
            } else {
                if (c == '`') code = !code && t.indexOf('`', i + 1) > 0;
                b.append(c);
            }
        }
        if (!b.toString().trim().isEmpty() || !t.endsWith("|")) out.add(b.toString().trim());
        return out;
    }

    private int table(List<String> lines, int i, StringBuilder out) {
        List<String> head = cells(lines.get(i)), line = cells(lines.get(i + 1));
        String[] align = new String[line.size()];
        for (int k = 0; k < align.length; k++) {
            String c = line.get(k);
            align[k] = c.startsWith(":") && c.endsWith(":") && c.length() > 1 ? " align=\"center\"" : c.endsWith(":") ? " align=\"right\"" : "";
        }
        out.append("<table>");
        row(head, align, "th", out);
        int k = i + 2;
        for (; k < lines.size(); k++) {
            String l = lines.get(k);
            if (l.trim().isEmpty() || starts(l) && l.indexOf('|') < 0) break;
            row(cells(l), align, "td", out);
        }
        out.append("</table>\n");
        return k - 1;
    }

    private void row(List<String> cells, String[] align, String tag, StringBuilder out) {
        out.append("<tr>");
        for (int k = 0; k < align.length; k++) {
            out.append('<').append(tag).append(align[k]).append('>');
            if (k < cells.size()) inline(cells.get(k), out);
            out.append("</").append(tag).append('>');
        }
        out.append("</tr>\n");
    }

    // ---------- inside of a paragraph ----------

    /** A piece of the line: finished text, or a run of * or _ or ~ that may become a tag. */
    private static final class Piece {
        final StringBuilder text = new StringBuilder();
        char mark;
        int n, was;
        boolean opens, closes;
        final StringBuilder before = new StringBuilder(), after = new StringBuilder();
    }

    private void inline(String s, StringBuilder out) {
        inline(s, out, 0);
    }

    private void inline(String s, StringBuilder out, int depth) {
        List<Piece> pieces = new ArrayList<>();
        Piece text = new Piece();
        pieces.add(text);
        int n = s.length(), noEnd = 0, noTag = 0;
        for (int i = 0; i < n; ) {
            char c = s.charAt(i);
            if (c == '\\' && i + 1 < n) {
                char e = s.charAt(i + 1);
                if (e == '\n') {
                    text.text.append("<br>");
                    i += 2;
                    continue;
                }
                if (e < 128 && !Character.isLetterOrDigit(e) && e > ' ') {
                    text.text.append(escape(String.valueOf(e)));
                    i += 2;
                    continue;
                }
            }
            if (c == '`') {
                int w = run(s, i), e = i + w;
                while (e < n && noEnd < 200) {
                    int q = s.indexOf('`', e);
                    if (q < 0) {
                        e = n;
                        noEnd++;
                        break;
                    }
                    int k = run(s, q);
                    if (k == w) {
                        e = q;
                        break;
                    }
                    e = q + k;
                }
                if (e < n && noEnd < 200) {
                    String code = s.substring(i + w, e).replace('\n', ' ');
                    if (code.length() > 2 && code.startsWith(" ") && code.endsWith(" ") && !code.trim().isEmpty()) code = code.substring(1, code.length() - 1);
                    text.text.append("<code>").append(escape(code)).append("</code>");
                    i = e + w;
                } else {
                    text.text.append(s, i, i + w);
                    i += w;
                }
                continue;
            }
            if (c == '<') {
                Matcher m = ADDRESS.matcher(s).region(i, Math.min(n, i + 2000));
                if (m.find()) {
                    String a = m.group(1);
                    boolean mail = a.indexOf(':') < 0;
                    text.text.append("<a href=\"").append(mail ? "mailto:" : "").append(escape(a)).append("\">").append(escape(a)).append("</a>");
                    i = m.end();
                    continue;
                }
                int end = noTag < 200 ? tag(s, i) : -1;
                if (end > 0) {
                    text.text.append(s, i, end);
                    i = end;
                    continue;
                }
                noTag++;
                if (s.startsWith("<!--", i)) {
                    int e = s.indexOf("-->", i + 4);
                    i = e < 0 ? n : e + 3;
                    continue;
                }
            }
            if ((c == '[' || c == '!' && i + 1 < n && s.charAt(i + 1) == '[') && depth < 20) {
                int e = link(s, i, text.text, depth);
                if (e > 0) {
                    i = e;
                    continue;
                }
            }
            if (c == '*' || c == '_' || c == '~') {
                int w = i;
                while (w < n && s.charAt(w) == c) w++;
                w -= i;
                char left = i == 0 ? ' ' : s.charAt(i - 1), right = i + w < n ? s.charAt(i + w) : ' ';
                boolean spaceLeft = space(left), spaceRight = space(right), markLeft = mark(left), markRight = mark(right);
                boolean l = !spaceRight && (!markRight || spaceLeft || markLeft), r = !spaceLeft && (!markLeft || spaceRight || markRight);
                Piece p = new Piece();
                p.mark = c;
                p.n = p.was = w;
                p.opens = c == '_' ? l && (!r || markLeft) : l;
                p.closes = c == '_' ? r && (!l || markRight) : r;
                if (c == '~' && w > 2) p.opens = p.closes = false;
                pieces.add(p);
                pieces.add(text = new Piece());
                i += w;
                continue;
            }
            if (c == '\n') {
                int k = text.text.length();
                boolean hard = k > 1 && text.text.charAt(k - 1) == ' ' && text.text.charAt(k - 2) == ' ';
                while (k > 0 && text.text.charAt(k - 1) == ' ') k--;
                text.text.setLength(k);
                text.text.append(hard ? "<br>" : "\n");
                i++;
                while (i < n && s.charAt(i) == ' ') i++;
                continue;
            }
            if ((c == 'h' || c == 'w') && depth == 0 && (i == 0 || " \n*_~(".indexOf(s.charAt(i - 1)) >= 0)) {
                Matcher m = BARE.matcher(s).region(i, n);
                if (m.find()) {
                    String a = m.group();
                    while (!a.isEmpty() && ("?!.,:*_~'\"".indexOf(a.charAt(a.length() - 1)) >= 0 || a.endsWith(")") && a.indexOf('(') < 0)) a = a.substring(0, a.length() - 1);
                    if (a.length() > 8) {
                        text.text.append("<a href=\"").append(a.startsWith("www.") ? "http://" : "").append(escape(a)).append("\">").append(escape(a)).append("</a>");
                        i += a.length();
                        continue;
                    }
                }
            }
            if (c == '&') {
                int e = s.indexOf(';', i);
                if (e > 0 && e - i < 12 && Tags.entity(s.substring(i + 1, e)) != null) {
                    text.text.append(s, i, e + 1);
                    i = e + 1;
                    continue;
                }
            }
            if (c == '&' || c == '<' || c == '>' || c == '"') text.text.append(escape(String.valueOf(c)));
            else text.text.append(c);
            i++;
        }
        emphasis(pieces);
        for (Piece p : pieces) {
            out.append(p.after);
            if (p.mark != 0) for (int k = 0; k < p.n; k++) out.append(p.mark);
            out.append(p.text).append(p.before);
        }
    }

    private static int run(String s, int i) {
        int e = i;
        while (e < s.length() && s.charAt(e) == s.charAt(i)) e++;
        return e - i;
    }

    private static boolean space(char c) {
        return c <= ' ' || Character.isWhitespace(c) || c == '\u00A0';
    }

    private static boolean mark(char c) {
        return c > ' ' && !Character.isLetterOrDigit(c) && !space(c) && c < 0x3000 && Character.getType(c) != Character.NON_SPACING_MARK && !Character.isSurrogate(c);
    }

    private static void emphasis(List<Piece> pieces) {
        List<Integer> open = new ArrayList<>();
        for (int i = 0; i < pieces.size(); i++) {
            Piece p = pieces.get(i);
            if (p.mark == 0) continue;
            if (p.closes) {
                for (int k = open.size() - 1; k >= 0 && p.n > 0; ) {
                    Piece o = pieces.get(open.get(k));
                    boolean odd = (o.closes || p.opens) && (o.was + p.was) % 3 == 0 && (o.was % 3 != 0 || p.was % 3 != 0);
                    if (o.mark != p.mark || p.mark == '~' ? o.mark != p.mark || o.n != p.n : odd) {
                        k--;
                        continue;
                    }
                    int w = p.mark == '~' ? p.n : o.n > 1 && p.n > 1 ? 2 : 1;
                    String tag = p.mark == '~' ? "del" : w == 2 ? "strong" : "em";
                    o.before.insert(0, "<" + tag + ">");
                    p.after.append("</").append(tag).append(">");
                    o.n -= w;
                    p.n -= w;
                    while (open.size() > k + 1) open.remove(open.size() - 1);
                    if (o.n == 0) open.remove(k--);
                }
            }
            if (p.opens && p.n > 0 && open.size() < 1000) open.add(i);
        }
    }

    /** A link, a picture or the mark of a note. Gives where it ends, or -1 if it is none. */
    private int link(String s, int i, StringBuilder out, int depth) {
        boolean picture = s.charAt(i) == '!';
        int from = picture ? i + 2 : i + 1, close = end(s, from);
        if (close < 0) return -1;
        String inside = s.substring(from, close), to = null;
        int next = close + 1;
        if (!picture && inside.startsWith("^") && notes.containsKey(key(inside.substring(1)))) {
            String k = key(inside.substring(1));
            if (!used.contains(k)) used.add(k);
            out.append("<sup><a href=\"#fn-").append(escape(k)).append("\">").append(used.indexOf(k) + 1).append("</a></sup>");
            return next;
        }
        if (next < s.length() && s.charAt(next) == '(') {
            int p = next + 1, depthRound = 0;
            while (p < s.length() && s.charAt(p) <= ' ') p++;
            int start = p;
            if (p < s.length() && s.charAt(p) == '<') {
                int e = s.indexOf('>', p);
                if (e < 0) return -1;
                to = s.substring(p + 1, e);
                p = e + 1;
            } else {
                while (p < s.length() && s.charAt(p) > ' ') {
                    char c = s.charAt(p);
                    if (c == '\\' && p + 1 < s.length()) p++;
                    else if (c == '(') depthRound++;
                    else if (c == ')' && depthRound-- == 0) break;
                    p++;
                }
                to = s.substring(start, Math.min(p, s.length()));
            }
            while (p < s.length() && s.charAt(p) <= ' ') p++;
            if (p < s.length() && "\"'(".indexOf(s.charAt(p)) >= 0) {
                int e = s.indexOf(s.charAt(p) == '(' ? ')' : s.charAt(p), p + 1);
                if (e < 0) return -1;
                p = e + 1;
                while (p < s.length() && s.charAt(p) <= ' ') p++;
            }
            if (p >= s.length() || s.charAt(p) != ')') to = null;
            else next = p + 1;
        }
        if (to == null) {
            next = close + 1;
            String ref = inside;
            if (next < s.length() && s.charAt(next) == '[') {
                int e = end(s, next + 1);
                if (e > 0) {
                    if (e > next + 1) ref = s.substring(next + 1, e);
                    next = e + 1;
                }
            }
            to = definitions.get(key(ref));
            if (to == null) return -1;
        }
        to = to.replaceAll("\\\\([!-/:-@\\[-`{-~])", "$1");
        if (picture) {
            StringBuilder alt = new StringBuilder();
            inline(inside, alt, depth + 1);
            out.append("<img src=\"").append(escape(to)).append("\" alt=\"").append(alt.toString().replaceAll("<[^>]*>", "")).append("\">");
        } else {
            out.append("<a href=\"").append(escape(to)).append("\">");
            inline(inside, out, depth + 1);
            out.append("</a>");
        }
        return next;
    }

    /** The bracket that closes one before from. */
    private static int end(String s, int from) {
        int depth = 0, most = Math.min(s.length(), from + 4000);
        for (int i = from; i < most; i++) {
            char c = s.charAt(i);
            if (c == '\\') {
                i++;
            } else if (c == '`') {
                int w = run(s, i), e = s.indexOf("`".repeat(w), i + w);
                i = e < 0 || e > most ? i + w - 1 : e + w - 1;
            } else if (c == '[') {
                depth++;
            } else if (c == ']' && depth-- == 0) {
                return i;
            }
        }
        return -1;
    }
}
