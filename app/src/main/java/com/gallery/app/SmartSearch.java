package com.gallery.app;

import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Calendar;
import java.util.Date;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;

/**
 * Natural-language search over the library, in Arabic and English, using only the metadata MediaStore gives us
 * (no network, no model): "screenshots last week", "large videos", "panorama 2025", "لقطات الشاشة", "فيديو طويل",
 * "صور أمس", "مارس". Words that are not keywords still have to appear in the name / folder / type / date text.
 * {@link #parse} runs once per rebuild; {@link Query#matches} is cheap enough for a whole library.
 */
final class SmartSearch {
    private SmartSearch() {
    }

    private static final Set<String> SHOT = set("screenshot", "screenshots", "screen", "لقطات", "لقطه", "سكرين", "سكرينشوت", "الشاشه", "شاشه");
    private static final Set<String> VIDEO = set("video", "videos", "clip", "clips", "movie", "movies", "فيديو", "فيديوهات", "فديو", "مقطع", "مقاطع");
    private static final Set<String> PHOTO = set("photo", "photos", "image", "images", "picture", "pictures", "pic", "pics", "صوره", "صور");
    private static final Set<String> GIF = set("gif", "gifs", "جيف", "متحركه");
    private static final Set<String> PANO = set("panorama", "panoramas", "pano", "بانوراما");
    private static final Set<String> LARGE = set("large", "big", "huge", "heavy", "كبيره", "كبير", "ثقيله", "ثقيل");
    private static final Set<String> SMALL = set("small", "tiny", "light", "صغيره", "صغير", "خفيفه");
    private static final Set<String> LONG = set("long", "طويل", "طويله");
    private static final Set<String> SHORT = set("short", "قصير", "قصيره");
    private static final Set<String> FAV = set("favorite", "favorites", "favourite", "favourites", "fav", "مفضله", "المفضله", "مفضل");
    private static final Set<String> PORTRAIT = set("portrait", "vertical", "عمودي", "طولي");
    private static final Set<String> LANDSCAPE = set("landscape", "horizontal", "افقي", "عرضي");
    private static final Set<String> SQUARE = set("square", "مربع");
    private static final Set<String> TODAY = set("today", "اليوم");
    private static final Set<String> YESTERDAY = set("yesterday", "امس", "البارحه");
    private static final Set<String> WEEK = set("week", "اسبوع", "الاسبوع");
    private static final Set<String> MONTH = set("month", "شهر", "الشهر");
    private static final Set<String> YEAR = set("year", "سنه", "السنه", "عام", "العام");
    private static final Set<String> PREV = set("last", "previous", "past", "الماضي", "الماضيه", "السابق", "السابقه", "الفايت");
    private static final Set<String> FILLER = set("this", "the", "of", "in", "from", "my", "هذا", "هذه", "هاد", "في", "من", "ال", "كل");
    private static final String[][] MONTHS = {
            {"january", "jan", "يناير"}, {"february", "feb", "فبراير"}, {"march", "mar", "مارس"},
            {"april", "apr", "ابريل", "أبريل"}, {"may", "مايو"}, {"june", "jun", "يونيو"},
            {"july", "jul", "يوليو"}, {"august", "aug", "اغسطس"}, {"september", "sep", "sept", "سبتمبر"},
            {"october", "oct", "اكتوبر"}, {"november", "nov", "نوفمبر"}, {"december", "dec", "ديسمبر"}};

    private static Set<String> set(String... s) {
        return new HashSet<>(Arrays.asList(s));
    }

    /** Lower case, one spelling for the Arabic letters people mix up, no diacritics. */
    static String norm(String s) {
        StringBuilder b = new StringBuilder(s.length());
        for (int i = 0; i < s.length(); i++) {
            char c = Character.toLowerCase(s.charAt(i));
            if (c >= '\u064B' && c <= '\u065F' || c == '\u0640') continue;
            switch (c) {
                case '\u0623': case '\u0625': case '\u0622': c = '\u0627'; break;
                case '\u0649': c = '\u064A'; break;
                case '\u0629': c = '\u0647'; break;
                case '\u0624': c = '\u0648'; break;
                case '\u0626': c = '\u064A'; break;
                default:
            }
            b.append(c);
        }
        return b.toString();
    }

