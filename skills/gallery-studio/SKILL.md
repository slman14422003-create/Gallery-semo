---
name: gallery-studio
description: Progress log and architecture notes for the Gallery Studio Android app (app.gallery.studio, Java/Views). Read before continuing any work on this project.
---

# Gallery Studio - progress

## Project facts
- Package app.gallery.studio, source package com.gallery.app, Java with programmatic Views, no Compose.
- Screens extend BaseActivity. Insets are applied globally in App (API 35+), do not add inset listeners per screen.
- Media comes from Library.all (MediaStore snapshot); Library.albums / itemsFor build album lists.
- Grid tiles: Tile + Thumbs (Glide). Strings live in res/values (ar) and res/values-en.
- Do not create README files. Code files contain English only.

## Done
- Launcher icon: petals group scaled to 0.7 in ic_launcher_foreground.xml and ic_launcher_monochrome.xml.
- VideoEditorActivity: brightness/contrast sliders update the live preview while dragging (60ms debounce); preview refreshes while paused; original file is untouched until Export.

- Splash: ic_splash_folder.xml petals named p0..p7 plus core, staggered overshoot in anim_splash.xml; MainActivity has a custom exit animation (icon scales up and fades) and fades the content in.
- AiTools.java (pure Java, no new dependencies): dehaze (dark channel prior), localTone (clarity + shadow lift), suggest (values for the AI button), straightenAngle (gradient orientation histogram), isDark (video black frames). EditState has dehaze/clarity/shadows; Renderer.color applies them before denoise/sharpen.
- Image editor labelled Beta 4 (was 3): new sliders, "Auto straighten" chip in the Adjust tab.
- Video editor labelled Beta 3 (was 2): tabbed tools (Edit, Speed, Filters, Adjust, Audio, Text and stickers, AI), speed 0.25x-4x (export uses Effects.createExperimentalSpeedChangingEffect, or SpeedChangeEffect when audio is muted or missing), volume via ChannelMixingAudioProcessor, fill/fit canvas (Presentation LAYOUT_SCALE_TO_FIT), 8 extra looks as fixed colour matrices (VideoFx.look), saturation/warmth sliders, text and emoji overlays (VideoFx.overlays, Media3 TextOverlay) that can be dragged on the live preview. Earlier Beta 2 content: AI chips (Enhance from a sampled frame, Low light, Dehaze presets, Smart trim of black ends via TrimBar.setRange).
- Sticker / Live Text task: MaskOps (pure maths, testable on a JVM), StickerEditor, StickerLift.Layer drag-out, OcrLayer passive mode, Ocr quiet runs with disk cache (cacheDir/ocr). Auto Live Text setting key: ocr_auto.

## Notes / possible follow-ups
- No network in the build sandbox, so no GitHub projects were pulled in; the algorithms were written from the published methods.
- Auto straighten sign was reasoned, not run: verify on a device that a tilted horizon becomes level, flip the sign in AiTools.straightenAngle if it goes the wrong way.
- Dehaze runs on every preview rebuild, check smoothness on large photos.
- Not compiled or run in this environment, build through the GitHub workflow and test on a device.

- CI guard in .github/workflows/build.yml allows exactly MainActivity and OpenActivity to be exported; any new exported screen must be added there on purpose.
- Live Text selection restyled in OcrLayer (rounded merged-line highlight with edge, ringed knobs with shadow, pop-in animation selA) and the viewer menu (dark capsule, ripple items, scale/fade-in).
- Video editor AI actions show a progress dialog (showAi/aiProgress/hideAi, aiGen guards stale threads and cancel). Any new long AI task must use the same dialog, never a bare toast.

- Image editor: Text tab has an emoji sticker row (labels with an emoji and a larger size); VideoFx.EMOJI is shared by both editors.
- Media3 stays on 1.8.0: StaticOverlaySettings (not OverlaySettings) is the settings type since 1.6; EditedMediaItem.Builder.setSpeed only exists from 1.9, so the older speed effect pair is used. Guava is declared explicitly for ImmutableList.
- The in-app media picker (PickerActivity) was removed on request; the system picker is used again.

- Beta 4 (video + image, no new dependencies): VideoCompress.java holds the export presets (short side, bits per pixel, audio bitrate, H.265 check, size estimate); VideoEditorActivity has a Compress tab, fade in/out chips in the Edit tab, effects(boolean export) adds fade, Presentation.createForHeight and FrameDropEffect(30) only on export, Transformer gets setEncoderFactory(VideoCompress.encoders) and H.265 mime when chosen. VideoFx.Fade (RgbMatrix, preview offsets by trim start) and VideoFx.AudioFade (PCM16, last in the audio chain). Image editor save() opens a format / size / quality dialog, doSave() scales and calls MediaSaver.savePicture(ctx, bmp, format, quality) which returns Saved{uri, bytes}.
- Open-source projects reviewed for this step: PhotoEditor (Android) already matches what the app has (brush, shapes, eraser, text, emoji, filters, undo); OpenCut, OpenChatCut and photocraft are Rust / TypeScript desktop or web code, not linkable into an Android APK, so only their ideas (fade, compression presets) were ported.
- Not compiled here: check on CI that FrameDropEffect.createDefaultFrameDropEffect, VideoEncoderSettings.Builder.setBitrateMode, BaseAudioProcessor.onConfigure and Transformer.Builder.setEncoderFactory exist in Media3 1.8.0 as used; verify fade timing and that the H.265 file plays in the gallery.

