package dev.thorfiles.net;

import static dev.thorfiles.Check.fails;
import static dev.thorfiles.Check.same;
import static dev.thorfiles.Check.that;

import com.jcraft.jsch.JSch;
import com.jcraft.jsch.KeyPair;
import dev.thorfiles.Check;
import dev.thorfiles.Test;
import dev.thorfiles.fs.DeviceSource;
import dev.thorfiles.fs.Stop;
import dev.thorfiles.fs.StopSwitch;
import dev.thorfiles.fs.StoppedException;
import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.List;

/** What SSH needs that can be tried without a server. */
public final class SshPiecesTest {
    private static SshPacket read(int... bytes) {
        byte[] b = new byte[bytes.length];
        for (int i = 0; i < b.length; i++) b[i] = (byte) bytes[i];
        return new SshPacket(b, 0, b.length);
    }

    @Test
    public void numbersAndTexts() throws Exception {
        byte[] data = new byte[100_000];
        for (int i = 0; i < data.length; i++) data[i] = (byte) i;
        SshPacket out = new SshPacket(200, 0).put32(0xFFFFFFFFL).put32(7).put64(-1).put64(5L << 32 | 3).put("read").put(Names.encode("日本 😀.txt"))
            .put(data, 50, 99_000).put(new byte[0]).done();
        SshPacket in = new SshPacket(out.bytes, 0, out.at);
        same(out.at - 4L, in.get32(), "the length at the start");
        same(200, in.get8());
        same(0xFFFFFFFFL, in.get32());
        same(7L, in.get32());
        same(-1L, in.get64());
        same(5L << 32 | 3, in.get64());
        same("read", in.text());
        same("日本 😀.txt", in.text());
        byte[] back = in.get();
        same(99_000, back.length);
        for (int i = 0; i < back.length; i++) if (back[i] != (byte) (i + 50)) that(false, "Byte " + i);
        same("", in.text());
        that(!in.more(), "That was everything");
    }

    @Test
    public void answersThatEndTooEarly() throws Exception {
        fails(IOException.class, () -> read().get8());
        fails(IOException.class, () -> read(0, 0, 1).get32());
        fails(IOException.class, () -> read(0, 0, 0, 1, 0, 0, 1).get64());
        fails(IOException.class, () -> read(0, 0, 0, 3, 65, 66).get());
        // Lengths that would fill the memory, or are negative for Java.
        fails(IOException.class, () -> read(0x7F, 0xFF, 0xFF, 0xFF, 65).get());
        fails(IOException.class, () -> read(0xFF, 0xFF, 0xFF, 0xFF, 65).text());
        // What follows in the buffer belongs to the next answer.
        fails(IOException.class, () -> new SshPacket(new byte[] {0, 0, 0, 2, 65, 66}, 0, 5).get());
    }

    private static byte[] key(int type, int bits, String password, boolean old) throws Exception {
        KeyPair pair = KeyPair.genKeyPair(new JSch(), type, bits);
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        byte[] secret = password == null ? null : password.getBytes(StandardCharsets.UTF_8);
        if (old) pair.writePrivateKey(out, secret);
        else pair.writeOpenSSHv1PrivateKey(out, secret, secret == null ? null : "aes256-ctr");
        pair.dispose();
        return out.toByteArray();
    }

    @Test
    public void keysInAFolder() throws Exception {
        File folder = Check.folder();
        byte[] rsa = key(KeyPair.RSA, 2048, null, true), locked = key(KeyPair.ECDSA, 256, "green tea", false);
        byte[] text = "-----BEGIN OPENSSH PRIVATE KEY-----\nthis is none, and it is long enough\n-----END OPENSSH PRIVATE KEY-----\n"
            .getBytes(StandardCharsets.US_ASCII);
        Files.write(new File(folder, "old one.pem").toPath(), rsa);
        Files.write(new File(folder, "Id").toPath(), locked);
        Files.write(new File(folder, "broken").toPath(), text);
        Files.write(new File(folder, "half").toPath(), new String(rsa, StandardCharsets.US_ASCII).substring(0, rsa.length / 2).getBytes(StandardCharsets.US_ASCII));
        Files.write(new File(folder, "note.txt").toPath(), "Nothing about keys in here, but more than forty letters.".getBytes(StandardCharsets.US_ASCII));
        Files.write(new File(folder, "empty").toPath(), new byte[0]);
        byte[] big = new byte[40_000];
        System.arraycopy(rsa, 0, big, 0, rsa.length);
        Files.write(new File(folder, "a film.bin").toPath(), big);
        that(new File(folder, "id_folder").mkdir(), "a folder");

        DeviceSource source = new DeviceSource("sshtest", "Test", folder, null);
        List<SshKeys.Found> keys = SshKeys.in(source, "/", Stop.NEVER);
        same(2, keys.size(), "keys");
        same("Id", keys.get(0).name);
        same("ecdsa-sha2-nistp256", keys.get(0).type);
        that(keys.get(0).locked, "it has a password");
        same(locked, keys.get(0).file);
        same("old one.pem", keys.get(1).name);
        same("ssh-rsa", keys.get(1).type);
        that(!keys.get(1).locked, "it has none");
        same(rsa, keys.get(1).file);

        StopSwitch stop = new StopSwitch();
        stop.stop();
        fails(StoppedException.class, () -> SshKeys.in(source, "/", stop));
    }
}
