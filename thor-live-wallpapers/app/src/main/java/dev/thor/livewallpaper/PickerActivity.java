package dev.thor.livewallpaper;

import android.app.Activity;
import android.app.AlertDialog;
import android.app.WallpaperManager;
import android.content.ComponentName;
import android.content.Intent;
import android.content.SharedPreferences;
import android.database.Cursor;
import android.net.Uri;
import android.os.Bundle;
import android.provider.OpenableColumns;
import android.view.SurfaceHolder;
import android.view.SurfaceView;
import android.view.View;
import android.widget.AdapterView;
import android.widget.ArrayAdapter;
import android.widget.EditText;
import android.widget.ListView;
import android.widget.Spinner;
import android.widget.TextView;
import android.widget.Toast;

import dev.thor.lkd.Fit;

import java.io.InputStream;
import java.util.ArrayList;
import java.util.List;
import java.util.Set;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/** Imports wallpapers and assigns them to display 0, display 4, or both. */
public class PickerActivity extends Activity {
    private static final int REQ_FILE = 1;
    private static final int REQ_IMAGES = 2;

    private final ExecutorService io = Executors.newSingleThreadExecutor(r -> {
        Thread thread = new Thread(r, "thor-import");
        thread.setDaemon(true);
        return thread;
    });
    private final Playback preview = new Playback();

    private SharedPreferences prefs;
    private List<Library.Item> items = new ArrayList<>();
    private int selected = -1;
    private TextView status;
    private TextView selection;
    private ListView list;
    private ArrayAdapter<String> rows;
    private boolean surfaceReady;
    private int previewW = 1;
    private int previewH = 1;
    private boolean ignoreSpinner;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        setContentView(R.layout.picker);
        prefs = getSharedPreferences(Assignments.PREFS, MODE_PRIVATE);
        status = findViewById(R.id.status);
        selection = findViewById(R.id.selection);
        list = findViewById(R.id.list);
        rows = new ArrayAdapter<>(this, android.R.layout.simple_list_item_activated_1, new ArrayList<>());
        list.setAdapter(rows);
        list.setChoiceMode(ListView.CHOICE_MODE_SINGLE);
        list.setOnItemClickListener((parent, view, position, id) -> {
            selected = position;
            showSelection();
            previewCurrent();
        });

        Spinner target = findViewById(R.id.target);
        target.setAdapter(spinner("Display 0 (top 1920×1080)", "Display 4 (bottom 1240×1080)", "Span both screens"));
        Spinner lkdFps = findViewById(R.id.lkd_fps);
        lkdFps.setAdapter(spinner("8 fps", "12 fps", "16 fps", "24 fps", "30 fps"));
        Spinner otherFps = findViewById(R.id.other_fps);
        otherFps.setAdapter(spinner("30 fps", "60 fps"));
        ignoreSpinner = true;
        lkdFps.setSelection(lkdIndex(Assignments.read(prefs).lkdFps));
        otherFps.setSelection(Assignments.read(prefs).otherFps >= 60 ? 1 : 0);
        ignoreSpinner = false;
        lkdFps.setOnItemSelectedListener(onPick(() -> {
            if (ignoreSpinner) return;
            int[] choices = {8, 12, 16, 24, 30};
            Assignments.setLkdFps(prefs, choices[lkdFps.getSelectedItemPosition()]);
            previewCurrent();
        }));
        otherFps.setOnItemSelectedListener(onPick(() -> {
            if (ignoreSpinner) return;
            Assignments.setOtherFps(prefs, otherFps.getSelectedItemPosition() == 1 ? 60 : 30);
            previewCurrent();
        }));

        findViewById(R.id.import_file).setOnClickListener(v -> pick(REQ_FILE, "*/*", false));
        findViewById(R.id.import_images).setOnClickListener(v -> pick(REQ_IMAGES, "image/*", true));
        findViewById(R.id.import_link).setOnClickListener(v -> askLink());
        findViewById(R.id.assign).setOnClickListener(v -> assign(false));
        findViewById(R.id.clear).setOnClickListener(v -> assign(true));
        findViewById(R.id.delete).setOnClickListener(v -> deleteSelected());
        findViewById(R.id.set_wallpaper).setOnClickListener(v -> setWallpaper());

