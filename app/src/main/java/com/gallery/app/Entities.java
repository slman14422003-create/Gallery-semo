package com.gallery.app;

import android.util.Patterns;

import java.util.ArrayList;
import java.util.List;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

final class Entities {
    private Entities() {
    }

    private static final Pattern DATE_LIKE = Pattern.compile("^\\d{1,4}[-/.]\\d{1,2}[-/.]\\d{1,4}$");

    static String norm(String s) {
        char[] a = s.toCharArray();
        for (int i = 0; i < a.length; i++) {
            char c = a[i];
            if (c >= '٠' && c <= '٩') a[i] = (char) ('0' + (c - '٠'));
            else if (c >= '۰' && c <= '۹') a[i] = (char) ('0' + (c - '۰'));
        }
        return new String(a);
    }

    static List<OcrEntity> find(OcrResult r) {
        List<OcrEntity> out = new ArrayList<>();
        int n = r.words.size();
        if (n == 0) return out;
        StringBuilder sb = new StringBuilder();
        int[] st = new int[n];
        int[] en = new int[n];
        for (int i = 0; i < n; i++) {
            if (i > 0) sb.append(r.words.get(i).line != r.words.get(i - 1).line ? '\n' : ' ');
            st[i] = sb.length();
            sb.append(r.words.get(i).text);
            en[i] = sb.length();
        }
        String s = norm(sb.toString());
        List<int[]> taken = new ArrayList<>();

        Matcher m = Patterns.EMAIL_ADDRESS.matcher(s);
        while (m.find()) add(out, taken, OcrEntity.EMAIL, m.start(), m.end(), s, st, en);

        m = Patterns.WEB_URL.matcher(s);
        while (m.find()) {
            String v = m.group();
            boolean web = v.toLowerCase(java.util.Locale.ROOT).startsWith("http") || v.toLowerCase(java.util.Locale.ROOT).startsWith("www.");
            boolean letters = false;
            for (int i = 0; i < v.length(); i++) if (Character.isLetter(v.charAt(i))) letters = true;
            if (!web && !letters) continue;
            if (overlaps(taken, m.start(), m.end())) continue;
            add(out, taken, OcrEntity.URL, m.start(), m.end(), s, st, en);
        }

        findDates(out, taken, s, st, en);

        m = Patterns.PHONE.matcher(s);
        while (m.find()) {
            String v = m.group().trim();
            int digits = 0;
            for (int i = 0; i < v.length(); i++) if (Character.isDigit(v.charAt(i))) digits++;
            if (digits < 7 || digits > 15) continue;
            if (DATE_LIKE.matcher(v).matches()) continue;
            int a = m.start() + (m.group().length() - m.group().replaceFirst("^\\s+", "").length());
            int b = a + v.length();
            if (overlaps(taken, a, b)) continue;
            add(out, taken, OcrEntity.PHONE, a, b, s, st, en);
        }
        return out;
    }

    private static final String[][] MONTHS = {
            {"jan", "january", "يناير", "كانون الثاني"}, {"feb", "february", "فبراير", "شباط"},
            {"mar", "march", "مارس", "آذار"}, {"apr", "april", "أبريل", "ابريل", "نيسان"},
            {"may", "مايو", "أيار"}, {"jun", "june", "يونيو", "حزيران"},
            {"jul", "july", "يوليو", "تموز"}, {"aug", "august", "أغسطس", "اغسطس", "آب"},
            {"sep", "sept", "september", "سبتمبر", "أيلول"}, {"oct", "october", "أكتوبر", "اكتوبر", "تشرين الأول"},
            {"nov", "november", "نوفمبر", "تشرين الثاني"}, {"dec", "december", "ديسمبر", "كانون الأول"}};
    private static final Pattern NUM_DATE = Pattern.compile("(?<![\\d/.\\-])(\\d{1,2})[/.\\-](\\d{1,2})[/.\\-](\\d{4}|\\d{2})(?![\\d/.\\-])");
    private static final Pattern ISO_DATE = Pattern.compile("(?<![\\d/.\\-])(\\d{4})[/.\\-](\\d{1,2})[/.\\-](\\d{1,2})(?![\\d/.\\-])");
    private static final Pattern NAME_DATE = Pattern.compile("(?<!\\d)(\\d{1,2})(?:st|nd|rd|th)?\\s+([\\p{L}]+(?: [\\p{L}]+)?)\\.?,?\\s+(\\d{4})(?!\\d)", Pattern.CASE_INSENSITIVE);
    private static final Pattern NAME_DATE_US = Pattern.compile("([A-Za-z]+)\\.?\\s+(\\d{1,2})(?:st|nd|rd|th)?,?\\s+(\\d{4})(?!\\d)");

