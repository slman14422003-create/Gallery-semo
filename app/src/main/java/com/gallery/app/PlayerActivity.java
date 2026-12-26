package com.gallery.app;

import android.animation.Animator;
import android.animation.AnimatorListenerAdapter;
import android.animation.ValueAnimator;
import android.app.PictureInPictureParams;
import android.content.Intent;
import android.content.pm.ActivityInfo;
import android.content.res.ColorStateList;
import android.content.res.Configuration;
import android.database.Cursor;
import android.graphics.Color;
import android.graphics.Outline;
import android.graphics.drawable.GradientDrawable;
import android.media.AudioManager;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.os.SystemClock;
import android.provider.OpenableColumns;
import android.provider.Settings;
import android.util.Rational;
import android.view.Choreographer;
import android.view.GestureDetector;
import android.view.Gravity;
import android.view.HapticFeedbackConstants;
import android.view.MotionEvent;
import android.view.ScaleGestureDetector;
import android.view.VelocityTracker;
import android.view.View;
import android.view.ViewConfiguration;
import android.view.ViewOutlineProvider;
import android.view.WindowManager;
import android.widget.FrameLayout;
import android.widget.ImageButton;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.SeekBar;
import android.widget.TextView;
import android.widget.Toast;

import androidx.activity.OnBackPressedCallback;
import androidx.activity.result.ActivityResultLauncher;
import androidx.activity.result.contract.ActivityResultContracts;
import androidx.core.graphics.Insets;
import androidx.core.view.ViewCompat;
import androidx.core.view.WindowCompat;
import androidx.core.view.WindowInsetsCompat;
import androidx.core.view.WindowInsetsControllerCompat;

import com.bumptech.glide.Glide;
import com.bumptech.glide.signature.ObjectKey;

import java.io.File;
import java.io.FileOutputStream;
import java.io.InputStream;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

/**
 * The video player: ExoPlayer first, libVLC automatically when a file is not supported. iOS style: the controls
 * spring in and out as one group, the poster of the file stays until the first frame, swipe down from the middle
 * closes it (the picture follows the finger), double-tap skips with a ripple, swipe the sides for brightness /
 * volume, swipe across to seek, pinch to zoom, hold for 2x speed.
 */
public class PlayerActivity extends BaseActivity {
    private static final float[] SPEEDS = {0.25f, 0.5f, 0.75f, 1f, 1.25f, 1.5f, 1.75f, 2f, 3f, 4f};
    private static final int[] ASPECT_NAMES = {R.string.asp_fit, R.string.asp_stretch, R.string.asp_crop, R.string.asp_169, R.string.asp_43};
    private static final int SEEK_MAX = 10000;

    private final Handler ui = new Handler(Looper.getMainLooper());
    private final List<Media> playlist = new ArrayList<>();
    private int idx;
    private PlayerEngine engine;
    private String engineKind = "exo";
    private FrameLayout root, stage, controls;
    private View scrim, dim;
    private ImageView poster;
    private LinearLayout topBar, centerBar, bottomBar;
    private TextView titleTv, curTv, durTv, engineTv, speedBtn;
    private PlayerFx.Pill hud;
    private PlayerFx.LevelPill brightPill, volPill;
    private PlayerFx.SpeedPill speedPill;
    private PlayerFx.SkipRipple skipRipple;
    private SeekBar seek;
    private ImageButton playBtn, rewBtn, fwdBtn;
    private View lockFab;
    private GlassSource src;
    private SpinnerView spinner;
    private OnBackPressedCallback lockBack;
    private boolean controlsOn = false, locked = false, dragging = false, playing = false, ended = false;
    // controls group animation: 0 = hidden, 1 = shown (a spring may pass 1)
    private float ctrlP = 0f, ctrlTarget = 0f;
    private ValueAnimator ctrlAnim;
    private int d14, d20;
    // close / dismiss
    private boolean closing = false, dismissing = false, animatedClose = false;
    private ValueAnimator awayAnim;
    private float cornerR = 0f;
    // poster cover + progress painting
    private boolean posterGone = false, spinnerWanted = false, frameOn = false, entered = false;
    private Boolean playShown;
    private int lastProg = -1;
    private long lastSec = -1, lastDur = -1, lastLive = 0, chainUntil = 0;
    private boolean chainHandled = false;
    // engine recovery: every config (exo, vlc-hw, vlc-sw) is tried once per failure before giving up
    private volatile int engineGen = 0;
    private boolean vlcHw = true, manualEngine = false, errorShown = false, skipTried = false;
    private final java.util.Set<String> tried = new java.util.HashSet<>();
    private long lastPos = 0, recoveredAt = -1;
    private final List<String> errors = new ArrayList<>();
    // files from other apps (and any file that cannot be read randomly) are copied to the cache so seeking always works
    private Uri cachedUri;
    private boolean cacheTried;
    private int cacheToken;
    private float speed = 1f, zoom = 1f;
    private int aspect = 0;
    private boolean loop = false;
    private int orient = 0;   // 0 auto, 1 landscape, 2 portrait
    private int vw, vh;
    private long lastSave = 0;
    private float brightness = -1f;
    private AudioManager audio;
    private ActivityResultLauncher<String[]> subPicker;

    private final Runnable hideRun = () -> {
        if (playing && !dragging && !closing) setControls(false);
    };
    private final Runnable beat = new Runnable() {
        @Override
        public void run() {
            bookkeeping();
            ui.postDelayed(this, 500);
        }
    };
    private final Choreographer.FrameCallback frameCb = t -> {
        frameOn = false;
        if (progressLive()) {
            paintProgress();
            scheduleFrame();
        }
    };
    private final Runnable spinnerShow = () -> {
        if (spinnerWanted && spinner != null) PlayerFx.pop(spinner, true, 0.8f);
    };
    private final Runnable posterFallback = this::hidePoster;
    private final Runnable lockHide = () -> {
        if (locked && lockFab != null) PlayerFx.pop(lockFab, false, 0.8f);
    };
    private final Runnable levelHide = () -> {
        if (brightPill != null) PlayerFx.pop(brightPill, false, 0.9f);
        if (volPill != null) PlayerFx.pop(volPill, false, 0.9f);
    };

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        // the entrance is played inside the window (scrim fade + settle); the screen underneath stays where it is
        Motion.install(this, R.anim.none, R.anim.hold, R.anim.hold_close, R.anim.player_close_exit);
        playlist.clear();
        for (Media m : Library.session) if (m.video) playlist.add(m);
        Media start = Library.session.isEmpty() ? null : Library.session.get(Math.min(Library.sessionIndex, Library.session.size() - 1));
        if (playlist.isEmpty()) {
            finish();
            return;
        }
        idx = Math.max(0, playlist.indexOf(start));
        audio = (AudioManager) getSystemService(AUDIO_SERVICE);
        d14 = Ui.dp(this, 14);
        d20 = Ui.dp(this, 20);

