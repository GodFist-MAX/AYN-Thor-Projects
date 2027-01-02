package dev.thorfiles.rules;

import dev.thorfiles.fs.FilePath;
import dev.thorfiles.fs.Kind;

import java.util.ArrayList;
import java.util.List;
import java.util.Set;

/** Finds rules that would pass the same files around in a circle. */
final class Circle {
    private Circle() {
    }

    /** The rules of a circle that this one would close, with it at the start, or null. Only rules that run by themselves count. */
    static List<Rule> find(Rule rule, List<Rule> all) {
        List<Rule> others = new ArrayList<>();
        for (Rule r : all) if (!r.id.equals(rule.id) && r.runs()) others.add(r);
        List<Rule> way = new ArrayList<>();
        way.add(rule);
        return close(way, others) ? way : null;
    }

    private static boolean close(List<Rule> way, List<Rule> left) {
        Rule last = way.get(way.size() - 1);
        if (way.size() > 1 && feeds(last, way.get(0))) return true;
        for (Rule r : new ArrayList<>(left)) {
            if (!feeds(last, r)) continue;
            // Once is enough: what a rule leads to doesn't depend on how the files got to it.
            left.remove(r);
            way.add(r);
            if (close(way, left)) return true;
            way.remove(r);
        }
        return false;
    }

    /** Whether the second rule may take a file that the first one has put somewhere. */
    static boolean feeds(Rule a, Rule b) {
        String source = Saved.source(a.target()), target = Saved.path(a.target());
        if (!Saved.source(b.from).equals(source) || !mayShare(a, b)) return false;
        // Files go into the target, or into folders right in it whose names depend on the files.
        if (a.by == Rule.By.NOTHING || b.deep) return b.looksIn(source, target);
        return target.equals(FilePath.parent(Saved.path(b.from)));
    }

    /** False only if no file at all fits both. */
    private static boolean mayShare(Rule a, Rule b) {
        if (a.most >= 0 && b.least > a.most || b.most >= 0 && a.least > b.most) return false;
        List<String> ends = Rule.endings(a.endings), others = Rule.endings(b.endings);
        if (a.kinds.isEmpty() && ends.isEmpty() || b.kinds.isEmpty() && others.isEmpty()) return true;
        for (Kind k : a.kinds) if (b.kinds.contains(k)) return true;
        for (String e : ends) {
            if (shares(b.kinds, e)) return true;
            for (String o : others) if (e.equals(o) || e.endsWith("." + o) || o.endsWith("." + e)) return true;
        }
        for (String o : others) if (shares(a.kinds, o)) return true;
        return false;
    }

    private static boolean shares(Set<Kind> kinds, String ending) {
        // A .ts file is a text or a video, and its size says which.
        return kinds.contains(Kind.of("x." + ending)) || ending.equals("ts") && kinds.contains(Kind.VIDEO);
    }
}
