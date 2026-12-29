package dev.crosswave.launcher;

import android.app.NotificationManager;
import android.content.Context;
import android.content.Intent;
import android.media.AudioManager;
import android.net.ConnectivityManager;
import android.net.NetworkCapabilities;
import android.net.Uri;
import android.net.wifi.WifiInfo;
import android.net.wifi.WifiManager;
import android.provider.Settings;
import android.util.Log;

import org.json.JSONObject;

/**
 * The quick panel's switches. Apps may not turn Wi-Fi or Bluetooth on and off themselves on Android 10+,
 * so those run as shell commands through Shizuku once it has said yes to Crosswave (the first press asks);
 * without Shizuku they open Android's own panel. Brightness needs "Modify system settings", and Do Not
 * Disturb goes through the notification listener.
 */
final class Quick {
    private final App app;
    /** One radio switch at a time; the quick menu can press Wi-Fi and Bluetooth close together. */
    private final Object radios = new Object();

    Quick(App app) {
        this.app = app;
    }

    JSONObject state() {
        JSONObject o = new JSONObject();
        WifiManager wm = app.getApplicationContext().getSystemService(WifiManager.class);
        boolean wifiOn = wm != null && wm.isWifiEnabled();
        Util.put(o, "wifi", wifiOn);
        ConnectivityManager cm = app.getSystemService(ConnectivityManager.class);
        NetworkCapabilities nc = cm == null ? null : cm.getNetworkCapabilities(cm.getActiveNetwork());
        boolean wifiNet = nc != null && nc.hasTransport(NetworkCapabilities.TRANSPORT_WIFI);
        Util.put(o, "wifiConnected", wifiNet);
        Util.put(o, "online", nc != null && nc.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET));
        if (wifiNet && wm != null) {
            try {
                WifiInfo wi = wm.getConnectionInfo();
                Util.put(o, "wifiLevel", wm.calculateSignalLevel(wi.getRssi()));
                Util.put(o, "wifiMax", wm.getMaxSignalLevel());
            } catch (Exception ignored) {
            }
        }
        Util.put(o, "bt", Settings.Global.getInt(app.getContentResolver(), Settings.Global.BLUETOOTH_ON, 0) != 0);
        Util.put(o, "shizuku", Shell.state(app));
        NotificationManager nm = app.getSystemService(NotificationManager.class);
        int filter = nm == null ? NotificationManager.INTERRUPTION_FILTER_ALL : nm.getCurrentInterruptionFilter();
        Util.put(o, "dnd", filter > NotificationManager.INTERRUPTION_FILTER_ALL);
        Util.put(o, "canWrite", Settings.System.canWrite(app));
        try {
            int b = Settings.System.getInt(app.getContentResolver(), Settings.System.SCREEN_BRIGHTNESS);
            Util.put(o, "brightness", b / 255.0);
            Util.put(o, "autoBrightness", Settings.System.getInt(app.getContentResolver(), Settings.System.SCREEN_BRIGHTNESS_MODE)
                    == Settings.System.SCREEN_BRIGHTNESS_MODE_AUTOMATIC);
        } catch (Settings.SettingNotFoundException ignored) {
        }
        AudioManager am = app.getSystemService(AudioManager.class);
        if (am != null) {
            int max = am.getStreamMaxVolume(AudioManager.STREAM_MUSIC);
            Util.put(o, "volume", max > 0 ? am.getStreamVolume(AudioManager.STREAM_MUSIC) / (double) max : 0);
        }
        Util.put(o, "lights", app.store.str("stickLights"));
        Util.put(o, "lightsSupported", Lights.supported());
        Util.put(o, "music", app.store.bool("themeMusic"));
        Util.put(o, "screenMode", Screens.bottomEnabled(app) ? "dual" : "single");
        Util.put(o, "listener", NotifListener.granted(app));
        Util.put(o, "thor", has(app, "com.odin.settings"));
        return o;
    }

    /** Runs a switch; returns the new state, with "opened" set when a settings page had to do it instead. */
    JSONObject act(String what, String value) {
        // Wi-Fi and Bluetooth run a shell command and then wait for the radio. Doing that inside the
        // WebView bridge call freezes the quick menu until it returns, so it finishes in the background.
        if (("wifi".equals(what) || "bt".equals(what)) && Shell.granted()) {
            app.io.execute(() -> {
                synchronized (radios) {
                    String opened = null;
                    try {
                        opened = toggleRadio(what);
                    } catch (Exception e) {
                        Log.w(App.TAG, "quick " + what + " failed: " + e);
                    }
                    JSONObject o = state();
                    if (opened != null) Util.put(o, "opened", opened);
                    publish(o);
                }
            });
            JSONObject pending = state();
            Util.put(pending, "pending", true);
            return pending;
        }
        String opened = null;
        try {
            switch (what) {
                case "wifi":
                case "bt":
                    opened = toggleRadio(what);
                    break;
                case "shizuku":
                    if (Shell.running()) Shell.request();
                    else opened = open(app.getPackageManager().getLaunchIntentForPackage("moe.shizuku.privileged.api"));
                    break;
                case "dnd": {
                    NotifListener l = NotifListener.I;
                    if (l == null) {
                        opened = open(new Intent(Settings.ACTION_NOTIFICATION_LISTENER_SETTINGS));
                        break;
                    }
                    boolean on = l.getCurrentInterruptionFilter() > NotificationManager.INTERRUPTION_FILTER_ALL;
                    l.requestInterruptionFilter(on ? NotificationManager.INTERRUPTION_FILTER_ALL
                            : NotificationManager.INTERRUPTION_FILTER_PRIORITY);
                    break;
                }
                case "brightness": {
                    if (!Settings.System.canWrite(app)) {
                        opened = open(new Intent(Settings.ACTION_MANAGE_WRITE_SETTINGS, Uri.parse("package:" + app.getPackageName())));
                        break;
                    }
                    double v = Math.max(0.02, Math.min(1, Double.parseDouble(value)));
                    Settings.System.putInt(app.getContentResolver(), Settings.System.SCREEN_BRIGHTNESS_MODE,
                            Settings.System.SCREEN_BRIGHTNESS_MODE_MANUAL);
                    Settings.System.putInt(app.getContentResolver(), Settings.System.SCREEN_BRIGHTNESS, (int) Math.round(v * 255));
                    break;
                }
                case "autoBrightness": {
                    if (!Settings.System.canWrite(app)) {
                        opened = open(new Intent(Settings.ACTION_MANAGE_WRITE_SETTINGS, Uri.parse("package:" + app.getPackageName())));
                        break;
                    }
                    boolean auto = Settings.System.getInt(app.getContentResolver(), Settings.System.SCREEN_BRIGHTNESS_MODE, 0)
                            == Settings.System.SCREEN_BRIGHTNESS_MODE_AUTOMATIC;
                    Settings.System.putInt(app.getContentResolver(), Settings.System.SCREEN_BRIGHTNESS_MODE,
                            auto ? Settings.System.SCREEN_BRIGHTNESS_MODE_MANUAL : Settings.System.SCREEN_BRIGHTNESS_MODE_AUTOMATIC);
                    break;
                }
                case "volume": {
                    AudioManager am = app.getSystemService(AudioManager.class);
                    int max = am.getStreamMaxVolume(AudioManager.STREAM_MUSIC);
                    double v = Math.max(0, Math.min(1, Double.parseDouble(value)));
                    am.setStreamVolume(AudioManager.STREAM_MUSIC, (int) Math.round(v * max), 0);
                    break;
                }
                case "lights": {
                    String cur = app.store.str("stickLights");
                    String next = value != null && !value.isEmpty() ? value : "theme".equals(cur) ? "media" : "media".equals(cur) ? "off" : "theme";
                    app.store.put("stickLights", next);
                    app.lights.themeChanged();
                    break;
                }
                case "music":
                    app.store.put("themeMusic", !app.store.bool("themeMusic"));
                    app.themeMusic.settingsChanged();
                    break;
                case "android":
                    opened = open(new Intent(Settings.ACTION_SETTINGS));
                    break;
                case "thor": {
                    Intent i = app.getPackageManager().getLaunchIntentForPackage("com.odin.settings");
                    opened = open(i != null ? i : new Intent(Settings.ACTION_SETTINGS));
                    break;
                }
                case "listener":
                    opened = open(new Intent(Settings.ACTION_NOTIFICATION_LISTENER_SETTINGS));
                    break;
                case "internet":
                    opened = open(new Intent(Settings.Panel.ACTION_INTERNET_CONNECTIVITY));
                    break;
                default:
                    break;
            }
        } catch (Exception e) {
            Log.w(App.TAG, "quick " + what + " failed: " + e);
        }
        JSONObject o = state();
        if (opened != null) Util.put(o, "opened", opened);
        return o;
    }

    /** Switches Wi-Fi or Bluetooth. Null when the radio changed; otherwise why a settings page was opened. */
    private String toggleRadio(String what) {
        if ("wifi".equals(what)) {
            WifiManager wm = app.getApplicationContext().getSystemService(WifiManager.class);
            boolean on = wm != null && wm.isWifiEnabled();
            String r = shell("cmd wifi set-wifi-enabled " + (on ? "disabled" : "enabled"));
            if (r != null) return r.equals("asked") ? r : open(new Intent(Settings.Panel.ACTION_WIFI));
            settle(() -> wm.isWifiEnabled() != on);
            return null;
        }
        boolean on = Settings.Global.getInt(app.getContentResolver(), Settings.Global.BLUETOOTH_ON, 0) != 0;
        String r = shell("cmd bluetooth_manager " + (on ? "disable" : "enable"));
        if (r != null) return r.equals("asked") ? r : open(new Intent(Settings.ACTION_BLUETOOTH_SETTINGS));
        settle(() -> (Settings.Global.getInt(app.getContentResolver(), Settings.Global.BLUETOOTH_ON, 0) != 0) != on);
        return null;
    }

    /** The quick menu is open on one of the screens; tell that page the switch finished. */
    private void publish(JSONObject o) {
        String js = "if(window.QuickPanel&&QuickPanel.open)QuickPanel.apply(" + JSONObject.quote(o.toString()) + ")";
        MainActivity m = app.top;
        if (m != null) m.js(js);
        BottomActivity b = app.bottom;
        if (b != null) b.js(js);
    }

    /** Runs a command as the shell user. Null when it ran; "asked" when Shizuku's permission dialog is up instead;
     *  "none" when Shizuku can't help. */
    private String shell(String cmd) {
        if (Shell.granted()) {
            try {
                Shell.Result r = Shell.run(cmd, 6000);
                if (r.code == 0) return null;
                Log.w(App.TAG, "quick: " + cmd + " -> " + r.code + " " + r.err.trim());
            } catch (Exception e) {
                Log.w(App.TAG, "quick: " + cmd + ": " + e);
            }
            return "none";
        }
        if (Shell.running()) {
            Shell.request();
            return "asked";
        }
        return "none";
    }

    /** The radios take a moment to switch; wait (up to 2 s) so the panel shows the new state. */
    private static void settle(java.util.function.BooleanSupplier done) {
        for (int i = 0; i < 20; i++) {
            try {
                if (done.getAsBoolean()) return;
                Thread.sleep(100);
            } catch (Exception e) {
                return;
            }
        }
    }

    private String open(Intent i) {
        if (i == null) return null;
        try {
            app.opening(true, false);
            app.startActivity(i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK), Screens.top());
            return i.getAction() == null ? "settings" : i.getAction();
        } catch (Exception e) {
            app.back(true);
            return null;
        }
    }

    static boolean has(Context c, String pkg) {
        return c.getPackageManager().getLaunchIntentForPackage(pkg) != null;
    }
}
