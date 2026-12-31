package dev.crosswave.launcher;

import android.app.ActivityOptions;
import android.app.usage.UsageEvents;
import android.app.usage.UsageStatsManager;
import android.content.ComponentName;
import android.content.Context;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.content.pm.ResolveInfo;
import android.hardware.display.DisplayManager;
import android.os.Bundle;
import android.view.Display;

import java.util.HashMap;
import java.util.HashSet;
import java.util.Map;
import java.util.Set;

/** The Thor's two screens: the main (top) display and the built-in second (bottom) display. */
final class Screens {
    private Screens() {
    }

    /**
     * Launch options for an activity on the given display. Starts without a source activity
     * otherwise land on whichever display last had input focus, which may be the bottom one.
     */
    static Bundle on(int displayId) {
        return ActivityOptions.makeBasic().setLaunchDisplayId(displayId).toBundle();
    }

    static Bundle top() {
        return on(Display.DEFAULT_DISPLAY);
    }

    /** The second built-in screen, or null on single-screen devices. */
    static Display bottom(Context c) {
        DisplayManager dm = c.getSystemService(DisplayManager.class);
        if (dm == null) return null;
        for (Display d : dm.getDisplays(DisplayManager.DISPLAY_CATEGORY_PRESENTATION)) {
            if (d.getDisplayId() != Display.DEFAULT_DISPLAY && (d.getFlags() & Display.FLAG_PRIVATE) == 0) return d;
        }
        return null;
    }

    /** Whether the top screen is on; an activity started there while it's off can't take the focus. */
    static boolean topOn(Context c) {
        DisplayManager dm = c.getSystemService(DisplayManager.class);
        Display d = dm != null ? dm.getDisplay(Display.DEFAULT_DISPLAY) : null;
        return d != null && d.getState() == Display.STATE_ON;
    }

    /** Whether any other app came to the front, on either screen, after that time. Read from usage events; false when unsure. */
    static boolean otherInFront(Context c, long after) {
        try {
            UsageEvents events = c.getSystemService(UsageStatsManager.class).queryEvents(after, System.currentTimeMillis() + 1000);
            UsageEvents.Event e = new UsageEvents.Event();
            while (events.hasNextEvent()) {
                events.getNextEvent(e);
                if (e.getEventType() == UsageEvents.Event.ACTIVITY_RESUMED && !c.getPackageName().equals(e.getPackageName())) return true;
            }
        } catch (Exception ignored) {
        }
        return false;
    }

    /**
     * Whether an emulator with two screens is in front on one of the Thor's, whoever started it. Read from usage events;
     * false when unsure.
     */
    static boolean twoScreensInFront(Context c) {
        Map<String, Long> front = new HashMap<>();
        Set<String> paused = new HashSet<>();
        try {
            long now = System.currentTimeMillis();
            UsageEvents events = c.getSystemService(UsageStatsManager.class).queryEvents(now - 12 * 3600_000L, now + 1000);
            UsageEvents.Event e = new UsageEvents.Event();
            while (events.hasNextEvent()) {
                events.getNextEvent(e);
                int what = e.getEventType();
                String name = e.getClassName();
                if (what == UsageEvents.Event.DEVICE_STARTUP) {
                    front.clear();
                    paused.clear();
                } else if (!Platforms.twoScreens(e.getPackageName())) {
                    continue;
                } else if (what == UsageEvents.Event.ACTIVITY_RESUMED) {
                    front.put(name, e.getTimeStamp());
                } else if (what == UsageEvents.Event.ACTIVITY_PAUSED) {
                    front.remove(name);
                    paused.add(name);
                } else if (what == UsageEvents.Event.ACTIVITY_STOPPED) {
                    // One that crashes or is killed only stops. One that gives way to the next game stops after that is up.
                    boolean gaveWay = paused.remove(name);
                    Long since = front.get(name);
                    if (since != null && !(gaveWay && e.getTimeStamp() - since < 10_000)) front.remove(name);
                }
            }
        } catch (Exception ignored) {
        }
        return !front.isEmpty();
    }

    /**
     * Whether the activity that came to the front last belongs to another launcher: CrossBar, or the system's
     * home or bottom-screen home. Read from usage events, which Crosswave may see; false when unsure.
     */
    static boolean homeInFront(Context c) {
        try {
            UsageStatsManager um = c.getSystemService(UsageStatsManager.class);
            long now = System.currentTimeMillis();
            UsageEvents events = um.queryEvents(now - 10_000, now + 1_000);
            UsageEvents.Event e = new UsageEvents.Event();
            String pkg = null;
            while (events.hasNextEvent()) {
                events.getNextEvent(e);
                if (e.getEventType() == UsageEvents.Event.ACTIVITY_RESUMED) pkg = e.getPackageName();
            }
            if (pkg == null || pkg.equals(c.getPackageName())) return false;
            PackageManager pm = c.getPackageManager();
            for (String cat : new String[]{Intent.CATEGORY_HOME, Intent.CATEGORY_SECONDARY_HOME}) {
                for (ResolveInfo r : pm.queryIntentActivities(new Intent(Intent.ACTION_MAIN).addCategory(cat), 0)) {
                    if (pkg.equals(r.activityInfo.packageName)) return true;
                }
            }
        } catch (Exception ignored) {
        }
        return false;
    }

    static boolean bottomEnabled(Context c) {
        int s = c.getPackageManager().getComponentEnabledSetting(new ComponentName(c, BottomActivity.class));
        return s != PackageManager.COMPONENT_ENABLED_STATE_DISABLED;
    }

    /**
     * Turns the bottom-screen companion on or off. Off disables the activity so the system
     * shows its own secondary launcher on that screen again.
     */
    static void setBottomEnabled(Context c, boolean on) {
        c.getPackageManager().setComponentEnabledSetting(new ComponentName(c, BottomActivity.class),
                on ? PackageManager.COMPONENT_ENABLED_STATE_DEFAULT : PackageManager.COMPONENT_ENABLED_STATE_DISABLED,
                PackageManager.DONT_KILL_APP);
        App.I.edge.refresh();
        BottomActivity b = App.I.bottom;
        if (!on && b != null) b.finish();
        Display d = bottom(c);
        if (d == null) return;
        Intent home = new Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_SECONDARY_HOME)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
        if (on) {
            home.setClass(c, BottomActivity.class);
        } else {
            // What the system picks when the home app has no bottom-screen activity: its own launcher.
            ResolveInfo pick = null;
            for (ResolveInfo ri : c.getPackageManager().queryIntentActivities(home, 0)) {
                String pkg = ri.activityInfo.packageName;
                if (pkg.equals(c.getPackageName())) continue;
                if (pick == null || pkg.equals("com.android.launcher3")) pick = ri;
            }
            if (pick == null) return;
            home.setClassName(pick.activityInfo.packageName, pick.activityInfo.name);
        }
        try {
            c.startActivity(home, on(d.getDisplayId()));
        } catch (Exception ignored) {
        }
    }
}
