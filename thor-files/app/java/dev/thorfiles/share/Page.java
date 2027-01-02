package dev.thorfiles.share;

import dev.thorfiles.fs.FileItem;
import dev.thorfiles.fs.FilePath;
import dev.thorfiles.fs.Kind;
import dev.thorfiles.fs.Space;
import dev.thorfiles.nav.Order;
import dev.thorfiles.net.Names;
import dev.thorfiles.ui.Texts;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Date;
import java.util.List;
import java.util.Locale;

/**
 * Writes the web page. All of it works without the page's script, which only adds what forms can't do. Names of files
 * can be any text, so nothing gets in here without {@link #text}.
 */
final class Page {
    /** A line about the last step. */
    static final class Note {
        final String text;
        final boolean bad;

        Note(String text, boolean bad) {
            this.text = text;
            this.bad = bad;
        }
    }

    /** How many files one page shows. */
    static final int ROWS = 1000;

    private final StringBuilder b = new StringBuilder(16 * 1024);

    private Page() {
    }

    private Page add(String html) {
        b.append(html);
        return this;
    }

    /** Text from outside, so that no sign in it can be taken for HTML. */
    private Page text(String s) {
        for (int i = 0; i < s.length(); i++) {
            char c = s.charAt(i);
            if (c == '&') b.append("&amp;");
            else if (c == '<') b.append("&lt;");
            else if (c == '>') b.append("&gt;");
            else if (c == '"') b.append("&quot;");
            else if (c == '\'') b.append("&#39;");
            else if (c < ' ' || c == 0x7f || turns(c)) b.append('\ufffd');
            else b.append(c);
        }
        return this;
    }

    /** Signs that turn the direction of the text around could show a wrong ending: "gpj.exe" looks like "exe.jpg". */
    private static boolean turns(char c) {
        return c >= '\u202a' && c <= '\u202e' || c >= '\u2066' && c <= '\u2069' || c == '\u200e' || c == '\u200f';
    }

    private Page icon(String name) {
        return add("<svg class=\"i\" aria-hidden=\"true\"><use href=\"#i-").add(name).add("\"/></svg>");
    }

    // --- The frame around everything

    private static Page start(Sharing s, Guest g, String title) throws IOException {
        Page p = new Page();
        p.add("<!doctype html>\n<html lang=\"en\">\n<head>\n<meta charset=\"utf-8\">\n"
            + "<meta name=\"viewport\" content=\"width=device-width, initial-scale=1\">\n<meta name=\"color-scheme\" content=\"light dark\">\n<title>");
        p.text(title).add("</title>\n<link rel=\"icon\" type=\"image/svg+xml\" href=\"/icon.svg\">\n"
            + "<link rel=\"stylesheet\" href=\"/page.css\">\n<script src=\"/page.js\" defer></script>\n</head>\n<body");
        if (g != null) p.add(" data-t=\"").add(g.form).add("\"");
        p.add(">\n").add(new String(s.plan.assets.read("icons.svg"), StandardCharsets.UTF_8));
        p.add("<header><a class=\"app\" href=\"/\"><img src=\"/icon.svg\" alt=\"\" width=\"28\" height=\"28\">").text(s.plan.app).add("</a>");
        if (g != null) {
            p.add("<span id=\"left\">Ends after ").text(Texts.count(s.plan.minutes, "minute", "minutes")).add(" without use</span>");
            p.add("<form method=\"post\" action=\"/out\">").token(g).add("<button>Sign out</button></form>");
        }
        return p.add("</header>\n<main>\n");
    }

    private Page token(Guest g) {
        return add("<input type=\"hidden\" name=\"t\" value=\"").add(g.form).add("\">");
    }

    private String end() {
        return add("</main>\n</body>\n</html>\n").b.toString();
    }

    private Page note(Note n) {
        if (n == null) return this;
        return add("<p class=\"note").add(n.bad ? " bad" : "").add("\" role=\"status\">").text(n.text).add("</p>\n");
    }

    // --- Small pages

