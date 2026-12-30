package dev.crossbeat.core;

import org.json.JSONObject;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.HashSet;
import java.util.List;
import java.util.Random;

final class PlayQueueTest extends Test {
    private static final long DAY = 24L * 60 * 60 * 1000;

    private static List<Track> tracks(int n) {
        List<Track> out = new ArrayList<>();
        for (int i = 0; i < n; i++) out.add(Track.local(i, "T" + i, "A" + i, "", 1000));
        return out;
    }

    private static String ids(List<Track> tracks) {
        StringBuilder b = new StringBuilder();
        for (Track t : tracks) b.append(b.length() == 0 ? "" : " ").append(t.id);
        return b.toString();
    }

    private static PlayQueue queue(int n, int start) {
        PlayQueue q = new PlayQueue(new Random(7));
        q.set(tracks(n), start, false);
        return q;
    }

    private static PlayQueue again(PlayQueue q) throws Exception {
        PlayQueue r = new PlayQueue();
        r.restore(new JSONObject(q.toJson().toString()));
        return r;
    }

    void anEmptyQueueHasNothing() throws Exception {
        PlayQueue q = new PlayQueue();
        eq(null, q.current());
        eq(null, q.next(true));
        eq(null, q.previous());
        eq(null, q.peekNext(false));
        eq(null, q.jump(0));
        eq(null, q.remove(0));
        eq(-1, q.index());
        eq(PlayQueue.REPEAT_ALL, q.repeat());
        yes(q.isEmpty());
        q.setShuffle(true);
        eq(null, q.set(Collections.emptyList(), 0, true));
        yes(again(q).isEmpty());
    }

    void startsAtTheChosenTrack() {
        eq("2", queue(4, 2).current().id);
        eq("3", queue(4, 99).current().id);
        eq("0", queue(4, -1).current().id);
    }

    void repeatDecidesWhatComesAtTheEnd() {
        PlayQueue q = queue(3, 2);
        eq("0", q.next(false).id);
        q.jump(2);
        q.setRepeat(PlayQueue.REPEAT_OFF);
        eq(null, q.peekNext(false));
        eq(null, q.next(false));
        eq("2", q.current().id);
        eq("0", q.next(true).id);
        q.setRepeat(PlayQueue.REPEAT_ONE);
        eq("0", q.next(false).id);
        eq("1", q.next(true).id);
        eq(PlayQueue.REPEAT_OFF, q.cycleRepeat());
        eq(PlayQueue.REPEAT_ALL, q.cycleRepeat());
        eq(PlayQueue.REPEAT_ONE, q.cycleRepeat());
    }

    void previousGoesAroundToo() {
        PlayQueue q = queue(3, 1);
        eq("0", q.previous().id);
        eq("2", q.previous().id);
    }

    void shuffleStartsWithTheChosenTrack() {
        PlayQueue q = new PlayQueue(new Random(1));
        eq("5", q.set(tracks(30), 5, true).id);
        eq(0, q.index());
        eq(30, new HashSet<>(q.tracks()).size());
        no(ids(tracks(30)).equals(ids(q.tracks())));
        PlayQueue same = new PlayQueue(new Random(1));
        same.set(tracks(30), 5, true);
        eq(ids(q.tracks()), ids(same.tracks()));
    }

    void shuffleOffGoesBackToTheGivenOrder() {
        PlayQueue q = queue(10, 3);
        q.setShuffle(true);
        eq("3", q.current().id);
        eq(0, q.index());
        q.next(true);
        Track playing = q.current();
        q.setShuffle(false);
        eq(ids(tracks(10)), ids(q.tracks()));
        eq(playing, q.current());
    }

    void markingShuffleLeavesTheOrder() {
        PlayQueue q = queue(5, 1);
        q.markShuffle(true);
        yes(q.shuffle());
        eq("0 1 2 3 4", ids(q.tracks()));
        eq("1", q.current().id);
    }

    void tracksCanBeAddedAndMoved() {
        PlayQueue q = queue(3, 1);
        q.addNext(Arrays.asList(Track.local(10, "", "", "", 0), null, Track.local(11, "", "", "", 0)));
        q.add(Collections.singletonList(Track.local(12, "", "", "", 0)));
        eq("0 1 10 11 2 12", ids(q.tracks()));
        eq("10 11", ids(q.upNext(2)));
        yes(q.move(1, 4));
        eq("0 10 11 2 1 12", ids(q.tracks()));
        eq("1", q.current().id);
        no(q.move(0, 6));
        PlayQueue empty = new PlayQueue();
        empty.addNext(tracks(2));
        eq("0", empty.current().id);
    }