        SurfaceView surface = findViewById(R.id.preview);
        surface.getHolder().addCallback(new SurfaceHolder.Callback() {
            @Override
            public void surfaceCreated(SurfaceHolder holder) {
                surfaceReady = true;
            }

            @Override
            public void surfaceChanged(SurfaceHolder holder, int format, int width, int height) {
                surfaceReady = true;
                previewW = width;
                previewH = height;
                preview.attach(holder.getSurface(), width, height);
                previewCurrent();
            }

            @Override
            public void surfaceDestroyed(SurfaceHolder holder) {
                surfaceReady = false;
                preview.detach();
            }
        });
        refresh();
    }

    @Override
    protected void onResume() {
        super.onResume();
        refresh();
        preview.resume();
    }

    @Override
    protected void onPause() {
        preview.pause();
        super.onPause();
    }

    @Override
    protected void onDestroy() {
        preview.release();
        io.shutdownNow();
        super.onDestroy();
    }

    @Override
    protected void onActivityResult(int request, int result, Intent data) {
        super.onActivityResult(request, result, data);
        if (result != RESULT_OK || data == null) return;
        if (request == REQ_FILE && data.getData() != null) {
            Uri uri = data.getData();
            keep(uri, data);
            String name = queryName(uri);
            io.execute(() -> {
                try {
                    Library.Item item = Library.importUri(this, uri, name);
                    runOnUiThread(() -> {
                        toast("Imported " + item.title);
                        refresh();
                    });
                } catch (Exception e) {
                    runOnUiThread(() -> toast(message(e)));
                }
            });
        } else if (request == REQ_IMAGES) {
            List<Uri> uris = urisOf(data);
            for (Uri uri : uris) keep(uri, data);
            io.execute(() -> {
                List<Library.NamedStream> streams = new ArrayList<>();
                try {
                    for (Uri uri : uris) {
                        InputStream in = getContentResolver().openInputStream(uri);
                        if (in == null) throw new IllegalStateException("empty picture");
                        streams.add(new Library.NamedStream(queryName(uri), in));
                    }
                    Library.Item item = Library.importImages(this, streams);
                    runOnUiThread(() -> {
                        toast("Imported " + item.title);
                        refresh();
                    });
                } catch (Exception e) {
                    for (Library.NamedStream stream : streams) {
                        try {
                            stream.stream.close();
                        } catch (Exception ignored) {
                            // already closed or failed
                        }
                    }
                    runOnUiThread(() -> toast(message(e)));
                }
            });
        }
    }

    private void pick(int request, String type, boolean multiple) {
        Intent intent = new Intent(Intent.ACTION_OPEN_DOCUMENT);
        intent.addCategory(Intent.CATEGORY_OPENABLE);
        intent.setType(type);
        intent.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION | Intent.FLAG_GRANT_PERSISTABLE_URI_PERMISSION);
        if (multiple) intent.putExtra(Intent.EXTRA_ALLOW_MULTIPLE, true);
        try {
            startActivityForResult(intent, request);
        } catch (Exception e) {
            toast("Could not open storage");
        }
    }

    private void askLink() {
        EditText input = new EditText(this);
        input.setHint("https://");
        input.setSingleLine(true);
        new AlertDialog.Builder(this)
                .setTitle("Import from a link")
                .setMessage("An https link to an .lkd, gif, picture, or video. It is copied into this app.")
                .setView(input)
                .setPositiveButton("Import", (d, w) -> importLink(input.getText().toString()))
                .setNegativeButton("Cancel", null)
                .show();
    }

    private void importLink(String url) {
        io.execute(() -> {
            try {
                Library.Item item = Library.importUrl(this, url);
                runOnUiThread(() -> {
                    toast("Imported " + item.title);
                    refresh();
                });
            } catch (Exception e) {
                runOnUiThread(() -> toast(message(e)));
            }
        });
    }

    private void assign(boolean clear) {
        Library.Item item = current();
        if (!clear && item == null) {
            toast("Pick a wallpaper first");
            return;
        }
        Spinner target = findViewById(R.id.target);
        Assignments.Target slot = switch (target.getSelectedItemPosition()) {
            case 1 -> Assignments.Target.BOTTOM;
            case 2 -> Assignments.Target.SPAN;
            default -> Assignments.Target.TOP;
        };
        Assignments.assign(prefs, slot, clear || item == null ? "" : item.id);
        toast(clear ? "Cleared" : "Assigned to " + target.getSelectedItem());
        refresh();
    }

    private void deleteSelected() {
        Library.Item item = current();
        if (item == null) return;
        Assignments.State state = Assignments.read(prefs);
        if (item.id.equals(state.topId)) Assignments.assign(prefs, Assignments.Target.TOP, "");
        if (item.id.equals(state.bottomId)) Assignments.assign(prefs, Assignments.Target.BOTTOM, "");
        if (item.id.equals(state.spanId)) Assignments.assign(prefs, Assignments.Target.SPAN, "");
        Library.delete(this, item.id);
        selected = -1;
        preview.clear();
        refresh();
    }

    private void setWallpaper() {
        try {
            Intent intent = new Intent(WallpaperManager.ACTION_CHANGE_LIVE_WALLPAPER);
            intent.putExtra(WallpaperManager.EXTRA_LIVE_WALLPAPER_COMPONENT,
                    new ComponentName(this, ThorWallpaperService.class));
            startActivity(intent);
        } catch (Exception e) {
            try {
                startActivity(new Intent(WallpaperManager.ACTION_LIVE_WALLPAPER_CHOOSER));
            } catch (Exception again) {
                toast("Could not open the wallpaper chooser");
            }
        }
    }

    private void refresh() {
        items = Library.list(this);
        rows.clear();
        Assignments.State state = Assignments.read(prefs);
        for (Library.Item item : items) rows.add(item.label() + where(item, state));
        rows.notifyDataSetChanged();
        if (selected >= items.size()) selected = items.size() - 1;
        if (selected >= 0) list.setItemChecked(selected, true);
        showSelection();
        Set<Integer> running = ThorWallpaperService.displays();
        String seen = running.isEmpty() ? "none yet" : running.toString();
        String bottom = running.contains(Assignments.DISPLAY_BOTTOM)
                ? "Display 4 has an engine."
                : "Display 4 has no engine yet. If it stays that way after you set the wallpaper, the bottom screen will not show it. Check logcat tag ThorWallpaper.";
        status.setText("Engines running: " + seen + "\n" + bottom
                + "\nTop: " + nameOf(state.topId) + "  Bottom: " + nameOf(state.bottomId)
                + "  Span: " + nameOf(state.spanId));
    }

    private void showSelection() {
        Library.Item item = current();
        selection.setText(item == null ? "Nothing selected" : item.label());
    }

    private void previewCurrent() {
        if (!surfaceReady) return;
        Library.Item item = current();
        if (item == null) {
            preview.clear();
            return;
        }
        Assignments.State state = Assignments.read(prefs);
        int fps = item.kind == Library.Kind.LKD ? state.lkdFps : state.otherFps;
        preview.play(item, Fit.Crop.FIT, fps);
    }

    private Library.Item current() {
        if (selected < 0 || selected >= items.size()) return null;
        return items.get(selected);
    }

    private String where(Library.Item item, Assignments.State state) {
        String mark = "";
        if (item.id.equals(state.topId)) mark += " · display 0";
        if (item.id.equals(state.bottomId)) mark += " · display 4";
        if (item.id.equals(state.spanId)) mark += " · span";
        return mark;
    }

    private String nameOf(String id) {
        if (id == null || id.isEmpty()) return "off";
        Library.Item item = Library.find(this, id);
        return item == null ? "missing" : item.title;
    }

    private void keep(Uri uri, Intent data) {
        int flags = data.getFlags() & Intent.FLAG_GRANT_READ_URI_PERMISSION;
        if (flags != 0) {
            try {
                getContentResolver().takePersistableUriPermission(uri, flags);
            } catch (Exception ignored) {
                // some providers only grant a temporary read
            }
        }
    }

    private List<Uri> urisOf(Intent data) {
        List<Uri> uris = new ArrayList<>();
        if (data.getClipData() != null) {
            for (int i = 0; i < data.getClipData().getItemCount(); i++) {
                Uri uri = data.getClipData().getItemAt(i).getUri();
                if (uri != null) uris.add(uri);
            }
        }
        if (uris.isEmpty() && data.getData() != null) uris.add(data.getData());
        return uris;
    }

    private String queryName(Uri uri) {
        try (Cursor cursor = getContentResolver().query(uri, new String[]{OpenableColumns.DISPLAY_NAME}, null, null, null)) {
            if (cursor != null && cursor.moveToFirst()) return cursor.getString(0);
        } catch (Exception ignored) {
            // fall through to the path
        }
        return uri.getLastPathSegment();
    }

    private ArrayAdapter<String> spinner(String... labels) {
        ArrayAdapter<String> adapter = new ArrayAdapter<>(this, android.R.layout.simple_spinner_item, labels);
        adapter.setDropDownViewResource(android.R.layout.simple_spinner_dropdown_item);
        return adapter;
    }

    private AdapterView.OnItemSelectedListener onPick(Runnable action) {
        return new AdapterView.OnItemSelectedListener() {
            @Override
            public void onItemSelected(AdapterView<?> parent, View view, int position, long id) {
                action.run();
            }

            @Override
            public void onNothingSelected(AdapterView<?> parent) {
            }
        };
    }

    private static int lkdIndex(int fps) {
        int[] choices = {8, 12, 16, 24, 30};
        int best = 2;
        int distance = Integer.MAX_VALUE;
        for (int i = 0; i < choices.length; i++) {
            int gap = Math.abs(choices[i] - fps);
            if (gap < distance) {
                distance = gap;
                best = i;
            }
        }
        return best;
    }

    private void toast(String text) {
        Toast.makeText(this, text, Toast.LENGTH_LONG).show();
    }

    private static String message(Exception e) {
        String text = e.getMessage();
        return text == null || text.isEmpty() ? "Could not import that" : text;
    }
}
