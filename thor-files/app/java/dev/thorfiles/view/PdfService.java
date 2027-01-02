package dev.thorfiles.view;

import android.app.Service;
import android.content.Intent;
import android.graphics.Bitmap;
import android.graphics.Matrix;
import android.graphics.pdf.LoadParams;
import android.graphics.pdf.PdfRenderer;
import android.graphics.pdf.PdfRendererPreV;
import android.graphics.pdf.RenderParams;
import android.os.Binder;
import android.os.Build;
import android.os.IBinder;
import android.os.Parcel;
import android.os.ParcelFileDescriptor;
import android.os.Process;
import android.os.RemoteException;
import android.os.ext.SdkExtensions;

import java.io.IOException;

/**
 * Draws the pages of one PDF file in a process that may do nothing else: it has no permission, no network and no way to
 * any file but the open one that it is given. What a harmful file could break is only this process.
 */
public final class PdfService extends Service {
    static final int OPEN = Binder.FIRST_CALL_TRANSACTION, SIZES = OPEN + 1, DRAW = OPEN + 2, END = OPEN + 3;
    static final int FINE = 0, LOCKED = 1, DAMAGED = 2;
    /** More pixels than any view shows at once. */
    static final int MOST_PIXELS = 24_000_000;
    /** The update of Android's own modules that brought passwords to Android 12 and later. */
    private static final int WITH_PASSWORDS = 13;

    private Paper paper;

    private interface Paper {
        int count();

        /** Width and height in points. */
        float[] size(int page);

        /** Stretches the page to width × height and draws the part of it that starts at left and top. */
        void draw(int page, Bitmap to, int width, int height, int left, int top);
    }

    private final IBinder binder = new Binder() {
        @Override
        protected boolean onTransact(int code, Parcel in, Parcel out, int flags) throws RemoteException {
            switch (code) {
                case OPEN:
                    open(in.createCharArray(), ParcelFileDescriptor.CREATOR.createFromParcel(in), out);
                    return true;
                case SIZES:
                    sizes(in.readInt(), in.readInt(), out);
                    return true;
                case DRAW:
                    draw(in, out);
                    return true;
                case END:
                    // Also when a page is still being drawn that never gets done.
                    Process.killProcess(Process.myPid());
                    return true;
                default:
                    return super.onTransact(code, in, out, flags);
            }
        }
    };

    @Override
    public IBinder onBind(Intent i) {
        return binder;
    }

    /** Whether this Android can open a file that is protected by a password. */
    static boolean passwords() {
        return Build.VERSION.SDK_INT >= Build.VERSION_CODES.VANILLA_ICE_CREAM || SdkExtensions.getExtensionVersion(Build.VERSION_CODES.S) >= WITH_PASSWORDS;
    }

    private synchronized void open(char[] password, ParcelFileDescriptor file, Parcel out) {
        try {
            if (password == null) paper = new Plain(new PdfRenderer(file));
            else if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.VANILLA_ICE_CREAM) paper = new Plain(new PdfRenderer(file, new LoadParams.Builder().setPassword(new String(password)).build()));
            else paper = new Module(file, password);
            int n = paper.count();
            out.writeInt(FINE);
            out.writeInt(n);
        } catch (SecurityException e) {
            out.writeInt(LOCKED);
        } catch (IOException | RuntimeException | LinkageError e) {
            out.writeInt(DAMAGED);
        }
    }

    private synchronized void sizes(int from, int to, Parcel out) {
        out.writeInt(FINE);
        for (int i = from; i < to; i++) {
            float[] s = {0, 0};
            try {
                s = paper.size(i);
            } catch (RuntimeException e) {
                // A page that can't be opened stays empty.
            }
            out.writeFloat(s[0]);
            out.writeFloat(s[1]);
        }
    }

    private synchronized void draw(Parcel in, Parcel out) {
        int page = in.readInt(), width = in.readInt(), height = in.readInt(), left = in.readInt(), top = in.readInt(), w = in.readInt(), h = in.readInt();
        if (w <= 0 || h <= 0 || (long) w * h > MOST_PIXELS) {
            out.writeInt(DAMAGED);
            return;
        }
        Bitmap b = null;
        try {
            b = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888);
            b.eraseColor(0xFFFFFFFF);
            paper.draw(page, b, width, height, left, top);
            out.writeInt(FINE);
            b.asShared().writeToParcel(out, 0);
        } catch (RuntimeException | OutOfMemoryError e) {
            out.setDataSize(0);
            out.writeInt(DAMAGED);
        } finally {
            if (b != null) b.recycle();
        }
    }

    private static Matrix matrix(float wide, float high, int width, int height, int left, int top) {
        Matrix m = new Matrix();
        m.setScale(width / wide, height / high);
        m.postTranslate(-left, -top);
        return m;
    }

    @Override
    public boolean onUnbind(Intent i) {
        Process.killProcess(Process.myPid());
        return false;
    }

    private static final class Plain implements Paper {
        private final PdfRenderer pdf;

        Plain(PdfRenderer pdf) {
            this.pdf = pdf;
        }

        @Override
        public int count() {
            return pdf.getPageCount();
        }

        @Override
        public float[] size(int page) {
            try (PdfRenderer.Page p = pdf.openPage(page)) {
                return new float[] {p.getWidth(), p.getHeight()};
            }
        }

        @Override
        public void draw(int page, Bitmap to, int width, int height, int left, int top) {
            try (PdfRenderer.Page p = pdf.openPage(page)) {
                p.render(to, null, matrix(p.getWidth(), p.getHeight(), width, height, left, top), PdfRenderer.Page.RENDER_MODE_FOR_DISPLAY);
            }
        }
    }

    /** The same from Android's own modules, which get updates on older versions. Only this one takes a password there. */
    private static final class Module implements Paper {
        private final PdfRendererPreV pdf;

        Module(ParcelFileDescriptor file, char[] password) throws IOException {
            pdf = new PdfRendererPreV(file, new LoadParams.Builder().setPassword(new String(password)).build());
        }

        @Override
        public int count() {
            return pdf.getPageCount();
        }

        @Override
        public float[] size(int page) {
            try (PdfRendererPreV.Page p = pdf.openPage(page)) {
                return new float[] {p.getWidth(), p.getHeight()};
            }
        }

        @Override
        public void draw(int page, Bitmap to, int width, int height, int left, int top) {
            try (PdfRendererPreV.Page p = pdf.openPage(page)) {
                p.render(to, null, matrix(p.getWidth(), p.getHeight(), width, height, left, top), new RenderParams.Builder(RenderParams.RENDER_MODE_FOR_DISPLAY).build());
            }
        }
    }
}