        WindowCompat.setDecorFitsSystemWindows(getWindow(), false);
        getWindow().setStatusBarColor(Color.TRANSPARENT);
        getWindow().setNavigationBarColor(Color.TRANSPARENT);
        getWindow().addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
        if (Build.VERSION.SDK_INT >= 28) {
            getWindow().getAttributes().layoutInDisplayCutoutMode = WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_SHORT_EDGES;
        }
        build();
        try {
            speed = Float.parseFloat(Store.str(this, "speed", "1"));
        } catch (NumberFormatException e) {
            speed = 1f;
        }
        speedBtn.setText(fmtSpeed(speed) + "×");
        subPicker = registerForActivityResult(new ActivityResultContracts.OpenDocument(), this::onSubtitlePicked);
        lockBack = new OnBackPressedCallback(false) {
            @Override
            public void handleOnBackPressed() {
                flashLock();
            }
        };
        getOnBackPressedDispatcher().addCallback(this, lockBack);
        startEngine(preferredKind(), Store.bool(this, "hw", true));
        openCurrent(true);
        ui.post(beat);
        root.post(this::playEnter);
    }

    @Override
    protected void onPostCreate(Bundle b) {
        super.onPostCreate(b);
        WindowInsetsControllerCompat c = WindowCompat.getInsetsController(getWindow(), getWindow().getDecorView());
        c.setAppearanceLightStatusBars(false);
        c.setAppearanceLightNavigationBars(false);
        c.setSystemBarsBehavior(WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE);
        c.hide(WindowInsetsCompat.Type.systemBars());
    }

    /** A translucent window refuses an orientation request on Android 8.0: never let that crash the player. */
    private void requestOrient(int o) {
        try {
            setRequestedOrientation(o);
        } catch (IllegalStateException ignored) {
        }
    }

    // ------------------------------------------------------------------ UI

    /** Round liquid glass icon button (top bar, lock). */
    private GlassPanel glassButton(int icon, int desc) {
        return Glass.icon(this, src, icon, desc, 46, Color.WHITE, Glass.OVER_MEDIA, null);
    }

    /** Icon with no background (sits inside the tool capsule). */
    private ImageButton toolIconFlat(int icon, int desc, View.OnClickListener click) {
        ImageButton b = new ImageButton(this);
        b.setImageResource(icon);
        b.setImageTintList(ColorStateList.valueOf(Color.WHITE));
        b.setScaleType(ImageView.ScaleType.CENTER);
        b.setBackground(null);
        b.setContentDescription(getString(desc));
        PlayerFx.press(b, 0.86f, 0.55f);
        b.setOnClickListener(click);
        return b;
    }

    private LinearLayout.LayoutParams toolLp() {
        return new LinearLayout.LayoutParams(0, Ui.dp(this, 46), 1f);
    }

    private void build() {
        root = new FrameLayout(this);
        setContentView(root);
        View content = findViewById(android.R.id.content);
        if (content != null) content.setTag(R.id.tag_insets, Boolean.TRUE);

        // black backdrop that fades in / out on its own, so the screen underneath shows while the picture shrinks away
        scrim = new View(this);
        scrim.setBackgroundColor(Color.BLACK);
        scrim.setAlpha(0f);
        root.addView(scrim, new FrameLayout.LayoutParams(-1, -1));

        src = new GlassSource(this);          // the video is what the liquid glass controls look through
        stage = src;
        stage.setOutlineProvider(new ViewOutlineProvider() {
            @Override
            public void getOutline(View v, Outline o) {
                o.setRoundRect(0, 0, v.getWidth(), v.getHeight(), cornerR);
            }
        });
        root.addView(stage, new FrameLayout.LayoutParams(-1, -1));

        // poster of the file (same bitmap the viewer shows): covers the black gap until the first frame is out
        poster = new ImageView(this);
        poster.setScaleType(ImageView.ScaleType.FIT_CENTER);
        stage.addView(poster, new FrameLayout.LayoutParams(-1, -1));

        View gestures = new View(this);
        root.addView(gestures, new FrameLayout.LayoutParams(-1, -1));
        setupGestures(gestures);

        controls = new FrameLayout(this);
        root.addView(controls, new FrameLayout.LayoutParams(-1, -1));
        // iPhone video: the picture is dimmed while the controls are up
        dim = new View(this);
        dim.setBackgroundColor(0x29000000);
        controls.addView(dim, new FrameLayout.LayoutParams(-1, -1));

        // top (iOS 26 Photos video): glass back circle, centred title pill, "..." circle with the menu
        topBar = new LinearLayout(this);
        topBar.setOrientation(LinearLayout.HORIZONTAL);
        topBar.setGravity(Gravity.CENTER_VERTICAL);
        GlassPanel back = glassButton(R.drawable.ic_back, R.string.back);
        back.setOnClickListener(v -> closeAnimated());
        topBar.addView(back, new LinearLayout.LayoutParams(Ui.dp(this, 46), Ui.dp(this, 46)));
        titleTv = new TextView(this);
        titleTv.setTextColor(Color.WHITE);
        titleTv.setTextSize(15);
        titleTv.setTypeface(android.graphics.Typeface.create("sans-serif-medium", android.graphics.Typeface.BOLD));
        titleTv.setSingleLine(true);
        titleTv.setEllipsize(android.text.TextUtils.TruncateAt.MIDDLE);
        titleTv.setPadding(Ui.dp(this, 18), 0, Ui.dp(this, 18), 0);
        titleTv.setGravity(Gravity.CENTER);
        LinearLayout.LayoutParams tlp = new LinearLayout.LayoutParams(0, Ui.dp(this, 46), 1f);
        tlp.setMargins(Ui.dp(this, 10), 0, Ui.dp(this, 10), 0);
        topBar.addView(Glass.wrap(this, src, titleTv, -1, Glass.OVER_MEDIA, new FrameLayout.LayoutParams(-1, -1)), tlp);
        engineTv = new TextView(this);                  // kept for engine.name(); the engine switch lives in the "..." menu
        GlassPanel moreTop = glassButton(R.drawable.ic_more, R.string.t_more);
        moreTop.setOnClickListener(v -> showMore(v));
        topBar.addView(moreTop, new LinearLayout.LayoutParams(Ui.dp(this, 46), Ui.dp(this, 46)));
        controls.addView(topBar, new FrameLayout.LayoutParams(-1, -2, Gravity.TOP));

        // centre (iPhone): bare white glyphs, no discs - previous, back 10, play / pause, forward 10, next
        centerBar = new LinearLayout(this);
        centerBar.setOrientation(LinearLayout.HORIZONTAL);
        centerBar.setGravity(Gravity.CENTER);
        centerBar.setLayoutDirection(View.LAYOUT_DIRECTION_LTR);
        ImageButton prev = bare(R.drawable.ic_skip_prev, R.string.prev, 46);
        rewBtn = bare(R.drawable.ic_rewind, R.string.back10, 58);
        fwdBtn = bare(R.drawable.ic_forward, R.string.fwd10, 58);
        ImageButton next = bare(R.drawable.ic_skip_next, R.string.next, 46);
        playBtn = bare(R.drawable.ic_play_fill, R.string.play, 84);
        prev.setOnClickListener(v -> step(-1));
        next.setOnClickListener(v -> step(1));
        rewBtn.setOnClickListener(v -> {
            spinGlyph(rewBtn, -42f);
            skip(-10_000);
        });
        fwdBtn.setOnClickListener(v -> {
            spinGlyph(fwdBtn, 42f);
            skip(10_000);
        });
        playBtn.setOnClickListener(v -> togglePlay());
        int[] sizes = {46, 58, 84, 58, 46};
        ImageButton[] tb = {prev, rewBtn, playBtn, fwdBtn, next};
        for (int i = 0; i < tb.length; i++) {
            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(Ui.dp(this, sizes[i]), Ui.dp(this, sizes[i]));
            lp.setMargins(Ui.dp(this, i == 2 ? 12 : 7), 0, Ui.dp(this, i == 2 ? 12 : 7), 0);
            GlassPanel disc = Glass.wrap(this, src, tb[i], -1, Glass.OVER_MEDIA, new FrameLayout.LayoutParams(-1, -1));
            disc.setTag(R.id.tag_elastic, Boolean.TRUE);       // the whole glass disc swells, stretches and springs back
            tb[i].setTag(R.id.tag_no_elastic, Boolean.TRUE);
            centerBar.addView(disc, lp);
        }
        controls.addView(centerBar, new FrameLayout.LayoutParams(-2, -2, Gravity.CENTER));

        // bottom (iPhone): thin scrubber that grows under the finger, elapsed on the left and remaining on the right,
        // and the tools in one glass capsule underneath
        bottomBar = new LinearLayout(this);
        bottomBar.setOrientation(LinearLayout.VERTICAL);
        bottomBar.setPadding(Ui.dp(this, 8), 0, Ui.dp(this, 8), 0);
        final LinearLayout scrub = new LinearLayout(this);
        scrub.setOrientation(LinearLayout.VERTICAL);
        curTv = timeText();
        durTv = timeText();
        seek = new SeekBar(this);
        seek.setMax(SEEK_MAX);
        seek.setThumb(null);
        seek.setSplitTrack(false);
        seek.setPadding(0, 0, 0, 0);
        seek.setProgressDrawable(scrubberTrack());
        seek.setOnSeekBarChangeListener(new SeekBar.OnSeekBarChangeListener() {
            @Override
            public void onProgressChanged(SeekBar s, int p, boolean fromUser) {
                if (!fromUser || engine == null) return;
                long d = engine.duration();
                long t = d * p / SEEK_MAX;
                setTimes(t, d);
                long now = SystemClock.uptimeMillis();
                if (engine.liveScrub() && now - lastLive > 90) {
                    lastLive = now;
                    engine.seekTo(t);
                }
            }

            @Override
            public void onStartTrackingTouch(SeekBar s) {
                dragging = true;
                ui.removeCallbacks(hideRun);
                if (engine != null) engine.setScrubbing(true);
                s.animate().cancel();
                s.animate().scaleY(2.4f).setDuration(IosSpring.SNAPPY.duration()).setInterpolator(IosSpring.SNAPPY).start();
                s.performHapticFeedback(HapticFeedbackConstants.CLOCK_TICK);
            }

            @Override
            public void onStopTrackingTouch(SeekBar s) {
                dragging = false;
                s.animate().cancel();
                s.animate().scaleY(1f).setDuration(IosSpring.SMOOTH.duration()).setInterpolator(IosSpring.SMOOTH).start();
                if (engine != null) {
                    engine.setScrubbing(false);
                    engine.seekTo(engine.duration() * s.getProgress() / SEEK_MAX);
                }
                lastProg = s.getProgress();
                scheduleHide();
                kickProgress();
            }
        });
        LinearLayout.LayoutParams slp = new LinearLayout.LayoutParams(-1, Ui.dp(this, 30));
        scrub.addView(seek, slp);
        LinearLayout timeRow = new LinearLayout(this);
        timeRow.setLayoutDirection(View.LAYOUT_DIRECTION_LTR);
        timeRow.addView(curTv, new LinearLayout.LayoutParams(0, -2, 1f));
        timeRow.addView(durTv, new LinearLayout.LayoutParams(0, -2, 1f));
        curTv.setGravity(Gravity.START);
        durTv.setGravity(Gravity.END);
        LinearLayout.LayoutParams trp = new LinearLayout.LayoutParams(-1, -2);
        scrub.addView(timeRow, trp);
        scrub.setPadding(Ui.dp(this, 22), 0, Ui.dp(this, 22), Ui.dp(this, 6));
        curTv.setShadowLayer(Ui.dp(this, 3), 0f, 1f, 0x99000000);
        durTv.setShadowLayer(Ui.dp(this, 3), 0f, 1f, 0x99000000);
        bottomBar.addView(scrub, new LinearLayout.LayoutParams(-1, -2));

        LinearLayout tools = new LinearLayout(this);
        tools.setOrientation(LinearLayout.HORIZONTAL);
        tools.setGravity(Gravity.CENTER_VERTICAL);
        tools.setLayoutDirection(View.LAYOUT_DIRECTION_LTR);
        tools.setPadding(Ui.dp(this, 6), 0, Ui.dp(this, 6), 0);
        tools.addView(toolIconFlat(R.drawable.ic_lock, R.string.t_lock, v -> setLocked(true)), toolLp());
        speedBtn = new TextView(this);
        speedBtn.setText("1×");
        speedBtn.setTextColor(Color.WHITE);
        speedBtn.setTextSize(15);
        speedBtn.setTypeface(android.graphics.Typeface.DEFAULT_BOLD);
        speedBtn.setGravity(Gravity.CENTER);
        speedBtn.setContentDescription(getString(R.string.t_speed));
        PlayerFx.press(speedBtn, 0.86f, 0.55f);
        speedBtn.setOnClickListener(this::pickSpeed);
        tools.addView(speedBtn, toolLp());
        tools.addView(toolIconFlat(R.drawable.ic_aspect, R.string.t_aspect, v -> cycleAspect()), toolLp());
        tools.addView(toolIconFlat(R.drawable.ic_rotate, R.string.t_rotate, v -> cycleOrientation()), toolLp());
        tools.addView(toolIconFlat(R.drawable.ic_subtitle, R.string.t_subs, this::pickSubs), toolLp());
        tools.addView(toolIconFlat(R.drawable.ic_music, R.string.t_audio, this::pickAudio), toolLp());
        tools.addView(toolIconFlat(R.drawable.ic_share, R.string.share, v -> {
            if (!playlist.isEmpty()) Actions.share(this, java.util.Collections.singletonList(playlist.get(idx)));
        }), toolLp());
        bottomBar.addView(Glass.wrap(this, src, tools, -1, Glass.OVER_MEDIA, new FrameLayout.LayoutParams(-1, -1)),
                new LinearLayout.LayoutParams(-1, Ui.dp(this, 54)));
        controls.addView(bottomBar, new FrameLayout.LayoutParams(-1, -2, Gravity.BOTTOM));
        controls.setVisibility(View.INVISIBLE);
        applyCtrl(0f);

        // feedback layers above the controls
        skipRipple = new PlayerFx.SkipRipple(this);
        root.addView(skipRipple, new FrameLayout.LayoutParams(-1, -1));

        hud = new PlayerFx.Pill(this);
        root.addView(hud, new FrameLayout.LayoutParams(-2, -2, Gravity.TOP | Gravity.CENTER_HORIZONTAL));
        speedPill = new PlayerFx.SpeedPill(this);
        root.addView(speedPill, new FrameLayout.LayoutParams(-2, -2, Gravity.TOP | Gravity.CENTER_HORIZONTAL));
        brightPill = new PlayerFx.LevelPill(this);
        volPill = new PlayerFx.LevelPill(this);
        root.addView(brightPill, new FrameLayout.LayoutParams(Ui.dp(this, 56), Ui.dp(this, 190), Gravity.LEFT | Gravity.CENTER_VERTICAL));
        root.addView(volPill, new FrameLayout.LayoutParams(Ui.dp(this, 56), Ui.dp(this, 190), Gravity.RIGHT | Gravity.CENTER_VERTICAL));

        spinner = new SpinnerView(this);
        spinner.setColor(Color.WHITE);
        root.addView(spinner, new FrameLayout.LayoutParams(Ui.dp(this, 52), Ui.dp(this, 52), Gravity.CENTER));
        spinner.setVisibility(View.GONE);

        lockFab = glassButton(R.drawable.ic_lock_fill, R.string.t_unlock);
        lockFab.setVisibility(View.GONE);
        lockFab.setOnClickListener(v -> setLocked(false));
        FrameLayout.LayoutParams lp = new FrameLayout.LayoutParams(Ui.dp(this, 52), Ui.dp(this, 52), Gravity.CENTER_VERTICAL | Gravity.START);
        lp.setMarginStart(Ui.dp(this, 24));
        root.addView(lockFab, lp);

        ViewCompat.setOnApplyWindowInsetsListener(root, (v, insets) -> {
            Insets b = insets.getInsets(WindowInsetsCompat.Type.systemBars() | WindowInsetsCompat.Type.displayCutout());
            topBar.setPadding(Ui.dp(this, 12) + b.left, b.top + Ui.dp(this, 10), Ui.dp(this, 12) + b.right, 0);
            FrameLayout.LayoutParams bp = (FrameLayout.LayoutParams) bottomBar.getLayoutParams();
            bp.setMargins(Ui.dp(this, 12) + b.left, 0, Ui.dp(this, 12) + b.right, Ui.dp(this, 12) + b.bottom);
            bottomBar.setLayoutParams(bp);
            bottomBar.setPadding(0, 0, 0, 0);
            int pillTop = b.top + Ui.dp(this, 70);
            ((FrameLayout.LayoutParams) hud.getLayoutParams()).topMargin = pillTop;
            ((FrameLayout.LayoutParams) speedPill.getLayoutParams()).topMargin = pillTop;
            ((FrameLayout.LayoutParams) brightPill.getLayoutParams()).leftMargin = Ui.dp(this, 22) + b.left;
            ((FrameLayout.LayoutParams) volPill.getLayoutParams()).rightMargin = Ui.dp(this, 22) + b.right;
            hud.requestLayout();
            speedPill.requestLayout();
            brightPill.requestLayout();
            volPill.requestLayout();
            return insets;
        });
    }

    /** Bare white glyph with no background (iPhone transport controls): dims and shrinks under the finger. */
    private ImageButton bare(int icon, int desc, int sizeDp) {
        ImageButton b = new ImageButton(this);
        b.setImageResource(icon);
        b.setImageTintList(ColorStateList.valueOf(Color.WHITE));
        b.setScaleType(ImageView.ScaleType.FIT_CENTER);
        int pad = Ui.dp(this, Math.round(sizeDp * 0.18f));
        b.setPadding(pad, pad, pad, pad);
        b.setBackground(null);
        b.setContentDescription(getString(desc));
        PlayerFx.press(b, 0.84f, 0.55f);
        return b;
    }

    /** The skip arrows turn a little in their direction and spring back, like the iPhone ones. */
    private void spinGlyph(View v, float deg) {
        v.animate().cancel();
        v.setRotation(deg);
        v.animate().rotation(0f).setDuration(IosSpring.BOUNCY.duration()).setInterpolator(IosSpring.BOUNCY).start();
    }

    /** Thin rounded track: translucent white behind, solid white for the played part. */
    private android.graphics.drawable.Drawable scrubberTrack() {
        int h = Ui.dp(this, 5);
        GradientDrawable bg = new GradientDrawable();
        bg.setCornerRadius(h);
        bg.setColor(0x59FFFFFF);
        bg.setSize(-1, h);
        GradientDrawable fg = new GradientDrawable();
        fg.setCornerRadius(h);
        fg.setColor(Color.WHITE);
        fg.setSize(-1, h);
        android.graphics.drawable.ClipDrawable clip = new android.graphics.drawable.ClipDrawable(fg, Gravity.START, android.graphics.drawable.ClipDrawable.HORIZONTAL);
        android.graphics.drawable.LayerDrawable ld = new android.graphics.drawable.LayerDrawable(new android.graphics.drawable.Drawable[]{bg, clip});
        ld.setId(0, android.R.id.background);
        ld.setId(1, android.R.id.progress);
        return ld;
    }

    /** Elapsed on the left, time remaining (with a minus) on the right. */
    private void setTimes(long pos, long dur) {
        curTv.setText(Fmt.dur(pos));
        if (dur > 0) durTv.setText("-" + Fmt.dur(Math.max(0, dur - pos)));
    }

    private TextView timeText() {
        TextView t = new TextView(this);
        t.setTextColor(Color.WHITE);
        t.setTextSize(13f);
        t.setAlpha(0.85f);
        t.setText("0:00");
        t.setMinWidth(Ui.dp(this, 44));
        t.setGravity(Gravity.CENTER);
        return t;
    }

    // ------------------------------------------------------------------ engines

    private String preferredKind() {
        return "vlc".equals(Store.str(this, "engine", "auto")) ? "vlc" : "exo";
    }

    private String configName() {
        return "vlc".equals(engineKind) ? (vlcHw ? "vlc-hw" : "vlc-sw") : "exo";
    }

    /** Events of an old (replaced) engine, or arriving after the screen closed, are dropped; everything runs on the UI thread. */
    private PlayerEngine.Callback guard(final int gen) {
        return new PlayerEngine.Callback() {
            private boolean failed;

            private void post(Runnable r) {
                ui.post(() -> {
                    if (gen == engineGen && engine != null && !isFinishing() && !isDestroyed()) r.run();
                });
            }

            @Override
            public void onPlaying(boolean p) {
                post(() -> handlePlaying(p));
            }

            @Override
            public void onBuffering(boolean b) {
                post(() -> spin(b));
            }

            @Override
            public void onReady() {
                post(PlayerActivity.this::kickProgress);
            }

            @Override
            public void onEnded() {
                post(PlayerActivity.this::handleEnded);
            }

            @Override
            public void onError(String msg) {
                post(() -> {
                    if (failed) return;
                    failed = true;
                    errors.add(configName() + ": " + msg + " @" + Fmt.dur(Math.max(lastPos, engine.position())));
                    handleError();
                });
            }

            @Override
            public void onVideoSize(int w, int h) {
                post(() -> handleVideoSize(w, h));
            }

            @Override
            public void onFirstFrame() {
                post(PlayerActivity.this::hidePoster);
            }

            @Override
            public void onTracksChanged() {
            }
        };
    }

    private void startEngine(String kind, boolean hw) {
        engineKind = kind;
        vlcHw = hw;
        tried.add("vlc".equals(kind) ? (hw ? "vlc-hw" : "vlc-sw") : "exo");
        engineGen++;
        if (engine != null) {
            stage.removeView(engine.view());
            engine.release();
            engine = null;
        }
        PlayerEngine.Callback cb = guard(engineGen);
        if ("vlc".equals(kind)) {
            try {
                engine = new VlcEngine(this, cb, hw);
            } catch (Throwable t) {
                engineKind = "exo";
                tried.add("exo");
                engine = new ExoEngine(this, cb);
            }
        } else {
            engine = new ExoEngine(this, cb);
        }
        stage.addView(engine.view(), 0, new FrameLayout.LayoutParams(-1, -1));
        engineTv.setText(engine.name());
        engine.setSpeed(speed);
        engine.setAspect(aspect);
        engine.setLooping(loop);
    }

    private void startConfig(String cfg) {
        if ("exo".equals(cfg)) startEngine("exo", true);
        else startEngine("vlc", "vlc-hw".equals(cfg));
    }

    private void resetRecovery() {
        tried.clear();
        tried.add(configName());
        skipTried = false;
        errorShown = false;
        recoveredAt = -1;
        lastPos = 0;
        errors.clear();
        cacheTried = false;
    }

    private void toggleEngine() {
        if (locked || engine == null) return;
        manualEngine = true;
        long pos = Math.max(lastPos, engine.position());
        tried.clear();
        skipTried = false;
        errorShown = false;
        startEngine("vlc".equals(engineKind) ? "exo" : "vlc", Store.bool(this, "hw", true));
        openUri(pos, true);
        hudShow(getString(R.string.engine_switched, engine.name()));
    }

    private void openCurrent(boolean allowResume) {
        Media m = playlist.get(idx);
        titleTv.setText(m.name);
        ended = false;
        loadPoster(m);
        resetZoom(false);
        lastProg = -1;
        lastSec = -1;
        long start = 0;
        if (allowResume && Store.bool(this, "resume", true)) {
            long r = Store.resume(this, m.resumeKey());
            if (r > 5000 && (m.duration <= 0 || r < m.duration - 8000)) {
                start = r;
                hudShow(getString(R.string.resumed_from, Fmt.dur(r)));
            }
        }
        // a previous file may have needed a fallback engine: every new file starts with the preferred one again
        boolean hw = Store.bool(this, "hw", true);
        if (!manualEngine && (!preferredKind().equals(engineKind) || ("vlc".equals(engineKind) && vlcHw != hw))) {
            startEngine(preferredKind(), hw);
        }
        dropCache();
        resetRecovery();
        if (external(m)) cacheAndPlay(m, start, true);
        else openUri(start, true);
    }

    private boolean external(Media m) {
        return m.id <= 0 && m.uri != null && "content".equals(m.uri.getScheme());
    }

    private Uri sourceUri(Media m) {
        return cachedUri != null ? cachedUri : m.uri;
    }

    private void dropCache() {
        cacheToken++;
        cachedUri = null;
        File[] fs = new File(getCacheDir(), "play").listFiles();
        if (fs != null) for (File f : fs) f.delete();
    }

    private static boolean seekable(android.content.ContentResolver cr, Uri u) {
        try (android.os.ParcelFileDescriptor p = cr.openFileDescriptor(u, "r")) {
            if (p == null) return false;
            android.system.Os.lseek(p.getFileDescriptor(), 0, android.system.OsConstants.SEEK_END);
            return true;
        } catch (Throwable t) {
            return false;
        }
    }

    private Uri copyToCache(Media m, int token) throws Exception {
        File dir = new File(getCacheDir(), "play");
        dir.mkdirs();
        String nm = m.name == null ? "" : m.name;
        int dot = nm.lastIndexOf('.');
        String ext = dot >= 0 && nm.length() - dot <= 6 ? nm.substring(dot).replaceAll("[^A-Za-z0-9.]", "") : "";
        File f = new File(dir, "cur_" + System.currentTimeMillis() + ext);
        long size = m.size;
        if (size <= 0) {
            try (Cursor c = getContentResolver().query(m.uri, new String[]{OpenableColumns.SIZE}, null, null, null)) {
                if (c != null && c.moveToFirst() && !c.isNull(0)) size = c.getLong(0);
            } catch (Throwable ignored) {
            }
        }
        if (size > 0 && dir.getUsableSpace() < size + (64L << 20)) return null;
        boolean ok = false;
        try (InputStream in = getContentResolver().openInputStream(m.uri); FileOutputStream out = new FileOutputStream(f)) {
            if (in == null) return null;
            byte[] buf = new byte[256 * 1024];
            long done = 0;
            int lastPct = -1, n;
            while ((n = in.read(buf)) > 0) {
                if (token != cacheToken) return null;
                out.write(buf, 0, n);
                done += n;
                if (size > 0) {
                    final int pct = (int) (done * 100 / size);
                    if (pct != lastPct) {
                        lastPct = pct;
                        ui.post(() -> {
                            if (token == cacheToken) hudShow(getString(R.string.preparing_file) + " " + pct + "%");
                        });
                    }
                }
            }
            ok = true;
        } finally {
            if (!ok) f.delete();
        }
        return Uri.fromFile(f);
    }

    /**
     * Plays a file that cannot be read randomly from where it is: copies it to the cache first (a seek on such a
     * source is what failed) and plays the local copy. {@code check}: only copy when the source is not seekable.
     */
    private void cacheAndPlay(final Media m, final long start, final boolean check) {
        spinNow();
        final int token = ++cacheToken;
        new Thread(() -> {
            Uri r = null;
            boolean needed = true;
            try {
                if (check && seekable(getContentResolver(), m.uri)) needed = false;
                else r = copyToCache(m, token);
            } catch (Throwable ignored) {
            }
            final Uri res = r;
            final boolean copied = needed;
            ui.post(() -> {
                if (token != cacheToken || engine == null || isFinishing() || isDestroyed()) return;
                spin(false);
                if (res != null) cachedUri = res;
                else if (copied && !check) {
                    errors.add("cache copy failed");
                    showPlayError();
                    return;
                }
                engine.open(sourceUri(m), start, true);
                setPlayingUi(true);
            });
        }).start();
    }

    private void openUri(long start, boolean play) {
        Media m = playlist.get(idx);
        engine.open(sourceUri(m), start, play);
        setPlayingUi(play);
    }

    private void handlePlaying(boolean p) {
        playing = p;
        if (closing) return;
        setPlayingUi(p);
        if (p) {
            ended = false;
            scheduleHide();
            kickProgress();
            ui.removeCallbacks(posterFallback);
            ui.postDelayed(posterFallback, 500);   // safety net when an engine reports no first frame
        } else {
            setControls(true);
            kickProgress();
        }
    }

    private void handleEnded() {
        ended = true;
        Store.setResume(this, playlist.get(idx).resumeKey(), 0);
        if (Store.bool(this, "autonext", true) && idx < playlist.size() - 1) {
            step(1);
        } else {
            playing = false;
            setPlayingUi(false);
            setControls(true);
        }
    }

    /** The next engine / decoding mode that was not tried yet for this failure (null when everything failed). */
    private String nextConfig() {
        boolean hw = Store.bool(this, "hw", true);
        String[] order = "vlc".equals(preferredKind())
                ? new String[]{hw ? "vlc-hw" : "vlc-sw", "vlc-sw", "exo"}
                : new String[]{"exo", hw ? "vlc-hw" : "vlc-sw", "vlc-sw"};
        for (String c : order) if (!tried.contains(c)) return c;
        return null;
    }

    /**
     * Playback failed (often in the middle of a big or old file): carry on from the same spot with the next engine,
     * then with software decoding, then once more a few seconds further on (a damaged stretch), before giving up.
     */
    private void handleError() {
        spin(false);
        // resume from where playback last really ran: after a failed seek the engine reports the unreadable target
        long pos = lastPos > 0 ? lastPos : (engine == null ? 0 : engine.position());
        Media m = playlist.get(idx);
        String next = nextConfig();
        if (next == null && !cacheTried && cachedUri == null && "content".equals(m.uri.getScheme())) {
            // every engine failed on the original source: play a local copy of the file instead
            cacheTried = true;
            tried.clear();
            recoveredAt = pos;
            errors.add("-> cache copy");
            startEngine(preferredKind(), Store.bool(this, "hw", true));
            cacheAndPlay(m, pos, false);
            hudShow(getString(R.string.preparing_file));
            return;
        }
        boolean skipped = false;
        if (next == null && !skipTried && pos > 0 && (m.duration <= 0 || pos + 8000 < m.duration)) {
            skipTried = true;
            skipped = true;
            pos += 8000;
            tried.clear();
            next = nextConfig();
        }
        if (next == null) {
            showPlayError();
            return;
        }
        recoveredAt = pos;
        startConfig(next);
        openUri(pos, true);
        hudShow(getString(skipped ? R.string.recover_skip : "exo".equals(next) ? R.string.engine_switched
                : "vlc-sw".equals(next) ? R.string.fallback_sw : R.string.fallback_vlc, engine.name()));
    }

    private void showPlayError() {
        if (errorShown || isFinishing() || isDestroyed()) return;
        errorShown = true;
        hidePoster();
        new Dlg(this)
                .setTitle(R.string.play_error)
                .setMessage(getString(R.string.play_error_msg) + "\n\n" + android.text.TextUtils.join("\n", errors))
                .setPositiveButton(R.string.open_with, (d, w) -> openExternal())
                .setNegativeButton(R.string.close, (d, w) -> finish())
                .setOnCancelListener(d -> finish())
                .show();
    }

    private void handleVideoSize(int w, int h) {
        if (w > 0 && h > 0) {
            vw = w;
            vh = h;
            if (orient == 0 && Store.bool(this, "autorotate", true) && !isInPip()) {
                requestOrient(w >= h ? ActivityInfo.SCREEN_ORIENTATION_SENSOR_LANDSCAPE
                        : ActivityInfo.SCREEN_ORIENTATION_SENSOR_PORTRAIT);
            }
        }
    }

    private void openExternal() {
        try {
            Media m = playlist.get(idx);
            Intent i = new Intent(Intent.ACTION_VIEW).setDataAndType(m.uri, Actions.mimeOf(m));
            i.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION);
            startActivity(Intent.createChooser(i, getString(R.string.open_with)));
        } catch (Exception e) {
            Toast.makeText(this, R.string.error, Toast.LENGTH_SHORT).show();
        }
        finish();
    }

    // ------------------------------------------------------------------ transport

    private void setPlayingUi(boolean p) {
        if (playShown != null && playShown == p) return;
        boolean first = playShown == null;
        playShown = p;
        playBtn.setImageResource(p ? R.drawable.ic_pause_fill : R.drawable.ic_play_fill);
        playBtn.setContentDescription(getString(p ? R.string.pause : R.string.play));
        if (!first) {
            playBtn.animate().cancel();
            playBtn.setScaleX(0.78f);
            playBtn.setScaleY(0.78f);
            playBtn.animate().scaleX(1f).scaleY(1f).setDuration(IosSpring.BOUNCY.duration()).setInterpolator(IosSpring.BOUNCY).start();
        }
    }

    private void togglePlay() {
        if (engine == null) return;
        if (ended) {
            ended = false;
            engine.seekTo(0);
            engine.play();
        } else if (engine.isPlaying()) engine.pause();
        else engine.play();
    }

    private void skip(long delta) {
        if (engine == null) return;
        long d = engine.duration();
        long t = Math.max(0, engine.position() + delta);
        if (d > 0) t = Math.min(t, d - 500);
        engine.seekTo(t);
        scheduleHide();
        kickProgress();
    }

    private void step(int dir) {
        int n = idx + dir;
        if (n < 0 || n >= playlist.size()) return;
        saveResume();
        idx = n;
        openCurrent(false);
    }

    /** Twice a second, whatever is on screen: remembers the last real position, recovery state and the resume point. */
    private void bookkeeping() {
        if (engine == null) return;
        long p = engine.position();
        if (playing && p > 0) {
            lastPos = p;
            if (recoveredAt >= 0 && p > recoveredAt + 5000) {   // playing again: a later failure gets a full set of retries
                recoveredAt = -1;
                skipTried = false;
                tried.clear();
                tried.add(configName());
            }
        }
        long now = System.currentTimeMillis();
        if (playing && now - lastSave > 5000) {
            lastSave = now;
            saveResume();
        }
    }

    private void saveResume() {
        if (engine == null || playlist.isEmpty()) return;
        Media m = playlist.get(idx);
        long p = engine.position(), d = engine.duration();
        if (p <= 0) p = lastPos;   // an engine that just failed reports 0: keep the last good spot
        if (p <= 0) return;
        Store.setResume(this, m.resumeKey(), d > 0 && p > d - 8000 ? 0 : p);
    }

    // ------------------------------------------------------------------ controls visibility

    /** Draws the whole controls group at progress p (0 hidden, 1 shown; a spring may pass 1 a little). */
    private void applyCtrl(float p) {
        ctrlP = p;
        float a = PlayerFx.clamp(p, 0f, 1f);
        dim.setAlpha(a);
        topBar.setAlpha(a);
        topBar.setTranslationY(-(1f - p) * d14);
        bottomBar.setAlpha(a);
        bottomBar.setTranslationY((1f - p) * d20);
        centerBar.setAlpha(PlayerFx.clamp(p * 1.25f, 0f, 1f));
        float s = 0.86f + 0.14f * p;
        centerBar.setScaleX(s);
        centerBar.setScaleY(s);
    }

    private void ctrlLayers(boolean on) {
        int t = on ? View.LAYER_TYPE_HARDWARE : View.LAYER_TYPE_NONE;
        topBar.setLayerType(t, null);
        centerBar.setLayerType(t, null);
        bottomBar.setLayerType(t, null);
    }

    /** One animator moves the whole group, so it can be reversed half way from exactly where it is. */
    private void setControls(boolean on) {
        if (closing || isInPip()) return;
        if (locked) on = false;
        controlsOn = on;
        if (on) scheduleHide();
        else ui.removeCallbacks(hideRun);
        final float to = on ? 1f : 0f;
        if (to == ctrlTarget && (ctrlAnim != null || ctrlP == to)) return;
        ctrlTarget = to;
        if (ctrlAnim != null) ctrlAnim.cancel();
        if (on) controls.setVisibility(View.VISIBLE);
        ctrlLayers(true);
        ValueAnimator va = ValueAnimator.ofFloat(ctrlP, to);
        va.setDuration(on ? IosSpring.SMOOTH.duration() : 190);
        va.setInterpolator(on ? IosSpring.SMOOTH : PlayerFx.EASE_IN);
        va.addUpdateListener(an -> applyCtrl((float) an.getAnimatedValue()));
        va.addListener(new AnimatorListenerAdapter() {
            private boolean cancelled;

            @Override
            public void onAnimationCancel(Animator animation) {
                cancelled = true;
            }

            @Override
            public void onAnimationEnd(Animator animation) {
                if (cancelled) return;
                ctrlAnim = null;
                ctrlLayers(false);
                applyCtrl(to);
                if (to == 0f) controls.setVisibility(View.INVISIBLE);
            }
        });
        ctrlAnim = va;
        va.start();
        if (on) kickProgress();
    }

    private void ctrlInstant(boolean on) {
        if (ctrlAnim != null) {
            ctrlAnim.cancel();
            ctrlAnim = null;
        }
        ctrlLayers(false);
        ctrlTarget = on ? 1f : 0f;
        controlsOn = on;
        applyCtrl(ctrlTarget);
        controls.setVisibility(on ? View.VISIBLE : View.INVISIBLE);
    }

    private void scheduleHide() {
        ui.removeCallbacks(hideRun);
        if (playing) ui.postDelayed(hideRun, 3500);
    }

    // ------------------------------------------------------------------ entrance / poster / spinner

    /** iOS open: the backdrop fades to black while the picture settles in; the controls spring in right after. */
    private void playEnter() {
        if (isFinishing() || isDestroyed() || closing) return;
        entered = true;
        scrim.setAlpha(0f);
        scrim.animate().alpha(1f).setDuration(300).setInterpolator(PlayerFx.EASE_OUT).start();
        stage.setScaleX(0.955f);
        stage.setScaleY(0.955f);
        stage.animate().scaleX(1f).scaleY(1f).setDuration(IosSpring.SMOOTH.duration()).setInterpolator(IosSpring.SMOOTH).start();
        if (!posterGone) {
            poster.setAlpha(0f);
            poster.animate().alpha(1f).setDuration(200).start();
        }
        ui.postDelayed(() -> {
            if (!closing && !isInPip() && !isDestroyed()) setControls(true);
        }, 150);
    }

    private void loadPoster(Media m) {
        posterGone = false;
        ui.removeCallbacks(posterFallback);
        poster.animate().cancel();
        poster.setAlpha(entered ? 1f : 0f);
        poster.setVisibility(View.VISIBLE);
        Glide.with(this).asBitmap().load(m.uri).override(1280, 1280)
                .signature(new ObjectKey(m.modified + ":" + m.size)).into(poster);
    }

    private void hidePoster() {
        if (posterGone || poster == null) return;
        posterGone = true;
        ui.removeCallbacks(posterFallback);
        poster.animate().cancel();
        poster.animate().alpha(0f).setDuration(240).setInterpolator(PlayerFx.EASE_OUT)
                .withEndAction(() -> {
                    if (posterGone) poster.setVisibility(View.GONE);
                }).start();
    }

    /** The busy wheel only appears when buffering lasts a moment, so quick seeks do not flicker. */
    private void spin(boolean on) {
        spinnerWanted = on;
        ui.removeCallbacks(spinnerShow);
        if (on) ui.postDelayed(spinnerShow, 320);
        else PlayerFx.pop(spinner, false, 0.8f);
    }

    private void spinNow() {
        spinnerWanted = true;
        ui.removeCallbacks(spinnerShow);
        PlayerFx.pop(spinner, true, 0.8f);
    }

    // ------------------------------------------------------------------ progress painting

    private boolean progressLive() {
        return engine != null && playing && controls.getVisibility() == View.VISIBLE && !isFinishing() && !isDestroyed();
    }

    private void scheduleFrame() {
        if (frameOn) return;
        frameOn = true;
        Choreographer.getInstance().postFrameCallback(frameCb);
    }

    /** Paints the scrubber and the times once now, and keeps doing it every frame while playing with the controls up. */
    private void kickProgress() {
        if (engine == null) return;
        paintProgress();
        if (progressLive()) scheduleFrame();
    }

    private void paintProgress() {
        if (engine == null || dragging) return;
        long d = engine.duration();
        long p = engine.position();
        if (d > 0) {
            int prog = (int) (p * SEEK_MAX / d);
            if (prog != lastProg) {
                lastProg = prog;
                seek.setProgress(prog);
            }
        }
        long sec = p / 1000;
        if (sec != lastSec || d != lastDur) {
            lastSec = sec;
            lastDur = d;
            setTimes(p, d);
        }
    }

    // ------------------------------------------------------------------ HUD

    private void hudShow(String s) {
        hud.flash(s, 1000);
    }

    private void levelShow(PlayerFx.LevelPill pill, int iconRes, float frac) {
        pill.set(iconRes, frac);
        PlayerFx.pop(pill, true, 0.9f);
        ui.removeCallbacks(levelHide);
        ui.postDelayed(levelHide, 900);
    }

    private void setLocked(boolean l) {
        locked = l;
        if (lockBack != null) lockBack.setEnabled(l);
        ui.removeCallbacks(lockHide);
        if (l) {
            setControls(false);
            PlayerFx.pop(lockFab, true, 0.7f);
            ui.postDelayed(lockHide, 2000);
            hudShow(getString(R.string.locked));
            lockFab.performHapticFeedback(HapticFeedbackConstants.CONTEXT_CLICK);
        } else {
            PlayerFx.pop(lockFab, false, 0.8f);
            setControls(true);
        }
    }

    private void flashLock() {
        PlayerFx.pop(lockFab, true, 0.7f);
        ui.removeCallbacks(lockHide);
        ui.postDelayed(lockHide, 2000);
    }

    // ------------------------------------------------------------------ close / dismiss

    /** Stops what is playing and freezes the screen for the closing animation. */
    private void beginClose() {
        closing = true;
        animatedClose = true;
        ui.removeCallbacks(hideRun);
        ui.removeCallbacks(spinnerShow);
        if (ctrlAnim != null) {
            ctrlAnim.cancel();
            ctrlAnim = null;
            ctrlLayers(false);
        }
        if (engine != null) {
            try {
                engine.pause();
                saveResume();
            } catch (Throwable ignored) {
            }
        }
        stage.setClipToOutline(true);
    }

    private void setCorner(float r) {
        cornerR = r;
        stage.invalidateOutline();
    }

    /** Back arrow: the picture shrinks away, the backdrop fades and the screen underneath comes back. */
    private void closeAnimated() {
        if (closing) return;
        beginClose();
        runAway(0.86f, 0.05f, 0.9f, 280);
    }

    /**
     * Animates the picture from wherever it is to a shrunk state with the backdrop and controls gone, then closes.
     * {@code ty} is the extra drop as a fraction of the screen height.
     */
    private void runAway(float endScale, float ty, float txFactor, long dur) {
        if (awayAnim != null) awayAnim.cancel();
        final float h = Math.max(1, root.getHeight());
        final float s0 = stage.getScaleX(), tx0 = stage.getTranslationX(), ty0 = stage.getTranslationY();
        final float a0 = scrim.getAlpha(), c0 = controls.getAlpha(), r0 = cornerR;
        final float tx1 = tx0 * txFactor, ty1 = ty0 + h * ty;
        final float r1 = Ui.dpf(this, 40f);
        awayAnim = ValueAnimator.ofFloat(0f, 1f);
        awayAnim.setDuration(dur);
        awayAnim.setInterpolator(PlayerFx.EASE_IOS);
        awayAnim.addUpdateListener(an -> {
            float t = (float) an.getAnimatedValue();
            float s = s0 + (endScale - s0) * t;
            stage.setScaleX(s);
            stage.setScaleY(s);
            stage.setTranslationX(tx0 + (tx1 - tx0) * t);
            stage.setTranslationY(ty0 + (ty1 - ty0) * t);
            scrim.setAlpha(a0 * (1f - t));
            controls.setAlpha(c0 * (1f - Math.min(1f, t * 2.5f)));
            setCorner(r0 + (r1 - r0) * t);
        });
        awayAnim.addListener(new AnimatorListenerAdapter() {
            private boolean cancelled;

            @Override
            public void onAnimationCancel(Animator animation) {
                cancelled = true;
            }

            @Override
            public void onAnimationEnd(Animator animation) {
                if (!cancelled) Motion.finishNow(PlayerActivity.this);
            }
        });
        awayAnim.start();
    }

    private void beginDismiss() {
        dismissing = true;
        if (awayAnim != null) awayAnim.cancel();
        stage.animate().cancel();
        stage.setClipToOutline(true);
        ui.removeCallbacks(hideRun);
    }

    /** The picture follows the finger down, shrinking and rounding, while the backdrop fades. */
    private void updateDismiss(float tx, float ty) {
        float h = Math.max(1, root.getHeight());
        float p = PlayerFx.clamp(ty / (h * 0.5f), 0f, 1f);
        float s = 1f - 0.24f * p;
        stage.setTranslationX(tx * 0.85f);
        stage.setTranslationY(Math.max(0f, ty));
        stage.setScaleX(s);
        stage.setScaleY(s);
        scrim.setAlpha(1f - p);
        controls.setAlpha(1f - Math.min(1f, p * 3f));
        setCorner(Ui.dpf(this, 38f) * Math.min(1f, p * 3f));
    }

    private void endDismiss(float vy, boolean abort) {
        if (!dismissing) return;
        float h = Math.max(1, root.getHeight());
        boolean close = !abort && (vy > 1100f || stage.getTranslationY() > h * 0.17f);
        dismissing = false;
        if (close) {
            beginClose();
            runAway(0.7f, 0.1f, 1.2f, 260);
            return;
        }
        if (awayAnim != null) awayAnim.cancel();
        final float s0 = stage.getScaleX(), tx0 = stage.getTranslationX(), ty0 = stage.getTranslationY();
        final float a0 = scrim.getAlpha(), c0 = controls.getAlpha(), r0 = cornerR;
        awayAnim = ValueAnimator.ofFloat(0f, 1f);
        awayAnim.setDuration(IosSpring.SMOOTH.duration());
        awayAnim.setInterpolator(IosSpring.SMOOTH);
        awayAnim.addUpdateListener(an -> {
            float t = (float) an.getAnimatedValue();
            float s = s0 + (1f - s0) * t;
            stage.setScaleX(s);
            stage.setScaleY(s);
            stage.setTranslationX(tx0 * (1f - t));
            stage.setTranslationY(ty0 * (1f - t));
            scrim.setAlpha(a0 + (1f - a0) * Math.min(1f, t));
            controls.setAlpha(c0 + (1f - c0) * Math.min(1f, t));
            setCorner(r0 * (1f - Math.min(1f, t)));
        });
        awayAnim.addListener(new AnimatorListenerAdapter() {
            private boolean cancelled;

            @Override
            public void onAnimationCancel(Animator animation) {
                cancelled = true;
            }

            @Override
            public void onAnimationEnd(Animator animation) {
                if (cancelled) return;
                stage.setClipToOutline(false);
                setCorner(0f);
                scrim.setAlpha(1f);
                controls.setAlpha(1f);
                stage.setScaleX(1f);
                stage.setScaleY(1f);
                stage.setTranslationX(0f);
                stage.setTranslationY(0f);
            }
        });
        awayAnim.start();
    }

    // ------------------------------------------------------------------ gestures

    private void applyZoom() {
        stage.setScaleX(zoom);
        stage.setScaleY(zoom);
        if (zoom <= 1f) {
            stage.setTranslationX(0f);
            stage.setTranslationY(0f);
        } else {
            clampPan(0f, 0f);
        }
    }

    /** Moves the zoomed picture by (dx, dy) but never past its own edges. */
    private void clampPan(float dx, float dy) {
        float limX = (zoom - 1f) * root.getWidth() / 2f;
        float limY = (zoom - 1f) * root.getHeight() / 2f;
        stage.setTranslationX(Math.max(-limX, Math.min(limX, stage.getTranslationX() + dx)));
        stage.setTranslationY(Math.max(-limY, Math.min(limY, stage.getTranslationY() + dy)));
    }

    private void resetZoom(boolean animate) {
        zoom = 1f;
        stage.animate().cancel();
        if (!animate) {
            stage.setScaleX(1f);
            stage.setScaleY(1f);
            stage.setTranslationX(0f);
            stage.setTranslationY(0f);
            return;
        }
        stage.animate().scaleX(1f).scaleY(1f).translationX(0f).translationY(0f)
                .setDuration(IosSpring.SMOOTH.duration()).setInterpolator(IosSpring.SMOOTH).start();
    }

    private boolean sideZone(MotionEvent e, View v) {
        float x = e.getX() / Math.max(1, v.getWidth());
        return x < 0.35f || x > 0.65f;
    }

    private void doSkip(boolean right, View v) {
        skip(right ? 10_000 : -10_000);
        skipRipple.trigger(right, 10);
        chainUntil = SystemClock.uptimeMillis() + 650;
        v.performHapticFeedback(HapticFeedbackConstants.CLOCK_TICK);
    }

    private void setupGestures(View v) {
        final int[] axis = {0};            // 0 undecided, 1 horizontal, 2 brightness, 3 volume, 5 swipe down to close
        final long[] seekTo = {-1};
        final float[] startVol = {0}, startBr = {0};
        final long[] startPos = {0};
        final boolean[] holding = {false};
        final long[] shownSec = {Long.MIN_VALUE};
        final int[] lastVol = {-1};
        final float[] lastBr = {-1f};
        final VelocityTracker[] vt = {null};
        final int slop = Ui.dp(this, 14);
        final ScaleGestureDetector sg = new ScaleGestureDetector(this, new ScaleGestureDetector.SimpleOnScaleGestureListener() {
            private int shown;

            @Override
            public boolean onScale(ScaleGestureDetector d) {
                if (locked || closing) return true;
                zoom = Math.max(0.85f, Math.min(4f, zoom * d.getScaleFactor()));
                applyZoom();
                int pct = Math.round(zoom * 100f);
                if (Math.abs(pct - shown) >= 2) {
                    shown = pct;
                    if (zoom > 1.02f) hudShow(pct + "%");
                }
                return true;
            }

            @Override
            public void onScaleEnd(ScaleGestureDetector d) {
                if (zoom < 1.05f) resetZoom(true);
            }
        });
        final GestureDetector gd = new GestureDetector(this, new GestureDetector.SimpleOnGestureListener() {
            @Override
            public boolean onDown(MotionEvent e) {
                axis[0] = 0;
                seekTo[0] = -1;
                shownSec[0] = Long.MIN_VALUE;
                lastVol[0] = -1;
                lastBr[0] = -1f;
                startPos[0] = engine == null ? 0 : engine.position();
                startVol[0] = audio.getStreamVolume(AudioManager.STREAM_MUSIC);
                startBr[0] = currentBrightness();
                return true;
            }

            /** Right after a double-tap skip, more taps on the same side keep skipping at once. */
            @Override
            public boolean onSingleTapUp(MotionEvent e) {
                if (!locked && !closing && engine != null && SystemClock.uptimeMillis() < chainUntil && sideZone(e, v)) {
                    doSkip(e.getX() > v.getWidth() / 2f, v);
                    chainHandled = true;
                }
                return false;
            }

            @Override
            public boolean onSingleTapConfirmed(MotionEvent e) {
                if (chainHandled) {
                    chainHandled = false;
                    return true;
                }
                if (closing) return true;
                if (locked) {
                    flashLock();
                    return true;
                }
                setControls(!controlsOn);
                return true;
            }

            @Override
            public boolean onDoubleTap(MotionEvent e) {
                if (locked || closing || engine == null) return true;
                chainHandled = false;
                if (zoom > 1.05f) {
                    resetZoom(true);
                    return true;
                }
                float x = e.getX() / v.getWidth();
                if (x < 0.35f) doSkip(false, v);
                else if (x > 0.65f) doSkip(true, v);
                else togglePlay();
                return true;
            }

            @Override
            public void onLongPress(MotionEvent e) {
                if (locked || closing || engine == null || axis[0] != 0) return;
                holding[0] = true;
                engine.setSpeed(2f);
                speedPill.setHolding(true, "2×");
                v.performHapticFeedback(HapticFeedbackConstants.LONG_PRESS);
            }

            @Override
            public boolean onScroll(MotionEvent e1, MotionEvent e2, float dx, float dy) {
                if (locked || closing || e1 == null || engine == null || holding[0]) return true;
                if (zoom > 1.05f) {
                    clampPan(-dx, -dy);
                    return true;
                }
                float tx = e2.getX() - e1.getX(), ty = e2.getY() - e1.getY();
                if (axis[0] == 0) {
                    float rx = e1.getX() / Math.max(1, v.getWidth());
                    if (Math.abs(tx) > Math.abs(ty) * 1.4f && Math.abs(tx) > slop) axis[0] = 1;
                    else if (Math.abs(ty) > slop) axis[0] = (ty > 0 && rx > 0.3f && rx < 0.7f) ? 5 : (rx < 0.5f ? 2 : 3);
                    else return true;
                    if (axis[0] == 5) beginDismiss();
                }
                if (axis[0] == 1) {
                    long d = engine.duration();
                    long t = startPos[0] + (long) (tx / v.getWidth() * 90_000f);
                    t = Math.max(0, d > 0 ? Math.min(t, d) : t);
                    seekTo[0] = t;
                    if (t / 1000 != shownSec[0]) {
                        shownSec[0] = t / 1000;
                        long delta = (t - startPos[0]) / 1000;
                        hudShow(Fmt.dur(t) + "  (" + (delta >= 0 ? "+" : "") + delta + "s)");
                    }
                } else if (axis[0] == 2) {
                    float b = Math.max(0.02f, Math.min(1f, startBr[0] - ty / v.getHeight() * 1.3f));
                    if (Math.abs(b - lastBr[0]) >= 0.004f) {
                        lastBr[0] = b;
                        WindowManager.LayoutParams lp = getWindow().getAttributes();
                        lp.screenBrightness = b;
                        getWindow().setAttributes(lp);
                        brightness = b;
                    }
                    levelShow(brightPill, R.drawable.ic_brightness, b);
                } else if (axis[0] == 3) {
                    int max = audio.getStreamMaxVolume(AudioManager.STREAM_MUSIC);
                    float vol = Math.max(0, Math.min(max, startVol[0] - ty / v.getHeight() * max * 1.4f));
                    int vi = Math.round(vol);
                    if (vi != lastVol[0]) {
                        lastVol[0] = vi;
                        audio.setStreamVolume(AudioManager.STREAM_MUSIC, vi, 0);
                    }
                    levelShow(volPill, vi == 0 ? R.drawable.ic_volume_off : R.drawable.ic_volume, max > 0 ? vol / max : 0f);
                } else if (axis[0] == 5) {
                    updateDismiss(tx, ty);
                }
                return true;
            }
        });
        v.setOnTouchListener((view, ev) -> {
            int a = ev.getActionMasked();
            if (a == MotionEvent.ACTION_DOWN) {
                if (vt[0] != null) vt[0].recycle();
                vt[0] = VelocityTracker.obtain();
            }
            if (vt[0] != null) vt[0].addMovement(ev);
            sg.onTouchEvent(ev);
            if (!sg.isInProgress()) gd.onTouchEvent(ev);
            if (a == MotionEvent.ACTION_UP || a == MotionEvent.ACTION_CANCEL) {
                if (axis[0] == 5) {
                    float vy = 0f;
                    if (vt[0] != null) {
                        vt[0].computeCurrentVelocity(1000, ViewConfiguration.get(this).getScaledMaximumFlingVelocity());
                        vy = vt[0].getYVelocity();
                    }
                    endDismiss(vy, a == MotionEvent.ACTION_CANCEL);
                }
                axis[0] = 0;
                if (seekTo[0] >= 0 && engine != null) {
                    engine.seekTo(seekTo[0]);
                    kickProgress();
                }
                seekTo[0] = -1;
                if (holding[0] && engine != null) {
                    holding[0] = false;
                    engine.setSpeed(speed);
                    speedPill.setHolding(false, null);
                }
                if (vt[0] != null) {
                    vt[0].recycle();
                    vt[0] = null;
                }
            }
            return true;
        });
    }

    private float currentBrightness() {
        if (brightness >= 0) return brightness;
        float cur = getWindow().getAttributes().screenBrightness;
        if (cur >= 0) return cur;
        try {
            return Settings.System.getInt(getContentResolver(), Settings.System.SCREEN_BRIGHTNESS) / 255f;
        } catch (Exception e) {
            return 0.5f;
        }
    }

    // ------------------------------------------------------------------ tools

    private static String fmtSpeed(float s) {
        return s == (int) s ? String.valueOf((int) s) : String.valueOf(s);
    }

    private void pickSpeed(View anchor) {
        List<PullDown.Row> rows = new ArrayList<>();
        for (final float sp : SPEEDS) {
            rows.add(PullDown.choice(fmtSpeed(sp) + "×", sp == speed, () -> {
                speed = sp;
                Store.setStr(this, "speed", fmtSpeed(sp));
                engine.setSpeed(speed);
                speedBtn.setText(fmtSpeed(speed) + "×");
                hudShow(fmtSpeed(speed) + "×");
            }));
        }
        PullDown.show(this, anchor, rows);
    }

    private void cycleAspect() {
        aspect = (aspect + 1) % 5;
        engine.setAspect(aspect);
        resetZoom(true);
        hudShow(getString(ASPECT_NAMES[aspect]));
    }

    private void cycleOrientation() {
        orient = (orient + 1) % 3;
        if (orient == 0) requestOrient(ActivityInfo.SCREEN_ORIENTATION_UNSPECIFIED);
        else if (orient == 1) requestOrient(ActivityInfo.SCREEN_ORIENTATION_SENSOR_LANDSCAPE);
        else requestOrient(ActivityInfo.SCREEN_ORIENTATION_SENSOR_PORTRAIT);
        hudShow(getString(orient == 0 ? R.string.rot_auto : orient == 1 ? R.string.rot_land : R.string.rot_port));
    }

    /** iOS 27: pause on the frame you like and save it as a photo (Pictures/Frames), full resolution. */
    private void saveFrame() {
        if (engine == null) return;
        final Media m = playlist.get(idx);
        final long pos = engine.position();
        new Thread(() -> {
            android.media.MediaMetadataRetriever r = new android.media.MediaMetadataRetriever();
            try {
                r.setDataSource(this, m.uri);
                android.graphics.Bitmap b = r.getFrameAtTime(pos * 1000L, android.media.MediaMetadataRetriever.OPTION_CLOSEST);
                if (b == null) throw new IllegalStateException("frame");
                MediaSaver.savePicture(this, b, MediaSaver.JPEG, 95, "Frames", "FRAME_");
                Library.reloadSoon(this);
                runOnUiThread(() -> hudShow(getString(R.string.frame_saved)));
            } catch (Exception e) {
                runOnUiThread(() -> Toast.makeText(this, R.string.error, Toast.LENGTH_SHORT).show());
            } finally {
                try {
                    r.release();
                } catch (Exception ignored) {
                }
            }
        }).start();
    }

    private void showMore(View anchor) {
        List<PullDown.Row> rows = new ArrayList<>();
        rows.add(PullDown.action(getString(loop ? R.string.loop_on : R.string.t_loop), R.drawable.ic_refresh, () -> {
            loop = !loop;
            engine.setLooping(loop);
            hudShow(getString(loop ? R.string.loop_on : R.string.loop_off));
        }));
        rows.add(PullDown.action(getString(R.string.t_pip), R.drawable.ic_play, this::enterPip));
        rows.add(PullDown.action(getString(R.string.info), R.drawable.ic_info, () -> InfoSheet.show(this, playlist.get(idx))));
        rows.add(PullDown.action(getString(R.string.save_frame), R.drawable.ic_image, this::saveFrame));
        rows.add(PullDown.separator());
        rows.add(PullDown.action(getString(R.string.set_engine), R.drawable.ic_play_fill, this::toggleEngine));
        PullDown.show(this, anchor, rows);
    }

    private void pickAudio(View anchor) {
        final List<PlayerEngine.Track> l = engine.audioTracks();
        if (l.isEmpty()) {
            Toast.makeText(this, R.string.no_tracks, Toast.LENGTH_SHORT).show();
            return;
        }
        List<PullDown.Row> rows = new ArrayList<>();
        for (int i = 0; i < l.size(); i++) {
            final int k = i;
            rows.add(PullDown.choice(l.get(i).label, l.get(i).selected, () -> engine.selectAudio(k)));
        }
        PullDown.show(this, anchor, rows);
    }

    private void pickSubs(View anchor) {
        final List<PlayerEngine.Track> l = engine.textTracks();
        boolean any = false;
        for (PlayerEngine.Track t : l) if (t.selected) any = true;
        List<PullDown.Row> rows = new ArrayList<>();
        rows.add(PullDown.choice(getString(R.string.subs_off), !any, () -> engine.selectText(-1)));
        for (int i = 0; i < l.size(); i++) {
            final int k = i;
            rows.add(PullDown.choice(l.get(i).label, l.get(i).selected, () -> engine.selectText(k)));
        }
        rows.add(PullDown.separator());
        rows.add(PullDown.action(getString(R.string.subs_add), R.drawable.ic_plus, () -> subPicker.launch(new String[]{"*/*"})));
        PullDown.show(this, anchor, rows);
    }

    private void onSubtitlePicked(Uri u) {
        if (u == null) return;
        String ext = "srt";
        try (Cursor c = getContentResolver().query(u, new String[]{OpenableColumns.DISPLAY_NAME}, null, null, null)) {
            if (c != null && c.moveToFirst()) {
                String nm = c.getString(0);
                if (nm != null && nm.lastIndexOf('.') > 0) ext = nm.substring(nm.lastIndexOf('.') + 1).toLowerCase(Locale.ROOT);
            }
        } catch (Exception ignored) {
        }
        try {
            File dir = new File(getCacheDir(), "subs");
            dir.mkdirs();
            File f = new File(dir, "sub_" + System.currentTimeMillis() + "." + ext);
            try (InputStream in = getContentResolver().openInputStream(u); FileOutputStream out = new FileOutputStream(f)) {
                byte[] buf = new byte[16384];
                int n;
                while (in != null && (n = in.read(buf)) > 0) out.write(buf, 0, n);
            }
            engine.addSubtitle(Uri.fromFile(f), ext);
            hudShow(getString(R.string.subs_added));
        } catch (Exception e) {
            Toast.makeText(this, R.string.error, Toast.LENGTH_SHORT).show();
        }
    }

    // ------------------------------------------------------------------ picture in picture

    private boolean isInPip() {
        return Build.VERSION.SDK_INT >= 24 && isInPictureInPictureMode();
    }

    private void enterPip() {
        if (Build.VERSION.SDK_INT < 26) return;
        try {
            PictureInPictureParams.Builder b = new PictureInPictureParams.Builder();
            if (vw > 0 && vh > 0) {
                float r = Math.max(0.42f, Math.min(2.39f, (float) vw / vh));
                b.setAspectRatio(new Rational(Math.round(r * 1000), 1000));
            }
            enterPictureInPictureMode(b.build());
        } catch (Exception ignored) {
        }
    }

    @Override
    protected void onUserLeaveHint() {
        super.onUserLeaveHint();
        if (playing && Store.bool(this, "pip", true) && !locked) enterPip();
    }

    @Override
    public void onPictureInPictureModeChanged(boolean inPip, Configuration cfg) {
        super.onPictureInPictureModeChanged(inPip, cfg);
        if (inPip) {
            ui.removeCallbacks(hideRun);
            ctrlInstant(false);
            controls.setVisibility(View.GONE);
            PlayerFx.cancelPop(lockFab);
            lockFab.setVisibility(View.GONE);
            hud.dismiss();
            levelHide.run();
            speedPill.setHolding(false, null);
            skipRipple.stop();
        } else {
            controls.setVisibility(View.INVISIBLE);
            ctrlTarget = 0f;
            setControls(true);
        }
    }

    // ------------------------------------------------------------------ lifecycle

    /** Stops the picture first (a live video surface inside a closing window is what made leaving the player stutter). */
    @Override
    public void finish() {
        if (!isFinishing() && engine != null) {
            try {
                engine.pause();
                saveResume();
                View v = engine.view();
                if (v != null) v.setVisibility(View.INVISIBLE);
            } catch (Throwable ignored) {
            }
            // closed by the system back gesture: the poster shrinks away instead of an empty black window
            if (!animatedClose && poster != null && poster.getDrawable() != null) {
                poster.animate().cancel();
                poster.setAlpha(1f);
                poster.setVisibility(View.VISIBLE);
            }
        }
        super.finish();
        Motion.legacy(this, R.anim.hold_close, R.anim.player_close_exit);
    }

    @Override
    protected void onPause() {
        super.onPause();
        saveResume();
        boolean multi = Build.VERSION.SDK_INT >= 24 && isInMultiWindowMode();
        if (engine != null && !isInPip() && !multi) engine.pause();
    }

    @Override
    protected void onStop() {
        super.onStop();
        if (engine != null) engine.pause();   // not visible any more (also: the PiP window was closed)
    }

    @Override
    protected void onDestroy() {
        ui.removeCallbacksAndMessages(null);
        Choreographer.getInstance().removeFrameCallback(frameCb);
        if (ctrlAnim != null) ctrlAnim.cancel();
        if (awayAnim != null) awayAnim.cancel();
        View[] pops = {hud, speedPill, brightPill, volPill, lockFab, spinner};
        for (View p : pops) if (p != null) PlayerFx.cancelPop(p);
        if (skipRipple != null) skipRipple.stop();
        if (engine != null) {
            saveResume();
            engineGen++;   // nothing from the old engine may reach this screen any more
            engine.release();
            engine = null;
        }
        dropCache();
        super.onDestroy();
    }
}