- Predictive back: Motion.java wraps overrideActivityTransition (API 34+) and legacy overridePendingTransition (below 34). Viewer, Player, Album and Settings install their open/close transitions in onCreate and finish() only calls the legacy path on API below 34, so the gesture no longer plays two animations. Back callbacks must stay disabled unless they have something to consume (selection in MainActivity / AlbumActivity via MediaGrid.setOnSelectChange, lock in PlayerActivity); an always-enabled callback blocks the system back animation. Image and video editors still use always-enabled callbacks (unsaved-changes dialog).
- hold_close.xml (190ms) pairs with viewer_close_exit so the screen underneath is not held longer than the exit animation.

- Video editor preview no longer uses Media3 effects: VideoStage (TextureView) draws the player through a ColorMatrixColorFilter layer paint (a new Paint per change, TextureView ignores the same instance), rotation/flip/fit-fill are plain view transforms, text and emoji are TextViews, the fade is a black mask view driven from the playhead (output-time = media-time / speed). Export still uses Transformer with exportEffects() and VideoFx.Grade / Fade / LiveText. refreshPreview() never marks the project dirty, applyEffects() does.
- Image editor preview: Frame{shown, base, tone, draft}. Without heavy ops (EditState.heavy()) the colour matrix is drawn live by EditorView (tonePaint) so sliders and filters cost nothing; heavy ops render a 720px draft while dragging and a full pass 240ms after the last change (finalPass). Crop and draft bitmaps are cached per transform / crop key.
- OCR: OcrPrep (scaleUp small images, grey + percentile contrast stretch, invert) feeds TessEngine, which retries with sparse text and inverted input when fewer than 3 words are found. Ocr.run falls back to ML Kit when the Arabic model cannot be downloaded in auto mode, and caches per engine actually used.
- Viewer: DismissLayout wraps the pager (swipe down to close, disabled while zoomed or in Live Text), slideshow button in the top bar (3.2s per page, any tap stops it).
- Not compiled here (no Android SDK in the sandbox): check on CI that TextureView.setLayerPaint, Player.Listener.onPlayerError and TessBaseAPI.setVariable resolve, and verify on a device that the preview colours, rotation direction and text positions match the exported file.

- OCR coverage: Ocr.run in auto mode runs ML Kit and Tesseract (when its data is present, or downloaded for Arabic UI) and OcrResult.merge() joins them; TessEngine runs three passes (auto, sparse, inverted) with a low confidence floor (15, 45 for single characters). merge() keeps the earlier word on overlap unless a later Arabic reading replaces non-Arabic guesses, then rebuilds lines (vertical overlap, horizontal gap limit) and orders words right to left for Arabic lines with Latin runs kept left to right. Source images are decoded up to 3200px.
- Freeze fixes: ImageEditorActivity never blocks the UI thread on the render lock (ReentrantLock.tryLock, otherwise the worker); MediaGrid.rebuild always reports back (fallback to the plain list when sorting or diffing throws, notifyDataSetChanged when dispatch throws); Library.reload retries a failed read up to three times; BaseActivity reloads the library when a trash result arrives with no pending callback; DismissLayout resets a leftover transform on the next touch.

- iOS 27 / iOS 26 Photos redesign: NavBar is now a glass capsule with two tabs (Library = PHOTOS, Collections = ALBUMS) plus a detached round search button (SEARCH); Settings is no longer a tab, it is the round button in the Collections header (NavBar.SETTINGS is still used by SettingsActivity as "no tab selected"). AlbumsView is the Collections screen: "Pinned" section (smart albums, small tiles, 3 per row) and "Albums" section (big square cards, 2 per row) with the name over a bottom gradient; GridLayoutManager has 6 spans with a SpanSizeLookup. Library title comes from nav_library (MediaGrid.updateHeader). Launcher icon has a light and a drawable-night version (ic_launcher_foreground / ic_launcher_background), so it follows system dark mode.
- Not compiled here (no Android SDK): check on CI that NavBar / AlbumsView build and look right on a device. Not done yet: Years / Months / All switcher in Library (MediaGrid grouping pref "group" only has none / day / month), real background blur on the bar.

- Blur + floating layout: BlurView 4.0 is vendored as module :blurview (include in settings.gradle, implementation project(':blurview') in app). Glass.java builds glass panels (BlurView + rounded outline + tint + hairline); Glass.wrap(child) puts an existing view on glass. MainActivity is edge to edge: root FrameLayout = BlurTarget (stage with the three tabs, full height) + the NavBar overlay on top; insets are applied by MainActivity itself (status bar/cutout/ime as root padding, navigation bar as NavBar.setInset + setBottomInset on the three tab views), the generic App inset listener is skipped via tag_insets. Never put a BlurView inside its own BlurTarget. ViewerActivity: pager is the BlurTarget; top buttons, title pill, bottom pill and the Live Text menu are glass (bottomGlass / menuGlass wrap bottomBar / menu: alpha, visibility, layout params and animations go on the glass wrapper, children go on the inner view). Dlg.style adds FLAG_BLUR_BEHIND (API 31+) so the screen behind every dialog is blurred.
- Scrolling header: ScrollHeader (used by MediaGrid and AlbumsView) lays the header block over the RecyclerView, pads the list by the header height and translates the header with the first row; MediaGrid pins it while selecting. The photo grid has no fixed top bar any more.
- Not compiled here (no Android SDK): check on CI that module :blurview builds (AGP 8.13.2 library plugin added to root build.gradle) and that the glass looks right on API 31+ and on an older device (OpenGL / RenderScript path). Editors (image / video) and the Settings screen still use their old solid bars.