    static String enter(Sharing s, String problem, String to) throws IOException {
        Page p = start(s, null, s.plan.app);
        p.add("<form class=\"card\" id=\"enter\" method=\"post\" action=\"/in\">\n<h1>Enter the code</h1>\n"
            + "<p>The device that shares its files shows it on its screen.</p>\n");
        p.note(problem == null ? null : new Note(problem, true));
        p.add("<label for=\"code\">Code</label>\n<input id=\"code\" name=\"code\" inputmode=\"numeric\" autocomplete=\"one-time-code\" maxlength=\"12\""
            + " placeholder=\"6 digits\" required autofocus>\n<input type=\"hidden\" name=\"to\" value=\"").text(Names.escape(to)).add("\">\n");
        return p.add("<button class=\"main\">Open</button>\n</form>\n").end();
    }

    static String problem(Sharing s, Guest g, String say) throws IOException {
        Page p = start(s, g, s.plan.app);
        p.add("<div class=\"card\">\n<h1>That didn’t work</h1>\n<p>").text(say).add("</p>\n");
        return p.add("<p><a class=\"button main\" href=\"/\">To the files</a></p>\n</div>\n").end();
    }

    static String rename(Sharing s, Guest g, String folder, String name) throws IOException {
        Page p = start(s, g, "Rename " + name);
        p.form(folder, "card").token(g).add("<h1>Rename</h1>\n<p class=\"name\">").text(name).add("</p>\n");
        p.add("<input type=\"hidden\" name=\"n\" value=\"").text(Names.escape(name)).add("\">\n<label for=\"name\">New name</label>\n");
        p.add("<input id=\"name\" name=\"name\" value=\"").text(name).add("\" autocomplete=\"off\" required autofocus>\n");
        p.add("<p class=\"line\"><button class=\"main\" name=\"do\" value=\"rename\">Rename</button> ");
        return p.cancel(folder).add("</p>\n</form>\n").end();
    }

    static String sure(Sharing s, Guest g, String folder, Collection<String> names) throws IOException {
        Page p = start(s, g, "Delete");
        p.form(folder, "card").token(g).add("<h1>Delete ").text(Texts.count(names.size(), "thing", "things")).add("?</h1>\n");
        p.add("<p>They are gone for good then. A folder goes with everything in it, hidden files too.</p>\n<ul class=\"names\">\n");
        int shown = 0;
        for (String n : names) {
            p.add("<input type=\"hidden\" name=\"n\" value=\"").text(Names.escape(n)).add("\">");
            if (++shown <= 20) p.add("<li class=\"name\">").text(n).add("</li>\n");
        }
        if (shown > 20) p.add("<li>and ").text(Texts.number(shown - 20)).add(" more</li>\n");
        p.add("</ul>\n<input type=\"hidden\" name=\"sure\" value=\"1\">\n<p class=\"line\"><button class=\"danger\" name=\"do\" value=\"delete\">Delete</button> ");
        return p.cancel(folder).add("</p>\n</form>\n").end();
    }

    private Page form(String folder, String kind) {
        return add("<form class=\"").add(kind).add("\" method=\"post\" action=\"").text(WebLine.address("/d", folder)).add("\">\n");
    }

    private Page cancel(String folder) {
        return add("<a class=\"button\" href=\"").text(WebLine.address("/d", folder)).add("\">Cancel</a>");
    }

    // --- A folder

    static Order order(String by, boolean turned) {
        for (Order.By o : Order.By.values()) if (o.name().equalsIgnoreCase(by)) return new Order(o, turned, true);
        return Order.NORMAL;
    }

