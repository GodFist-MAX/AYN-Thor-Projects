package dev.thorfiles.archive;

import org.tukaani.xz.ARM64Options;
import org.tukaani.xz.ARMOptions;
import org.tukaani.xz.ARMThumbOptions;
import org.tukaani.xz.DeltaOptions;
import org.tukaani.xz.FilterOptions;
import org.tukaani.xz.IA64Options;
import org.tukaani.xz.PowerPCOptions;
import org.tukaani.xz.RISCVOptions;
import org.tukaani.xz.SPARCOptions;
import org.tukaani.xz.X86Options;

import java.io.IOException;
import java.io.InputStream;

/**
 * The filters that .xz and .7z put in front of the real packing. They turn the addresses in programs around so that
 * these pack better. XZ for Java undoes them.
 */
final class Filters {
    private Filters() {
    }

    /** Undoes one filter, by its number in .xz. */
    static Decoder undo(Decoder packed, int filter, byte[] properties) throws IOException {
        if (filter == 3 ? properties.length != 1 : properties.length != 0 && properties.length != 4) {
            throw Fail.damaged("This archive is damaged: a filter has wrong settings.");
        }
        FilterOptions o = filter == 3 ? new DeltaOptions((properties[0] & 0xFF) + 1)
                : code(filter, properties.length == 0 ? 0 : (int) Feed.u32(properties, 0));
        return new Through(o.getInputStream(new DecoderStream(packed)), packed);
    }

    /** The filters for programs, each for one kind of processor. */
    private static FilterOptions code(int filter, int offset) throws IOException {
        switch (filter) {
            case 4:
                X86Options x86 = new X86Options();
                x86.setStartOffset(offset);
                return x86;
            case 5:
                PowerPCOptions power = new PowerPCOptions();
                power.setStartOffset(offset);
                return power;
            case 6:
                IA64Options itanium = new IA64Options();
                itanium.setStartOffset(offset);
                return itanium;
            case 7:
                ARMOptions arm = new ARMOptions();
                arm.setStartOffset(offset);
                return arm;
            case 8:
                ARMThumbOptions thumb = new ARMThumbOptions();
                thumb.setStartOffset(offset);
                return thumb;
            case 9:
                SPARCOptions sparc = new SPARCOptions();
                sparc.setStartOffset(offset);
                return sparc;
            case 10:
                ARM64Options arm64 = new ARM64Options();
                arm64.setStartOffset(offset);
                return arm64;
            case 11:
                RISCVOptions risc = new RISCVOptions();
                risc.setStartOffset(offset);
                return risc;
            default:
                throw Fail.unsupported("This archive uses a filter that this app doesn't know.");
        }
    }

    /** A decoder as the stream that libraries expect. */
    static final class DecoderStream extends InputStream {
        private final Decoder from;

        DecoderStream(Decoder from) {
            this.from = from;
        }

        @Override
        public int read() throws IOException {
            byte[] one = new byte[1];
            return from.read(one, 0, 1) < 0 ? -1 : one[0] & 0xFF;
        }

        @Override
        public int read(byte[] b, int off, int len) throws IOException {
            return from.read(b, off, len);
        }
    }

    /** A library's stream as a decoder. It can't be marked. */
    static final class Through extends Decoder {
        private final InputStream in;
        private final Decoder below;
        private long at;

        Through(InputStream in, Decoder below) {
            this.in = in;
            this.below = below;
        }

        @Override
        int read(byte[] b, int off, int len) throws IOException {
            int n = in.read(b, off, len);
            if (n > 0) at += n;
            return n;
        }

        @Override
        long at() {
            return at;
        }

        @Override
        public void close() throws IOException {
            below.close();
        }
    }
}
