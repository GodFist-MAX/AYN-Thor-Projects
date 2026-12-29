package dev.crosswave.launcher.cast;

import android.content.Context;
import android.net.nsd.NsdManager;
import android.net.nsd.NsdServiceInfo;
import android.net.wifi.WifiManager;
import android.os.Handler;
import android.os.Looper;
import android.util.Log;

import java.nio.charset.StandardCharsets;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * Finds Cast receivers on the Wi-Fi by mDNS (_googlecast._tcp) through NsdManager. Android resolves one service
 * at a time, so found ones wait their turn. Speaker groups and audio-only speakers are left out: they can't show
 * video. The listener hears on the main thread.
 */
public final class Discovery {
    public interface Listener {
        void devices(List<CastDevice> list);
    }

    private static final String TAG = "Cast", TYPE = "_googlecast._tcp";
    /** The TXT record's "ca" capability bits: 1 is video out. */
    private static final int VIDEO_OUT = 1;

    private final NsdManager nsd;
    private final WifiManager wifi;
    private final Handler main = new Handler(Looper.getMainLooper());
    private final Map<String, CastDevice> found = new LinkedHashMap<>(), manual = new LinkedHashMap<>();
    private final ArrayDeque<NsdServiceInfo> waiting = new ArrayDeque<>();
    private NsdManager.DiscoveryListener discovery;
    private WifiManager.MulticastLock lock;
    private boolean resolving;
    private Listener listener;

    public Discovery(Context c) {
        Context app = c.getApplicationContext();
        nsd = app.getSystemService(NsdManager.class);
        wifi = app.getSystemService(WifiManager.class);
    }

    /** Starts looking, or keeps looking, and reports the list now and whenever it changes. */
    public synchronized void start(Listener l) {
        listener = l;
        publish();
        if (discovery != null || nsd == null) return;
        try {
            lock = wifi == null ? null : wifi.createMulticastLock("cast");
            if (lock != null) {
                lock.setReferenceCounted(false);
                lock.acquire();
            }
        } catch (RuntimeException e) {
            lock = null;
        }
        discovery = new NsdManager.DiscoveryListener() {
            @Override public void onStartDiscoveryFailed(String type, int code) {
                Log.w(TAG, "discovery didn't start: " + code);
                synchronized (Discovery.this) {
                    discovery = null;
                }
            }

            @Override public void onStopDiscoveryFailed(String type, int code) {
            }

            @Override public void onDiscoveryStarted(String type) {
            }

            @Override public void onDiscoveryStopped(String type) {
            }

            @Override public void onServiceFound(NsdServiceInfo s) {
                synchronized (Discovery.this) {
                    waiting.add(s);
                    resolveNext();
                }
            }

            @Override public void onServiceLost(NsdServiceInfo s) {
                synchronized (Discovery.this) {
                    if (found.remove(s.getServiceName()) != null) publish();
                }
            }
        };
        try {
            nsd.discoverServices(TYPE, NsdManager.PROTOCOL_DNS_SD, discovery);
        } catch (RuntimeException e) {
            Log.w(TAG, "discovery: " + e);
            discovery = null;
        }
    }

    /** Stops looking. The receivers found so far stay listed. */
    public synchronized void stop() {
        listener = null;
        if (discovery != null) {
            try {
                nsd.stopServiceDiscovery(discovery);
            } catch (RuntimeException ignored) {
            }
            discovery = null;
        }
        waiting.clear();
        if (lock != null) {
            try {
                lock.release();
            } catch (RuntimeException ignored) {
            }
            lock = null;
        }
    }

    public synchronized boolean searching() {
        return discovery != null;
    }

    public synchronized List<CastDevice> devices() {
        List<CastDevice> out = new ArrayList<>(manual.values());
        out.addAll(found.values());
        return out;
    }

    public synchronized CastDevice find(String id) {
        for (CastDevice d : devices()) if (d.id.equals(id)) return d;
        return null;
    }

    /** A receiver at a known address, for tests through an adb tunnel. */
    public synchronized void add(CastDevice d) {
        manual.put(d.id, d);
        publish();
    }

    private void resolveNext() {
        if (resolving || waiting.isEmpty() || discovery == null) return;
        resolving = true;
        NsdServiceInfo s = waiting.poll();
        try {
            nsd.resolveService(s, new NsdManager.ResolveListener() {
                @Override public void onResolveFailed(NsdServiceInfo info, int code) {
                    synchronized (Discovery.this) {
                        resolving = false;
                        if (code == NsdManager.FAILURE_ALREADY_ACTIVE) {
                            main.postDelayed(() -> {
                                synchronized (Discovery.this) {
                                    waiting.add(info);
                                    resolveNext();
                                }
                            }, 300);
                        } else {
                            resolveNext();
                        }
                    }
                }

                @Override public void onServiceResolved(NsdServiceInfo info) {
                    synchronized (Discovery.this) {
                        resolving = false;
                        CastDevice d = device(info);
                        if (d != null) {
                            found.put(info.getServiceName(), d);
                            publish();
                        }
                        resolveNext();
                    }
                }
            });
        } catch (RuntimeException e) {
            resolving = false;
            Log.w(TAG, "resolve: " + e);
        }
    }

    private static CastDevice device(NsdServiceInfo info) {
        if (info.getHost() == null) return null;
        Map<String, byte[]> txt = info.getAttributes();
        String id = text(txt, "id"), name = text(txt, "fn"), model = text(txt, "md"), ca = text(txt, "ca");
        try {
            if (!ca.isEmpty() && (Integer.parseInt(ca) & VIDEO_OUT) == 0) return null;
        } catch (NumberFormatException ignored) {
        }
        if (id.isEmpty()) id = info.getServiceName();
        if (name.isEmpty()) name = model.isEmpty() ? info.getServiceName() : model;
        return new CastDevice(id, name, model, info.getHost().getHostAddress(), info.getPort());
    }

    private static String text(Map<String, byte[]> txt, String k) {
        byte[] v = txt == null ? null : txt.get(k);
        return v == null ? "" : new String(v, StandardCharsets.UTF_8);
    }

    private void publish() {
        Listener l = listener;
        if (l == null) return;
        List<CastDevice> list = devices();
        main.post(() -> l.devices(list));
    }
}
