package com.gallery.app;

import android.app.Dialog;
import android.graphics.Typeface;
import android.graphics.drawable.ColorDrawable;
import android.graphics.drawable.GradientDrawable;
import android.media.MediaExtractor;
import android.media.MediaFormat;
import android.media.MediaMetadataRetriever;
import android.view.Gravity;
import android.view.MotionEvent;
import android.view.View;
import android.view.Window;
import android.view.WindowManager;
import android.view.animation.AccelerateInterpolator;
import android.widget.FrameLayout;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;

import androidx.exifinterface.media.ExifInterface;

import java.io.InputStream;
import java.util.Locale;

/**
 * The info panel of a photo or video, built like the iOS 27 one: a bottom sheet with a grabber that you swipe down to
 * close, the date on top, the star rating, keywords, then the file and camera facts in rounded groups.
 */
final class InfoSheet {
    private InfoSheet() {
    }

    static void show(final BaseActivity a, final Media m) {
        Meta.ensure(a);
        final Dialog d = new Dialog(a);
        d.requestWindowFeature(Window.FEATURE_NO_TITLE);
        final FrameLayout root = new FrameLayout(a);
        final LinearLayout sheet = new LinearLayout(a);
        sheet.setOrientation(LinearLayout.VERTICAL);
        sheet.setClickable(true);
        float r = Ui.dp(a, 30);
        GradientDrawable sbg = new GradientDrawable();
        sbg.setColor(Ui.color(a, R.color.surface));
        sbg.setCornerRadii(new float[]{r, r, r, r, 0, 0, 0, 0});
        sheet.setBackground(sbg);
        sheet.setElevation(Ui.dp(a, 16));
        root.addView(sheet, new FrameLayout.LayoutParams(-1, -2, Gravity.BOTTOM));

        final Runnable close = () -> sheet.animate().translationY(sheet.getHeight()).setDuration(220)
                .setInterpolator(new AccelerateInterpolator(1.4f)).withEndAction(d::dismiss).start();
        root.setOnClickListener(v -> close.run());

        // grabber and date: dragging them down closes the sheet
        LinearLayout top = new LinearLayout(a);
        top.setOrientation(LinearLayout.VERTICAL);
        top.setGravity(Gravity.CENTER_HORIZONTAL);
        View grab = new View(a);
        GradientDrawable gd = new GradientDrawable();
        gd.setCornerRadius(Ui.dp(a, 3));
        gd.setColor(Ui.color(a, R.color.text_hint));
        grab.setBackground(gd);
        LinearLayout.LayoutParams gp = new LinearLayout.LayoutParams(Ui.dp(a, 38), Ui.dp(a, 5));
        gp.topMargin = Ui.dp(a, 8);
        top.addView(grab, gp);
        long t = m.date();
        TextView date = new TextView(a);
        date.setText(t > 0 ? Fmt.dateShort(t) : m.name);
        date.setTextSize(20);
        date.setTypeface(Typeface.create("sans-serif-medium", Typeface.BOLD));
        date.setTextColor(Ui.color(a, R.color.text_primary));
        date.setGravity(Gravity.CENTER);
        date.setPadding(Ui.dp(a, 20), Ui.dp(a, 14), Ui.dp(a, 20), 0);
        top.addView(date, new LinearLayout.LayoutParams(-1, -2));
        if (t > 0) {
            TextView time = new TextView(a);
            time.setText(Fmt.time(t));
            time.setTextSize(14);
            time.setTextColor(Ui.color(a, R.color.text_secondary));
            time.setGravity(Gravity.CENTER);
            time.setPadding(0, Ui.dp(a, 2), 0, Ui.dp(a, 12));
            top.addView(time, new LinearLayout.LayoutParams(-1, -2));
        }
        sheet.addView(top, new LinearLayout.LayoutParams(-1, -2));
        final float[] down = new float[1];
        top.setOnTouchListener((v, e) -> {
            switch (e.getActionMasked()) {
                case MotionEvent.ACTION_DOWN:
                    down[0] = e.getRawY();
                    sheet.animate().cancel();
                    return true;
                case MotionEvent.ACTION_MOVE:
                    sheet.setTranslationY(Math.max(0f, e.getRawY() - down[0]));
                    return true;
                case MotionEvent.ACTION_UP:
                case MotionEvent.ACTION_CANCEL:
                    if (sheet.getTranslationY() > Ui.dp(a, 90)) close.run();
                    else sheet.animate().translationY(0f).setDuration(IosSpring.SMOOTH.duration()).setInterpolator(IosSpring.SMOOTH).start();
                    return true;
                default:
                    return true;
            }
        });

        final LinearLayout box = new LinearLayout(a);
        box.setOrientation(LinearLayout.VERTICAL);
        box.setPadding(Ui.dp(a, 16), 0, Ui.dp(a, 16), Ui.dp(a, 24));
        ScrollView sv = new ScrollView(a) {
            @Override
            protected void onMeasure(int w, int h) {
                int cap = Math.round(getResources().getDisplayMetrics().heightPixels * 0.62f);
                super.onMeasure(w, View.MeasureSpec.makeMeasureSpec(cap, View.MeasureSpec.AT_MOST));
            }
        };
        sv.setVerticalScrollBarEnabled(false);
        sv.setOverScrollMode(View.OVER_SCROLL_NEVER);
        sv.addView(box);
        sheet.addView(sv, new LinearLayout.LayoutParams(-1, -2));

        // rating and keywords
        LinearLayout rk = card(a, box);
        ratingRow(a, rk, m);
        rk.addView(hair(a));
        keywordsRow(a, rk, m);

        // the file: name, then format, megapixels, dimensions and size
        LinearLayout file = card(a, box);
        TextView name = new TextView(a);
        name.setText(m.name);
        name.setTextSize(16);
        name.setTypeface(Typeface.create("sans-serif-medium", Typeface.BOLD));
        name.setTextColor(Ui.color(a, R.color.text_primary));
        name.setTextAlignment(View.TEXT_ALIGNMENT_VIEW_START);
        name.setTextIsSelectable(true);
        name.setPadding(Ui.dp(a, 16), Ui.dp(a, 14), Ui.dp(a, 16), Ui.dp(a, 6));
        file.addView(name);
        LinearLayout facts = new LinearLayout(a);
        facts.setGravity(Gravity.CENTER_VERTICAL);
        facts.setPadding(Ui.dp(a, 16), 0, Ui.dp(a, 16), Ui.dp(a, 14));
        String fmt = m.mime == null || m.mime.indexOf('/') < 0 ? "" : m.mime.substring(m.mime.indexOf('/') + 1).toUpperCase(Locale.ROOT);
        if (!fmt.isEmpty()) {
            TextView badge = new TextView(a);
            badge.setText(fmt);
            badge.setTextSize(12);
            badge.setTypeface(Typeface.create("sans-serif-medium", Typeface.BOLD));
            badge.setTextColor(Ui.color(a, R.color.text_secondary));
            badge.setPadding(Ui.dp(a, 7), Ui.dp(a, 2), Ui.dp(a, 7), Ui.dp(a, 2));
            GradientDrawable bg = new GradientDrawable();
            bg.setCornerRadius(Ui.dp(a, 6));
            bg.setStroke(Math.max(1, Ui.dp(a, 1) / 2 * 2), Ui.color(a, R.color.text_hint));
            badge.setBackground(bg);
            LinearLayout.LayoutParams bp = new LinearLayout.LayoutParams(-2, -2);
            bp.setMarginEnd(Ui.dp(a, 10));
            facts.addView(badge, bp);
        }
        StringBuilder sb = new StringBuilder();
        if (m.w > 0 && m.h > 0) {
            if (!m.video) sb.append(String.format(Locale.US, "%.1f MP", m.w * (double) m.h / 1_000_000d)).append("  \u00b7  ");
            sb.append(m.w).append(" \u00d7 ").append(m.h).append("  \u00b7  ");
        }
        if (m.video && m.duration > 0) sb.append(Fmt.dur(m.duration)).append("  \u00b7  ");
        sb.append(Fmt.size(m.size));
        TextView fv = new TextView(a);
        fv.setText(sb.toString());
        fv.setTextSize(14);
        fv.setTextColor(Ui.color(a, R.color.text_secondary));
        facts.addView(fv, new LinearLayout.LayoutParams(0, -2, 1f));
        file.addView(facts);

        // camera and exposure arrive from a background read
        final LinearLayout extra = card(a, box);
        extra.setVisibility(View.GONE);

        LinearLayout where = card(a, box);
        boolean any = false;
        if (m.bucket != null && !m.bucket.isEmpty()) {
            any |= kv(a, where, a.getString(R.string.i_album), m.bucket, any);
        }
        if (!m.path.isEmpty()) any |= kv(a, where, a.getString(R.string.i_path), m.path, any);
        if (!m.path.isEmpty() && Semo.hasFiles(a)) {
            where.addView(hair(a));
            TextView sf = new TextView(a);
            sf.setText(R.string.eco_show_files);
            sf.setTextSize(16);
            sf.setTextColor(Ui.color(a, R.color.accent));
            sf.setPadding(Ui.dp(a, 16), Ui.dp(a, 14), Ui.dp(a, 16), Ui.dp(a, 14));
            sf.setTextAlignment(View.TEXT_ALIGNMENT_VIEW_START);
            Ui.press(a, sf);
            sf.setOnClickListener(v -> {
                close.run();
                Semo.showInFiles(a, m.path);
            });
            where.addView(sf);
            any = true;
        }
        if (!any) where.setVisibility(View.GONE);

        d.setContentView(root);
        Window w = d.getWindow();
        if (w != null) {
            w.setBackgroundDrawable(new ColorDrawable(0));
            w.setLayout(-1, -1);
            w.addFlags(WindowManager.LayoutParams.FLAG_DIM_BEHIND);
            w.setDimAmount(0.42f);
            w.getDecorView().setPadding(0, 0, 0, 0);
        }
        sheet.setTranslationY(a.getResources().getDisplayMetrics().heightPixels);
        d.show();
        sheet.post(() -> sheet.animate().translationY(0f).setDuration(IosSpring.SMOOTH.duration())
                .setInterpolator(IosSpring.SMOOTH).start());

        new Thread(() -> {
            final java.util.List<String[]> more = new java.util.ArrayList<>();
            try {
                if (m.video) video(a, m, more);
                else exif(a, m, more);
            } catch (Throwable ignored) {
            }
            a.runOnUiThread(() -> {
                if (a.isFinishing() || a.isDestroyed() || !d.isShowing()) return;
                boolean shown = false;
                for (String[] e : more) shown |= kv(a, extra, e[0], e[1], shown);
                if (shown) extra.setVisibility(View.VISIBLE);
            });
        }).start();
    }

