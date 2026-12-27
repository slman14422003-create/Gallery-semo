package com.gallery.app;

import java.util.ArrayDeque;

/** Array maths for the cut-out and for OCR preparation. No Android classes, so it can be tested on a desktop JVM. */
final class MaskOps {
    private MaskOps() {
    }

    private static int clamp(int v, int lo, int hi) {
        return v < lo ? lo : (v > hi ? hi : v);
    }

    /** Mean over a (2r+1) square window, edges clamped, computed with running sums. */
    static float[] box(float[] src, int w, int h, int r) {
        float[] tmp = new float[w * h];
        float[] out = new float[w * h];
        final double n = 2 * r + 1;
        for (int y = 0; y < h; y++) {
            int row = y * w;
            double acc = 0;
            for (int k = -r; k <= r; k++) acc += src[row + clamp(k, 0, w - 1)];
            for (int x = 0; x < w; x++) {
                tmp[row + x] = (float) (acc / n);
                acc += src[row + clamp(x + r + 1, 0, w - 1)] - src[row + clamp(x - r, 0, w - 1)];
            }
        }
        for (int x = 0; x < w; x++) {
            double acc = 0;
            for (int k = -r; k <= r; k++) acc += tmp[clamp(k, 0, h - 1) * w + x];
            for (int y = 0; y < h; y++) {
                out[y * w + x] = (float) (acc / n);
                acc += tmp[clamp(y + r + 1, 0, h - 1) * w + x] - tmp[clamp(y - r, 0, h - 1) * w + x];
            }
        }
        return out;
    }

    /**
     * Guided filter (He et al.): snaps the soft mask {@code p} to the edges of the guide image (values 0..1), which
     * gives a sharp, hair-aware edge from a low resolution network output.
     */
    static float[] guided(float[] guide, float[] p, int w, int h, int r, float eps) {
        int n = w * h;
        float[] ip = new float[n];
        float[] ii = new float[n];
        for (int i = 0; i < n; i++) {
            ip[i] = guide[i] * p[i];
            ii[i] = guide[i] * guide[i];
        }
        float[] mI = box(guide, w, h, r);
        float[] mP = box(p, w, h, r);
        float[] cIp = box(ip, w, h, r);
        float[] cII = box(ii, w, h, r);
        float[] a = new float[n];
        float[] b = new float[n];
        for (int i = 0; i < n; i++) {
            float var = cII[i] - mI[i] * mI[i];
            float cov = cIp[i] - mI[i] * mP[i];
            a[i] = cov / (var + eps);
            b[i] = mP[i] - a[i] * mI[i];
        }
        float[] mA = box(a, w, h, r);
        float[] mB = box(b, w, h, r);
        float[] q = new float[n];
        for (int i = 0; i < n; i++) {
            float v = mA[i] * guide[i] + mB[i];
            q[i] = v < 0f ? 0f : (v > 1f ? 1f : v);
        }
        return q;
    }

    /** 4-connected components of {@code mask > thr}. labels[i] is 0 for background, else 1..count. */
    static final class Components {
        int[] labels;
        int[] areas;      // index = label
        int count;
    }

    static Components components(float[] mask, int w, int h, float thr) {
        Components c = new Components();
        c.labels = new int[w * h];
        int[] areas = new int[16];
        int count = 0;
        ArrayDeque<Integer> q = new ArrayDeque<>();
        for (int start = 0; start < w * h; start++) {
            if (mask[start] <= thr || c.labels[start] != 0) continue;
            count++;
            if (count >= areas.length) areas = java.util.Arrays.copyOf(areas, areas.length * 2);
            int area = 0;
            c.labels[start] = count;
            q.add(start);
            while (!q.isEmpty()) {
                int i = q.poll();
                area++;
                int x = i % w, y = i / w;
                if (x > 0) visit(mask, c.labels, q, i - 1, thr, count);
                if (x < w - 1) visit(mask, c.labels, q, i + 1, thr, count);
                if (y > 0) visit(mask, c.labels, q, i - w, thr, count);
                if (y < h - 1) visit(mask, c.labels, q, i + w, thr, count);
            }
            areas[count] = area;
        }
        c.areas = areas;
        c.count = count;
        return c;
    }