    void removingKeepsThePlace() {
        PlayQueue q = queue(5, 2);
        eq("0", q.remove(0).id);
        eq("2", q.current().id);
        q.remove(3);
        eq("2", q.current().id);
        q.remove(1);
        eq("3", q.current().id);
        q.remove(1);
        eq("1", q.current().id);
        q.remove(0);
        yes(q.isEmpty());
        eq(null, q.current());
    }

    void theSameTrackCanBeQueuedTwice() {
        PlayQueue q = new PlayQueue(new Random(3));
        Track t = Track.local(1, "", "", "", 0);
        q.set(Arrays.asList(t, t, t), 1, false);
        eq(1, q.index());
        q.remove(0);
        eq(0, q.index());
        eq(2, q.size());
        q.setShuffle(true);
        q.setShuffle(false);
        eq(2, q.size());
    }

    void aFoundVideoTakesThePlaceOfItsSong() {
        PlayQueue q = new PlayQueue();
        Track wanted = Track.wanted("Song", "Artist");
        q.set(Arrays.asList(Track.local(1, "", "", "", 0), wanted), 0, false);
        q.next(true);
        Track found = wanted.withVideo(Track.youtube("abcdefghijk", "", "", 5, null));
        yes(q.replace(wanted, found));
        eq(found, q.current());
        no(q.replace(wanted, found));
    }

    void aSavedQueueComesBack() throws Exception {
        PlayQueue q = new PlayQueue(new Random(5));
        List<Track> mixed = new ArrayList<>(tracks(6));
        mixed.add(Track.youtube("abcdefghijk", "V", "C", 5, null));
        mixed.add(new Track("s", "S", "D", "", 7, null, null, Track.SOUNDCLOUD, "https://audio.example/s", null));
        q.set(mixed, 3, true);
        q.next(true);
        q.setRepeat(PlayQueue.REPEAT_ONE);
        PlayQueue r = again(q);
        eq(q.tracks(), r.tracks());
        eq(q.current(), r.current());
        eq(q.index(), r.index());
        yes(r.shuffle());
        eq(PlayQueue.REPEAT_ONE, r.repeat());
        r.setShuffle(false);
        eq(mixed, r.tracks());
    }

    void oldYouTubeVideosDontComeBack() throws Exception {
        PlayQueue q = new PlayQueue();
        q.set(Arrays.asList(Track.local(1, "", "", "", 0), Track.youtube("abcdefghijk", "", "", 5, null), Track.wanted("S", "A"), Track.local(2, "", "", "", 0)), 3, false);
        JSONObject saved = new JSONObject(q.toJson(100 * DAY).toString());
        PlayQueue r = new PlayQueue();
        r.restore(saved, 129 * DAY);
        eq(4, r.size());
        r.restore(saved, 131 * DAY);
        eq(3, r.size());
        eq("2", r.current().id);
    }

    void aDamagedQueueLosesOnlyWhatIsDamaged() throws Exception {
        PlayQueue q = new PlayQueue();
        q.restore(new JSONObject("{\"savedAt\":1,\"tracks\":[{\"id\":\"1\",\"source\":\"local\"},null,{\"id\":\"2\",\"source\":\"nope\"},{\"id\":\"3\",\"source\":\"local\"}],"
                + "\"order\":[3,3,99,-1,\"x\",0],\"index\":0,\"repeat\":9,\"shuffle\":\"yes\"}"), 1);
        eq("3 1", ids(q.tracks()));
        eq("3", q.current().id);
        eq(PlayQueue.REPEAT_ONE, q.repeat());
        no(q.shuffle());
        q.restore(null);
        yes(q.isEmpty());
        q.restore(new JSONObject());
        yes(q.isEmpty());
        eq(-1, q.index());
    }

    void everyChangeHasANewRevision() {
        PlayQueue q = queue(4, 0);
        int before = q.revision();
        q.jump(0);
        q.peekNext(true);
        q.move(1, 1);
        eq(before, q.revision());
        q.next(true);
        yes(q.revision() > before);
    }
}
