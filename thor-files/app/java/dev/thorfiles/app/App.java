package dev.thorfiles.app;

import android.app.Application;
import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.os.Process;

import dev.thorfiles.fs.Events;
import dev.thorfiles.ui.Theme;
import dev.thorfiles.ui.Work;

public final class App extends Application {
    /** Everything works after this, also when only a service runs and no activity exists. */
    @Override
    public void onCreate() {
        super.onCreate();
        // A process without any rights, such as the one that draws PDF files. It needs nothing of this and may do none of it.
        if (Process.isIsolated()) return;
        Deck.start(this);
        Prefs.start(this);
        Secrets.start(this);
        Volumes.start(this);
        Thumbs.start();
        Core.register(Registry.get());
        Registry.load();
        Core.last(Registry.get());
        Style.start(this);
        Theme.onChange(Show::look);
        Buttons.start();
        Events.listen(new Events.Listener() {
            @Override
            public void locked(String source) {
                Work.main(() -> Show.locked(source));
            }
        });
        registerReceiver(new BroadcastReceiver() {
            @Override
            public void onReceive(Context c, Intent i) {
                for (Life l : Registry.get().lives) l.dark();
            }
        }, new IntentFilter(Intent.ACTION_SCREEN_OFF));
    }
}
