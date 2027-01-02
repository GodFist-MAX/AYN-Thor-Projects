package dev.thorfiles.share;

import dev.thorfiles.app.Action;
import dev.thorfiles.app.Deck;
import dev.thorfiles.app.Life;
import dev.thorfiles.app.Part;
import dev.thorfiles.app.Registry;
import dev.thorfiles.app.Tool;
import dev.thorfiles.fs.Spot;
import dev.thorfiles.ui.Icons;
import dev.thorfiles.ui.Say;

/** A folder of this device for browsers and FTP programs in the same network. Nothing listens before the user starts it. */
public final class SharePart implements Part {
    static final String TOOL = "share";

    @Override
    public void register(Registry r) {
        Shares.listen();
        r.tool(new Tool(TOOL, "Wi-Fi sharing", "A folder for other devices near by", Icons.WIFI, state -> new ShareScreen()));
        r.action(Action.onFolder("share.folder", "Share this folder over Wi-Fi", Icons.WIFI).group(Action.Group.SHARE).brief("Wi-Fi")
            .when(p -> Shares.fits(p.source)).run(p -> open(p.spot())));
        r.action(Action.onItems("share.item", "Share over Wi-Fi", Icons.WIFI).group(Action.Group.SHARE).brief("Wi-Fi")
            .when(p -> p.one() != null && p.one().folder && Shares.fits(p.source)).run(p -> open(p.spot(p.one()))));
        r.life(new Life() {
            @Override
            public void front() {
                Shares.front();
            }

            @Override
            public void back() {
                Shares.back();
            }
        });
    }

    private static void open(Spot folder) {
        if (Shares.now() == null && !Shares.starting()) Shares.folder(folder);
        else if (!folder.equals(Shares.folder())) Say.it("“" + Shares.folder().name() + "” is shared already. Stop that first.");
        Deck.openTool(TOOL);
    }
}