- iOS Photos viewer + selection: ViewerActivity rewritten (flat top bar with date/time, Edit and a more menu; film strip you can scrub; bottom toolbar share / favourite / info / delete; tap hides the bars and fades the backdrop to black while PhotoView.setInsets grows the picture to full screen). Zoom transition: MediaGrid hands the tapped tile rectangle to the viewer through Hero; the viewer runs the open and close animation itself (also after swipe down or back), so ViewerTheme is translucent and window animations are "none" when Hero is used. Selection: header pill Select / Cancel, "Select Items", bottom bar share / count / delete (MediaGrid.selBar), NavBar.setHidden slides the tab bar away, swipe-to-select with range and edge auto-scroll, tile check pops in (Tile.setSelection). IosMenu is the shared popup card.
- Lag: grid selection rebinds only the visible window (notifyWindow), item listeners are created once per holder, no glass panels over the pager, Glide thumbs have no crossfade, page decode capped at 2048px.
- Not compiled here (no Android SDK): build on CI and check the zoom transition on API 34+ and below, the strip centering in RTL, and the translucent viewer window.

Task: viewer open animation cut the photo + app-wide lag + player redesign
- HeroView (new): the open / close zoom picture is drawn "cover" inside a clip rectangle that is only invalidated (no layout pass per frame). The grid tile is a centre crop, so the transition now starts on the tile crop and ends on the whole photo; ViewerActivity.startOpen loads the whole photo (1280px) and waits up to 180ms for it, then swaps it in if it arrives later. fitRect(int,int) uses the real bitmap size.
- Viewer pages use a low-res (384px) whole-photo thumbnail request instead of thumbnail(0.2f).
- Tile builds badges / scrim / check / heart lazily; Thumbs decode as RGB_565 with RESOURCE disk cache (the hero tile request must keep the same options to hit the memory cache); Media.key() cached; Fmt.dur without String.format; grid preload 3 rows ahead.
- Glass blur radius 22 -> 16.
- PlayerActivity: centre row prev / -10 / big play / +10 / next; bottom is one glass panel (seek bar with times, then lock, speed, aspect, rotate, subtitles, audio, share in one even row). The old capsule and tool row were removed.
- Not compiled here (no Android SDK): check on CI and on a device.

Task: iPhone-style video player
- PlayerActivity: controls sit on a 35% black dim layer; centre row is bare white glyphs (previous 34dp, back 10 48dp, play 72dp, forward 10 48dp, next 34dp, built by bare()); bottom is a thin 5dp scrubber (no thumb, scaleY 2.2 while dragging) with elapsed on the left and "-remaining" on the right (setTimes), then one glass capsule with lock, speed, aspect, rotate, subtitles, audio, share.
- Not compiled here: check on CI that ClipDrawable / LayerDrawable track and SeekBar.setThumb(null) look right on a device.

Task: audit fixes batch
- ViewerActivity.closeViewer: when the tile is scrolled off screen the picture shrinks toward its centre and fades (was a plain finish). Hero wait for the whole photo is 240ms; MediaGrid preloads that same photo (1280px, same Glide options) when a tile is tapped.
- ImageEditorActivity save: decode cap follows device memory (low RAM 3072, memoryClass <= 256 4096, else 6144).
- PlayerActivity remembers the chosen speed (Store "speed"); top bar glass matches the bottom capsule. PiP was already supported (manifest + onUserLeaveHint).
- GIF badge text is string badge_gif (values only). requestLegacyExternalStorage removed from the manifest.
- Deliberately NOT changed: REQUEST_INSTALL_PACKAGES (the GitHub updater needs it), blur node size (needs device testing), lazy loading of ML Kit / Tesseract / libVLC (needs dynamic feature modules), editor / Settings glass bars, export progress notification.
- Not compiled here: check on CI and on a device.

Task: smart search + subject sticker + blur / smoothness round
- SmartSearch (new): parses Arabic / English words once per rebuild (screenshots, videos, photos, GIF, panorama, large / small, long / short video, favorites, portrait / landscape / square, today / yesterday / this or last week / month / year, month names, 4-digit years); other words must still appear in name / folder / type / date. MediaGrid.matches uses it; the search screen has one-tap suggestion chips (strings sg_*).
- StickerLift (new): long-press a photo in the viewer (PhotoView.setLongListener) -> subject cut-out (ML Kit subject segmentation, play-services-mlkit-subject-segmentation:16.0.0-beta1, model pre-downloaded via manifest meta-data; fallback = border-colour flood fill) -> dimmed layer with glow + menu copy / share / save as sticker. Stickers: cache/stickers via FileProvider (file_paths.xml), saved to Pictures/Stickers (MediaSaver.savePicture overload with folder + prefix). Back closes the layer first.
- Blur: Glass radius 16 -> 9, no window blur behind alerts (Dlg), live blur never used on low-RAM devices (Perf.blur).
- Smoothness: Glide requests paused while the grid flings and resumed on idle / drag; search no longer builds a SimpleDateFormat per item.
- Checked with a real javac without the Android jar: no errors other than missing Android classes. Still not built on a device.

Task: Settings > Downloads and engines
- Downloads (rules: dl_auto, dl_wifi, seg_ready; allowed() = auto && (!wifiOnly || unmetered); needs ACCESS_NETWORK_STATE) and DownloadsActivity (registered with PushTheme, opened from a row under Live Text in Settings).
- Screen: rules toggles; Live Text data (install from the APK copy, or download; delete); translation languages (list from RemoteModelManager, add with a language list, delete); subject cut-out model (download = one warm-up run, Google Play services owns the file); thumbnail cache + temporary files with sizes and clear.
- Enforced in Ocr.run (auto mode falls back to ML Kit, forced Tesseract shows dl_blocked), TranslateSheet (Wi-Fi condition, no download when automatic is off and a model is missing) and StickerLift.cut (ML Kit only when the model is ready or downloads are allowed; otherwise the edge fallback).
- Not compiled here: check on CI and on a device.

