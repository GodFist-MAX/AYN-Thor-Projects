package dev.thorfiles.ops.screens;

import android.graphics.Canvas;
import android.text.TextUtils;
import android.view.View;

import dev.thorfiles.ui.Kit;
import dev.thorfiles.ui.Type;
import dev.thorfiles.ui.Words;

/** A name, or a sentence with names in it. What doesn't fit into its lines is left out in the middle, so the end of a name stays. */
final class LongText extends View {
    private final Words words;
    private final int most, color;
    private boolean steady;

    LongText(Kit k, Type type, int most, int color) {
        super(k.context);
        words = new Words(type.paint(k.context, color), most, true);
        this.most = most;
        this.color = color;
    }

    /** A short text takes the room of all lines as well, so that nothing around it moves when it changes. */
    LongText steady() {
        steady = true;
        return this;
    }

    LongText set(CharSequence s) {
        if (TextUtils.equals(s, words.text())) return this;
        words.set(s);
        setContentDescription(s);
        requestLayout();
        invalidate();
        return this;
    }

    @Override
    protected void onMeasure(int w, int h) {
        boolean free = MeasureSpec.getMode(w) == MeasureSpec.UNSPECIFIED;
        words.fit(free ? (int) Math.ceil(words.whole()) : MeasureSpec.getSize(w));
        int width = resolveSize((int) Math.ceil(words.width()), w);
        setMeasuredDimension(width, resolveSize((int) Math.ceil(steady ? most * words.lineHeight() : words.height()), h));
    }

    @Override
    protected void onDraw(Canvas c) {
        words.fit(getWidth()).draw(c, 0, 0, color);
    }
}
