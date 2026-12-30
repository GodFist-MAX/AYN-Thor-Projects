package dev.crossbeat.core;

import android.content.ActivityNotFoundException;
import android.content.Intent;
import android.net.Uri;
import android.os.Handler;
import android.webkit.JavascriptInterface;
import android.webkit.WebResourceRequest;
import android.webkit.WebView;

import java.lang.reflect.Method;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;

/** The code around YouTube's player: when a video may play, where it starts, and what the app hears. */
final class YouTubePlayerTest extends Test {
    private static final String A = "aaaaaaaaaaa", B = "bbbbbbbbbbb", BRIDGE = "MusicCoreHost";
    private static final String ORIGIN = "https://dev.example.player";

    /** One line for each thing the app was told. */
    private final List<String> heard = new ArrayList<>();
    private Device.App app;
    private WebView web;
    private YouTubePlayer player;

    private void open() {
        app = new Device(dir).install("dev.example.Player", "Player", "certificate");
        web = new WebView(app);
        player = new YouTubePlayer(web, new YouTubePlayer.Listener() {
            @Override
            public void onState(YouTubePlayer.State state) {
                heard.add(state.name());
            }

            @Override
            public void onPosition(long positionMs, long durationMs) {
                heard.add(positionMs + "/" + durationMs);
            }

            @Override
            public void onError(boolean openInYouTube, String message) {
                yes(message.matches("[A-Z][^\\n]{10,250}\\."));
                heard.add((openInYouTube ? "elsewhere: " : "error: ") + message);
            }
        });
    }

    /** What the page would call, from a thread of the WebView's. */
    private void page(int video, String type, double a, double b) throws Exception {
        Object bridge = web.bridges.get(BRIDGE);
        Method m = bridge.getClass().getMethod("event", int.class, String.class, double.class, double.class);
        yes(m.isAnnotationPresent(JavascriptInterface.class));
        m.setAccessible(true);
        Thread t = new Thread(() -> {
            try {
                m.invoke(bridge, video, type, a, b);
            } catch (ReflectiveOperationException e) {
                throw new IllegalStateException(e);
            }
        });
        t.start();
        t.join();
        Handler.pass(0);
    }

    private void page(int video, String type) throws Exception {
        page(video, type, 0, 0);
    }

    /** The lines since the last time. */
    private List<String> heard() {
        List<String> out = new ArrayList<>(heard);
        heard.clear();
        return out;
    }

    private List<String> done() {
        List<String> out = new ArrayList<>(web.done);
        web.done.clear();
        return out;
    }

    /** Opens it with a video that plays. */
    private void playing() throws Exception {
        open();
        player.load(A, true);
        page(1, "ready");
        page(1, "state", 1, 0);
        eq(Arrays.asList("LOADING", "PLAYING"), heard());
        done();
    }

    void thePageIsTheOneYouTubeAsksFor() {
        open();
        player.load(A, 0, true);
        eq(Arrays.asList("resume", "page " + ORIGIN + " text/html utf-8"), done());
        String page = web.page;
        yes(page.contains("<meta name=\"referrer\" content=\"strict-origin-when-cross-origin\">"));
        yes(page.contains("<script src=\"https://www.youtube.com/iframe_api\""));
        yes(page.contains("origin: '" + ORIGIN + "', widget_referrer: '" + ORIGIN + "'"));
        yes(page.contains("videoId: '" + A + "'"));
        yes(page.contains("start: 0,"));
        no(page.contains("autoplay"));
        no(page.contains("controls: 0"));
        eq(true, web.getSettings().values.get("javaScript"));
        eq(false, web.getSettings().values.get("files"));
        eq(false, web.getSettings().values.get("content"));
        eq(false, web.getSettings().values.get("gesture"));
        Handler.pass(0);
        eq(Collections.singletonList("LOADING"), heard());
    }

