package dev.thor.livewallpaper.ui;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.RectF;
import android.graphics.drawable.GradientDrawable;
import android.text.InputType;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.ViewGroup;
import android.view.inputmethod.EditorInfo;
import android.widget.EditText;

/** The link form. It stays in the upper half of the screen so the keyboard does not cover it. */
public final class LinkView extends ViewGroup {
    private static final float WIDTH = 1500f;
    private static final float HEIGHT = 400f;

    /** What the form's buttons do. */
    public interface Host {
        void send();

        void paste();

        void cancel();
    }

    private final Brush brush = new Brush();
    private final EditText field;
    private final DockButton send;
    private final DockButton paste;
    private final DockButton cancel;
    private final RectF sheet = new RectF();
    private float u = 1f;

    public LinkView(Context context, Host host) {
        super(context);
        setWillNotDraw(false);
        setClipChildren(false);
        field = new EditText(context);
        field.setHint("https://");
        field.setSingleLine(true);
        field.setInputType(InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_VARIATION_URI);
        field.setImeOptions(EditorInfo.IME_ACTION_GO | EditorInfo.IME_FLAG_NO_EXTRACT_UI | EditorInfo.IME_FLAG_NO_FULLSCREEN);
        field.setTypeface(Brush.PLAIN);
        field.setTextColor(Oel.INK);
        field.setHintTextColor(Oel.SOFT);
        field.setHighlightColor(Oel.PLATE_LIT);
        field.setGravity(Gravity.CENTER_VERTICAL);
        field.setContentDescription("Link");
        field.setOnEditorActionListener((view, action, event) -> {
            host.send();
            return true;
        });
        addView(field);
        send = button(new DockButton(context, brush, host::send), "A", "Import", true);
        paste = button(new DockButton(context, brush, host::paste), "Y", "Paste", false);
        cancel = button(new DockButton(context, brush, host::cancel), "B", "Cancel", false);
    }

    private DockButton button(DockButton button, String cap, String label, boolean main) {
        button.show(cap, label, main, false);
        addView(button);
        return button;
    }

    public EditText field() {
        return field;
    }

    @Override
    protected void onMeasure(int widthSpec, int heightSpec) {
        int w = MeasureSpec.getSize(widthSpec);
        setMeasuredDimension(w, MeasureSpec.getSize(heightSpec));
        u = Math.min(1f, w / (WIDTH + 80f));
        GradientDrawable glass = new GradientDrawable();
        glass.setColor(Oel.GLASS);
        glass.setCornerRadius(20f * u);
        glass.setStroke(Math.round(4f * u), Oel.CYAN);
        field.setBackground(glass);
        field.setTextSize(TypedValue.COMPLEX_UNIT_PX, 42f * u);
        int pad = Math.round(28f * u);
        field.setPadding(pad, 0, pad, 0);
        field.measure(MeasureSpec.makeMeasureSpec(Math.round((WIDTH - 88f) * u), MeasureSpec.EXACTLY),
                MeasureSpec.makeMeasureSpec(Math.round(104f * u), MeasureSpec.EXACTLY));
    }

    @Override
    protected void onLayout(boolean changed, int l, int t, int r, int b) {
        float left = (r - l - WIDTH * u) / 2f;
        float top = 40f * u;
        sheet.set(left, top, left + WIDTH * u, top + HEIGHT * u);
        int x = Math.round(left + 44f * u);
        int y = Math.round(top + 128f * u);
        field.layout(x, y, x + field.getMeasuredWidth(), y + field.getMeasuredHeight());
        float line = top + 264f * u;
        send.place(x, line, 440f * u, 100f * u, u);
        paste.place(x + 460f * u, line, 300f * u, 100f * u, u);
        cancel.place(x + 780f * u, line, 320f * u, 100f * u, u);
    }

    @Override
    protected void onDraw(Canvas canvas) {
        canvas.drawColor(Oel.fade(Oel.VOID, 0.7f));
        brush.plate(canvas, sheet, 34f * u, u, Oel.PLATE, Oel.CYAN);
        brush.dots(canvas, "LINK", sheet.left + 48f * u, sheet.top + 42f * u, 7f * u, Oel.CYAN);
        brush.text(canvas, "An https link to an .lkd, GIF, picture or video", sheet.left + 250f * u, sheet.top + 80f * u,
                sheet.width() - 300f * u, 36f * u, Brush.PLAIN, Oel.INK);
    }
}
