package dev.thorfiles.net;

import dev.thorfiles.app.Part;
import dev.thorfiles.app.Registry;
import java.util.Locale;

/** Servers in the network: SMB, FTP, SFTP and WebDAV. Nothing here opens a connection before one of them is used. */
public final class NetPart implements Part {
    @Override
    public void register(Registry r) {
        ServerStore.listen();
        r.places(ServerStore.PLACES);
        ServerQuestions questions = new ServerQuestions();
        for (Server.Kind kind : Server.Kind.values()) {
            String prefix = kind.name().toLowerCase(Locale.ROOT);
            r.sources(prefix, ServerStore::source);
            r.solver(prefix, questions);
        }
    }
}
