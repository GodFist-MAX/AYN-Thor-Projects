package dev.anideck.app;

import android.media.MediaCodec;
import android.media.MediaExtractor;
import android.media.MediaFormat;
import android.media.MediaMuxer;

import java.io.File;
import java.io.FileDescriptor;
import java.io.FileOutputStream;
import java.io.IOException;
import java.nio.ByteBuffer;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;

/**
 * Copies the video and audio of downloaded HLS segments (MPEG-TS or fragmented MP4, the audio
 * possibly in its own file), or of a finished download, into a plain MP4 or an MKV without
 * re-encoding, so any player can open it. The MKV also carries the episode's subtitles.
 */
final class Remux {
    /** A timestamp this far behind the last one is a splice (EXT-X-DISCONTINUITY), not B-frame reordering. */
    private static final long JUMP_US = 1_000_000;
    private static final Map<String, String> MKV_AUDIO = Map.of(MediaFormat.MIMETYPE_AUDIO_AAC, "A_AAC",
            MediaFormat.MIMETYPE_AUDIO_MPEG, "A_MPEG/L3", MediaFormat.MIMETYPE_AUDIO_AC3, "A_AC3", MediaFormat.MIMETYPE_AUDIO_EAC3, "A_EAC3");

    interface Progress {
        /** Fraction of the input done; false to stop. */
        boolean at(double fraction);
    }

    /** What a remux reads: a file of downloaded segments, or a finished download's descriptor. */
    interface Source {
        void open(MediaExtractor ex) throws IOException;
    }

    /** Where the samples go: Android's MP4 muxer or {@link Mkv}. */
    private interface Sink {
        int add(MediaFormat format) throws IOException;

        void start() throws IOException;

        void write(int track, ByteBuffer buf, MediaCodec.BufferInfo info) throws IOException;

        void stop() throws IOException;

        void release();
    }

    private static final class Track {
        MediaExtractor ex;
        int index, out, rate;
        long offset, last = Long.MIN_VALUE, step, lastFrame = Long.MIN_VALUE;
        boolean done, aac;
    }

    private Remux() {
    }

    static Source file(File f) {
        return ex -> ex.setDataSource(f.getPath());
    }

    static Source fd(FileDescriptor fd) {
        return ex -> ex.setDataSource(fd);
    }

    /** Throws when Android's MP4 muxer can't take a track (the caller keeps the TS instead). */
    static void toMp4(List<File> inputs, FileDescriptor out, Progress progress) throws IOException {
        List<Source> in = new ArrayList<>();
        for (File f : inputs) in.add(file(f));
        copy(in, new Mp4(out), progress);
    }

    /** An MKV with the subtitle tracks too. Throws Mkv.Unsupported for video or sound it can't hold (H.264 and AAC, MP3, AC-3 go). */
    static void toMkv(List<Source> inputs, List<Mkv.TextTrack> texts, FileDescriptor out, Progress progress) throws IOException {
        try (FileOutputStream o = new FileOutputStream(out)) {
            copy(inputs, new MkvSink(new Mkv(o.getChannel()), texts), progress);
        }
    }

