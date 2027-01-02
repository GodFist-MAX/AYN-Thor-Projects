package dev.thorfiles.net;

import android.annotation.SuppressLint;
import android.graphics.Canvas;
import android.view.View;
import android.widget.LinearLayout;
import dev.thorfiles.ui.Icon;
import dev.thorfiles.ui.Kit;

/** The large icon beside a title. */
@SuppressLint("ViewConstructor")
public final class Emblem extends View {
    private final Icon icon;
    private final int ink;

    /** @param color one of the inks of the look */
    public Emblem(Kit k, Icon icon, int color) {
        super(k.context);
        this.icon = icon;
        ink = k.look.onTint(color);
        setBackground(k.box(k.look.tint(color), 16));
        setLayoutParams(new LinearLayout.LayoutParams(k.dp(56), k.dp(56)));
    }

    @Override
    protected void onDraw(Canvas c) {
        float size = getWidth() * 0.55f;
        icon.draw(c, (getWidth() - size) / 2, (getHeight() - size) / 2, size, ink);
    }
}
