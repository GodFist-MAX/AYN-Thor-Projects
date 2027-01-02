package dev.thorfiles.share;

import dev.thorfiles.fs.DeviceSource;
import java.io.File;
import java.io.IOException;
import java.net.InetAddress;
import java.net.NetworkInterface;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.Collections;
import java.util.List;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.function.Consumer;

/** A sharing on this device alone, for the tests. Its main method keeps one open to look at it in a browser. */
public final class Served implements AutoCloseable {
    public static final String CODE = "482913";

    public final Sharing sharing;
    public final int web, ftp;
    private final CountDownLatch over = new CountDownLatch(1);

    public Served(File folder, Rights rights) throws Exception {
        this(folder, rights, p -> {
        });
    }

    public Served(File folder, Rights rights, Consumer<Sharing.Plan> more) throws Exception {
        Sharing.Plan p = plan(folder, rights);
        more.accept(p);
        sharing = Sharing.start(p, s -> over.countDown());
        web = port(sharing.webAddresses());
        ftp = port(sharing.ftpAddresses());
    }

    private static int port(List<String> addresses) {
        return addresses.isEmpty() ? 0 : Integer.parseInt(addresses.get(0).replaceAll(".*:", ""));
    }

    static Sharing.Plan plan(File folder, Rights rights) {
        Sharing.Plan p = new Sharing.Plan();
        p.source = new DeviceSource("test", "Test storage", folder, null);
        p.rights = rights;
        p.ftp = true;
        p.code = CODE;
        p.webPort = 18080;
        p.ftpPort = 12121;
        p.app = "Files & more";
        p.network = () -> List.of(new Local(InetAddress.getByName("127.0.0.1"), 8));
        p.assets = Served::asset;
        return p;
    }

    /** The real ones where the tests run in the checkout. On a device, a short text is enough. */
    private static byte[] asset(String name) throws IOException {
        File real = new File(System.getProperty("test.files", "."), "../../app/assets/share/" + name);
        return real.isFile() ? Files.readAllBytes(real.toPath()) : ("<!-- " + name + " -->").getBytes(StandardCharsets.UTF_8);
    }

    /** Whether it has ended within this time. */
    boolean ended(int seconds) throws InterruptedException {
        return over.await(seconds, TimeUnit.SECONDS);
    }

    @Override
    public void close() {
        sharing.stop();
    }

    /** Folder, rights, and "tls" for encryption, "net" for all devices of the network, or both as "tls,net". */
    public static void main(String[] args) throws Exception {
        String system = args.length > 2 ? args[2] : "";
        Served s = new Served(new File(args[0]), Rights.valueOf(args[1]), p -> {
            p.app = "FileDeck";
            p.source = new DeviceSource("test", "Internal storage", new File(args[0]).getParentFile(), null);
            p.folder = "/" + new File(args[0]).getName();
            p.minutes = 600;
            try {
                if (system.contains("tls")) p.certificate = OwnCertificate.make("FileDeck");
                if (system.contains("net")) p.network = () -> Local.of(Collections.list(NetworkInterface.getNetworkInterfaces()));
            } catch (IOException e) {
                throw new IllegalStateException(e);
            }
        });
        System.out.println(s.sharing.webAddresses() + " " + s.sharing.ftpAddresses() + " code " + s.sharing.code());
        s.ended(Integer.MAX_VALUE);
    }
}