Fix: subject model download failed from Settings
- Cause: the first segmenter call fails with "waiting for the module to be downloaded" while Google Play services fetches the model, and warmUp treated that as a failure. StickerLift.warmUp now retries for up to 4 minutes while the error is a wait (TimeoutException / MlKitException.UNAVAILABLE / message), gives up at once on any other error. DownloadsActivity shows "downloading" in the row and, on failure, a dialog with the real exception text.
- Not compiled here.
- Check on a device: drag-out into WhatsApp / Messages / Gboard targets, auto Live Text battery cost on large photo sets, guided-filter edge quality on hair, brush feel on the editor. tessdata_best for Arabic would read better but is much slower and larger, not enabled.

Task: iOS 27 video player (animation, smoothness, fixes)
- PlayerActivity runs on ViewerTheme (translucent). Layers in root: scrim (own black backdrop, alpha animated), stage (video + poster, zoom / drag / corner outline), gestures view, controls group (dim, top, centre, bottom), then skipRipple, hud pill, speed pill, brightness pill (left), volume pill (right), spinner, lock button. Never put a flat black background on the root: the screen underneath must show while closing.
- All motion uses IosSpring (SMOOTH no overshoot, SNAPPY, BOUNCY) or PlayerFx.EASE_*; never use alpha with an overshooting spring directly (PlayerFx.pop and applyCtrl clamp it).
- Controls: setControls(boolean) drives one ValueAnimator (ctrlP 0..1); applyCtrl(p) is the only place that positions the group. kickProgress() paints the scrubber and times (call it after any seek or state change); the frame loop runs only while playing with controls visible.
- Closing: closeAnimated() (back arrow) and the swipe-down gesture (axis 5, middle third of the screen) end in runAway() then Motion.finishNow; the system back goes through finish() with player_close_exit. beginClose() must run before either so playback pauses and gestures stop.
- Poster: loadPoster() uses the same Glide request as the viewer pager so it hits the memory cache; hidePoster() runs on the first frame (500ms fallback after playing starts).
- Engines: PlayerEngine.Callback.onFirstFrame, liveScrub, setScrubbing (Exo CLOSEST_SYNC while dragging).
- Not compiled here: verify on a device the SurfaceView during the dismiss drag, glass look, API below 31 corner clipping, and that the viewer underneath is visible while the player closes.

---

Task: Liquid Glass engine ported from ios-phone (replaces BlurView everywhere)

- Engine (Java, package com.gallery.app): LiquidGlass (quality / power save / user switch / epoch), GlassShaders (AGSL lens + rim), GlassSource (records its children once into a RenderNode; replaces BlurTarget; setFrozen(true) replays the last frame), GlassPanel (FrameLayout that replays the source blurred + refracted + tint + sheen + rim + hairline; replaces BlurView), Elastic (liquid press for every button of a window).
- The :blurview module is deleted (settings.gradle, app/build.gradle, baseline-prof.txt cleaned). Nothing imports eightbitlab any more.
- Glass facade: Glass.panel / wrap / icon / label / encase / find / refresh. Tints: Glass.overlay(c) for app content, Glass.OVER_MEDIA for viewer and player. cornerPx < 0 = capsule or circle.
- Elastic: BaseActivity.dispatchTouchEvent feeds every touch to Elastic.feed. It hit-tests the topmost eligible view (clickable, small enough, or tagged R.id.tag_elastic by Ui.press) and swells / stretches / springs it. Opt out with R.id.tag_no_elastic (the nav capsule, inner buttons of a glass disc). RecyclerView / ViewPager2 content is skipped on purpose. Ui.press is now only a marker; PlayerFx.press too.
- A glass panel never sits inside its own source. Where a control must live inside the scrolling content (MediaGrid header) Glass.encase gives a source-less glass capsule that mirrors the child visibility.
- Popups and dialogs borrow the screen source (Glass.find(activity)): IosMenu card and Dlg card are GlassPanels; GlassPanel uses screen coordinates so another window can look through the activity source.
- Image editor and video editor: root is a FrameLayout, the picture / preview lives in a GlassSource padded to the free space between the glass top area, tool panel and tab bar (layout listeners keep the padding in sync). Ios.topArea(c, src, ...) wraps Cancel / Done / capsules in glass; Done is yellow glass.
- Video player (iOS 27 style): stage is the GlassSource; back, title, more, lock, the five transport buttons (play 84dp, skip 46dp, 10s 58dp), the scrubber with times and the tool row are all glass. ExoEngine uses a TextureView while live glass is on (a SurfaceView cannot be sampled); VLC still uses its SurfaceView, so glass over VLC video shows only the tint.
- Settings: top bar floats over the list (glass back disc + glass title that fades in on scroll); the Liquid Glass toggle applies at once (Glass.refresh), default ON, auto OFF on low-RAM devices (Perf.blur).
- Not compiled here (no Android SDK; javac only used for a syntax pass): build on CI. Things to check on the Samsung A16: paging smoothness in the viewer with six live panels (set LiquidGlass quality or the toggle if heavy), dialog card layout after Dlg.glassify, tab padding jumps in the editors.
- Possible follow-ups: liquid switch thumb (SpringSwitch from ios-phone), glass HUD pills in the player (PlayerFx.Pill views still draw their own background), Settings clarity slider like ios-phone.

