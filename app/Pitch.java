package cn.voxwave.local;

import java.util.Arrays;

/** Pitch for mono 8 kHz PCM, in 10 ms steps. No interpolation across unvoiced frames. */
final class Pitch {
    private static final int RATE = 8000, HOP = 80, WINDOW = 368, SHORT = 124;
    private static final int MIN = 17, MAX = 124; // Include neighbours for parabolic refinement.
    private static final double JUMP = Math.pow(2, .30);
    private static final double[] HANN = new double[WINDOW], CORRECTION = new double[MAX + 1];
    static {
        for (int i = 0; i < WINDOW; i++) HANN[i] = .5 - .5 * Math.cos(2 * Math.PI * i / (WINDOW - 1));
        for (int lag = 0; lag <= MAX; lag++) {
            for (int i = 0; i < WINDOW - lag; i++) CORRECTION[lag] += HANN[i] * HANN[i + lag];
        }
        for (int lag = MIN; lag <= MAX; lag++) CORRECTION[lag] = CORRECTION[0] / CORRECTION[lag];
    }

    final int[] hz, opacity;
    private final double[] frame = new double[WINDOW], corr = new double[MAX + 1];
    private boolean guided;

    Pitch(float[] pcm) {
        int count = pcm.length / HOP;
        hz = new int[count];
        opacity = new int[count];
        if (count < 5) return;
        double[] level = new double[count];
        for (int i = 1; i < count; i++) {
            double sum = 0;
            for (int n = (i - 1) * HOP; n < (i + 1) * HOP; n++) sum += pcm[n] * pcm[n];
            level[i] = Math.sqrt(sum / (2 * HOP));
        }
        double[] sorted = level.clone();
        Arrays.sort(sorted);
        double reference = Math.max(16, sorted[(int)((count - 1) * .95)]);
        int last = -1;
        for (int i = 0; i < count; i++) {
            int start = i * HOP - WINDOW / 2;
            if (start < 0 || start + WINDOW > pcm.length || level[i] < 16) continue;
            double db = 20 * Math.log10(level[i] / reference);
            if (db < -29) continue;
            int previous = last >= 0 && i - last <= 6 ? hz[last] : 0;
            guided = false;
            double ac = autocorrelation(pcm, start, previous);
            if (ac == 0) continue;
            double cc = crossCorrelation(pcm, i * HOP, previous);
            if (Math.abs(ac - cc) > .055 * ac) continue;
            hz[i] = (int)Math.round(ac);
            // A history-assisted decision must not renew its own support indefinitely.
            if (!guided) last = i;
            opacity[i] = (int)Math.round(Math.max(22, Math.min(100, (db + 24) * 100 / 18)));
        }
        // Count contiguous runs on the audio timeline, not separately for each word.
        int first = 0;
        for (int i = 0; i <= count; i++) {
            if (i == count || hz[i] == 0 || (i > first && jumps(hz[i - 1], hz[i]))) {
                if (i - first < 4) {
                    Arrays.fill(hz, first, i, 0);
                    Arrays.fill(opacity, first, i, 0);
                }
                first = i < count && hz[i] > 0 ? i : i + 1;
            }
        }
    }

    static boolean jumps(int a, int b) { return Math.max(a, b) > JUMP * Math.min(a, b); }

    // Long, tapered frame. Divide out the window's own lag-dependent attenuation.
    private double autocorrelation(float[] x, int start, int previous) {
        double mean = 0, energy = 0;
        for (int i = 0; i < WINDOW; i++) mean += x[start + i];
        mean /= WINDOW;
        for (int i = 0; i < WINDOW; i++) {
            double v = (x[start + i] - mean) * HANN[i];
            frame[i] = v;
            energy += v * v;
        }
        if (energy < 1) return 0;
        for (int lag = MIN; lag <= MAX; lag++) {
            double sum = 0;
            for (int j = 0; j < WINDOW - lag; j++) sum += frame[j] * frame[j + lag];
            double value = sum * CORRECTION[lag] / energy;
            corr[lag] = value > 1 ? 1 / value : value;
        }
        return peak(previous);
    }

    // Two shorter windows equally spaced about the frame centre, normalized independently.
    private double crossCorrelation(float[] x, int centre, int previous) {
        for (int lag = MIN; lag <= MAX; lag++) {
            int start = centre - (SHORT + lag) / 2;
            double aa = 0, bb = 0, ab = 0, sa = 0, sb = 0;
            for (int j = start; j < start + SHORT; j++) {
                double a = x[j], b = x[j + lag];
                aa += a * a; bb += b * b; ab += a * b; sa += a; sb += b;
            }
            double norm = (aa - sa * sa / SHORT) * (bb - sb * sb / SHORT);
            corr[lag] = norm > 1 ? (ab - sa * sb / SHORT) / Math.sqrt(norm) : 0;
        }
        return peak(previous);
    }

    private double peak(int previous) {
        double best = 0, frequency = 0, rawBest = 0, rawFrequency = 0;
        for (int k = MIN + 1; k < MAX; k++) {
            double a = corr[k - 1], b = corr[k], c = corr[k + 1];
            if (b < .55 || b <= a || b < c) continue;
            double delta = .5 * (a - c) / (a - 2 * b + c);
            double f = RATE / (k + delta);
            if (f < 65 || f > 450) continue;
            // Resolve near-ties using the most recent agreed pitch, never filling gaps.
            double strength = b + .25 * (c - a) * delta;
            if (strength > rawBest + .04) { rawBest = strength; rawFrequency = f; }
            if (previous > 0 && f < previous * JUMP && f * JUMP > previous) strength += .085;
            if (strength > best + .04) { best = strength; frequency = f; }
        }
        if (frequency != rawFrequency) guided = true;
        return frequency;
    }
}