    private static LinearLayout card(BaseActivity a, LinearLayout parent) {
        LinearLayout c = new LinearLayout(a);
        c.setOrientation(LinearLayout.VERTICAL);
        GradientDrawable g = new GradientDrawable();
        g.setCornerRadius(Ui.dp(a, 18));
        g.setColor(Ui.color(a, R.color.field));
        c.setBackground(g);
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(-1, -2);
        lp.topMargin = Ui.dp(a, 12);
        parent.addView(c, lp);
        return c;
    }

    private static View hair(BaseActivity a) {
        View v = new View(a);
        v.setBackgroundColor(Ui.color(a, R.color.stroke_soft));
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(-1, Math.max(1, Ui.dp(a, 1) / 2));
        lp.setMarginStart(Ui.dp(a, 16));
        v.setLayoutParams(lp);
        return v;
    }

    /** A label on the left and its value on the right; returns false when there was nothing to show. */
    private static boolean kv(BaseActivity a, LinearLayout card, String label, String value, boolean divider) {
        if (value == null || value.isEmpty()) return false;
        if (divider) card.addView(hair(a));
        LinearLayout row = new LinearLayout(a);
        row.setOrientation(LinearLayout.HORIZONTAL);
        row.setPadding(Ui.dp(a, 16), Ui.dp(a, 13), Ui.dp(a, 16), Ui.dp(a, 13));
        TextView l = new TextView(a);
        l.setText(label);
        l.setTextSize(15);
        l.setTextColor(Ui.color(a, R.color.text_secondary));
        l.setTextAlignment(View.TEXT_ALIGNMENT_VIEW_START);
        row.addView(l, new LinearLayout.LayoutParams(-2, -2));
        TextView v = new TextView(a);
        v.setText(value);
        v.setTextSize(15);
        v.setTextColor(Ui.color(a, R.color.text_primary));
        v.setGravity(Gravity.END);
        v.setTextAlignment(View.TEXT_ALIGNMENT_VIEW_END);
        v.setTextIsSelectable(true);
        LinearLayout.LayoutParams vp = new LinearLayout.LayoutParams(0, -2, 1f);
        vp.setMarginStart(Ui.dp(a, 16));
        row.addView(v, vp);
        card.addView(row);
        return true;
    }