    private static int monthOf(String name) {
        String n = name.trim().toLowerCase(java.util.Locale.ROOT);
        for (int i = 0; i < MONTHS.length; i++) for (String k : MONTHS[i]) if (k.equals(n)) return i + 1;
        return 0;
    }

    private static String iso(int y, int mo, int d) {
        if (y < 1900 || y > 2200 || mo < 1 || mo > 12 || d < 1 || d > 31) return null;
        java.util.Calendar c = java.util.Calendar.getInstance();
        c.setLenient(false);
        try {
            c.set(y, mo - 1, d, 12, 0, 0);
            c.getTimeInMillis();
        } catch (IllegalArgumentException e) {
            return null;
        }
        return String.format(java.util.Locale.US, "%04d-%02d-%02d", y, mo, d);
    }

    private static void findDates(List<OcrEntity> out, List<int[]> taken, String s, int[] st, int[] en) {
        Matcher m = ISO_DATE.matcher(s);
        while (m.find()) {
            String v = iso(Integer.parseInt(m.group(1)), Integer.parseInt(m.group(2)), Integer.parseInt(m.group(3)));
            if (v != null && !overlaps(taken, m.start(), m.end())) addDate(out, taken, m.start(), m.end(), v, st, en);
        }
        m = NUM_DATE.matcher(s);
        while (m.find()) {
            int a = Integer.parseInt(m.group(1)), b = Integer.parseInt(m.group(2)), y = Integer.parseInt(m.group(3));
            if (y < 100) y += 2000;
            int day = a, mon = b;
            if (a <= 12 && b > 12) {
                day = b;
                mon = a;
            }
            String v = iso(y, mon, day);
            if (v != null && !overlaps(taken, m.start(), m.end())) addDate(out, taken, m.start(), m.end(), v, st, en);
        }
        m = NAME_DATE.matcher(s);
        while (m.find()) {
            int mon = monthOf(m.group(2));
            if (mon == 0) continue;
            String v = iso(Integer.parseInt(m.group(3)), mon, Integer.parseInt(m.group(1)));
            if (v != null && !overlaps(taken, m.start(), m.end())) addDate(out, taken, m.start(), m.end(), v, st, en);
        }
        m = NAME_DATE_US.matcher(s);
        while (m.find()) {
            int mon = monthOf(m.group(1));
            if (mon == 0) continue;
            String v = iso(Integer.parseInt(m.group(3)), mon, Integer.parseInt(m.group(2)));
            if (v != null && !overlaps(taken, m.start(), m.end())) addDate(out, taken, m.start(), m.end(), v, st, en);
        }
    }

    private static void addDate(List<OcrEntity> out, List<int[]> taken, int a, int b, String iso, int[] st, int[] en) {
        int from = -1;
        int to = -1;
        for (int i = 0; i < st.length; i++) {
            if (en[i] > a && st[i] < b) {
                if (from < 0) from = i;
                to = i;
            }
        }
        if (from < 0) return;
        taken.add(new int[]{a, b});
        out.add(new OcrEntity(OcrEntity.DATE, from, to, iso));
    }

    private static boolean overlaps(List<int[]> taken, int a, int b) {
        for (int[] t : taken) if (a < t[1] && b > t[0]) return true;
        return false;
    }

    private static void add(List<OcrEntity> out, List<int[]> taken, int type, int a, int b, String s, int[] st, int[] en) {
        int from = -1;
        int to = -1;
        for (int i = 0; i < st.length; i++) {
            if (en[i] > a && st[i] < b) {
                if (from < 0) from = i;
                to = i;
            }
        }
        if (from < 0) return;
        taken.add(new int[]{a, b});
        String v = s.substring(a, b).trim();
        if (type == OcrEntity.PHONE) v = v.replaceAll("[^+0-9]", "");
        out.add(new OcrEntity(type, from, to, v));
    }
}