    void aVideoStartsWhereItWas() throws Exception {
        open();
        player.load(A, 83_999, false);
        yes(web.page.contains("start: 83,"));
        done();
        page(1, "ready");
        eq(Arrays.asList("LOADING", "PAUSED"), heard());
        eq(Collections.emptyList(), done());

        // The page is there already, so the next one only takes a call.
        player.load(B, 61_000, true);
        eq(Arrays.asList("resume", "js load(2,'" + B + "',61,true)"), done());
        player.load(A, 5_000, false);
        player.load(B, -1, true);
        player.load(A, true);
        eq(Arrays.asList("resume", "js load(3,'" + A + "',5,false)", "resume", "js load(4,'" + B + "',0,true)", "resume", "js load(5,'" + A + "',0,true)"), done());
        String page = YouTubePlayer.page(ORIGIN, 7, A, 83);
        yes(page.contains("var player, video = 7, timer;"));
        yes(page.contains("var what = {videoId: id, startSeconds: seconds};"));
        yes(page.contains("if (play) player.loadVideoById(what); else player.cueVideoById(what);"));
    }

    void itPlaysOnlyWhileItsVisible() throws Exception {
        open();
        web.shown = false;
        player.load(A, true);
        page(1, "ready");
        player.play();
        player.load(B, true);
        for (String line : done()) no(line.contains("playVideo") || line.endsWith("true)"));
        eq(Arrays.asList("LOADING", "PAUSED", "LOADING"), heard());
        web.shown = true;
        player.play();
        eq(Arrays.asList("resume", "js player.playVideo()"), done());

        // It leaves the screen while it plays, and the app doesn't say so.
        page(2, "state", 1, 0);
        web.shown = false;
        page(2, "time", 10.5, 200);
        eq(Arrays.asList("js player.pauseVideo()", "pause"), done());
        eq(Arrays.asList("PLAYING", "10500/200000"), heard());
    }

    void autoplayWaitsForTheVisiblePlayer() throws Exception {
        open();
        player.load(A, true);
        done();
        page(1, "ready");
        eq(Collections.singletonList("js player.playVideo()"), done());
        eq(Collections.singletonList("LOADING"), heard());

        open();
        player.load(A, true);
        player.pause();
        done();
        page(1, "ready");
        eq(Collections.emptyList(), done());
        eq(Arrays.asList("LOADING", "PAUSED"), heard());
    }

    void leavingTheScreenPauses() throws Exception {
        playing();
        player.hidden();
        eq(Arrays.asList("js player.pauseVideo()", "pause"), done());
        player.seekTo(12_345);
        eq(Collections.singletonList("js player.seekTo(12.345,true)"), done());
    }

    void statesAndPositionsArrive() throws Exception {
        playing();
        page(1, "time", 1.25, 200.5);
        page(1, "state", 3, 0);
        page(1, "state", 1, 0);
        page(1, "state", 1, 0);
        page(1, "state", 2, 0);
        page(1, "state", 5, 0);
        page(1, "state", 0, 0);
        page(1, "state", 9, 0);
        page(1, "time", -1, 200);
        page(1, "time", 1, 1e300);
        page(1, "time", Double.NaN, 1);
        page(1, "something else", 1, 1);
        page(1, null, 1, 1);
        eq(Arrays.asList("1250/200500", "BUFFERING", "PLAYING", "PAUSED", "ENDED"), heard());
    }

    void pausingBeforeTheFirstPictureCounts() throws Exception {
        playing();
        player.load(B, true);
        page(2, "state", -1, 0);
        page(2, "state", 3, 0);
        eq(Arrays.asList("LOADING", "BUFFERING"), heard());
        // On the player itself, so the app didn't ask for it.
        page(2, "state", -1, 0);
        eq(Collections.singletonList("PAUSED"), heard());

        player.load(A, true);
        player.pause();
        page(3, "state", -1, 0);
        eq(Arrays.asList("LOADING", "PAUSED"), heard());
    }

    void newsAboutTheVideoBeforeIsDropped() throws Exception {
        playing();
        player.load(B, true);
        page(1, "state", 0, 0);
        page(1, "error", 150, 0);
        page(1, "time", 100, 200);
        eq(Collections.singletonList("LOADING"), heard());
        page(2, "state", 1, 0);
        eq(Collections.singletonList("PLAYING"), heard());
    }

    void errorsSayWhereTheVideoCanPlay() throws Exception {
        open();
        String gone = "error: This video is gone, or it's private.", owner = "elsewhere: Its owner only lets this video play on YouTube.",
                here = "elsewhere: This video can't play here. Open it on YouTube.";
        int[] codes = {2, 100, 101, 150, 5, 153, 7};
        List<String> want = Arrays.asList(gone, gone, owner, owner, here, here, here);
        for (int i = 0; i < codes.length; i++) {
            player.load(A, true);
            page(i + 1, "error", codes[i], 0);
            eq(Arrays.asList("LOADING", want.get(i)), heard());
        }
        // YouTube reports some errors before its player is ready. That isn't a pause then.
        page(7, "ready");
        eq(Collections.emptyList(), heard());
    }

