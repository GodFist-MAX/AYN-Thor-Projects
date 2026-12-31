package dev.thor.livewallpaper;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

import android.app.Application;
import android.content.Context;
import android.content.SharedPreferences;
import android.graphics.SurfaceTexture;
import android.hardware.display.DisplayManager;
import android.net.Uri;
import android.service.wallpaper.WallpaperService;
import android.view.Surface;
import android.view.SurfaceHolder;

import dev.thor.lkd.Fit;
import dev.thor.livewallpaper.Assignments.Target;

import org.junit.After;
import org.junit.Before;
import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;
import org.junit.runner.RunWith;
import org.robolectric.Robolectric;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.RuntimeEnvironment;
import org.robolectric.annotation.Config;
import org.robolectric.annotation.Implementation;
import org.robolectric.annotation.Implements;
import org.robolectric.shadow.api.Shadow;

import java.io.File;
import java.lang.reflect.Proxy;
import java.nio.file.Files;
import java.util.ArrayList;
import java.util.List;

/** What the wallpaper draws on each screen. The clip is a wide still, which is drawn only when it has to be. */
@RunWith(RobolectricTestRunner.class)
@Config(sdk = 33, shadows = {Gl.Windows.class, Gl.Pictures.class, ThorWallpaperServiceTest.Attached.class})
public class ThorWallpaperServiceTest {
    private static final String ALL = "0.000 0.000 1.000 1.000";
    /** The middle 16:9 of a 4:1 clip. */
    private static final String MIDDLE = "0.278 0.000 0.722 1.000";

    @Rule
    public final TemporaryFolder folder = new TemporaryFolder();
    private final Application app = RuntimeEnvironment.getApplication();
    private final SharedPreferences prefs = app.getSharedPreferences(Assignments.PREFS, Context.MODE_PRIVATE);
    private final ThorWallpaperService service = Robolectric.setupService(ThorWallpaperService.class);
    private final List<WallpaperService.Engine> engines = new ArrayList<>();
    private final List<Surface> surfaces = new ArrayList<>();
    private String clip;

    @Before
    public void importAWideStill() throws Exception {
        Screens.top();
        Screens.addBottom();
        Gl.reset();
        File file = folder.newFile("wide.lkd");
        Files.write(file.toPath(), Demo.lkd(256, 64, 1, Demo.plain(0x2040FF)));
        clip = Library.importUri(app, Uri.fromFile(file), "wide.lkd").id;
    }

    @After
    public void destroyTheEngines() {
        for (WallpaperService.Engine engine : engines) engine.onDestroy();
        for (Surface surface : surfaces) surface.release();
    }

    @Test
    public void aWallpaperFromBeforeTheSettingFillsTheScreen() throws Exception {
        prefs.edit().putString("slot0", clip).putInt("fpsLkd", 16).commit();
        start(Assignments.DISPLAY_TOP);
        Gl.Drawn drawn = Gl.drawn();
        assertTrue(drawn.fillsTheWindow());
        assertEquals(ALL, drawn.part());
    }

    @Test
    public void aStillIsDrawnAgainInTheNewScale() throws Exception {
        Assignments.put(prefs, Target.TOP, clip);
        start(Assignments.DISPLAY_TOP);
        assertEquals(ALL, Gl.drawn().part());
        assertNull("a still is drawn once", Gl.again());
        Assignments.setScale(prefs, Fit.Scale.CROP);
        Gl.Drawn cropped = Gl.drawn();
        assertTrue(cropped.fillsTheWindow());
        assertEquals(MIDDLE, cropped.part());
        assertNull(Gl.again());
        Assignments.setScale(prefs, Fit.Scale.STRETCH);
        assertEquals(ALL, Gl.drawn().part());
    }

    /** The picker covers the wallpaper while the setting changes. */
    @Test
    public void aHiddenStillTakesTheNewScaleWhenItIsSeenAgain() throws Exception {
        Assignments.put(prefs, Target.TOP, clip);
        WallpaperService.Engine engine = start(Assignments.DISPLAY_TOP);
        Gl.drawn();
        engine.onVisibilityChanged(false);
        Assignments.setScale(prefs, Fit.Scale.CROP);
        assertNull("a hidden wallpaper is paused", Gl.again());
        engine.onVisibilityChanged(true);
        assertEquals(MIDDLE, Gl.drawn().part());
    }

    @Test
    public void bothHalvesOfASpanFillTheirScreenAndMeet() throws Exception {
        Assignments.put(prefs, Target.SPAN, clip);
        for (Fit.Scale scale : new Fit.Scale[]{Fit.Scale.STRETCH, Fit.Scale.CROP}) {
            Assignments.setScale(prefs, scale);
            WallpaperService.Engine top = start(Assignments.DISPLAY_TOP);
            Gl.Drawn upper = Gl.drawn();
            top.onVisibilityChanged(false);
            WallpaperService.Engine bottom = start(Assignments.DISPLAY_BOTTOM);
            Gl.Drawn lower = Gl.drawn();
            bottom.onVisibilityChanged(false);
            assertTrue(scale + " top", upper.fillsTheWindow());
            assertTrue(scale + " bottom", lower.fillsTheWindow());
            assertEquals(scale + " goes on where the top screen ends", upper.v1(), lower.v0(), 0f);
            assertEquals(scale + " is as wide on both", (upper.u1() - upper.u0()) / 1920, (lower.u1() - lower.u0()) / 1240, 1e-7f);
            assertEquals(scale + " has one middle", upper.u0() + upper.u1(), lower.u0() + lower.u1(), 1e-6f);
        }
    }

    /** Does what Android does when a display gets the wallpaper. */
    private WallpaperService.Engine start(int displayId) {
        WallpaperService.Engine engine = service.onCreateEngine();
        engines.add(engine);
        Attached attached = Shadow.extract(engine);
        attached.context = app.createDisplayContext(app.getSystemService(DisplayManager.class).getDisplay(displayId));
        Surface surface = new Surface(new SurfaceTexture(0));
        surfaces.add(surface);
        SurfaceHolder holder = (SurfaceHolder) Proxy.newProxyInstance(getClass().getClassLoader(), new Class<?>[]{SurfaceHolder.class},
                (proxy, method, args) -> method.getName().equals("getSurface") ? surface : null);
        engine.onSurfaceChanged(holder, 0, displayId == Assignments.DISPLAY_BOTTOM ? 1240 : 1920, 1080);
        engine.onVisibilityChanged(true);
        return engine;
    }

    /** An engine that Android has given to a display. */
    @Implements(WallpaperService.Engine.class)
    public static class Attached {
        private Context context;

        @Implementation
        protected Context getDisplayContext() {
            return context;
        }

        @Implementation
        protected boolean isPreview() {
            return false;
        }
    }
}