---

Task: Liquid Glass round 2 (clear glass, iOS 27 tab bar, full-bleed media, video peek)

- iOS 27 facts used (checked on the web): a continuous Liquid Glass transparency slider replaced Clear/Tinted (ultra clear .. fully tinted, midpoint = default), better diffusion for readability, tab bars put Search back inside the bar, glass follows Reduce Transparency / Increase Contrast.
- LiquidGlass.clarity() (0..1, default 0.5, saved as glass_clarity): tintScale() = 0.1 + 1.8*c scales every panel tint, blurScale() = 0.7 + 0.8*c scales the blur. Settings has the slider row (item_slider.xml, Ui.slider). Base tints are now much clearer: Glass.overlay (35% white / 30% dark), Glass.OVER_MEDIA (30% dark); Glass.sheet() is the stronger tint for menus, dialogs and tool panels. The no-live fallback is no longer near-opaque.
- NavBar: Library, Collections and Search are three tabs inside one capsule (no detached search circle). The selection is Glass.thumb(): at rest only a faint tint and rim; pressed it swells (x1.26, y1.55, overshoot spring) out of the bar (capsule uses GlassPanel.clipContent(false)) and fades in its own refracting backdrop (backdropAlpha, lensBoost) like the iPhone lens.
- Viewer: ViewerActivity.insetTop()/insetBottom() return 0, so photos, posters and video fit the whole screen edge to edge; the glass bars float over them.
- Player: the scrubber is bare (with shadowed times) and the tools are ONE glass capsule: the old stacked "two bars" are gone. The control dim is lighter (0x29).
- Video peek: hold a video tile (setting video_peek, default on) and VideoPeek pops a muted looping MediaPlayer preview out of the tile; lifting the finger shrinks it back. MediaGrid.endPeek() is called from the touch interceptor on UP / CANCEL. With the setting off, the hold selects as before.
- Not compiled here: check on CI. Look at: nav lens press on the A16, Dlg card after glassify, the peek card on tall videos.

---

Task: Liquid Glass round 3 (feedback fixes + documented iOS 27 Photos features)

- Sources read for iOS 27 (not guessed): MacRumors "What's New in the iOS 27 Photos App" (star ratings and keywords, Save Video Frame as Photo, Show Selected, Captured by Me, AI tools Clean Up / Extend / Reframe, slideshows, shared albums), MacRumors / 9to5Mac on the Liquid Glass slider, MacStories iOS 26 review (long press on the tab bar turns the highlight into a selection bubble with lensing and chromatic aberration), a context-menu write-up (one spring, response 0.35 and damping 0.8, drives the lift, the blur and the menu together; the backdrop must be a real blur, the preview stays sharp).
- Tab bar: back to two tabs (Library, Collections) plus Search as its own round glass capsule (Photos does it that way). The lens swells to x1.32 / y1.68 so it escapes the bar top and bottom: NavBar now turns clipChildren / clipToPadding off on every ancestor of the bar (that clipping was what kept the bubble inside).
- Viewer: the film strip is gone (stripOn = false); it was the paging lag suspect.
- VideoPeek was rewritten: Springs.Interp (exact spring solution; Springs.open() = response 0.35 / damping 0.8, Springs.close() = no bounce) drives one progress value. The card is the full-size card scaled and clipped (rounded outline window) so at 0 it covers the tile with the same centre crop as the thumbnail and at 1 it is the whole card; the backdrop is a real GlassPanel blur of the grid fading with the same progress.
- iOS 27 features added: Meta (ratings 1-5 and keywords, JSON in prefs key meta_v1; InfoSheet has the stars and a keywords field; SmartSearch finds keywords); Save Frame as Photo (player more menu, MediaMetadataRetriever at the current position, Pictures/Frames); Show Selected (select menu in MediaGrid, onlySelected filter); Captured by Me (Album.CAPTURED, the Camera folder).
- NOT done (and why): AI Clean Up / Extend / Reframe (need Apple Intelligence-class models), slideshow with transitions and music, shared albums, iCloud sync, rating filter, Identity Documents collection.
- Player full-size report: not reproduced from the code (stage is match_parent and edge to edge, AspectFrame fits the video). Needs a screenshot of the player to diagnose.
- Not compiled here (no Android SDK): build on CI.


---

Task: CI build fix (duplicate string resources)

- Failure: mergeReleaseResources, "Found item String/save_frame more than one time" in values/strings.xml and values-en/strings.xml. frame_saved was duplicated the same way and would have been the next error.
- Cause: save_frame and frame_saved were added twice in each file (an earlier pair near revert_all and a later pair near set_peek_sub).
- Fix: removed the earlier pair in both files and kept the later pair (values: save_frame "حفظ اللقطة كصورة", frame_saved "تم حفظ اللقطة"; values-en: "Save Frame as Photo", "Frame saved"). Both strings.xml parse as valid XML, and no other duplicate resource names exist in values, values-en or values-night.
- Used by: PlayerActivity (save_frame in the more menu) and VideoEditorActivity (IosMenu item).
- Not compiled here (no Android SDK): build on CI.

---

Task: crop then Done does not save (investigation)

