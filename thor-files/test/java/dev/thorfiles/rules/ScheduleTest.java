package dev.thorfiles.rules;

import dev.thorfiles.Check;
import dev.thorfiles.Test;

import java.time.DayOfWeek;
import java.time.LocalDateTime;
import java.time.ZoneId;
import java.util.Arrays;

/** When a rule is due. */
public class ScheduleTest {
    private static final ZoneId BERLIN = ZoneId.of("Europe/Berlin");

    private static long at(String time) {
        return LocalDateTime.parse(time).atZone(BERLIN).toInstant().toEpochMilli();
    }

    private static Schedule daily(int hour, int minute, DayOfWeek... days) {
        Schedule s = new Schedule();
        s.kind = Schedule.Kind.TIME;
        s.time = hour * 60 + minute;
        s.days.clear();
        s.days.addAll(Arrays.asList(days));
        return s;
    }

    @Test
    public void runsAgainAfterSomeTime() {
        Schedule s = new Schedule();
        Check.same(-1L, s.after(1000, BERLIN), "by hand");
        s.kind = Schedule.Kind.EVERY;
        s.every = 15;
        Check.same(1000L + 15 * 60_000, s.after(1000, BERLIN));
    }

    @Test
    public void runsAtATimeOfTheDay() {
        Schedule s = daily(3, 0, DayOfWeek.values());
        Check.same(at("2027-01-02T03:00"), s.after(at("2027-01-01T12:00"), BERLIN), "the next morning");
        Check.same(at("2027-01-01T03:00"), s.after(at("2027-01-01T02:59"), BERLIN), "in a minute");
        Check.same(at("2027-01-02T03:00"), s.after(at("2027-01-01T03:00"), BERLIN), "not twice at the same time");
    }

    @Test
    public void runsOnSomeDays() {
        // January 1, 2027 is a Friday.
        Schedule s = daily(20, 30, DayOfWeek.MONDAY, DayOfWeek.FRIDAY);
        Check.same(at("2027-01-01T20:30"), s.after(at("2027-01-01T12:00"), BERLIN));
        Check.same(at("2027-01-04T20:30"), s.after(at("2027-01-01T20:30"), BERLIN));
        Check.same(at("2027-01-08T20:30"), s.after(at("2027-01-04T20:31"), BERLIN));
        Check.same(at("2027-01-08T20:30"), daily(20, 30, DayOfWeek.FRIDAY).after(at("2027-01-01T20:30"), BERLIN), "once a week");
        Check.same(-1L, daily(20, 30).after(at("2027-01-01T20:30"), BERLIN), "no day at all");
    }

    /** On March 28, 2027 there is no 2:30 in Berlin, and on October 31 it comes twice. */
    @Test
    public void knowsWhenClocksChange() {
        Schedule s = daily(2, 30, DayOfWeek.values());
        long spring = s.after(at("2027-03-27T12:00"), BERLIN);
        Check.same(at("2027-03-28T03:30"), spring);
        Check.same(at("2027-03-29T02:30"), s.after(spring, BERLIN));
        long autumn = s.after(at("2027-10-30T12:00"), BERLIN);
        Check.same(at("2027-10-31T02:30"), autumn);
        Check.same(at("2027-11-01T02:30"), s.after(autumn, BERLIN), "only once that night");
    }

    /** The clock was years ahead at the last time, for example because the battery had been empty. */
    @Test
    public void survivesAWrongClock() {
        Schedule s = daily(3, 0, DayOfWeek.values());
        Check.same(at("2027-01-02T03:00"), s.next(at("2031-01-01T00:00"), at("2027-01-01T12:00"), BERLIN));
        s.kind = Schedule.Kind.EVERY;
        Check.same(at("2027-01-01T13:00"), s.next(at("2031-01-01T00:00"), at("2027-01-01T12:00"), BERLIN));
    }