    static final class Query {
        boolean photo, video, shot, gif, pano, fav, large, small, longVideo, shortVideo, portrait, landscape, square;
        long from = Long.MIN_VALUE, to = Long.MAX_VALUE;
        final List<String> text = new ArrayList<>();
        private SimpleDateFormat dateFmt;

        boolean isEmpty() {
            return !photo && !video && !shot && !gif && !pano && !fav && !large && !small && !longVideo && !shortVideo
                    && !portrait && !landscape && !square && from == Long.MIN_VALUE && to == Long.MAX_VALUE && text.isEmpty();
        }

        private boolean tall(Media m) {
            boolean swap = m.orientation == 90 || m.orientation == 270;
            int w = swap ? m.h : m.w, h = swap ? m.w : m.h;
            return h > w;
        }

        boolean matches(Media m, boolean isFav) {
            if (photo && m.video) return false;
            if (video && !m.video) return false;
            if (fav && !isFav) return false;
            if (gif && (m.video || !m.isGif())) return false;
            if (from != Long.MIN_VALUE || to != Long.MAX_VALUE) {
                long d = m.date();
                if (d < from || d >= to) return false;
            }
            if (shot) {
                String n = (m.name + " " + m.bucket + " " + m.path).toLowerCase(Locale.ROOT);
                if (!(n.contains("screenshot") || n.contains("screen_shot") || n.contains("screen shot") || n.contains("لقطات"))) return false;
            }
            if (pano) {
                if (m.video || m.w <= 0 || m.h <= 0) return false;
                float r = (float) Math.max(m.w, m.h) / Math.min(m.w, m.h);
                if (r < 2.2f && !m.name.toLowerCase(Locale.ROOT).contains("pano")) return false;
            }
            if (large && m.size < (m.video ? 100L << 20 : 5L << 20)) return false;
            if (small && m.size > (m.video ? 10L << 20 : 300L << 10)) return false;
            if (longVideo && (!m.video || m.duration < 5 * 60_000L)) return false;
            if (shortVideo && (!m.video || m.duration > 30_000L)) return false;
            if (portrait && (m.w <= 0 || !tall(m))) return false;
            if (landscape && (m.w <= 0 || tall(m) || m.w == m.h)) return false;
            if (square && (m.w <= 0 || Math.abs(m.w - m.h) > Math.max(m.w, m.h) * 0.04f)) return false;
            if (!text.isEmpty()) {
                if (dateFmt == null) dateFmt = new SimpleDateFormat("yyyy MMMM MM-dd", Locale.getDefault());
                String hay = norm(m.name + " " + m.bucket + " " + m.mime + " " + (m.video ? "video فيديو mp4" : "image photo صورة")
                        + (m.isGif() ? " gif" : "") + " " + Meta.keywords(m) + " " + dateFmt.format(new Date(m.date())));
                for (String t : text) if (!hay.contains(t)) return false;
            }
            return true;
        }
    }