    void anUnusableIdLoadsNothing() {
        open();
        for (String id : new String[]{null, "", "short", "aaaaaaaaaa'", "aaaaaaaaaaaa", A + "\n"}) {
            player.load(id, true);
            eq(Collections.singletonList("error: This video is gone, or it's private."), heard());
        }
        eq(Collections.emptyList(), done());
    }

    void withoutAConnectionItSaysSo() throws Exception {
        String offline = "error: YouTube can't be reached. Check the internet connection.";
        open();
        player.load(A, true);
        page(1, "error", -1, 0);
        eq(Arrays.asList("LOADING", offline), heard());
        Handler.pass(60_000);
        eq(Collections.emptyList(), heard());

        // The page came, but YouTube's part of it never got ready.
        player.load(A, true);
        done();
        Handler.pass(19_000);
        eq(Collections.singletonList("LOADING"), heard());
        Handler.pass(2_000);
        eq(Collections.singletonList(offline), heard());

        player.load(B, 9_000, true);
        eq(2, done().size());
        yes(web.page.contains("video = 3,") && web.page.contains("start: 9,"));
        page(3, "ready");
        Handler.pass(60_000);
        eq(Collections.singletonList("LOADING"), heard());
    }

    void aDeadProcessDoesntTakeTheAppWithIt() throws Exception {
        playing();
        yes(web.client.onRenderProcessGone(web, null));
        eq(Collections.singletonList("error: The player stopped unexpectedly. Open it again."), heard());
        yes(web.client.onRenderProcessGone(web, null));
        // A dead WebView may only be destroyed.
        player.play();
        player.pause();
        player.seekTo(1000);
        player.hidden();
        page(1, "time", 1, 200);
        Handler.pass(60_000);
        player.close();
        eq(Collections.emptyList(), done());
        eq(Collections.emptyList(), heard());
        player.load(B, true);
        eq(Collections.emptyList(), done());
        eq(Collections.singletonList("error: The player was closed. Open it again."), heard());

        // The same while it still loads.
        open();
        player.load(A, true);
        heard();
        yes(web.client.onRenderProcessGone(web, null));
        Handler.pass(60_000);
        eq(1, heard().size());
    }

    void closingEmptiesThePage() throws Exception {
        playing();
        Object bridge = web.bridges.get(BRIDGE);
        player.close();
        player.close();
        eq(Arrays.asList("remove " + BRIDGE, "url about:blank"), done());
        web.bridges.put(BRIDGE, bridge);
        page(1, "state", 2, 0);
        yes(web.client.onRenderProcessGone(web, null));
        eq(Collections.emptyList(), heard());
    }

    void tappedLinksOpenOutside() {
        open();
        String watch = "https://www.youtube.com/watch?v=" + A;
        yes(web.client.shouldOverrideUrlLoading(web, link(watch, true, true)));
        eq(1, app.started.size());
        Intent i = app.started.get(0);
        eq(Intent.ACTION_VIEW, i.getAction());
        eq(watch, i.getData().toString());
        eq(Intent.FLAG_ACTIVITY_NEW_TASK, i.getFlags());

        // Nothing opens by itself, or in place of the page, and only web addresses do.
        yes(web.client.shouldOverrideUrlLoading(web, link(watch, true, false)));
        for (String other : new String[]{"intent://x#Intent;end", "file:///sdcard/x", "content://media/1", "http://example.com/", "javascript:x"})
            yes(web.client.shouldOverrideUrlLoading(web, link(other, true, true)));
        no(web.client.shouldOverrideUrlLoading(web, link(watch, false, true)));
        eq(1, app.started.size());

        app.startActivityFails = new ActivityNotFoundException();
        yes(web.client.shouldOverrideUrlLoading(web, link(watch, true, true)));
    }

    private static WebResourceRequest link(String address, boolean mainFrame, boolean tapped) {
        return new WebResourceRequest() {
            @Override
            public Uri getUrl() {
                return Uri.parse(address);
            }

            @Override
            public boolean isForMainFrame() {
                return mainFrame;
            }

            @Override
            public boolean hasGesture() {
                return tapped;
            }
        };
    }
}