    private static void copy(List<Source> inputs, Sink sink, Progress progress) throws IOException {
        List<Track> tracks = new ArrayList<>();
        List<MediaExtractor> extractors = new ArrayList<>();
        try {
            boolean video = false, audio = false;
            for (Source s : inputs) {
                MediaExtractor ex = new MediaExtractor();
                extractors.add(ex);
                s.open(ex);
                for (int i = 0; i < ex.getTrackCount(); i++) {
                    MediaFormat fmt = ex.getTrackFormat(i);
                    String mime = fmt.getString(MediaFormat.KEY_MIME);
                    if (mime == null) continue;
                    boolean isVideo = mime.startsWith("video/"), isAudio = mime.startsWith("audio/");
                    if ((isVideo && video) || (isAudio && audio) || (!isVideo && !isAudio)) continue;
                    Track t = new Track();
                    t.ex = ex;
                    t.index = i;
                    t.step = isVideo ? 33_000 : 21_000;
                    t.aac = MediaFormat.MIMETYPE_AUDIO_AAC.equals(mime);
                    t.rate = fmt.containsKey(MediaFormat.KEY_SAMPLE_RATE) ? fmt.getInteger(MediaFormat.KEY_SAMPLE_RATE) : 0;
                    tracks.add(t);
                    ex.selectTrack(i);
                    if (isVideo) video = true;
                    else audio = true;
                }
            }
            if (!video) throw new IOException("no video track");
            for (Track t : tracks) t.out = sink.add(t.ex.getTrackFormat(t.index));
            sink.start();
            long end = 1;
            for (Track t : tracks) {
                MediaFormat fmt = t.ex.getTrackFormat(t.index);
                if (fmt.containsKey(MediaFormat.KEY_DURATION)) end = Math.max(end, fmt.getLong(MediaFormat.KEY_DURATION));
            }
            ByteBuffer buf = ByteBuffer.allocateDirect(16 << 20);
            MediaCodec.BufferInfo info = new MediaCodec.BufferInfo();
            long n = 0, first = Long.MIN_VALUE;
            while (true) {
                // Each extractor gives its file's samples in order; between files, the earliest goes first.
                Track next = null;
                long nextTime = Long.MAX_VALUE;
                for (MediaExtractor ex : extractors) {
                    int ti = ex.getSampleTrackIndex();
                    Track t = ti < 0 ? null : find(tracks, ex, ti);
                    if (t == null) continue;
                    long time = ex.getSampleTime();
                    if (time + t.offset < nextTime) {
                        next = t;
                        nextTime = time + t.offset;
                    }
                }
                if (next == null) break;
                MediaExtractor ex = next.ex;
                int size = ex.readSampleData(buf, 0);
                if (size < 0) {
                    ex.advance();
                    continue;
                }
                long time = ex.getSampleTime() + next.offset;
                if (next.last != Long.MIN_VALUE && time < next.last - JUMP_US) {
                    next.offset += next.last + next.step - time;
                    time = next.last + next.step;
                }
                if (next.last != Long.MIN_VALUE && time > next.last) next.step = Math.max(1000, Math.min(next.step, time - next.last));
                next.last = Math.max(next.last, time);
                int flags = (ex.getSampleFlags() & MediaExtractor.SAMPLE_FLAG_SYNC) != 0 ? MediaCodec.BUFFER_FLAG_KEY_FRAME : 0;
                info.set(0, size, Math.max(0, time), flags);
                if (!next.aac || !writeAdts(sink, next, buf, size, Math.max(0, time), info)) sink.write(next.out, buf, info);
                ex.advance();
                if (first == Long.MIN_VALUE) first = time;
                if (++n % 400 == 0 && progress != null && !progress.at(Math.min(1, (double) (time - first) / end))) {
                    throw new IOException("canceled");
                }
            }
            if (n == 0) throw new IOException("no samples");
            sink.stop();
        } catch (IllegalStateException | IllegalArgumentException e) {
            throw new IOException("remux: " + e.getMessage(), e);
        } finally {
            sink.release();
            for (MediaExtractor ex : extractors) ex.release();
        }
    }

    /**
     * MPEG-TS hands AAC over as ADTS frames, several to a sample; MP4 and MKV want each frame on its own without
     * its header, or players can't decode it. False when the sample isn't a run of whole ADTS frames.
     */
    private static boolean writeAdts(Sink sink, Track t, ByteBuffer buf, int size, long time, MediaCodec.BufferInfo info) throws IOException {
        if (t.rate <= 0) return false;
        List<int[]> frames = new ArrayList<>(); // {start, length, header length, raw blocks}
        int pos = 0;
        while (pos + 7 <= size) {
            int b1 = buf.get(pos + 1) & 0xFF;
            if ((buf.get(pos) & 0xFF) != 0xFF || (b1 & 0xF6) != 0xF0) return false;
            int header = (b1 & 1) != 0 ? 7 : 9;
            int len = ((buf.get(pos + 3) & 0x03) << 11) | ((buf.get(pos + 4) & 0xFF) << 3) | ((buf.get(pos + 5) & 0xFF) >>> 5);
            if (len <= header || pos + len > size) return false;
            frames.add(new int[] {pos, len, header, (buf.get(pos + 6) & 0x03) + 1});
            pos += len;
        }
        if (pos != size || frames.isEmpty()) return false;
        long samples = 0;
        for (int[] f : frames) {
            // The muxer wants each track's times to rise, and TS timestamps can jitter back a little.
            long at = Math.max(time + samples * 1_000_000L / t.rate, t.lastFrame + 1);
            info.set(f[0] + f[2], f[1] - f[2], at, MediaCodec.BUFFER_FLAG_KEY_FRAME);
            sink.write(t.out, buf, info);
            t.lastFrame = at;
            samples += 1024L * f[3];
        }
        return true;
    }

    private static Track find(List<Track> tracks, MediaExtractor ex, int index) {
        for (Track t : tracks) if (t.ex == ex && t.index == index) return t;
        return null;
    }

    // ---- checks ----

    /** The longest track's length in microseconds, or 0 when the file can't be read. */
    static long duration(Source s) {
        MediaExtractor ex = new MediaExtractor();
        try {
            s.open(ex);
            long d = 0;
            for (int i = 0; i < ex.getTrackCount(); i++) {
                MediaFormat f = ex.getTrackFormat(i);
                if (f.containsKey(MediaFormat.KEY_DURATION)) d = Math.max(d, f.getLong(MediaFormat.KEY_DURATION));
            }
            return d;
        } catch (IOException | RuntimeException e) {
            return 0;
        } finally {
            ex.release();
        }
    }

