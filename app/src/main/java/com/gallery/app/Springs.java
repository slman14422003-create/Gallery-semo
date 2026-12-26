package com.gallery.app;

import android.view.animation.Interpolator;

/**
 * Spring curves with Apple's parameters: {@code response} is the period of the undamped oscillation in seconds and
 * {@code damping} the damping ratio (1 = no overshoot, 0.8 = a small bounce). The curve is the exact solution of the
 * spring equation, so one spring can drive several properties together (lift, blur and menu of a context menu).
 */
final class Springs {
    private Springs() {
    }

    static final class Interp implements Interpolator {
        private final double w;
        private final double z;
        private final float duration;

        /** {@code durationSec} is how long the animator runs; pick about 1.5 x response so the curve has settled. */
        Interp(float response, float damping, float durationSec) {
            this.w = 2.0 * Math.PI / response;
            this.z = damping;
            this.duration = durationSec;
        }

        @Override
        public float getInterpolation(float x) {
            if (x >= 1f) return 1f;
            double t = x * duration;
            double v;
            if (z < 1.0) {
                double wd = w * Math.sqrt(1.0 - z * z);
                v = 1.0 - Math.exp(-z * w * t) * (Math.cos(wd * t) + (z * w / wd) * Math.sin(wd * t));
            } else {
                v = 1.0 - Math.exp(-w * t) * (1.0 + w * t);
            }
            return (float) v;
        }
    }

    /** The spring Apple uses to open a context menu preview: response 0.35 s, damping 0.8. */
    static Interp open() {
        return new Interp(0.35f, 0.8f, 0.55f);
    }

    /** Closing has no bounce. */
    static Interp close() {
        return new Interp(0.3f, 1f, 0.42f);
    }
}
