package com.gallery.app;

import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.os.Bundle;
import android.view.Gravity;
import android.view.View;
import android.widget.FrameLayout;
import android.widget.ImageButton;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;
import android.widget.Toast;

import com.bumptech.glide.Glide;
import com.google.mlkit.common.model.DownloadConditions;
import com.google.mlkit.common.model.RemoteModelManager;
import com.google.mlkit.nl.translate.TranslateLanguage;
import com.google.mlkit.nl.translate.TranslateRemoteModel;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Locale;
import java.util.Set;

/**
 * Settings > Downloads and engines: everything the app can download, what it takes on disk, and a way to download,
 * remove or forbid it (automatic downloads off / Wi-Fi only).
 */
public class DownloadsActivity extends BaseActivity {
    private static final int BLUE = 0xFF007AFF, INDIGO = 0xFF5856D6, GREEN = 0xFF34C759, ORANGE = 0xFFFF9500,
            GRAY = 0xFF8E8E93, TEAL = 0xFF30B0C7, PURPLE = 0xFFAF52DE;

    private LinearLayout content;
    private TextView barTitle;
    /** Translation languages on the device; null while they are being read. */
    private List<String> langs;
    private boolean working;
    private boolean segBusy;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        FrameLayout frame = new FrameLayout(this);
        frame.setBackgroundColor(Ui.color(this, R.color.bg_group));
        LinearLayout root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);
        frame.addView(root, new FrameLayout.LayoutParams(-1, -1));
        setContentView(frame);
        useGroupedBackground();
        enableSwipeBack();

        FrameLayout bar = new FrameLayout(this);
        ImageButton back = new ImageButton(this);
        back.setImageResource(R.drawable.ic_back);
        back.setImageTintList(android.content.res.ColorStateList.valueOf(Ui.color(this, R.color.text_primary)));
        back.setScaleType(ImageView.ScaleType.CENTER);
        GradientDrawable bg = new GradientDrawable();
        bg.setShape(GradientDrawable.OVAL);
        bg.setColor(Ui.color(this, R.color.surface));
        bg.setStroke(Math.max(1, Ui.dp(this, 1) / 2), Ui.color(this, R.color.stroke_soft));
        back.setBackground(bg);
        back.setContentDescription(getString(R.string.back));
        Ui.press(this, back);
        back.setOnClickListener(v -> getOnBackPressedDispatcher().onBackPressed());
        FrameLayout.LayoutParams bl = new FrameLayout.LayoutParams(Ui.dp(this, 40), Ui.dp(this, 40), Gravity.START | Gravity.CENTER_VERTICAL);
        bl.setMarginStart(Ui.dp(this, 16));
        bar.addView(back, bl);
        barTitle = new TextView(this);
        barTitle.setText(R.string.dl_title);
        barTitle.setTextSize(17);
        barTitle.setTypeface(Typeface.create("sans-serif-medium", Typeface.BOLD));
        barTitle.setTextColor(Ui.color(this, R.color.text_primary));
        barTitle.setAlpha(0f);
        bar.addView(barTitle, new FrameLayout.LayoutParams(-2, -2, Gravity.CENTER));
        root.addView(bar, new LinearLayout.LayoutParams(-1, Ui.dp(this, 56)));

        ScrollView scroll = new ScrollView(this);
        scroll.setVerticalScrollBarEnabled(false);
        scroll.setOverScrollMode(View.OVER_SCROLL_NEVER);
        content = new LinearLayout(this);
        content.setOrientation(LinearLayout.VERTICAL);
        content.setPadding(0, 0, 0, Ui.dp(this, 48));
        scroll.addView(content, new FrameLayout.LayoutParams(-1, -2));
        root.addView(scroll, new LinearLayout.LayoutParams(-1, 0, 1f));
        final int fade = Ui.dp(this, 46);
        scroll.setOnScrollChangeListener((v, x, y, ox, oy) -> barTitle.setAlpha(Math.max(0f, Math.min(1f, (y - fade * 0.4f) / (fade * 0.6f)))));
        Ui.autoGroup(this, content);
        Motion.install(this, R.anim.act_open_enter, R.anim.act_open_exit, R.anim.act_close_enter, R.anim.act_close_exit);
    }

    @Override
    protected void onResume() {
        super.onResume();
        render();
        refreshModels();
    }

    private void refreshModels() {
        RemoteModelManager.getInstance().getDownloadedModels(TranslateRemoteModel.class)
                .addOnSuccessListener(this::onModels)
                .addOnFailureListener(e -> {
                    langs = new ArrayList<>();
                    render();
                });
    }

    private void onModels(Set<TranslateRemoteModel> models) {
        List<String> l = new ArrayList<>();
        for (TranslateRemoteModel m : models) l.add(m.getLanguage());
        Collections.sort(l);
        langs = l;
        if (!isFinishing() && !isDestroyed()) render();
    }

    private static String langName(String tag) {
        String n = Locale.forLanguageTag(tag).getDisplayLanguage(Locale.getDefault());
        return n == null || n.isEmpty() ? tag : n.substring(0, 1).toUpperCase(Locale.getDefault()) + n.substring(1);
    }

    private void render() {
        content.removeAllViews();
        TextView big = new TextView(this);
        big.setText(R.string.dl_title);
        big.setTextSize(34);
        big.setTypeface(Typeface.create("sans-serif", Typeface.BOLD));
        big.setTextColor(Ui.color(this, R.color.text_primary));
        big.setTextAlignment(View.TEXT_ALIGNMENT_VIEW_START);
        big.setPaddingRelative(Ui.dp(this, 32), Ui.dp(this, 2), Ui.dp(this, 32), Ui.dp(this, 10));
        content.addView(big);

        // rules
        content.addView(Ui.sectionTitle(this, getString(R.string.dl_rules)));
        Ui.Toggle auto = Ui.toggle(this, content, R.string.dl_auto, R.string.dl_auto_sub, Downloads.auto(this), R.drawable.ic_download, BLUE);
        auto.onChange((b, on) -> Store.setBool(this, "dl_auto", on));
        content.addView(auto.view);
        Ui.Toggle wifi = Ui.toggle(this, content, R.string.dl_wifi, R.string.dl_wifi_sub, Downloads.wifiOnly(this), R.drawable.ic_download, GREEN);
        wifi.onChange((b, on) -> Store.setBool(this, "dl_wifi", on));
        content.addView(wifi.view);
        content.addView(Ui.footer(this, getString(R.string.dl_rules_note)));

        // Live Text language data
        content.addView(Ui.sectionTitle(this, getString(R.string.dl_ocr_sec)));
        boolean ready = TessEngine.ready(this);
        long bytes = Downloads.size(TessEngine.root(this));
        content.addView(Ui.rowView(this, content, new Row(R.drawable.ic_live_text, false, getString(R.string.dl_ocr_name),
                ready ? getString(R.string.dl_installed, Downloads.fmt(bytes)) : getString(R.string.dl_not_installed), false, true).tint(INDIGO),
                this::ocrMenu));
        content.addView(Ui.footer(this, getString(R.string.dl_ocr_note)));

        // translation languages
        content.addView(Ui.sectionTitle(this, getString(R.string.dl_tr_sec)));
        if (langs == null) {
            content.addView(Ui.rowView(this, content, new Row(R.drawable.ic_text, false, getString(R.string.dl_working), "", false, false).tint(GRAY), null));
        } else {
            for (final String tag : langs) {
                if ("en".equals(tag)) continue;                      // English is always on the device
                content.addView(Ui.rowView(this, content, new Row(R.drawable.ic_text, false, langName(tag),
                        getString(R.string.dl_downloaded), false, true).tint(ORANGE), v -> modelMenu(v, tag)));
            }
            content.addView(Ui.rowView(this, content, new Row(R.drawable.ic_download, true, getString(R.string.dl_add_lang), "", false, true).tint(BLUE),
                    v -> addLanguage()));
        }
        content.addView(Ui.footer(this, getString(R.string.dl_tr_note)));

        // subject cut-out
        content.addView(Ui.sectionTitle(this, getString(R.string.dl_seg_sec)));
        boolean seg = Downloads.segReady(this);
        content.addView(Ui.rowView(this, content, new Row(R.drawable.ic_image, false, getString(R.string.dl_seg_name),
                seg ? getString(R.string.dl_installed, Downloads.fmt(Downloads.size(SegModel.root(this))))
                        : getString(segBusy ? R.string.dl_seg_busy : R.string.dl_seg_missing), false, !segBusy).tint(PURPLE),
                segBusy ? null : this::segMenu));
        content.addView(Ui.footer(this, getString(R.string.dl_seg_note)));

        // space used
        content.addView(Ui.sectionTitle(this, getString(R.string.dl_cache_sec)));
        content.addView(Ui.rowView(this, content, new Row(R.drawable.ic_delete, false, getString(R.string.dl_cache_thumbs),
                Downloads.fmt(Downloads.size(Downloads.thumbCache(this))), false, true).tint(TEAL), v -> confirmClear(true)));
        content.addView(Ui.rowView(this, content, new Row(R.drawable.ic_delete, false, getString(R.string.dl_cache_temp),
                Downloads.fmt(Downloads.tempSize(this)), false, true).tint(GRAY), v -> confirmClear(false)));
        content.addView(Ui.footer(this, getString(R.string.dl_cache_note)));
    }

    private void toast(int res) {
        Toast.makeText(this, res, Toast.LENGTH_SHORT).show();
    }

    private DownloadConditions conditions() {
        DownloadConditions.Builder b = new DownloadConditions.Builder();
        if (Downloads.wifiOnly(this)) b.requireWifi();
        return b.build();
    }

    // ---- Live Text data

    private void ocrMenu(View anchor) {
        List<PullDown.Row> rows = new ArrayList<>();
        if (TessEngine.ready(this)) {
            rows.add(PullDown.danger(getString(R.string.delete), R.drawable.ic_delete, () -> {
                Downloads.delete(TessEngine.root(this));
                toast(R.string.dl_removed);
                render();
            }));
        } else {
            rows.add(PullDown.action(getString(R.string.dl_install), R.drawable.ic_download, this::installOcr));
        }
        PullDown.show(this, anchor, rows);
    }

    private void installOcr() {
        if (working) return;
        working = true;
        toast(R.string.dl_working);
        final android.content.Context app = getApplicationContext();
        new Thread(() -> {
            boolean ok = TessEngine.installBundled(app);          // the data ships inside the APK: no network
            if (!ok && Downloads.allowed(app)) {
                try {
                    TessEngine.download(app, null);
                    ok = TessEngine.ready(app);
                } catch (Exception e) {
                    ok = false;
                }
            }
            final boolean done = ok;
            runOnUiThread(() -> {
                working = false;
                toast(done ? R.string.dl_done : (Downloads.allowed(app) ? R.string.dl_failed : R.string.dl_blocked));
                if (!isFinishing() && !isDestroyed()) render();
            });
        }).start();
    }

    // ---- translation models

    private void modelMenu(View anchor, final String tag) {
        List<PullDown.Row> rows = new ArrayList<>();
        rows.add(PullDown.danger(getString(R.string.delete), R.drawable.ic_delete, () ->
                RemoteModelManager.getInstance().deleteDownloadedModel(new TranslateRemoteModel.Builder(tag).build())
                        .addOnCompleteListener(t -> {
                            toast(R.string.dl_removed);
                            refreshModels();
                        })));
        PullDown.show(this, anchor, rows);
    }

    private void addLanguage() {
        final List<String> tags = new ArrayList<>();
        for (String t : TranslateLanguage.getAllLanguages()) if (!"en".equals(t) && (langs == null || !langs.contains(t))) tags.add(t);
        Collections.sort(tags, (a, b) -> langName(a).compareToIgnoreCase(langName(b)));
        CharSequence[] names = new CharSequence[tags.size()];
        for (int i = 0; i < names.length; i++) names[i] = langName(tags.get(i));
        new Dlg(this).setTitle(R.string.dl_add_lang).setItems(names, (d, which) -> {
            final String tag = tags.get(which);
            if (Downloads.wifiOnly(this) && Downloads.metered(this)) {
                toast(R.string.dl_blocked);
                return;
            }
            toast(R.string.dl_working);
            RemoteModelManager.getInstance().download(new TranslateRemoteModel.Builder(tag).build(), conditions())
                    .addOnSuccessListener(v -> {
                        toast(R.string.dl_done);
                        refreshModels();
                    })
                    .addOnFailureListener(e -> toast(R.string.dl_failed));
        }).setNegativeButton(R.string.cancel, null).show();
    }

    // ---- subject cut-out model

    private void segMenu(View anchor) {
        List<PullDown.Row> rows = new ArrayList<>();
        if (SegModel.ready(this)) {
            rows.add(PullDown.danger(getString(R.string.delete), R.drawable.ic_delete, () -> {
                SegModel.release();
                Downloads.delete(SegModel.root(this));
                toast(R.string.dl_removed);
                render();
            }));
        } else {
            rows.add(PullDown.action(getString(R.string.dl_install), R.drawable.ic_download, this::downloadSegmentation));
        }
        PullDown.show(this, anchor, rows);
    }

    private void downloadSegmentation() {
        if (working || segBusy) return;
        final android.content.Context app = getApplicationContext();
        segBusy = true;
        render();
        new Thread(() -> {
            Throwable err = null;
            boolean ok = SegModel.installBundled(app);            // shipped inside the APK: no network
            if (!ok) {
                if (Downloads.wifiOnly(app) && Downloads.metered(app)) {
                    err = new java.io.IOException("blocked");
                } else {
                    try {
                        SegModel.download(app, null);             // the app downloads and installs it by itself
                        ok = SegModel.ready(app);
                        if (!ok) err = new java.io.IOException("bad file");
                    } catch (Throwable t) {
                        err = t;
                    }
                }
            }
            final Throwable fail = ok ? null : err;
            runOnUiThread(() -> {
                segBusy = false;
                if (fail == null) {
                    toast(R.string.dl_done);
                } else if (!isFinishing() && !isDestroyed()) {
                    if ("blocked".equals(fail.getMessage())) {
                        toast(R.string.dl_blocked);
                    } else {
                        String detail = fail.getClass().getSimpleName() + (fail.getMessage() == null ? "" : ": " + fail.getMessage());
                        Dlg.result(this, false, getString(R.string.dl_failed), getString(R.string.dl_seg_fail_msg) + "\n\n" + detail);
                    }
                }
                if (!isFinishing() && !isDestroyed()) render();
            });
        }).start();
    }

    // ---- space

    private void confirmClear(final boolean thumbs) {
        new Dlg(this).setTitle(thumbs ? R.string.dl_cache_thumbs : R.string.dl_cache_temp)
                .setMessage(thumbs ? R.string.dl_clear_thumbs_msg : R.string.dl_clear_temp_msg)
                .setPositiveButton(R.string.delete, (d, w) -> {
                    final android.content.Context app = getApplicationContext();
                    if (thumbs) {
                        Glide.get(app).clearMemory();
                        new Thread(() -> {
                            Glide.get(app).clearDiskCache();
                            runOnUiThread(() -> {
                                toast(R.string.dl_removed);
                                if (!isFinishing() && !isDestroyed()) render();
                            });
                        }).start();
                    } else {
                        Downloads.clearTemp(app);
                        toast(R.string.dl_removed);
                        render();
                    }
                })
                .setNegativeButton(R.string.cancel, null).show();
    }
}
