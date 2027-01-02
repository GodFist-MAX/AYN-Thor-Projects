package dev.thorfiles.net;

import android.annotation.SuppressLint;
import android.graphics.Canvas;
import android.text.Layout;
import android.widget.TextView;
import dev.thorfiles.ui.Icon;
import dev.thorfiles.ui.Kit;
import dev.thorfiles.ui.Type;

/** A text of any length with an icon before its first line. */
@SuppressLint("ViewConstructor")
public final class Fact extends TextView {
    private final Icon icon;
    private final int ink, size;

    /** @param ink one of the inks of the look, for the icon alone */
    public Fact(Kit k, Icon icon, int ink, CharSequence text) {
        super(k.context);
        this.icon = icon;
        this.ink = ink;
        size = k.dp(22);
        Type.BODY.on(this);
        setTextColor(k.look.text);
        setText(text);
        setPadding(k.dp(38), k.dp(7), k.dp(6), k.dp(7));
        setMinHeight(k.dp(36));
    }

    @Override
    protected void onDraw(Canvas c) {
        super.onDraw(c);
        Layout text = getLayout();
        if (text == null) return;
        float mid = getTotalPaddingTop() + (text.getLineTop(0) + text.getLineBaseline(0) + getPaint().descent()) / 2;
        icon.draw(c, getPaddingRight(), mid - size / 2f, size, ink);
    }
}
