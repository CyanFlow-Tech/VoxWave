package cn.voxwave.local;

import java.util.Random;

// javac -d out app/Pitch.java tests/PitchTest.java && java -cp out cn.voxwave.local.PitchTest
public final class PitchTest {
    static void check(boolean ok, String message) {
        if (!ok) throw new AssertionError(message);
    }

    static float[] tone(int from, int to) {
        float[] x = new float[8000];
        double phase = 0;
        for (int i = 0; i < x.length; i++) {
            phase += 2 * Math.PI * (from + (to - from) * i / 8000.0) / 8000;
            x[i] = (float)(6000 * (Math.sin(phase) + .4 * Math.sin(2 * phase)));
        }
        return x;
    }

    public static void main(String[] args) {
        for (int hz : new int[]{72, 104, 188, 260, 410}) {
            Pitch p = new Pitch(tone(hz, hz));
            for (int i = 4; i < 96; i++) check(Math.abs(p.hz[i] - hz) <= 2, "tone " + hz);
        }
        for (int hz : new int[]{80, 100, 123, 140, 180, 200}) {
            float[] jump = tone(hz, hz);
            System.arraycopy(tone(2 * hz, 2 * hz), 0, jump, 4000, 4000);
            Pitch result = new Pitch(jump);
            check(Math.abs(result.hz[40] - hz) <= 2 && Math.abs(result.hz[60] - 2 * hz) <= 2,
                  "octave change from " + hz);
        }
        float[] x = tone(200, 80);
        for (int i = 3200; i < 4800; i++) x[i] = 0;
        for (int i = 6400; i < x.length; i++) x[i] *= .1f;
        Pitch p = new Pitch(x);
        check(p.hz[10] > p.hz[30] && p.hz[65] > p.hz[90] && p.hz[90] > 0, "falling pitch");
        check(p.opacity[90] > 0 && p.opacity[90] < p.opacity[65], "fade");
        for (int i = 42; i < 59; i++) check(p.hz[i] == 0 && p.opacity[i] == 0, "pause");
        Random random = new Random(42);
        for (int i = 0; i < x.length; i++) x[i] = random.nextFloat() * 4000 - 2000;
        for (int hz : new Pitch(x).hz) check(hz == 0, "noise");
        x = new float[8000];
        System.arraycopy(tone(220, 220), 0, x, 4000, 160);
        for (int hz : new Pitch(x).hz) check(hz == 0, "isolated burst");
        System.out.println("Pitch tests passed");
    }
}
