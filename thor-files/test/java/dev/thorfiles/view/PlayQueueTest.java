package dev.thorfiles.view;

import dev.thorfiles.Check;
import dev.thorfiles.Test;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashSet;
import java.util.List;
import java.util.Random;

public final class PlayQueueTest {
    private static PlayQueue<String> queue(String... items) {
        PlayQueue<String> q = new PlayQueue<>(new Random(4));
        q.set(Arrays.asList(items), 0);
        return q;
    }

    @Test
    public void inOrder() {
        PlayQueue<String> q = queue("a", "b", "c");
        Check.same("a", q.current());
        Check.that(q.previous() == null, "nothing before the first");
        Check.same("b", q.next(true));
        Check.same("c", q.next(false));
        Check.that(!q.hasNext() && q.next(true) == null, "the end");
        Check.same("c", q.current());
        q.setRepeat(PlayQueue.Repeat.ALL);
        Check.same("a", q.next(true));
        Check.same("c", q.previous());
        q.setRepeat(PlayQueue.Repeat.ONE);
        Check.same("c", q.next(true));
        Check.same("a", q.next(false));
    }

    @Test
    public void shuffledPlaysEachOnce() {
        for (int seed = 0; seed < 50; seed++) {
            PlayQueue<Integer> q = new PlayQueue<>(new Random(seed));
            List<Integer> all = new ArrayList<>();
            for (int i = 0; i < 20; i++) all.add(i);
            q.set(all, 7);
            q.setShuffle(true);
            Check.same(7, q.current());
            HashSet<Integer> seen = new HashSet<>();
            List<Integer> way = new ArrayList<>();
            for (Integer i = q.current(); i != null; i = q.next(true)) {
                Check.that(seen.add(i), "only once");
                way.add(i);
            }
            Check.same(20, seen.size());
            for (int i = 18; i >= 0; i--) Check.same(way.get(i), q.previous(), "back the same way");
            q.setShuffle(false);
            Check.same(way.get(0) + 1, q.next(false));
        }
    }

    @Test
    public void emptyAndSingle() {
        PlayQueue<String> q = queue();
        Check.that(q.current() == null && q.next(true) == null && q.previous() == null && !q.hasNext(), "nothing");
        q.add("a", false);
        Check.same("a", q.current());
        q.setShuffle(true);
        q.setRepeat(PlayQueue.Repeat.ALL);
        Check.same("a", q.next(true));
        Check.that(q.remove(0) && q.current() == null, "empty again");
    }

    /** Whatever is done to the queue, it holds each thing once, and the current one only changes when it has to. */
    @Test
    public void anyChange() {
        for (int seed = 0; seed < 300; seed++) {
            Random r = new Random(seed);
            PlayQueue<Integer> q = new PlayQueue<>(r);
            List<Integer> want = new ArrayList<>(Arrays.asList(0, 1, 2, 3, 4));
            q.set(want, 2);
            int next = 5;
            for (int i = 0; i < 80; i++) {
                Integer now = q.current();
                int n = want.size();
                switch (r.nextInt(6)) {
                    case 0:
                        q.add(next, true);
                        want.add(now == null ? 0 : want.indexOf(now) + 1, next);
                        if (now != null) Check.same(want.indexOf(next), q.coming(1).get(0), "comes next");
                        next++;
                        break;
                    case 1:
                        q.add(next, false);
                        want.add(next++);
                        break;
                    case 2:
                        if (n == 0) break;
                        int k = r.nextInt(n);
                        boolean was = q.remove(k);
                        Check.same(want.get(k).equals(now), was);
                        want.remove(k);
                        if (was) now = q.current();
                        break;
                    case 3:
                        if (n < 2) break;
                        int a = r.nextInt(n), b = r.nextInt(n);
                        q.move(a, b);
                        want.add(b, want.remove(a));
                        break;
                    case 4:
                        q.setShuffle(r.nextBoolean());
                        break;
                    default:
                        q.next(r.nextBoolean());
                        now = q.current();
                }
                Check.same(want, q.items());
                if (now != null) Check.same(now, q.current());
                Check.same(q.index() < 0 ? 0 : want.size(), q.index() < 0 ? 0 : count(q));
            }
        }
    }

    private static int count(PlayQueue<Integer> q) {
        int back = 0, at = q.index();
        PlayQueue.Repeat was = q.repeat();
        q.setRepeat(PlayQueue.Repeat.OFF);
        while (q.previous() != null) back++;
        int all = q.coming(1000).size() + 1;
        for (int i = 0; i < back; i++) q.next(false);
        q.setRepeat(was);
        Check.same(at, q.index());
        return all;
    }
}