    private static void visit(float[] mask, int[] labels, ArrayDeque<Integer> q, int i, float thr, int label) {
        if (mask[i] <= thr || labels[i] != 0) return;
        labels[i] = label;
        q.add(i);
    }

    /**
     * Chooses the components that make up the subject. With a touch point (tx, ty in 0..1) it is the component under
     * the finger, or the nearest one within a short distance; otherwise the biggest, most central one plus any other
     * component that is at least 40% as big. Returns a flag per label.
     */
    static boolean[] pick(Components c, int w, int h, float tx, float ty) {
        boolean[] sel = new boolean[c.count + 1];
        if (c.count == 0) return sel;
        if (tx >= 0f && ty >= 0f) {
            int px = clamp(Math.round(tx * (w - 1)), 0, w - 1);
            int py = clamp(Math.round(ty * (h - 1)), 0, h - 1);
            int hit = c.labels[py * w + px];
            if (hit == 0) {
                int reach = Math.max(3, Math.round(0.06f * Math.max(w, h)));
                int bestD = Integer.MAX_VALUE;
                for (int y = Math.max(0, py - reach); y <= Math.min(h - 1, py + reach); y++) {
                    for (int x = Math.max(0, px - reach); x <= Math.min(w - 1, px + reach); x++) {
                        int l = c.labels[y * w + x];
                        if (l == 0) continue;
                        int d = (x - px) * (x - px) + (y - py) * (y - py);
                        if (d < bestD) {
                            bestD = d;
                            hit = l;
                        }
                    }
                }
            }
            if (hit != 0) {
                sel[hit] = true;
                return sel;
            }
        }
        double[] cx = new double[c.count + 1];
        double[] cy = new double[c.count + 1];
        for (int i = 0; i < w * h; i++) {
            int l = c.labels[i];
            if (l == 0) continue;
            cx[l] += i % w;
            cy[l] += i / w;
        }
        int best = 0;
        double bestScore = -1;
        for (int l = 1; l <= c.count; l++) {
            double mx = cx[l] / c.areas[l] / w - 0.5;
            double my = cy[l] / c.areas[l] / h - 0.5;
            double score = c.areas[l] * (1.0 - 0.6 * Math.min(1.0, Math.hypot(mx, my) * 2));
            if (score > bestScore) {
                bestScore = score;
                best = l;
            }
        }
        sel[best] = true;
        for (int l = 1; l <= c.count; l++) if (c.areas[l] >= 0.4 * c.areas[best]) sel[l] = true;
        return sel;
    }

    /** Zeroes the mask everywhere except on the chosen components grown by {@code grow} cells (keeps the soft edge). */
    static void keepOnly(float[] mask, Components c, boolean[] sel, int w, int h, int grow) {
        boolean[] keep = new boolean[w * h];
        for (int i = 0; i < keep.length; i++) keep[i] = c.labels[i] != 0 && sel[c.labels[i]];
        for (int g = 0; g < grow; g++) {
            boolean[] next = keep.clone();
            for (int y = 0; y < h; y++) {
                for (int x = 0; x < w; x++) {
                    int i = y * w + x;
                    if (keep[i]) continue;
                    if ((x > 0 && keep[i - 1]) || (x < w - 1 && keep[i + 1]) || (y > 0 && keep[i - w]) || (y < h - 1 && keep[i + w])) next[i] = true;
                }
            }
            keep = next;
        }
        for (int i = 0; i < mask.length; i++) if (!keep[i]) mask[i] = 0f;
    }