    private static void exif(BaseActivity a, Media m, java.util.List<String[]> out) throws Exception {
        try (InputStream in = a.getContentResolver().openInputStream(m.uri)) {
            if (in == null) return;
            ExifInterface ex = new ExifInterface(in);
            String make = ex.getAttribute(ExifInterface.TAG_MAKE);
            String model = ex.getAttribute(ExifInterface.TAG_MODEL);
            if (make != null || model != null) {
                String cam = ((make == null ? "" : make) + " " + (model == null ? "" : model)).trim();
                out.add(new String[]{a.getString(R.string.i_camera), cam});
            }
            StringBuilder sb = new StringBuilder();
            String f = ex.getAttribute(ExifInterface.TAG_F_NUMBER);
            if (f != null) sb.append("f/").append(f).append("   ");
            String t = ex.getAttribute(ExifInterface.TAG_EXPOSURE_TIME);
            if (t != null) {
                try {
                    double d = Double.parseDouble(t);
                    sb.append(d < 1 ? "1/" + Math.round(1 / d) + " s" : d + " s").append("   ");
                } catch (Exception e) {
                    sb.append(t).append(" s   ");
                }
            }
            String iso = ex.getAttribute(ExifInterface.TAG_PHOTOGRAPHIC_SENSITIVITY);
            if (iso != null) sb.append("ISO ").append(iso).append("   ");
            String fl = ex.getAttribute(ExifInterface.TAG_FOCAL_LENGTH);
            if (fl != null) {
                try {
                    String[] p = fl.split("/");
                    double v = p.length == 2 ? Double.parseDouble(p[0]) / Double.parseDouble(p[1]) : Double.parseDouble(fl);
                    sb.append(String.format(Locale.US, "%.1f mm", v));
                } catch (Exception e) {
                    sb.append(fl).append(" mm");
                }
            }
            if (sb.toString().trim().length() > 0) out.add(new String[]{a.getString(R.string.i_exposure), sb.toString().trim()});
            double[] ll = ex.getLatLong();
            if (ll != null) {
                out.add(new String[]{a.getString(R.string.i_location), String.format(Locale.US, "%.5f, %.5f", ll[0], ll[1])});
            }
        }
    }

