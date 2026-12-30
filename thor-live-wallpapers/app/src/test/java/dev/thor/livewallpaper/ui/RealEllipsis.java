package dev.thor.livewallpaper.ui;

import android.text.TextPaint;
import android.text.TextUtils;

import org.robolectric.annotation.Implementation;
import org.robolectric.annotation.Implements;

/** Cuts long text by its width, like Android. Robolectric's own version counts letters. */
@Implements(TextUtils.class)
public class RealEllipsis {
    @Implementation
    protected static CharSequence ellipsize(CharSequence text, TextPaint paint, float room, TextUtils.TruncateAt where) {
        return TextUtils.ellipsize(text, paint, room, where, false, null);
    }
}
