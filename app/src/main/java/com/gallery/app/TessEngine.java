package com.gallery.app;

import android.content.Context;
import android.graphics.Bitmap;
import android.graphics.Rect;

import com.googlecode.tesseract.android.ResultIterator;
import com.googlecode.tesseract.android.TessBaseAPI;

import java.io.File;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.util.ArrayList;
import java.util.List;

final class TessEngine implements OcrEngine {
    private static final String BASE = "https://raw.githubusercontent.com/tesseract-ocr/tessdata_fast/4.1.0/";
    private static final String[] LANGS = {"ara", "eng"};
    private static final int MIN_BYTES = 100000;
    private static final long MAX_BYTES = 60L << 20;

    static File root(Context c) {
        return new File(c.getFilesDir(), "tess");
    }

    static File data(Context c) {
        return new File(root(c), "tessdata");
    }

    static boolean ready(Context c) {
        for (String l : LANGS) if (new File(data(c), l + ".traineddata").length() < MIN_BYTES) return false;
        return true;
    }

    /** Copies the language data that ships inside the APK (assets/tessdata) to where Tesseract reads it. No network. */
    static boolean installBundled(Context c) {
        if (ready(c)) return true;
        File dir = data(c);
        if (!dir.isDirectory() && !dir.mkdirs()) return false;
        byte[] buf = new byte[64 * 1024];
        for (String l : LANGS) {
            File f = new File(dir, l + ".traineddata");
            if (f.length() >= MIN_BYTES) continue;
            File tmp = new File(dir, l + ".part");
            try (InputStream in = c.getAssets().open("tessdata/" + l + ".traineddata");
                 OutputStream out = new FileOutputStream(tmp)) {
                int n;
                while ((n = in.read(buf)) > 0) out.write(buf, 0, n);
            } catch (IOException e) {
                tmp.delete();
                return false;
            }
            if (tmp.length() < MIN_BYTES || !tmp.renameTo(f)) {
                tmp.delete();
                return false;
            }
        }
        return ready(c);
    }

    interface Progress {
        void on(int percent);
    }

    static void download(Context c, final Progress cb) throws IOException {
        final long[] size = {1_500_000L, 4_100_000L};
        File dir = data(c);
        if (!dir.isDirectory() && !dir.mkdirs()) throw new IOException("dir");
        if (cb != null) cb.on(0);
        for (int i = 0; i < LANGS.length; i++) {
            final int idx = i;
            String l = LANGS[i];
            File f = new File(dir, l + ".traineddata");
            if (f.length() >= MIN_BYTES) continue;
            File tmp = new File(dir, l + ".part");
            Net.download(BASE + l + ".traineddata", tmp, MAX_BYTES, (done, total) -> {
                if (total > 0) size[idx] = total;
                long all = 0;
                long before = 0;
                for (int j = 0; j < size.length; j++) {
                    all += size[j];
                    if (j < idx) before += size[j];
                }
                if (cb != null && all > 0) cb.on((int) Math.min(99, 100 * (before + done) / all));
            });
            if (tmp.length() < MIN_BYTES || !tmp.renameTo(f)) {
                tmp.delete();
                throw new IOException("bad file");
            }
        }
        if (cb != null) cb.on(100);
    }

    @Override
    public OcrResult run(Context c, Bitmap src) throws Exception {
        return run(c, src, true);
    }

    /** One quick pass, for the background reading of every photo that is opened. */
    OcrResult runLight(Context c, Bitmap src) throws Exception {
        return run(c, src, false);
    }

    private OcrResult run(Context c, Bitmap src, boolean thorough) throws Exception {
        Bitmap argb = src.getConfig() == Bitmap.Config.ARGB_8888 ? src : src.copy(Bitmap.Config.ARGB_8888, false);
        Bitmap big = OcrPrep.scaleUp(argb);
        Bitmap img = OcrPrep.enhance(big, false);
        TessBaseAPI api = new TessBaseAPI();
        try {
            if (!api.init(root(c).getAbsolutePath(), "ara+eng")) throw new IOException("init");
            api.setVariable("preserve_interword_spaces", "1");
            api.setVariable("user_defined_dpi", "300");
            List<OcrResult> parts = new ArrayList<>();
            OcrResult first = pass(api, img, TessBaseAPI.PageSegMode.PSM_AUTO);
            parts.add(first);
            // a clear page is read in one pass; the extra passes (sparse text, inverted) only run when little was found
            if (thorough && first.words.size() < 8) {
                parts.add(pass(api, img, TessBaseAPI.PageSegMode.PSM_SPARSE_TEXT));
                Bitmap inv = OcrPrep.enhance(big, true);
                try {
                    parts.add(pass(api, inv, TessBaseAPI.PageSegMode.PSM_AUTO));
                } finally {
                    inv.recycle();
                }
                OcrResult sofar = OcrResult.merge(parts);
                if (sofar.words.size() < 8) {                         // shadows / uneven light: compare each pixel with its surroundings
                    Bitmap bw = OcrPrep.localBinarize(big);
                    try {
                        parts.add(pass(api, bw, TessBaseAPI.PageSegMode.PSM_AUTO));
                    } finally {
                        bw.recycle();
                    }
                }
            }
            return OcrResult.merge(parts);
        } finally {
            api.recycle();
            img.recycle();
            if (big != argb) big.recycle();
        }
    }

    private static OcrResult pass(TessBaseAPI api, Bitmap b, int mode) {
        api.setPageSegMode(mode);
        api.setImage(b);
        api.getUTF8Text();
        OcrResult res = new OcrResult();
        ResultIterator it = api.getResultIterator();
        if (it == null) return res;
        try {
            int level = TessBaseAPI.PageIteratorLevel.RIL_WORD;
            int line = 0;
            float lt = 0;
            float lb = -1;
            it.begin();
            do {
                String t = it.getUTF8Text(level);
                Rect r = it.getBoundingRect(level);
                if (t == null || r == null) continue;
                t = t.trim();
                if (t.isEmpty() || it.confidence(level) < (t.length() >= 2 ? 15f : 45f)) continue;
                float cy = (r.top + r.bottom) / 2f;
                if (lb < 0) {
                    lt = r.top;
                    lb = r.bottom;
                } else if (cy >= lt && cy <= lb) {
                    lt = Math.min(lt, r.top);
                    lb = Math.max(lb, r.bottom);
                } else {
                    line++;
                    lt = r.top;
                    lb = r.bottom;
                }
                res.add(t, r.left, r.top, r.right, r.bottom, b.getWidth(), b.getHeight(), line);
            } while (it.next(level));
        } finally {
            it.delete();
        }
        return res;
    }
}