- Traced the whole path: EditorView crop drag -> cropToState -> EditState (cl/ct/cr/cb) -> ImageEditorActivity.save() -> doSave() -> Renderer.finish (transform, crop, color, overlays) -> MediaSaver.savePicture (new file in Pictures/Edited) -> Library.reloadSoon. No deterministic bug found by reading; Renderer.finish recycling order is correct and EditState.changed() counts a crop.
- Hardening applied: EditorView.cropToState clamps to 0..1, ignores zero-size or inverted rectangles (no NaN / sliver crops reach EditState); Renderer.cropRect treats NaN as the full image; doSave failure toast now shows the exception class and message instead of the bare generic error.
- Next step: build on CI, reproduce on device (crop, Done, Save in the dialog), and read the toast text if it fails. Remember the editor saves a NEW copy in Pictures/Edited; it does not overwrite the original.
- Still open from the user's list: iOS 27 object lift / sticker / multi-select / offline live text features (not started).
- Not compiled here (no Android SDK): build on CI.

---

Task: iOS 27 style for existing lift / sticker / OCR / selection UI with economical animation

- StickerLift.Layer menu: horizontal dark pill replaced by a vertical glass card (232dp wide, 22dp corners, hairline dividers, label at the start and icon at the end for Copy / Share / Save as sticker / Edit). Added drawable ic_copy.
- Animation budget: removed the infinite glow pulse (static glow), removed the overshoot pop (180ms decelerate, 3% scale), dim 120ms, menu 150ms with no start delay, fades 90-120ms, dismiss 110ms.
- OcrLayer passive sweep 950ms -> 500ms; SelectBar show 340ms -> 200ms, hide 240ms -> 150ms.
- Not changed: segmentation (SegModel), drag and drop, StickerEditor logic, live text engine.
- Still open: tap-to-lift without long press, animated stickers, offline live text audit, multi-select drag between items.
- Not compiled here (no Android SDK): build on CI.

---

Task: iOS 27 features, round 2

- PhotoView: subject lift now fires 280ms after the finger lands (own runnable, cancelled on move past touch slop, second finger, up or cancel); the system long press stays as a fallback and is ignored once the lift fired; the tap that would toggle the viewer bars is suppressed after a lift.
- Offline audit (no change needed): ML Kit text-recognition is the bundled artifact (not Play Services), Tesseract data (ara, eng) is bundled into assets by fetchTessdata, and the u2netp.onnx cut-out model is bundled by fetchSegModel; both fall back to a one-time download only if the build machine was offline.
- Decision: single tap on a subject is NOT used for lifting because a tap toggles the viewer bars; the fast hold replaces it.
- Still open: animated stickers (sticker from video / live photo), drag between items in multi-select, face / pet specific detection.
- Not compiled here (no Android SDK): build on CI.

---

Task: drag photos out of the grid / group selection

- MediaGrid: long press on an unselected photo selects it and starts swipe-select as before; if the finger then stays still 300ms (liftArmed, tick haptic) and moves past touch slop, the selected photos are picked up with startDragAndDrop (DRAG_FLAG_GLOBAL + GLOBAL_URI_READ, ClipData with every URI and its mime, up to 200). Moving before the 300ms keeps swipe-select.
- Long press on an already selected photo skips swipe-select and lifts the whole selection immediately on the first move (liftOnly). Swiping sideways from a tile in selection mode still toggles/range-selects.
- Drag shadow (GridShadow): the pressed tile with up to two photos stacked behind and a blue count badge when more than one.
- Strings: grid_drag_hint (ar, en), shown once via Store flag.
- Videos still show the hold-to-peek preview on long press; dropping videos out works once they are selected (select first, then long press the selected tile).
- Not compiled here (no Android SDK): build on CI.

---

Fix: CI compile error in MediaGrid (v1.0.68)

- Error: "variable rv might not have been initialized" at MediaGrid.java:102. Cause: the armLift Runnable was a field-initializer lambda that used the blank final field rv. Fixed by making it a method reference to onArmLift().
- Rule for next edits: never touch blank final fields (rv and similar) from lambdas in field initializers; use a method.

---

Task: external-open date circle, remove manual sticker editor, swipe lag

- Empty circle at the top when a photo is opened from another app: OpenActivity builds a Media with no date, so the date pill had empty text and collapsed into a bare circle. Now OpenActivity.guessDate fills m.taken (provider datetaken / last_modified / date_modified / date_added, then EXIF DateTimeOriginal, then file lastModified) and ViewerActivity hides the pill (datePill) when no date is known.
- The "edit" screen (Cancel / Undo / Reset / Done, Remove area, Brush, Eraser, Crop box) was StickerEditor, opened automatically when a long press found no subject, and also from the lift menu Edit item. It saved nothing to the photo. Removed both entry points: no subject -> toast sticker_none and nothing else (like iOS); lift menu is now Copy / Share / Save as sticker, plus drag out of the app. StickerEditor.java and its string are left in place unused (the activity field stays null).
- Swipe lag between photos: ViewerActivity.onPageSelected no longer starts strip resize/smooth scroll and the live-photo timer mid-swipe; they run in flushStrip() when the pager is idle (or immediately if it already is). PhotoView only cancels the 280ms lift timer once (liftPending).
- Not compiled here (no Android SDK): build on CI.

---

Task: long press lifts only when a subject is under the finger, otherwise nothing happens

- StickerLift.cut: after the mask is built, a touch farther than ~4% of the long side from any mask pixel (nearSubject) counts as no subject (auto=false), so pressing empty background does nothing. Touch -1,-1 (unknown) still lifts the main subject.
- ViewerActivity.liftSticker: no subject or a failed cut is silent (no toast, no editor, no dialog). The lift menu stays Copy / Share / Save as sticker and the held finger drags the subject out of the app.
- Not compiled here (no Android SDK): build on CI.

---

