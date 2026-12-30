package dev.thor.livewallpaper.ui;

import android.content.Context;
import android.view.View;
import android.view.ViewGroup;

/**
 * The top screen's layout. The stage has it to itself while the deck is on the bottom screen.
 * With one screen the deck moves in beside the stage, or under it when the screen is not wide.
 */
public final class PickerLayout extends ViewGroup {
    private final Deck deck;
    private final StageView stage;
    private DeckView controls;
    private boolean trying;

    public PickerLayout(Context context, Deck deck, StageView stage) {
        super(context);
        this.deck = deck;
        this.stage = stage;
        setBackgroundColor(Oel.VOID);
        addView(stage);
    }

    /** @param controls the deck to show here, or null while it is on the bottom screen */
    public void share(DeckView controls) {
        if (this.controls != null) removeView(this.controls);
        this.controls = controls;
        if (controls != null) addView(controls);
        stage.setWhole(controls == null);
        requestLayout();
    }

    public void show() {
        boolean now = deck.mode() == Deck.Mode.TRY_ON;
        if (now != trying) {
            trying = now;
            requestLayout();
        }
    }

    @Override
    protected void onMeasure(int widthSpec, int heightSpec) {
        setMeasuredDimension(MeasureSpec.getSize(widthSpec), MeasureSpec.getSize(heightSpec));
    }

    @Override
    protected void onLayout(boolean changed, int l, int t, int r, int b) {
        int w = r - l;
        int h = b - t;
        if (controls == null) {
            put(stage, 0, 0, w, h);
        } else if (trying) {
            put(stage, 0, 0, w, h);
            put(controls, 0, 0, w, h);
        } else if (w > h * 3 / 2) {
            int side = Math.round(Math.min(w * 0.66f, h * DeckView.WIDTH / 1080f));
            put(controls, 0, 0, side, h);
            put(stage, side, 0, w, h);
        } else {
            int above = Math.round(h * 0.3f);
            put(stage, 0, 0, w, above);
            put(controls, 0, above, w, h);
        }
    }

    private static void put(View view, int l, int t, int r, int b) {
        view.measure(MeasureSpec.makeMeasureSpec(r - l, MeasureSpec.EXACTLY), MeasureSpec.makeMeasureSpec(b - t, MeasureSpec.EXACTLY));
        view.layout(l, t, r, b);
    }
}
