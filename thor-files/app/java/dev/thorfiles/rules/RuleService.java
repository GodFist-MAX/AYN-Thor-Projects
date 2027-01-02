package dev.thorfiles.rules;

import android.app.job.JobParameters;
import android.app.job.JobService;

import dev.thorfiles.fs.StopSwitch;
import dev.thorfiles.ui.Work;

import java.util.HashMap;
import java.util.Map;

/** Android starts this when a rule is due, also while nothing of the app shows. */
public final class RuleService extends JobService {
    private final Map<Integer, StopSwitch> stops = new HashMap<>();

    @Override
    public boolean onStartJob(JobParameters p) {
        int id = p.getJobId();
        StopSwitch stop = new StopSwitch();
        stops.put(id, stop);
        Timer.RUNNING.add(id);
        Work.run(() -> {
            try {
                Timer.come(p.getExtras().getString(Timer.RULE, ""), stop);
            } finally {
                Timer.RUNNING.remove(id);
                // First the next time and then the end, because Android can end the app right after that.
                Timer.planNow(id);
                jobFinished(p, false);
            }
        });
        return true;
    }

    @Override
    public boolean onStopJob(JobParameters p) {
        StopSwitch stop = stops.remove(p.getJobId());
        if (stop != null) stop.stop();
        // If the app ends before it has planned the next time, Android comes again by itself.
        return p.getStopReason() != JobParameters.STOP_REASON_CANCELLED_BY_APP;
    }
}