    static Query parse(String raw) {
        Query q = new Query();
        if (raw == null) return q;
        String[] toks = norm(raw.trim()).split("\\s+");
        boolean prev = false;
        for (String t : toks) if (PREV.contains(t)) prev = true;
        Calendar now = Calendar.getInstance();
        for (String t : toks) {
            if (t.isEmpty() || PREV.contains(t) || FILLER.contains(t)) continue;
            if (SHOT.contains(t)) q.shot = true;
            else if (VIDEO.contains(t)) q.video = true;
            else if (PHOTO.contains(t)) q.photo = true;
            else if (GIF.contains(t)) q.gif = true;
            else if (PANO.contains(t)) q.pano = true;
            else if (LARGE.contains(t)) q.large = true;
            else if (SMALL.contains(t)) q.small = true;
            else if (LONG.contains(t)) q.longVideo = true;
            else if (SHORT.contains(t)) q.shortVideo = true;
            else if (FAV.contains(t)) q.fav = true;
            else if (PORTRAIT.contains(t)) q.portrait = true;
            else if (LANDSCAPE.contains(t)) q.landscape = true;
            else if (SQUARE.contains(t)) q.square = true;
            else if (TODAY.contains(t)) range(q, startOfDay(now, 0), startOfDay(now, 1));
            else if (YESTERDAY.contains(t)) range(q, startOfDay(now, -1), startOfDay(now, 0));
            else if (WEEK.contains(t)) {
                Calendar c = startOfDay(now, 0);
                c.setFirstDayOfWeek(Calendar.getInstance().getFirstDayOfWeek());
                while (c.get(Calendar.DAY_OF_WEEK) != c.getFirstDayOfWeek()) c.add(Calendar.DAY_OF_MONTH, -1);
                Calendar e = (Calendar) c.clone();
                e.add(Calendar.DAY_OF_MONTH, 7);
                if (prev) {
                    c.add(Calendar.DAY_OF_MONTH, -7);
                    e.add(Calendar.DAY_OF_MONTH, -7);
                }
                range(q, c, e);
            } else if (MONTH.contains(t)) {
                Calendar c = startOfDay(now, 0);
                c.set(Calendar.DAY_OF_MONTH, 1);
                if (prev) c.add(Calendar.MONTH, -1);
                Calendar e = (Calendar) c.clone();
                e.add(Calendar.MONTH, 1);
                range(q, c, e);
            } else if (YEAR.contains(t)) {
                Calendar c = startOfDay(now, 0);
                c.set(Calendar.DAY_OF_YEAR, 1);
                if (prev) c.add(Calendar.YEAR, -1);
                Calendar e = (Calendar) c.clone();
                e.add(Calendar.YEAR, 1);
                range(q, c, e);
            } else if (t.matches("(19|20)\\d\\d")) {
                Calendar c = startOfDay(now, 0);
                c.set(Calendar.DAY_OF_YEAR, 1);
                c.set(Calendar.YEAR, Integer.parseInt(t));
                Calendar e = (Calendar) c.clone();
                e.add(Calendar.YEAR, 1);
                range(q, c, e);
            } else {
                int mi = monthIndex(t);
                if (mi >= 0) {
                    Calendar c = startOfDay(now, 0);
                    c.set(Calendar.DAY_OF_MONTH, 1);
                    c.set(Calendar.MONTH, mi);
                    if (c.after(now)) c.add(Calendar.YEAR, -1);   // the most recent such month
                    Calendar e = (Calendar) c.clone();
                    e.add(Calendar.MONTH, 1);
                    range(q, c, e);
                } else {
                    q.text.add(t);
                }
            }
        }
        return q;
    }

    private static int monthIndex(String t) {
        for (int i = 0; i < MONTHS.length; i++) for (String n : MONTHS[i]) if (norm(n).equals(t)) return i;
        return -1;
    }

    private static Calendar startOfDay(Calendar now, int plusDays) {
        Calendar c = (Calendar) now.clone();
        c.set(Calendar.HOUR_OF_DAY, 0);
        c.set(Calendar.MINUTE, 0);
        c.set(Calendar.SECOND, 0);
        c.set(Calendar.MILLISECOND, 0);
        c.add(Calendar.DAY_OF_MONTH, plusDays);
        return c;
    }

    /** Two dates in one query (e.g. "march 2025") narrow each other instead of the last one winning. */
    private static void range(Query q, Calendar a, Calendar b) {
        q.from = Math.max(q.from, a.getTimeInMillis());
        q.to = Math.min(q.to, b.getTimeInMillis());
    }
}
