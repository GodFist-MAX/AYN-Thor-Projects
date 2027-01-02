package dev.thorfiles.rules;

import android.app.job.JobInfo;
import android.app.job.JobScheduler;
import android.content.ComponentName;
import android.content.Context;
import android.net.NetworkCapabilities;
import android.net.NetworkRequest;
import android.os.PersistableBundle;
import android.util.Log;

import dev.thorfiles.app.Deck;
import dev.thorfiles.fs.Stop;
import dev.thorfiles.fs.StoppedException;
import dev.thorfiles.ui.Work;

import java.io.IOException;
import java.time.ZoneId;
import java.util.Collections;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicBoolean;

/** Has Android start the app when a rule is due. Each rule has one job there for its next time. */
final class Timer {
    static final String RULE = "rule";
    private static final String PLAN = "plan";
    private static final long QUARTER = 15 * 60_000;

    /** The jobs that are running. Planning one of them anew ends it. */
    static final Set<Integer> RUNNING = ConcurrentHashMap.newKeySet();
    /** Whatever the stored state of a rule says, it doesn't run before this time. Otherwise a full storage would make it run in a loop. */
    private static final Map<String, Long> WAITS = new ConcurrentHashMap<>();
    private static final AtomicBoolean ASKED = new AtomicBoolean();

    private Timer() {
    }

    /** Something has changed, so the jobs may have to change too. From any thread. */
    static void plan() {
        if (ASKED.compareAndSet(false, true)) Work.run(() -> {
            ASKED.set(false);
            planNow(0);
        });
    }

    /** Somebody has set the rule anew, so nothing holds it back any more. */
    static void fresh(String rule) {
        WAITS.remove(rule);
    }

    /** Until when nothing starts the rule. A time further away is from a clock that was ahead. */
    private static long waits(String rule, long now) {
        long until = WAITS.getOrDefault(rule, 0L);
        return until > now + QUARTER ? 0 : until;
    }

    private static int number(String rule) {
        return 0x40000000 | (int) (Long.parseLong(rule, 16) & 0x3fffffff);
    }

    /**
     * Ending is the job that is about to end, or 0. It counts as gone, also if its time is still the same: when the clock
     * was set back, a job comes before the time that it was planned for.
     */
    static synchronized void planNow(int ending) {
        Context c = Deck.context();
        JobScheduler jobs = c.getSystemService(JobScheduler.class);
        ComponentName service = new ComponentName(c, RuleService.class);
        try {
            Map<Integer, String> there = new HashMap<>();
            for (JobInfo j : jobs.getAllPendingJobs()) if (j.getService().equals(service)) there.put(j.getId(), j.getId() == ending ? "" : j.getExtras().getString(PLAN, ""));
            List<Rule> rules = Rules.PREFS.is(Rules.RUN, true) ? Rules.STORE.rules() : Collections.emptyList();
            for (Rule r : rules) {
                if (!r.runs()) continue;
                String before = there.remove(number(r.id));
                if (!RUNNING.contains(number(r.id))) plan(r, before, jobs, service);
            }
            // Rules that are gone or switched off. If one of them is running, this ends it.
            for (int id : there.keySet()) jobs.cancel(id);
        } catch (IOException | RuntimeException e) {
            Log.e("FileDeck", "The rules can't be planned", e);
        }
    }

    private static void plan(Rule r, String before, JobScheduler jobs, ComponentName service) throws IOException {
        long now = System.currentTimeMillis();
        Health h = Rules.STORE.health(r.id);
        if (h.last == 0) {
            h.last = now;
            Rules.STORE.health(r.id, h);
        }
        long due = Math.max(h.due(r, now, ZoneId.systemDefault()), waits(r.id, now));
        boolean far = Rules.far(r);
        String plan = due + (r.when.charging ? " charging" : "") + (far ? r.when.wifi ? " wifi" : " network" : "");
        if (plan.equals(before)) return;
        PersistableBundle extras = new PersistableBundle();
        extras.putString(RULE, r.id);
        extras.putString(PLAN, plan);
        JobInfo.Builder b = new JobInfo.Builder(number(r.id), service).setMinimumLatency(Math.max(0, due - now)).setRequiresCharging(r.when.charging).setPersisted(true).setExtras(extras);
        if (!far) {
            jobs.schedule(b.build());
            return;
        }
        // Any network will do, also one without internet: the server may stand in the next room.
        NetworkRequest.Builder n = new NetworkRequest.Builder().removeCapability(NetworkCapabilities.NET_CAPABILITY_NOT_VPN);
        if (r.when.wifi) n.addCapability(NetworkCapabilities.NET_CAPABILITY_NOT_METERED);
        try {
            jobs.schedule(b.setRequiredNetwork(n.build()).build());
        } catch (SecurityException e) {
            // An Android that wants a permission for this. The run finds out by itself whether there is a network.
            jobs.schedule(b.setRequiredNetwork(null).build());
        }
    }

    /** A job has started: runs its rule, if it is due. Android may come early, and the rule may be another one by now. */
    static void come(String id, Stop stop) {
        long now = System.currentTimeMillis();
        try {
            Rule r = Rules.STORE.rule(id);
            if (r == null || !r.runs() || !Rules.PREFS.is(Rules.RUN, true) || waits(id, now) > now) return;
            if (Rules.STORE.health(id).due(r, now, ZoneId.systemDefault()) > now) return;
            WAITS.put(id, now + QUARTER);
            Run run = Rules.RUNNER.run(id, stop);
            WAITS.remove(id);
            if (run != null) Rules.ran(run);
        } catch (StoppedException e) {
            // The rest goes on later.
        } catch (IOException e) {
            // The rule itself says what was wrong.
        } catch (RuntimeException | OutOfMemoryError e) {
            Log.e("FileDeck", "A rule has failed", e);
        }
    }
}