Task: instant subject detection and iPhone-style lift animation

- Why detection felt absent: the model pre-run (StickerLift.prepare) was only called from autoLive, i.e. only when auto Live Text was on, 450ms after the page settled, and skipped when a text layer already existed. A long press therefore waited for the whole model run. Now ViewerActivity.scheduleAuto always posts warmRun (200ms after a page settles, also at open) which calls StickerLift.prepare for the current photo regardless of OCR.
- Lift animation (CutView): spring pop with overshoot (320ms, 4.5% scale), stronger white glow (0.85) and a one-shot diagonal light sweep across the subject (620ms, SRC_ATOP inside a layer, shader moved with a local matrix, no per-frame allocation). No repeating animation.
- Still to try if it feels slow: cache the refined cut per photo and touch cell, and pre-run the model for the next photo as well (prepare keeps only the latest wanted key).
- Not compiled here (no Android SDK): build on CI.

---

Task: remove object recognition and stickers, keep text recognition, hold photo to share

- The user decided to drop the whole subject cut-out / sticker feature. Deleted StickerLift.java, StickerEditor.java, SegModel.java. Removed the cut-out model row from DownloadsActivity (section, segMenu, downloadSegmentation, segBusy), Downloads.segReady, App.onTrimMemory, the fetchSegModel gradle task and its preBuild hook, the onnxruntime dependency, the proguard rules for it and assets/seg.
- Kept: Live Text (OCR: ML Kit + Tesseract, OcrLayer, OcrPrep). MaskOps.java stays only because OcrPrep uses MaskOps.localThreshold; its mask helpers are now unused.
- Viewer: long press on a photo (280ms) then moving the finger picks the whole photo up (ViewerActivity.startPhotoDrag, global drag with the photo's URI, rounded thumbnail shadow) so it can be dropped into any app to share. Pressing on recognised text still selects text instead (PhotoView checks OcrLayer.isOverText). Videos are unchanged.
- Grid drag-out of selected photos (MediaGrid) is unchanged.
- Unused strings (sticker_*, dl_seg_*) and drawable ic_copy are left in res.
- Not compiled here (no Android SDK): build on CI.

---

Task: Live Text closer to iPhone (based on Apple support pages, not invented)

- Sources used: Apple support "Copy and translate text from photos" and the iPhone / iPad / Vision Pro user guides for Live Text: touch and hold a word and drag the grab points; menu Copy, Select All, Look Up, Translate, Share; tap phone / email / website to act; dates add an event to Calendar; phone and email can be added to Contacts; one word in Look Up shows a dictionary, several words show web suggestions. A news site says iOS 27 extends Live Text to paused video (not confirmed by Apple's own pages).
- Already present before: Live Text button, hold-to-select with grab points, Select All / Copy all, Translate, Search, Share, phone / link / email actions.
- Added: OcrEntity.DATE (Entities.findDates: ISO, numeric d/m/y or m/d/y when one part > 12, "27 March 2027", "March 27, 2027", Arabic standard and Levantine month names) -> "Add to Calendar" (all-day event insert intent); "Add to Contacts" for phone and email (insert-or-edit contact intent); "Look Up" (LiveActions.lookUp: a single word searches its meaning, several words do a web search). Strings ocr_add_contact, ocr_add_event, ocr_lookup in ar and en.
- Not done: addresses -> directions (no reliable offline address detector), Live Text on paused video in PlayerActivity (needs a frame grab, OCR and an overlay on the player surface).
- Not compiled here (no Android SDK): build on CI.

---

Task: iOS 27 design audit of the image editor and video player (web research)

- Sources (web): Photos in iOS 27 has no major redesign, Liquid Glass continues; the editor opens from the three-sliders icon; sections are Adjust, Filters, Crop, Clean Up, with Apple Intelligence tools (Clean Up with Fast / High Quality / Auto, Extend, Reframe); crop has an aspect-ratio button at the top right next to the three dots; iOS 27 adds save a video frame as photo, slideshows for any set, star ratings, keywords, Captured by Me. Full-screen viewer: back top left, options top right, bottom row share / favorite / info / edit / delete.
- Already matched in the app: viewer bars, player (iOS style glass controls, scrubber, save frame), editor top bar and glass panels, springs (IosSpring, Motion).
- Changed: image editor bottom tabs now read Adjust, Filters, Crop, Draw, Text (Photos order; tab indexes unchanged); switching tabs crossfades and slides the panel in (220ms decelerate, 10dp).
- Not done (needs an AI model or real device comparison): Clean Up, Extend, Reframe, star ratings / keywords, slideshow as video. Ask the user for screenshots of the exact spots that still differ from the iPhone for pixel-level tuning.
- Not compiled here (no Android SDK): build on CI.

---

Task: iOS 27 info panel, sparkle edit icon, library header and menu, grid zoom animation

- Sources (web): iOS 27 info panel opens by tapping Info or swiping up, shows rating (Unrated button, stars 1-5), caption and Keywords (Add Keywords / Edit), swipe down closes; iOS 26 Library has a larger Select button with the filter / view options button next to it and no big title; pinch changes the grid size; filter menu sorts by Date Captured or Recently Added.
- InfoSheet rebuilt as a bottom sheet (drag the grabber / date down or tap outside to close; spring in): date and time on top; card with rating (label Unrated or Rating + 5 stars) and keywords field; card with file name, format badge, MP, dimensions, size; camera/exposure card filled from the background EXIF read; card with album, path and Show in Files. New string i_unrated (ar, en). No Done button.
- New vector ic_sparkle replaces the sliders icon for Edit in the viewer bottom bar and the viewer menu (editor tabs keep their own icons).
- MediaGrid.setCols: pinch / column menu now animates the tiles from their old rectangles to the new ones (280ms decelerate, new tiles fade in); recycled tiles reset their transform and alpha.
- Library header: no big title or subtitle on the main Library (albums and search keep theirs); the photo / video counts are drawn as a centered footer under the last tile; Select pill is 44dp with primary-colour bold text; filter rows in the view-options menu got trailing icons.
- Not compiled here (no Android SDK): build on CI.

---

Task: match the iOS 27 Photos library screenshots (menu, header, tab bar, grid, icon, splash)

- The user's iOS 27 screenshots show: large "Library" title with "4,687 Items" under it (so the title and count came back, the footer count is no longer drawn), a round glass button with three lines plus a glass "Select" pill; the filter menu is a blurred glass popup with a "Filter:" caption, leading icons, a check at the far left, "Remove Filter" and "View Options >"; a compact floating tab bar (Library / Collections) with the round search button separate at the opposite edge; a 3-column square grid with hairline gaps; duration as plain white text on the tile.
- PullDown: now a GlassPanel (Glass.find(activity) source, Glass.sheet tint) instead of a solid card; rows can have a leading icon (Row.lead) and a caption row (PullDown.header); bands between groups are translucent.
- MediaGrid menu: Filter: header, All Items, Favorites, Rating > (5 to 1 stars, Unrated; filter code 10 + stars, 10 = unrated, uses Meta.rating), Media Types > (Photos, Videos), Remove Filter (only when a filter is on), View Options > (Grouping, Sort by, Columns). Search mode shows only the view options. New icons ic_lines, ic_grid, ic_star, ic_minus_circle. Strings menu_filter, f_all_items, media_types, remove_filter, items_count (ar, en).
- NavBar: capsule is 196dp x 56dp at the start edge, search circle 56dp at the end edge (spacer between). Tile: video badge is plain white 12sp text bottom-right with a soft shadow, no pill or play icon. Grid: hairline gaps (item decoration, tiles only).
- Launcher icon redrawn as the 8-petal Photos flower: petals use @color/photos_petal_1..8 and background @color/photos_icon_bg (values and values-night, edit these to recolour; monochrome layer for themed icons). Splash: plain @color/bg screen with an empty icon (ic_splash_empty), no animation, 220ms fade into the app; old anim_splash.xml and ic_splash_folder.xml are unused.
- Limits: the petals cannot use multiply blending in a vector, so overlaps are approximated with 0.9 alpha; glass blur needs the app's GlassSource (it falls back to a plain tint when none is found).
- Not compiled here (no Android SDK): build on CI.

---

Task: player spinner, glass legibility, Hidden vault, editor AI fix, lag audit

- Player spinner: PlayerActivity.cacheAndPlay called spinNow() on every open, so the wheel flashed even for local files that need no copy. Now spin(true) which shows it only after 650ms of buffering (spinnerShow), fades in without the scale pop, 40dp, one revolution per second like UIActivityIndicator (SpinnerView 1000ms, 12 spokes already). Web references for the AVKit iOS 26 layout (third party, not Apple): close + capsule top leading, volume top trailing, skip back / play-pause / skip forward as glass buttons, scrubber in a tinted glass capsule with a speed menu, auto-hide after a few seconds. The player already follows that layout; only the spinner timing was wrong.
- Liquid glass on white pictures: GlassPanel now draws a dark base shade under dark glass (0x30 black), a thin dark edge stroke (edgePaint) over the additive white rim, and has a 3dp elevation with ambient / spot shadow colours, so buttons keep their outline on bright photos.
- Hidden vault: Hidden.java (keys in SharedPreferences "hidden_media"), Library.hidden + Library.setHidden, Album.HIDDEN opened with AlbumActivity, gate = androidx.biometric BiometricPrompt (fingerprint, weak biometrics or the screen lock PIN / pattern / password; refuses with a toast when no lock is set). Lock icon (ic_lock) in the Library header via btnA1; "Hide" / "Unhide" item in the viewer menu. Hidden items leave Library.all so albums, search and the grid never show them. Files are NOT moved or encrypted: other apps can still see them in the gallery provider. No auto re-lock when leaving the vault yet.
- Image editor Auto (AutoEnhance): white balance now uses only plain, well exposed pixels and is skipped when there are too few (a sunset is not a cast), strength x0.75, night scenes (99th percentile luma < 140) get at most +0.12 brightness. AiTools reviewed: dehaze, local tone, suggest and straighten looked correct; the straighten sign convention could not be checked without a device.
- Lag audit (read only): grid already has item cache 30, fixed size, Glide RGB_565 with disk cache and preload, pool 60. Likely remaining costs: live glass blur on many panels at once (LiquidGlass quality setting), notifyDataSetChanged on column change, the new elevation shadows on glass.
- Not done: video editor and image editor visual redesign (no screenshots to compare), settings audit.
- Not compiled here (no Android SDK): build on CI.

---

Fix: vault lock button did not show in the Library header

- Cause: Glass.encase(btnA1) wraps the button in a GlassPanel created while the button was GONE, so the panel stayed GONE; the panel mirrors its child only through requestLayout, which never reaches a panel that is hidden (its own layout-requested flag stays set). Fix: MediaGrid keeps a1Panel and showA1(boolean) toggles the panel and the button together (library mode on, selection mode off).
- Rule: for any encased button that starts hidden, toggle the returned GlassPanel as well.
- Not compiled here (no Android SDK): build on CI.