    static String folder(Sharing s, Guest g, String path, List<FileItem> all, String find, String page, Space space) throws IOException {
        Rights rights = s.folder.rights;
        String top = s.folder.name();
        Page p = start(s, g, (path.equals("/") ? top : FilePath.name(path)) + " – " + s.plan.app);
        p.note(g.note());
        p.add("<nav aria-label=\"Folder\"><ol>\n");
        List<String> chain = FilePath.chain(path);
        for (int i = 0; i < chain.size(); i++) {
            String at = chain.get(i);
            p.add("<li>");
            if (i == chain.size() - 1) p.add("<h1>").text(i == 0 ? top : FilePath.name(at)).add("</h1>");
            else p.add("<a href=\"").text(WebLine.address("/d", at)).add("\">").text(i == 0 ? top : FilePath.name(at)).add("</a>");
            p.add("</li>\n");
        }
        p.add("</ol></nav>\n");
        if (rights.add()) p.add(path, g, space);
        List<FileItem> found = all;
        if (!find.isEmpty()) {
            found = new ArrayList<>();
            String want = find.toLowerCase(Locale.ROOT);
            for (FileItem i : all) if (i.name.toLowerCase(Locale.ROOT).contains(want)) found.add(i);
        }
        List<FileItem> sorted = g.order.sort(found);
        int pages = Math.max(1, (sorted.size() + ROWS - 1) / ROWS);
        int at = page.matches("\\d{1,6}") ? Math.max(1, Math.min(pages, Integer.parseInt(page))) : 1;
        p.tools(path, all, find);
        p.add("<form id=\"files\" method=\"post\" action=\"").text(WebLine.address("/d", path)).add("\" data-path=\"");
        p.text(path.equals("/") ? "" : Names.escape(path)).add("\">\n").token(g);
        if (sorted.isEmpty()) {
            p.add("<p class=\"empty\">").add(find.isEmpty() ? "This folder is empty." : "Nothing in this folder has that in its name.").add("</p>\n");
        } else {
            p.add("<div class=\"chosen\" id=\"chosen\"><span id=\"count\"></span> <button name=\"do\" value=\"zip\" class=\"needs\">").icon("download").add("Download</button>");
            if (rights.change()) {
                p.add(" <button name=\"do\" value=\"rename\" class=\"needs one\">").icon("rename").add("Rename</button>");
                p.add(" <button name=\"do\" value=\"delete\" class=\"needs\">").icon("trash").add("Delete</button>");
            }
            p.add("</div>\n");
            p.add("<table>\n<thead><tr><th class=\"c\"><input type=\"checkbox\" id=\"all\" aria-label=\"Choose all\" hidden></th>");
            p.head(g.order, Order.By.NAME, "n", find).head(g.order, Order.By.SIZE, "s", find).head(g.order, Order.By.TIME, "t", find);
            p.add("<th class=\"d\"></th></tr></thead>\n<tbody>\n");
            SimpleDateFormat day = new SimpleDateFormat("yyyy-MM-dd HH:mm", Locale.ROOT);
            for (FileItem i : sorted.subList((at - 1) * ROWS, Math.min(sorted.size(), at * ROWS))) p.row(s, i, day);
            p.add("</tbody>\n</table>\n");
        }
        p.add("</form>\n");
        if (pages > 1) p.pages(at, pages, find);
        return p.end();
    }

    private Page add(String path, Guest g, Space space) {
        add("<section id=\"add\">\n<form method=\"post\" enctype=\"multipart/form-data\" action=\"").text(WebLine.address("/d", path)).add("\" id=\"up\">");
        token(g).add("\n<label class=\"button main\" for=\"pick\">").icon("upload").add("Choose files</label>");
        add("<input type=\"file\" id=\"pick\" name=\"f\" multiple>\n<button id=\"send\">Upload</button>\n");
        add("<span id=\"drop\">");
        if (space != null) text(Texts.size(space.free)).add(" free. ");
        add("Nothing is replaced: a second file with the same name gets a number.</span>\n</form>\n");
        add("<form method=\"post\" action=\"").text(WebLine.address("/d", path)).add("\" id=\"new\">").token(g);
        add("<label for=\"folder\">New folder</label><input id=\"folder\" name=\"name\" placeholder=\"Name\" autocomplete=\"off\" required>");
        return add("<button name=\"do\" value=\"folder\">Make</button></form>\n<div id=\"way\" hidden></div>\n</section>\n");
    }

