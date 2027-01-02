package dev.thorfiles.app;

import android.app.Activity;
import android.content.Intent;
import android.net.Uri;
import android.os.Environment;
import android.provider.Settings;
import android.text.format.Formatter;
import android.view.View;
import android.widget.ArrayAdapter;
import android.widget.Button;
import android.widget.LinearLayout;
import android.widget.ListView;
import android.widget.TextView;

import dev.thorfiles.fs.FileItem;
import dev.thorfiles.fs.FilePath;
import dev.thorfiles.fs.FileSource;
import dev.thorfiles.fs.StopSwitch;

import java.io.IOException;
import java.util.ArrayList;
import java.util.List;

/** A plain list of one folder. The panes take its place. */
final class FirstList extends LinearLayout {
    private final Activity on;
    private final TextView title;
    private final Button button;
    private final ArrayAdapter<String> rows;
    private final List<FileItem> items = new ArrayList<>();
    private StopSwitch stop = new StopSwitch();
    private String folder;

    FirstList(Activity on, String folder) {
        super(on);
        this.on = on;
        this.folder = folder;
        setOrientation(VERTICAL);
        setFitsSystemWindows(true);
        title = new TextView(on);
        title.setTextColor(0xFFF2F5F9);
        title.setTextSize(18);
        title.setPadding(32, 24, 32, 24);
        title.setOnClickListener(v -> {
            String up = FilePath.parent(this.folder);
            if (up != null) go(up);
        });
        addView(title);
        button = new Button(on);
        button.setText("Allow access to files");
        button.setVisibility(GONE);
        button.setOnClickListener(v -> on.startActivity(new Intent(Settings.ACTION_MANAGE_APP_ALL_FILES_ACCESS_PERMISSION,
                Uri.parse("package:" + on.getPackageName()))));
        addView(button, new LayoutParams(LayoutParams.WRAP_CONTENT, LayoutParams.WRAP_CONTENT));
        rows = new ArrayAdapter<>(on, android.R.layout.simple_list_item_1);
        ListView list = new ListView(on);
        list.setAdapter(rows);
        list.setOnItemClickListener((parent, v, at, id) -> {
            if (items.get(at).folder) go(items.get(at).path);
        });
        addView(list, new LayoutParams(LayoutParams.MATCH_PARENT, 0, 1));
    }

    private void go(String to) {
        folder = to;
        load();
    }

    void load() {
        boolean allowed = Environment.isExternalStorageManager();
        button.setVisibility(allowed ? View.GONE : View.VISIBLE);
        FileSource s = Volumes.all().get(0);
        title.setText(s.name() + folder);
        stop.stop();
        StopSwitch mine = stop = new StopSwitch();
        String path = folder;
        new Thread(() -> {
            List<FileItem> found = new ArrayList<>();
            String problem = null;
            try {
                s.list(path, found::add, mine);
            } catch (IOException e) {
                problem = e.getMessage();
            }
            found.sort((a, b) -> a.folder != b.folder ? (a.folder ? -1 : 1) : a.name.compareToIgnoreCase(b.name));
            String line = problem;
            on.runOnUiThread(() -> {
                if (mine.stopped()) return;
                items.clear();
                items.addAll(found);
                rows.clear();
                for (FileItem i : found) rows.add(i.folder ? i.name + "/" : i.name + "   " + Formatter.formatFileSize(on, i.size));
                if (line != null) title.setText(line);
            });
        }).start();
    }
}