    @Test
    public void keepsASchedule() {
        Schedule s = daily(3, 5, DayOfWeek.SUNDAY, DayOfWeek.TUESDAY);
        s.wifi = true;
        s.every = 360;
        Check.same(s.write(), s.copy().write());
        Check.same(Arrays.asList(s.kind, s.time, s.days, true, false, 360), Arrays.asList(s.copy().kind, s.copy().time, s.copy().days, s.copy().wifi, s.copy().charging, s.copy().every));
        Check.same(0, daily(3, 5).copy().days.size(), "no day stays no day");
        Check.same(Schedule.Kind.HAND, Schedule.read("").kind);
        Check.same(15, Schedule.read("EVERY 1 0 d1 false false").every, "never more often than Android can");
        Check.same(Schedule.Kind.HAND, Schedule.read("SOON 1 0 d1 false false").kind);
    }

    @Test
    public void tellsASchedule() {
        Schedule s = new Schedule();
        Check.same("Only when you run it", Words.when(s));
        s.kind = Schedule.Kind.EVERY;
        for (Object[] e : new Object[][] {{15, "Every 15 minutes"}, {60, "Every hour"}, {360, "Every 6 hours"}, {1440, "Every day"}, {2880, "Every 2 days"}, {10_080, "Every week"}, {20_160, "Every 2 weeks"},
                {90, "Every 90 minutes"}}) {
            s.every = (int) e[0];
            Check.same(e[1], Words.when(s));
        }
        s = daily(3, 0, DayOfWeek.values());
        s.charging = s.wifi = true;
        Check.that(Words.when(s).startsWith("Every day at 3:00") && Words.when(s).endsWith(", while charging, on Wi-Fi"), Words.when(s));
        Check.that(Words.when(daily(3, 0, DayOfWeek.MONDAY, DayOfWeek.FRIDAY)).startsWith("Mon and Fri at 3:00"), Words.when(daily(3, 0, DayOfWeek.MONDAY, DayOfWeek.FRIDAY)));
    }

    /** The next time of a rule: its schedule, or earlier if something went wrong. */
    @Test
    public void knowsWhenARuleIsDue() {
        Rule r = new Rule();
        Health h = new Health();
        h.last = 1_800_000_000_000L;
        long now = h.last + 60_000, hour = 3_600_000;
        Check.same(-1L, h.due(r, now, BERLIN), "only the user runs it");
        Check.same("Only when you run it", Words.state(r, h, now, BERLIN));
        r.when.kind = Schedule.Kind.EVERY;
        Check.same(-1L, h.due(r, now, BERLIN), "it is off");
        Check.same("Off. Every hour", Words.state(r, h, now, BERLIN));
        r.on = true;
        Check.same(h.last + hour, h.due(r, now, BERLIN));
        Check.that(Words.state(r, h, now, BERLIN).startsWith("Every hour. Next: to"), Words.state(r, h, now, BERLIN));
        h.retry = h.last + hour / 4;
        Check.same(h.retry, h.due(r, now, BERLIN), "it tries again");
        h.retry = h.last + 2 * hour;
        Check.same(h.last + hour, h.due(r, now, BERLIN), "never later than usual");
        Check.same("Every hour. Next: as soon as Android lets it", Words.state(r, h, h.last + 3 * hour, BERLIN));
    }

    @Test
    public void tellsTheNextTime() {
        long now = new java.util.GregorianCalendar(2027, 0, 1, 12, 0).getTimeInMillis(), hour = 3_600_000;
        Check.same("as soon as Android lets it", Words.next(now - 1, now));
        Check.that(Words.next(now + hour, now).startsWith("today at 1:00"), Words.next(now + hour, now));
        Check.that(Words.next(now + 12 * hour, now).startsWith("tomorrow at 12:00"), Words.next(now + 12 * hour, now));
        Check.that(Words.next(now + 36 * hour, now).startsWith("Sun at 12:00"), Words.next(now + 36 * hour, now));
        Check.that(Words.next(now + 240 * hour, now).contains("11"), Words.next(now + 240 * hour, now));
    }
}
