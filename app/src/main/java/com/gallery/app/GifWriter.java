package com.gallery.app;

import java.io.IOException;
import java.io.OutputStream;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;

/** Minimal animated GIF89a writer: one shared 255-colour palette (median cut), colour 0 is transparent, LZW per frame. */
final class GifWriter {
    private GifWriter() {
    }

    /** Writes the frames (ARGB, all w x h) looping forever; a pixel with alpha below 128 becomes transparent. */
    static void write(OutputStream out, int[][] frames, int w, int h, int delayMs) throws IOException {
        int[] palette = buildPalette(frames);
        int[] lut = new int[1 << 15];
        Arrays.fill(lut, -1);
        out.write(new byte[]{'G', 'I', 'F', '8', '9', 'a'});
        put16(out, w);
        put16(out, h);
        out.write(0xF7);
        out.write(0);
        out.write(0);
        for (int i = 0; i < 256; i++) {
            int c = i < palette.length ? palette[i] : 0;
            out.write((c >> 16) & 255);
            out.write((c >> 8) & 255);
            out.write(c & 255);
        }
        out.write(new byte[]{0x21, (byte) 0xFF, 0x0B, 'N', 'E', 'T', 'S', 'C', 'A', 'P', 'E', '2', '.', '0', 3, 1, 0, 0, 0});
        int delay = Math.max(2, delayMs / 10);
        for (int[] f : frames) {
            out.write(new byte[]{0x21, (byte) 0xF9, 4, 0x09, (byte) (delay & 255), (byte) (delay >> 8), 0, 0});
            out.write(0x2C);
            put16(out, 0);
            put16(out, 0);
            put16(out, w);
            put16(out, h);
            out.write(0);
            byte[] idx = new byte[w * h];
            for (int i = 0; i < idx.length; i++) idx[i] = (byte) nearest(f[i], palette, lut);
            out.write(8);
            lzw(out, idx);
            out.write(0);
        }
        out.write(0x3B);
    }

    private static void put16(OutputStream o, int v) throws IOException {
        o.write(v & 255);
        o.write((v >> 8) & 255);
    }

    private static int nearest(int argb, int[] pal, int[] lut) {
        if ((argb >>> 24) < 128) return 0;
        int r = (argb >> 16) & 255, g = (argb >> 8) & 255, b = argb & 255;
        int key = ((r >> 3) << 10) | ((g >> 3) << 5) | (b >> 3);
        int hit = lut[key];
        if (hit >= 0) return hit;
        int best = 1, bd = Integer.MAX_VALUE;
        for (int i = 1; i < pal.length; i++) {
            int dr = r - ((pal[i] >> 16) & 255), dg = g - ((pal[i] >> 8) & 255), db = b - (pal[i] & 255);
            int d = 2 * dr * dr + 4 * dg * dg + 3 * db * db;
            if (d < bd) {
                bd = d;
                best = i;
            }
        }
        lut[key] = best;
        return best;
    }

    private static int[] buildPalette(int[][] frames) {
        int total = 0;
        for (int[] f : frames) total += f.length;
        int step = Math.max(1, total / 60000);
        List<Integer> px = new ArrayList<>();
        int n = 0;
        for (int[] f : frames) {
            for (int i = 0; i < f.length; i++) {
                if ((n++ % step) == 0 && (f[i] >>> 24) >= 128) px.add(f[i] & 0xFFFFFF);
            }
        }
        List<List<Integer>> boxes = new ArrayList<>();
        boxes.add(px);
        while (boxes.size() < 255) {
            int pick = -1, size = 1;
            for (int i = 0; i < boxes.size(); i++) {
                if (boxes.get(i).size() > size) {
                    size = boxes.get(i).size();
                    pick = i;
                }
            }
            if (pick < 0) break;
            List<Integer> b = boxes.remove(pick);
            int minR = 255, maxR = 0, minG = 255, maxG = 0, minB = 255, maxB = 0;
            for (int c : b) {
                int r = (c >> 16) & 255, g = (c >> 8) & 255, bl = c & 255;
                minR = Math.min(minR, r);
                maxR = Math.max(maxR, r);
                minG = Math.min(minG, g);
                maxG = Math.max(maxG, g);
                minB = Math.min(minB, bl);
                maxB = Math.max(maxB, bl);
            }
            final int shift = (maxR - minR) >= (maxG - minG) && (maxR - minR) >= (maxB - minB) ? 16
                    : (maxG - minG) >= (maxB - minB) ? 8 : 0;
            b.sort((x, y) -> Integer.compare((x >> shift) & 255, (y >> shift) & 255));
            int mid = b.size() / 2;
            boxes.add(new ArrayList<>(b.subList(0, mid)));
            boxes.add(new ArrayList<>(b.subList(mid, b.size())));
        }
        int[] pal = new int[boxes.size() + 1];
        for (int i = 0; i < boxes.size(); i++) {
            long r = 0, g = 0, b = 0;
            List<Integer> bx = boxes.get(i);
            for (int c : bx) {
                r += (c >> 16) & 255;
                g += (c >> 8) & 255;
                b += c & 255;
            }
            int k = Math.max(1, bx.size());
            pal[i + 1] = ((int) (r / k) << 16) | ((int) (g / k) << 8) | (int) (b / k);
        }
        return pal;
    }

    private static void lzw(OutputStream out, byte[] data) throws IOException {
        final int clear = 256, eoi = 257;
        java.util.HashMap<Integer, Integer> dict = new java.util.HashMap<>();
        int next = 258, bits = 9;
        int[] buf = {0, 0};
        byte[] block = new byte[255];
        int[] blen = {0};
        writeCode(out, clear, bits, buf, block, blen);
        int prefix = data[0] & 255;
        for (int i = 1; i < data.length; i++) {
            int c = data[i] & 255;
            int key = (prefix << 8) | c;
            Integer hit = dict.get(key);
            if (hit != null) {
                prefix = hit;
            } else {
                writeCode(out, prefix, bits, buf, block, blen);
                if (next < 4096) {
                    dict.put(key, next++);
                    if (next > (1 << bits) && bits < 12) bits++;
                } else {
                    writeCode(out, clear, bits, buf, block, blen);
                    dict.clear();
                    next = 258;
                    bits = 9;
                }
                prefix = c;
            }
        }
        writeCode(out, prefix, bits, buf, block, blen);
        writeCode(out, eoi, bits, buf, block, blen);
        if (buf[1] > 0) pushByte(out, buf[0] & 255, block, blen);
        if (blen[0] > 0) {
            out.write(blen[0]);
            out.write(block, 0, blen[0]);
        }
    }

    private static void writeCode(OutputStream out, int code, int bits, int[] buf, byte[] block, int[] blen) throws IOException {
        buf[0] |= code << buf[1];
        buf[1] += bits;
        while (buf[1] >= 8) {
            pushByte(out, buf[0] & 255, block, blen);
            buf[0] >>>= 8;
            buf[1] -= 8;
        }
    }

    private static void pushByte(OutputStream out, int b, byte[] block, int[] blen) throws IOException {
        block[blen[0]++] = (byte) b;
        if (blen[0] == 255) {
            out.write(255);
            out.write(block, 0, 255);
            blen[0] = 0;
        }
    }
}
