package dev.thorfiles.app;

import dev.thorfiles.Check;
import dev.thorfiles.Test;
import dev.thorfiles.fs.EmptySource;
import dev.thorfiles.fs.SourceException;
import dev.thorfiles.fs.Sources;
import dev.thorfiles.fs.Spot;
import dev.thorfiles.fs.Stop;
import dev.thorfiles.fs.StoppedException;
import dev.thorfiles.fs.StopSwitch;

import java.io.IOException;
import java.io.RandomAccessFile;
import java.nio.channels.SeekableByteChannel;
import java.util.concurrent.atomic.AtomicInteger;

public class ObstacleTest {
    private static final AtomicInteger NEXT = new AtomicInteger();

    private static final class Box extends EmptySource {
        private final SourceException.Kind says;

        Box(String id, Box around, SourceException.Kind says) throws IOException {
            super(id + " " + NEXT.incrementAndGet(), around == null ? null : new Spot(around, "/file"));
            this.says = says;
            Sources.put(this);
            // The tab that it is open in.
            Sources.hold(this);
        }

        @Override
        public SeekableByteChannel open(String path, Stop stop) throws IOException {
            stop.check();
            if (inside() != null) inside().source.open(inside().path, stop).close();
            if (says != null) throw new SourceException(says, id());
            return new RandomAccessFile("/dev/null", "r").getChannel();
        }
    }

    private static String asked(Box b) throws IOException {
        SourceException first = null;
        try {
            b.open("/x", Stop.NEVER);
        } catch (SourceException e) {
            first = e;
        }
        Obstacle o = Obstacle.find(b, first, Stop.NEVER);
        Check.same(o.source.id(), o.why.getMessage(), "what it says is its own");
        return Sources.prefix(o.source.id());
    }

    @Test
    public void asksAboutTheOutermostFirst() throws IOException {
        Box vault = new Box("vault", null, SourceException.Kind.LOCKED), open = new Box("open", null, null);
        Box server = new Box("server", null, SourceException.Kind.SIGN_IN);
        Check.same("vault", asked(vault));
        Check.same("vault", asked(new Box("a", vault, SourceException.Kind.LOCKED)), "both need a password");
        Check.same("vault", asked(new Box("b", new Box("a", vault, null), null)), "two archives further in");
        Check.same("server", asked(new Box("a", server, SourceException.Kind.LOCKED)));
        Check.same("a", asked(new Box("a", open, SourceException.Kind.LOCKED)), "the vault is open by now");
        Check.same("a", asked(new Box("b", new Box("a", open, SourceException.Kind.LOCKED), SourceException.Kind.LOCKED)));
        Check.same("b", asked(new Box("b", new Box("a", open, null), SourceException.Kind.LOCKED)));
    }

    @Test
    public void asksAboutTheSourceItselfWhenAnotherOneIsBroken() throws IOException {
        Box gone = new Box("card", null, SourceException.Kind.OFFLINE), zip = new Box("zip", gone, null);
        SourceException why = new SourceException(SourceException.Kind.LOCKED, "zip");
        Obstacle o = Obstacle.find(zip, why, Stop.NEVER);
        Check.that(o.source == zip && o.why == why, "the one that was asked for");
    }

    @Test
    public void canBeStopped() throws IOException {
        StopSwitch stop = new StopSwitch();
        stop.stop();
        Box zip = new Box("zip", new Box("server", null, null), null);
        Check.fails(StoppedException.class, () -> Obstacle.find(zip, new SourceException(SourceException.Kind.LOCKED, "zip"), stop));
    }

    @Test
    public void isOnlyWhatTheUserCanSolve() {
        for (SourceException.Kind k : SourceException.Kind.values()) {
            boolean asks = k == SourceException.Kind.LOCKED || k == SourceException.Kind.SIGN_IN;
            Check.same(asks, Obstacle.is(new SourceException(k, "")), k.name());
        }
        Check.that(!Obstacle.is(new IOException("")), "anything else");
        Check.that(!Obstacle.is(null), "nothing");
    }
}