    /**
     * Fills holes of the mask that are enclosed by the subject and not bigger than {@code maxArea} cells (small gaps
     * the network leaves inside a subject); large holes, like the handle of a mug, stay open.
     */
    static void fillHoles(float[] mask, int w, int h, float thr, float fill, int maxArea) {
        boolean[] seen = new boolean[w * h];
        ArrayDeque<Integer> q = new ArrayDeque<>();
        for (int x = 0; x < w; x++) {
            flood(mask, seen, q, x, thr);
            flood(mask, seen, q, (h - 1) * w + x, thr);
        }
        for (int y = 0; y < h; y++) {
            flood(mask, seen, q, y * w, thr);
            flood(mask, seen, q, y * w + w - 1, thr);
        }
        drain(mask, seen, q, w, h, thr);
        java.util.ArrayList<Integer> cells = new java.util.ArrayList<>();
        for (int start = 0; start < w * h; start++) {
            if (seen[start] || mask[start] > thr) continue;
            cells.clear();
            seen[start] = true;
            q.add(start);
            while (!q.isEmpty()) {
                int i = q.poll();
                cells.add(i);
                int x = i % w, y = i / w;
                if (x > 0) flood(mask, seen, q, i - 1, thr);
                if (x < w - 1) flood(mask, seen, q, i + 1, thr);
                if (y > 0) flood(mask, seen, q, i - w, thr);
                if (y < h - 1) flood(mask, seen, q, i + w, thr);
            }
            if (cells.size() <= maxArea) for (int i : cells) mask[i] = fill;
        }
    }

    private static void drain(float[] mask, boolean[] seen, ArrayDeque<Integer> q, int w, int h, float thr) {
        while (!q.isEmpty()) {
            int i = q.poll();
            int x = i % w, y = i / w;
            if (x > 0) flood(mask, seen, q, i - 1, thr);
            if (x < w - 1) flood(mask, seen, q, i + 1, thr);
            if (y > 0) flood(mask, seen, q, i - w, thr);
            if (y < h - 1) flood(mask, seen, q, i + w, thr);
        }
    }

    private static void flood(float[] mask, boolean[] seen, ArrayDeque<Integer> q, int i, float thr) {
        if (seen[i] || mask[i] > thr) return;
        seen[i] = true;
        q.add(i);
    }

    /** Bilinear resize of a float plane (cell centres aligned). */
    static float[] resize(float[] src, int sw, int sh, int dw, int dh) {
        float[] out = new float[dw * dh];
        float fx = sw / (float) dw, fy = sh / (float) dh;
        for (int y = 0; y < dh; y++) {
            float sy = (y + 0.5f) * fy - 0.5f;
            int y0 = (int) Math.floor(sy);
            float wy = sy - y0;
            int ya = clamp(y0, 0, sh - 1), yb = clamp(y0 + 1, 0, sh - 1);
            for (int x = 0; x < dw; x++) {
                float sx = (x + 0.5f) * fx - 0.5f;
                int x0 = (int) Math.floor(sx);
                float wx = sx - x0;
                int xa = clamp(x0, 0, sw - 1), xb = clamp(x0 + 1, 0, sw - 1);
                float top = src[ya * sw + xa] * (1f - wx) + src[ya * sw + xb] * wx;
                float bot = src[yb * sw + xa] * (1f - wx) + src[yb * sw + xb] * wx;
                out[y * dw + x] = top * (1f - wy) + bot * wy;
            }
        }
        return out;
    }

    /**
     * Local contrast normalisation for uneven lighting: every pixel is compared with the mean of its neighbourhood
     * (computed on a reduced copy, so it stays cheap on big pictures). Output is 0 (ink) or 255 (paper).
     */
    static int[] localThreshold(int[] gray, int w, int h, int reduce, int radius, float ratio) {
        int sw = Math.max(1, w / reduce), sh = Math.max(1, h / reduce);
        float[] small = new float[sw * sh];
        int[] cnt = new int[sw * sh];
        for (int y = 0; y < h; y++) {
            int sy = Math.min(sh - 1, y / reduce);
            for (int x = 0; x < w; x++) {
                int sx = Math.min(sw - 1, x / reduce);
                small[sy * sw + sx] += gray[y * w + x];
                cnt[sy * sw + sx]++;
            }
        }
        for (int i = 0; i < small.length; i++) small[i] /= Math.max(1, cnt[i]);
        float[] mean = box(small, sw, sh, Math.max(1, radius / reduce));
        int[] out = new int[w * h];
        for (int y = 0; y < h; y++) {
            int sy = Math.min(sh - 1, y / reduce);
            for (int x = 0; x < w; x++) {
                int sx = Math.min(sw - 1, x / reduce);
                out[y * w + x] = gray[y * w + x] < mean[sy * sw + sx] * (1f - ratio) ? 0 : 255;
            }
        }
        return out;
    }
}