    private static void video(BaseActivity a, Media m, java.util.List<String[]> out) throws Exception {
        MediaMetadataRetriever r = new MediaMetadataRetriever();
        try {
            r.setDataSource(a, m.uri);
            String br = r.extractMetadata(MediaMetadataRetriever.METADATA_KEY_BITRATE);
            if (br != null) {
                out.add(new String[]{a.getString(R.string.i_bitrate), String.format(Locale.US, "%.2f Mbps", Long.parseLong(br) / 1_000_000d)});
            }
            String fps = r.extractMetadata(MediaMetadataRetriever.METADATA_KEY_CAPTURE_FRAMERATE);
            if (fps != null) {
                try {
                    out.add(new String[]{a.getString(R.string.i_fps), String.format(Locale.US, "%.0f fps", Float.parseFloat(fps))});
                } catch (Exception ignored) {
                }
            }
        } finally {
            try {
                r.release();
            } catch (Exception ignored) {
            }
        }
        MediaExtractor ex = new MediaExtractor();
        try {
            ex.setDataSource(a, m.uri, null);
            for (int i = 0; i < ex.getTrackCount(); i++) {
                MediaFormat f = ex.getTrackFormat(i);
                String mime = f.getString(MediaFormat.KEY_MIME);
                if (mime == null) continue;
                StringBuilder sb = new StringBuilder(mime.substring(mime.indexOf('/') + 1));
                if (mime.startsWith("video/")) {
                    if (f.containsKey(MediaFormat.KEY_WIDTH)) sb.append("  ·  ").append(f.getInteger(MediaFormat.KEY_WIDTH)).append("×").append(f.getInteger(MediaFormat.KEY_HEIGHT));
                    out.add(new String[]{a.getString(R.string.i_vcodec), sb.toString()});
                } else if (mime.startsWith("audio/")) {
                    if (f.containsKey(MediaFormat.KEY_CHANNEL_COUNT)) sb.append("  ·  ").append(f.getInteger(MediaFormat.KEY_CHANNEL_COUNT)).append(" ch");
                    if (f.containsKey(MediaFormat.KEY_SAMPLE_RATE)) sb.append("  ·  ").append(f.getInteger(MediaFormat.KEY_SAMPLE_RATE) / 1000f).append(" kHz");
                    out.add(new String[]{a.getString(R.string.i_acodec), sb.toString()});
                }
            }
        } finally {
            ex.release();
        }
    }

