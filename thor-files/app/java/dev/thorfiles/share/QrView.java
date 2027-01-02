package dev.thorfiles.share;

import android.annotation.SuppressLint;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.Paint;
import android.view.View;
import dev.thorfiles.ui.Kit;
import io.nayuki.qrcodegen.QrCode;

/** A QR code. It is black on white in every skin, because that is what cameras can read. */
@SuppressLint("ViewConstructor")
final class QrView extends View {
    /** The empty edge that belongs to every code, in squares. */
    private static final int EDGE = 4;

    private final Paint ink = new Paint();
    private final QrCode code;

    QrView(Kit k, String text) {
        super(k.context);
        code = QrCode.encodeText(text, QrCode.Ecc.MEDIUM);
        ink.setColor(Color.BLACK);
        setBackground(k.box(Color.WHITE, 12));
        setContentDescription("QR code with the address and the code");
    }

    @Override
    protected void onMeasure(int w, int h) {
        int size = Math.min(getDefaultSize(Integer.MAX_VALUE, w), getDefaultSize(Integer.MAX_VALUE, h));
        setMeasuredDimension(size, size);
    }

    @Override
    protected void onDraw(Canvas c) {
        // Whole pixels for each square, or some would look wider than others.
        int one = Math.max(1, getWidth() / (code.size + 2 * EDGE)), from = (getWidth() - one * code.size) / 2;
        for (int y = 0; y < code.size; y++) {
            for (int x = 0; x < code.size; x++) {
                if (code.getModule(x, y)) c.drawRect(from + x * one, from + y * one, from + (x + 1) * one, from + (y + 1) * one, ink);
            }
        }
    }
}
