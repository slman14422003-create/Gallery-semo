package com.gallery.app;

import android.animation.TimeInterpolator;

/**
 * A damped spring as an interpolator, described the way iOS does it (damping ratio and response time). Under-damped
 * springs overshoot 1 and settle; the value at input 1 is always exactly 1. Use {@link #duration()} as the
 * animation length so the motion is fully settled when it ends.
 */
final class IosSpring implements TimeInterpolator {
    /** No overshoot: panels, bars, fades that just need a soft landing. */
    static final IosSpring SMOOTH = new IosSpring(1f, 0.38f);
    /** A hint of overshoot: buttons, pills, pop-ins. */
    static final IosSpring SNAPPY = new IosSpring(0.82f, 0.36f);
    /** Visible bounce: play / pause pop, lock. */
    static final IosSpring BOUNCY = new IosSpring(0.62f, 0.46f);

    private final float zeta;
    private final float omega;
    private final float damped;
    private final long duration;

    IosSpring(float dampingRatio, float responseSeconds) {
        zeta = dampingRatio;
        omega = (float) (2.0 * Math.PI / responseSeconds);
        damped = (float) (omega * Math.sqrt(Math.max(1e-4, 1.0 - zeta * zeta)));
        duration = Math.round(Math.log(500.0) / (zeta * omega) * 1000.0);
    }

    long duration() {
        return duration;
    }

    @Override
    public float getInterpolation(float input) {
        if (input <= 0f) return 0f;
        if (input >= 1f) return 1f;
        double t = input * duration / 1000.0;
        double decay = Math.exp(-zeta * omega * t);
        if (zeta >= 1f) return (float) (1.0 - decay * (1.0 + omega * t));
        double k = zeta * omega / damped;
        return (float) (1.0 - decay * (Math.cos(damped * t) + k * Math.sin(damped * t)));
    }
}
