package dev.thor.livewallpaper.ui;

import android.graphics.Matrix;
import android.graphics.Path;
import android.graphics.RectF;

import java.util.function.Consumer;

/** Line icons drawn in a 24 by 24 box with a 2 unit stroke. */
public enum Icon {
    FILE(p -> {
        p.moveTo(6, 3);
        p.lineTo(14, 3);
        p.lineTo(19, 8);
        p.lineTo(19, 21);
        p.lineTo(6, 21);
        p.close();
        p.moveTo(14, 3);
        p.lineTo(14, 8);
        p.lineTo(19, 8);
    }),
    PICTURES(p -> {
        p.addRoundRect(new RectF(3, 5, 21, 19), 2, 2, Path.Direction.CW);
        p.moveTo(4, 17);
        p.lineTo(9.5f, 11);
        p.lineTo(13, 15);
        p.lineTo(16, 12);
        p.lineTo(20, 17);
        p.addCircle(15.5f, 8.5f, 0.8f, Path.Direction.CW);
    }),
    LINK(p -> {
        Path links = new Path();
        links.addRoundRect(new RectF(2, 9, 12.5f, 15), 3, 3, Path.Direction.CW);
        links.addRoundRect(new RectF(11.5f, 9, 22, 15), 3, 3, Path.Direction.CW);
        Matrix turn = new Matrix();
        turn.setRotate(-45, 12, 12);
        links.transform(turn);
        p.addPath(links);
    }),
    THOR(p -> {
        p.addRoundRect(new RectF(2, 3, 22, 13), 1.5f, 1.5f, Path.Direction.CW);
        p.addRoundRect(new RectF(6, 16, 18, 22), 1.5f, 1.5f, Path.Direction.CW);
    }),
    CLEAR(p -> {
        p.addCircle(12, 12, 9, Path.Direction.CW);
        p.moveTo(5.7f, 5.7f);
        p.lineTo(18.3f, 18.3f);
    }),
    /** The corners of a screen, and a picture that reaches its top and bottom. */
    SCALE(p -> {
        p.moveTo(2.5f, 8);
        p.lineTo(2.5f, 4);
        p.lineTo(6.5f, 4);
        p.moveTo(17.5f, 4);
        p.lineTo(21.5f, 4);
        p.lineTo(21.5f, 8);
        p.moveTo(21.5f, 16);
        p.lineTo(21.5f, 20);
        p.lineTo(17.5f, 20);
        p.moveTo(6.5f, 20);
        p.lineTo(2.5f, 20);
        p.lineTo(2.5f, 16);
        p.moveTo(12, 5);
        p.lineTo(12, 19);
        p.moveTo(8.5f, 8.5f);
        p.lineTo(12, 5);
        p.lineTo(15.5f, 8.5f);
        p.moveTo(8.5f, 15.5f);
        p.lineTo(12, 19);
        p.lineTo(15.5f, 15.5f);
    }),
    SPEED(p -> {
        p.addArc(new RectF(3, 4, 21, 22), 160, 220);
        p.moveTo(12, 13);
        p.lineTo(16.5f, 8.5f);
        p.addCircle(12, 13, 1, Path.Direction.CW);
    }),
    DELETE(p -> {
        p.moveTo(4, 6);
        p.lineTo(20, 6);
        p.moveTo(9, 6);
        p.lineTo(9, 3);
        p.lineTo(15, 3);
        p.lineTo(15, 6);
        p.moveTo(6, 6);
        p.lineTo(7, 21);
        p.lineTo(17, 21);
        p.lineTo(18, 6);
        p.moveTo(10, 10);
        p.lineTo(10.4f, 17);
        p.moveTo(14, 10);
        p.lineTo(13.6f, 17);
    }),
    WARNING(p -> {
        p.moveTo(12, 3.5f);
        p.lineTo(22, 20.5f);
        p.lineTo(2, 20.5f);
        p.close();
        p.moveTo(12, 9.5f);
        p.lineTo(12, 14.5f);
        p.moveTo(12, 17.4f);
        p.lineTo(12, 17.6f);
    }),
    CHECK(p -> {
        p.moveTo(4.5f, 12.5f);
        p.lineTo(10, 18);
        p.lineTo(19.5f, 6.5f);
    }),
    BACK(p -> {
        p.moveTo(20, 12);
        p.lineTo(4, 12);
        p.moveTo(10, 5.5f);
        p.lineTo(4, 12);
        p.lineTo(10, 18.5f);
    });

    final Path path = new Path();

    Icon(Consumer<Path> draw) {
        draw.accept(path);
    }
}
