package dev.thorfiles.net;

import com.hierynomus.msdtyp.AccessMask;
import com.hierynomus.mssmb2.SMB2CreateDisposition;
import com.hierynomus.mssmb2.SMB2CreateOptions;
import dev.thorfiles.fs.Stop;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.EnumSet;
import java.util.List;

/**
 * Asks a server for its shares: the call NetrShareEnum of [MS-SRVS] over DCE/RPC. A hostile server can answer anything,
 * so nothing is read before its length is checked.
 */
final class SmbShares {
    private static final long CALL_PIPE = 0x0011C017L;
    /** The service "srvsvc" in version 3.0, and the way to write numbers that everybody speaks. */
    private static final long[] SERVICE = {0x01d316704b324fc8L, 0x88e16ebf475a7812L, 3};
    private static final long[] FORM = {0x11c91ceb8a885d04L, 0x6048102b0008e89fL, 2};
    private static final int ASK = 0, ANSWER = 2, BIND = 11, BOUND = 12;
    private static final int HEAD = 24;
    private static final int MOST = 8 << 20;

    private SmbShares() {}

    /** The names of the shares with files, without those that the server hides. */
    static List<String> of(SmbLink link, String host, Stop stop) throws IOException {
        SmbLink.Opened pipe = link.open("IPC$", "srvsvc", EnumSet.of(AccessMask.FILE_READ_DATA, AccessMask.FILE_WRITE_DATA),
            SMB2CreateDisposition.FILE_OPEN, EnumSet.noneOf(SMB2CreateOptions.class), stop);
        try {
            byte[] bound = call(link, pipe, packet(BIND, 1, bind()), stop);
            if (bound[2] != BOUND) throw SmbLink.broken();
            return names(call(link, pipe, packet(ASK, 2, question(host)), stop));
        } finally {
            link.close(pipe);
        }
    }

    /** Sends one message. The answer can come in several parts. */
    private static byte[] call(SmbLink link, SmbLink.Opened pipe, byte[] message, Stop stop) throws IOException {
        ByteArrayOutputStream all = new ByteArrayOutputStream();
        byte[] some = link.control(pipe, CALL_PIPE, message, 64 << 10, stop);
        while (true) {
            if (some == null || some.length == 0 || all.size() > MOST) throw SmbLink.broken();
            all.write(some, 0, some.length);
            byte[] whole = join(all.toByteArray());
            if (whole != null) return whole;
            Piece p = link.read(pipe, 0, 64 << 10);
            p.get(stop);
            some = p.length == 0 ? null : p.bytes;
        }
    }

    /** One message out of its parts: the head of the first one, and then what the parts hold. Null if something is missing. */
    static byte[] join(byte[] parts) throws IOException {
        ByteArrayOutputStream whole = new ByteArrayOutputStream();
        ByteBuffer b = order(parts);
        for (int at = 0; at <= parts.length - HEAD;) {
            int length = b.getShort(at + 8) & 0xffff;
            if (b.get(at) != 5 || b.get(at + 4) != 0x10 || length < HEAD) throw SmbLink.broken();
            if (length > parts.length - at) return null;
            if (at == 0) whole.write(parts, 0, HEAD);
            whole.write(parts, at + HEAD, length - HEAD);
            if ((b.get(at + 3) & 2) != 0) return whole.toByteArray();
            at += length;
        }
        return null;
    }

    private static ByteBuffer order(byte[] b) {
        return ByteBuffer.wrap(b).order(ByteOrder.LITTLE_ENDIAN);
    }

    private static byte[] packet(int type, int number, byte[] body) {
        return order(new byte[16 + body.length]).put((byte) 5).put((byte) 0).put((byte) type).put((byte) 3).putInt(0x10)
            .putShort((short) (16 + body.length)).putShort((short) 0).putInt(number).put(body).array();
    }

    private static byte[] bind() {
        return order(new byte[56]).putShort((short) 4280).putShort((short) 4280).putInt(0).putInt(1)
            .putShort((short) 0).putShort((short) 1)
            .putLong(SERVICE[0]).putLong(SERVICE[1]).putInt((int) SERVICE[2])
            .putLong(FORM[0]).putLong(FORM[1]).putInt((int) FORM[2]).array();
    }

    private static byte[] question(String host) {
        byte[] name = ("\\\\" + host + "\0").getBytes(StandardCharsets.UTF_16LE);
        int n = name.length / 2, padded = name.length + 3 & ~3;
        ByteBuffer b = order(new byte[8 + 16 + padded + 28]);
        b.putInt(16 + padded + 28).putShort((short) 0).putShort((short) 15);
        b.putInt(0x20000).putInt(n).putInt(0).putInt(n).put(name).position(8 + 16 + padded);
        // Names with their kinds (level 1) in an empty list, as many as there are, and from the start.
        return b.putInt(1).putInt(1).putInt(0x20004).putInt(0).putInt(0).putInt(-1).putInt(0).array();
    }

    static List<String> names(byte[] answer) throws IOException {
        List<String> names = new ArrayList<>();
        if (answer[2] != ANSWER) throw SmbLink.broken();
        ByteBuffer b = order(answer);
        b.position(HEAD);
        if (b.remaining() < 12) throw SmbLink.broken();
        b.getInt();
        b.getInt();
        if (b.getInt() == 0) return none(b, names);
        if (b.remaining() < 8) throw SmbLink.broken();
        int count = b.getInt();
        if (b.getInt() == 0) return none(b, names);
        if (b.remaining() < 4 || count < 0 || b.getInt() != count || count > b.remaining() / 12) throw SmbLink.broken();
        int[] table = new int[3 * count];
        for (int i = 0; i < table.length; i++) table[i] = b.getInt();
        for (int i = 0; i < table.length; i += 3) {
            String name = table[i] == 0 ? "" : text(b);
            if (table[i + 2] != 0) text(b);
            if ((table[i + 1] & 0xff) == 0 && !name.isEmpty() && !name.endsWith("$")) names.add(name);
        }
        return names;
    }

    /** The server can refuse the call itself. Its answer then ends with the reason. */
    private static List<String> none(ByteBuffer b, List<String> names) throws IOException {
        int code = b.capacity() < HEAD + 4 ? -1 : b.getInt(b.capacity() - 4);
        if (code == 0) return names;
        throw new SmbLink.Refused(code == 5 ? SmbLink.DENIED : SmbLink.BAD_VALUE);
    }

    private static String text(ByteBuffer b) throws IOException {
        if (b.remaining() < 12) throw SmbLink.broken();
        b.getInt();
        b.getInt();
        int n = b.getInt();
        if (n < 0 || n > b.remaining() / 2) throw SmbLink.broken();
        String s = SmbLink.text(b.array(), b.position(), 2 * n);
        b.position(Math.min(b.capacity(), b.position() + (2 * n + 3 & ~3)));
        int end = s.indexOf('\0');
        return end < 0 ? s : s.substring(0, end);
    }
}
