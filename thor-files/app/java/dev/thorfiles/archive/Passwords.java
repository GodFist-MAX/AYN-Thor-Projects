package dev.thorfiles.archive;

import java.nio.ByteBuffer;
import java.nio.CharBuffer;
import java.nio.charset.CharacterCodingException;
import java.nio.charset.Charset;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;

/** What a typed password can be in bytes. Nothing in a .zip says which encoding its maker had. */
final class Passwords {
    private static final String[] KINDS = {"UTF-8", "windows-1252", "IBM850", "IBM437", "Shift_JIS", "GB18030", "Big5", "EUC-KR", "IBM866", "windows-1251"};

    private Passwords() {
    }

    /** All different ones, the most likely first. For a password in plain letters that is a single one. */
    static List<byte[]> bytes(char[] password) {
        List<byte[]> all = new ArrayList<>();
        for (String kind : KINDS) {
            if (!Charset.isSupported(kind)) continue;
            byte[] b;
            try {
                ByteBuffer out = Charset.forName(kind).newEncoder().encode(CharBuffer.wrap(password));
                b = Arrays.copyOfRange(out.array(), out.arrayOffset() + out.position(), out.arrayOffset() + out.limit());
                wipe(out.array());
            } catch (CharacterCodingException e) {
                continue;
            }
            boolean there = false;
            for (byte[] other : all) there |= Arrays.equals(other, b);
            if (!there) all.add(b);
        }
        return all;
    }

    static void wipe(byte[] b) {
        Arrays.fill(b, (byte) 0);
    }
}