    private void tools(String path, List<FileItem> all, String find) {
        int folders = 0;
        long size = 0;
        for (FileItem i : all) {
            if (i.folder) folders++;
            else size += Math.max(0, i.size);
        }
        int files = all.size() - folders;
        add("<div class=\"tools\">\n<span class=\"sum\">");
        if (folders > 0) text(Texts.count(folders, "folder", "folders")).add(files > 0 ? ", " : "");
        if (files > 0) text(Texts.count(files, "file", "files")).add(", ").text(Texts.size(size));
        add("</span>\n");
        if (all.size() > 1) {
            add("<form method=\"get\" class=\"find\" role=\"search\"><label for=\"find\">").icon("search").add("<span class=\"hide\">Find in this folder</span></label>");
            add("<input id=\"find\" name=\"find\" type=\"search\" placeholder=\"Find in this folder\" autocomplete=\"off\" value=\"").text(find).add("\"></form>\n");
        }
        if (!all.isEmpty()) {
            add("<a class=\"button\" href=\"").text("/z" + (path.equals("/") ? "" : Names.escape(path)) + "/").add("\">").icon("archive").add("All as ZIP</a>\n");
        }
        add("</div>\n");
    }

    private Page head(Order now, Order.By by, String kind, String find) {
        boolean on = now.by == by;
        add("<th class=\"").add(kind).add("\"").add(!on ? "" : now.turned == (by == Order.By.NAME) ? " aria-sort=\"descending\"" : " aria-sort=\"ascending\"");
        add("><a href=\"?by=").add(by.name().toLowerCase(Locale.ROOT)).add(on && !now.turned ? "&amp;turned" : "");
        if (!find.isEmpty()) add("&amp;find=").text(Names.escape(find));
        add("\">").add(by.label);
        if (on) add(now.turned ? " ↑" : " ↓");
        return add("</a></th>");
    }

    private void row(Sharing s, FileItem i, SimpleDateFormat day) {
        String out = s.folder.outside(i), shown = i.folder ? null : Types.shown(i), file = WebLine.address("/f", out);
        add("<tr><td class=\"c\"><input type=\"checkbox\" name=\"n\" value=\"").text(Names.escape(i.name)).add("\" aria-label=\"Choose ").text(i.name).add("\"></td>");
        add("<td class=\"n\"><a href=\"").text(i.folder ? WebLine.address("/d", out) : shown == null ? file : file + "?show").add("\"");
        if (shown != null && shown.startsWith("image/")) add(" data-image");
        String kind = Kind.of(i).name().toLowerCase(Locale.ROOT);
        add(">").add("<svg class=\"i k-").add(kind).add("\" aria-hidden=\"true\"><use href=\"#i-").add(kind).add("\"/></svg><span><b>").text(i.name).add("</b>");
        String size = i.folder ? "" : Texts.size(i.size), when = i.modified < 0 ? "" : day.format(new Date(i.modified));
        // On small screens, this line stands for the two columns.
        add("<small>").text(size + (size.isEmpty() || when.isEmpty() ? "" : ", ") + when).add("</small></span></a></td>");
        add("<td class=\"s\">").text(size).add("</td><td class=\"t\">").text(when).add("</td><td class=\"d\">");
        if (!i.folder) add("<a href=\"").text(file).add("\" download aria-label=\"Download ").text(i.name).add("\">").icon("download").add("</a>");
        add("</td></tr>\n");
    }

    private void pages(int at, int pages, String find) {
        String more = find.isEmpty() ? "" : "&amp;find=" + Names.escape(find);
        add("<p class=\"pages\">");
        if (at > 1) add("<a class=\"button\" href=\"?page=" + (at - 1) + more + "\">Back</a> ");
        add("Page " + at + " of " + pages);
        if (at < pages) add(" <a class=\"button\" href=\"?page=" + (at + 1) + more + "\">Next</a>");
        add("</p>\n");
    }
}