    /** iOS 27: rate a photo or video from one to five stars (tap the same star again to clear it). */
    private static void ratingRow(final BaseActivity a, LinearLayout card, final Media m) {
        LinearLayout row = new LinearLayout(a);
        row.setGravity(Gravity.CENTER_VERTICAL);
        row.setPadding(Ui.dp(a, 16), Ui.dp(a, 8), Ui.dp(a, 12), Ui.dp(a, 8));
        final TextView label = new TextView(a);
        label.setTextSize(16);
        label.setTextAlignment(View.TEXT_ALIGNMENT_VIEW_START);
        row.addView(label, new LinearLayout.LayoutParams(0, -2, 1f));
        final TextView[] st = new TextView[5];
        for (int i = 0; i < 5; i++) {
            final int n = i + 1;
            TextView s = new TextView(a);
            s.setTextSize(26);
            s.setGravity(Gravity.CENTER);
            s.setPadding(Ui.dp(a, 3), 0, Ui.dp(a, 3), 0);
            s.setClickable(true);
            s.setTag(R.id.tag_elastic, Boolean.TRUE);
            s.setOnClickListener(v -> {
                int now = Meta.rating(m) == n ? 0 : n;
                Meta.setRating(a, m, now);
                paintStars(a, st, label, now);
            });
            st[i] = s;
            row.addView(s);
        }
        paintStars(a, st, label, Meta.rating(m));
        card.addView(row);
    }

    private static void paintStars(BaseActivity a, TextView[] st, TextView label, int r) {
        label.setText(r == 0 ? a.getString(R.string.i_unrated) : a.getString(R.string.i_rating));
        label.setTextColor(Ui.color(a, r == 0 ? R.color.text_secondary : R.color.text_primary));
        for (int i = 0; i < st.length; i++) {
            st[i].setText(i < r ? "\u2605" : "\u2606");
            st[i].setTextColor(i < r ? 0xFFFFC21A : Ui.color(a, R.color.text_hint));
        }
    }

    /** iOS 27: free keywords that the search then finds. */
    private static void keywordsRow(final BaseActivity a, LinearLayout card, final Media m) {
        android.widget.EditText e = new android.widget.EditText(a);
        e.setHint(R.string.i_keywords_hint);
        e.setText(Meta.keywords(m));
        e.setTextSize(16);
        e.setSingleLine(true);
        e.setTextColor(Ui.color(a, R.color.text_primary));
        e.setHintTextColor(Ui.color(a, R.color.text_hint));
        e.setBackground(null);
        e.setPadding(Ui.dp(a, 16), Ui.dp(a, 14), Ui.dp(a, 16), Ui.dp(a, 14));
        e.setTextAlignment(View.TEXT_ALIGNMENT_VIEW_START);
        e.addTextChangedListener(new android.text.TextWatcher() {
            @Override
            public void beforeTextChanged(CharSequence s, int st, int c, int af) {
            }

            @Override
            public void onTextChanged(CharSequence s, int st, int b, int c) {
            }

            @Override
            public void afterTextChanged(android.text.Editable s) {
                Meta.setKeywords(a, m, s.toString());
            }
        });
        card.addView(e);
    }
}
