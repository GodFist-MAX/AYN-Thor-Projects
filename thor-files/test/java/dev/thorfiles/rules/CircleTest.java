package dev.thorfiles.rules;

import dev.thorfiles.Check;
import dev.thorfiles.Test;
import dev.thorfiles.fs.Kind;
import dev.thorfiles.fs.Spot;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;

/** Rules that would pass the same files around in a circle are found before they run. */
public class CircleTest {
    private static Rule rule(String name, String from, String to) {
        Rule r = new Rule();
        r.name = name;
        r.from = Spot.save("device", from);
        r.to = Spot.save("device", to);
        r.when.kind = Schedule.Kind.EVERY;
        r.on = true;
        return r;
    }

    private static String find(Rule r, Rule... others) {
        List<Rule> way = Circle.find(r, Arrays.asList(others));
        if (way == null) return null;
        List<String> names = new ArrayList<>();
        for (Rule o : way) names.add(o.name);
        return String.join(" ", names);
    }

    @Test
    public void findsACircleOfTwo() {
        Rule a = rule("a", "/A", "/B"), b = rule("b", "/B", "/A"), c = rule("c", "/B", "/C");
        Check.same("a b", find(a, b));
        Check.same("b a", find(b, c, a));
        Check.same(null, find(a, c));
        Check.same(null, find(a, a), "the stored version of the rule itself doesn't count");
        b.on = false;
        Check.same(null, find(a, b), "a rule that is off moves nothing");
        b.on = true;
        b.when.kind = Schedule.Kind.HAND;
        Check.same(null, find(a, b), "and one that only the user runs moves nothing by itself");
        Check.same("“a” and “b” would send the same files round in a circle.", Words.circle(a, Arrays.asList(b)));
    }

    @Test
    public void findsACircleOfMany() {
        Rule a = rule("a", "/A", "/B"), b = rule("b", "/B", "/C"), c = rule("c", "/C", "/D"), d = rule("d", "/D", "/A"), x = rule("x", "/B", "/X");
        Check.same("a b c d", find(a, x, d, c, b));
        Check.same("c d a b", find(c, a, b, d, x));
        Check.same(null, find(a, x, b, c));
        Check.same(null, find(x, a, b, c, d), "it only hangs on a circle and isn't part of one");
    }

    @Test
    public void knowsSubfolders() {
        Rule a = rule("a", "/A", "/B/in"), b = rule("b", "/B", "/A/in");
        Check.same(null, find(a, b), "nobody looks into subfolders");
        b.deep = true;
        Check.same(null, find(a, b), "one of them does");
        a.deep = true;
        Check.same("a b", find(a, b));
        // Down looks everywhere in /A except in its own target.
        Rule down = rule("down", "/A", "/A/B"), up = rule("up", "/A/B", "/A");
        down.deep = true;
        Check.same("down up", find(down, up));
        Rule out = rule("out", "/A/B/C", "/X"), in = rule("in", "/X", "/A/B");
        out.deep = true;
        Check.same(null, find(down, in, out), "what is in its own target doesn't come round again");
        Check.same(null, find(rule("a", "/A", "/B"), rule("b", "/Bx", "/A")), "only a similar name");
    }

    @Test
    public void knowsSortedFolders() {
        Rule sort = rule("sort", "/A", "");
        sort.act = Rule.Act.SORT;
        sort.by = Rule.By.KIND;
        Rule back = rule("back", "/A/Pictures", "/A"), away = rule("away", "/A/Pictures", "/B");
        Check.same("sort back", find(sort, back));
        Check.same(null, find(sort, away));
        Rule in = rule("in", "/B", "/C");
        in.by = Rule.By.YEAR;
        Rule out = rule("out", "/C/2027", "/B");
        Check.same("in out", find(in, out));
        out.from = Spot.save("device", "/C");
        Check.same(null, find(in, out), "the files are one folder further down");
        out.deep = true;
        Check.same("in out", find(in, out));
    }

    @Test
    public void knowsOtherPlaces() {
        Rule a = rule("a", "/A", "/B"), b = rule("b", "/B", "/A");
        a.to = Spot.save("card-1", "/B");
        Check.same(null, find(a, b));
        b.from = a.to;
        Check.same("a b", find(a, b));
    }

    @Test
    public void knowsThatFilesDiffer() {
        Rule a = rule("a", "/A", "/B"), b = rule("b", "/B", "/A");
        a.kinds.add(Kind.IMAGE);
        b.kinds.add(Kind.IMAGE);
        Check.same("a b", find(a, b), "both take pictures");
        b.kinds.clear();
        b.kinds.add(Kind.VIDEO);
        Check.same(null, find(a, b), "pictures and videos");
        b.endings = "jpg";
        Check.same("a b", find(a, b), "a .jpg is a picture");
        b.endings = "pdf";
        Check.same(null, find(a, b));
        a.endings = "tar.gz";
        b.endings = "gz";
        Check.same("a b", find(a, b), "a .tar.gz is a .gz as well");
        a.endings = "ts";
        b.endings = "";
        Check.same("a b", find(a, b), "a .ts can be a video");
        a.endings = "";
        b.kinds.clear();
        Check.same("a b", find(a, b), "one of them takes everything");
        a.most = 999;
        b.least = 1000;
        Check.same(null, find(a, b), "small and big files");
        b.least = 999;
        Check.same("a b", find(a, b));
        a.most = -1;
        a.least = 2000;
        b.most = 1999;
        Check.same(null, find(a, b));
    }
}