    /**
     * Whether a file just written opens with video that reads at the start and after a seek to the middle, and
     * lasts about as long as expected (expectUs 0: any length). The last check before it replaces anything.
     */
    static boolean plays(Source s, long expectUs) {
        MediaExtractor ex = new MediaExtractor();
        try {
            s.open(ex);
            int video = -1;
            long d = 0;
            for (int i = 0; i < ex.getTrackCount(); i++) {
                MediaFormat f = ex.getTrackFormat(i);
                String mime = f.getString(MediaFormat.KEY_MIME);
                if (video < 0 && mime != null && mime.startsWith("video/")) video = i;
                if (f.containsKey(MediaFormat.KEY_DURATION)) d = Math.max(d, f.getLong(MediaFormat.KEY_DURATION));
            }
            if (video < 0 || (expectUs > 0 && Math.abs(d - expectUs) > Math.max(3_000_000, expectUs / 50))) return false;
            ex.selectTrack(video);
            ByteBuffer buf = ByteBuffer.allocate(8 << 20);
            if (ex.readSampleData(buf, 0) <= 0) return false;
            ex.seekTo(d / 2, MediaExtractor.SEEK_TO_PREVIOUS_SYNC);
            long t = ex.getSampleTime();
            return ex.readSampleData(buf, 0) > 0 && t >= 0 && t <= d / 2 + 1_000_000;
        } catch (IOException | RuntimeException e) {
            return false;
        } finally {
            ex.release();
        }
    }

    // ---- sinks ----

    private static final class Mp4 implements Sink {
        private final MediaMuxer mux;
        private boolean started;

        Mp4(FileDescriptor out) throws IOException {
            mux = new MediaMuxer(out, MediaMuxer.OutputFormat.MUXER_OUTPUT_MPEG_4);
        }

        @Override public int add(MediaFormat format) {
            return mux.addTrack(format);
        }

        @Override public void start() {
            mux.start();
            started = true;
        }

        @Override public void write(int track, ByteBuffer buf, MediaCodec.BufferInfo info) {
            mux.writeSampleData(track, buf, info);
        }

        @Override public void stop() {
            started = false;
            mux.stop();
        }

        @Override public void release() {
            try {
                if (started) mux.stop();
            } catch (IllegalStateException ignored) {
                // Already failing; the caller deletes the file.
            }
            mux.release();
        }
    }

    private static final class MkvSink implements Sink {
        private final Mkv mkv;
        private final List<Mkv.TextTrack> texts;
        private byte[] tmp = new byte[1 << 20];

        MkvSink(Mkv mkv, List<Mkv.TextTrack> texts) {
            this.mkv = mkv;
            this.texts = texts;
        }

        @Override public int add(MediaFormat f) throws IOException {
            String mime = f.getString(MediaFormat.KEY_MIME);
            if (MediaFormat.MIMETYPE_VIDEO_AVC.equals(mime)) {
                if (!f.containsKey(MediaFormat.KEY_WIDTH) || !f.containsKey(MediaFormat.KEY_HEIGHT)) throw new Mkv.Unsupported("video without a size");
                return mkv.addAvc(bytes(f, "csd-0"), bytes(f, "csd-1"), f.getInteger(MediaFormat.KEY_WIDTH), f.getInteger(MediaFormat.KEY_HEIGHT));
            }
            String codec = mime == null ? null : MKV_AUDIO.get(mime);
            if (codec == null) throw new Mkv.Unsupported(mime == null ? "a track without a type" : mime);
            byte[] config = bytes(f, "csd-0");
            if ("A_AAC".equals(codec) && config == null) throw new Mkv.Unsupported("AAC without its config");
            if (!f.containsKey(MediaFormat.KEY_SAMPLE_RATE)) throw new Mkv.Unsupported("sound without a sample rate");
            String lang = f.containsKey(MediaFormat.KEY_LANGUAGE) ? f.getString(MediaFormat.KEY_LANGUAGE) : null;
            return mkv.addAudio(codec, "A_AAC".equals(codec) ? config : null, f.getInteger(MediaFormat.KEY_SAMPLE_RATE),
                    f.containsKey(MediaFormat.KEY_CHANNEL_COUNT) ? f.getInteger(MediaFormat.KEY_CHANNEL_COUNT) : 2,
                    lang == null || lang.isEmpty() ? null : SubText.language(lang));
        }

        @Override public void start() throws IOException {
            for (Mkv.TextTrack t : texts) mkv.addText(t);
            mkv.start();
        }

        @Override public void write(int track, ByteBuffer buf, MediaCodec.BufferInfo info) throws IOException {
            if (tmp.length < info.size) tmp = new byte[info.size + (info.size >> 1)];
            ByteBuffer b = buf.duplicate();
            b.clear();
            b.position(info.offset);
            b.get(tmp, 0, info.size);
            mkv.sample(track, tmp, 0, info.size, info.presentationTimeUs, (info.flags & MediaCodec.BUFFER_FLAG_KEY_FRAME) != 0);
        }

        @Override public void stop() throws IOException {
            mkv.finish();
        }

        @Override public void release() {
        }

        private static byte[] bytes(MediaFormat f, String key) {
            ByteBuffer b = f.containsKey(key) ? f.getByteBuffer(key) : null;
            if (b == null) return null;
            byte[] out = new byte[b.remaining()];
            b.duplicate().get(out);
            return out;
        }
    }
}
