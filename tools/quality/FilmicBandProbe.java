// SPDX-License-Identifier: GPL-3.0-or-later
// Standalone JVM check; see docs/COMMUNITY_DISPLAY.md. No Android SDK calls.
// One production grade worker, not a native film render or end-to-end export.
import com.argentroom.app.look.ColorGrade;
import com.argentroom.engine.ColorSpace;
import java.lang.management.ManagementFactory;
import java.lang.management.ThreadMXBean;
import java.lang.reflect.Method;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.FloatBuffer;
import java.security.MessageDigest;
import java.util.HexFormat;
import java.util.Locale;

public final class FilmicBandProbe {
    private static final ThreadMXBean CPU = ManagementFactory.getThreadMXBean();
    private static final Method GRADE;
    private static final boolean WITH_LOOK;
    static {
        Method selected = null;
        for (Method m : ColorGrade.class.getMethods()) {
            if (m.getName().equals("applyInPlace") && m.getParameterCount() >= 8) {
                if (selected != null) throw new IllegalStateException("ambiguous grade overload");
                selected = m;
            }
        }
        if (selected == null || selected.getParameterCount() > 9)
            throw new IllegalStateException("unexpected grade ABI");
        GRADE = selected;
        WITH_LOOK = selected.getParameterCount() == 9;
    }

    private static void draw(ByteBuffer frame, int w, int h, boolean ordinary, boolean lc) throws Exception {
        float sat = ordinary ? 12f : 0f, vib = ordinary ? -7f : 0f, gamut = ordinary ? 9f : 0f;
        if (WITH_LOOK)
            GRADE.invoke(ColorGrade.INSTANCE, frame, w, h, ColorSpace.SRGB, true, sat, vib, gamut, lc);
        else {
            if (lc) throw new IllegalStateException("look unavailable");
            GRADE.invoke(ColorGrade.INSTANCE, frame, w, h, ColorSpace.SRGB, true, sat, vib, gamut);
        }
    }

    private static void seed(ByteBuffer frame, int pixels) {
        FloatBuffer view = frame.asFloatBuffer();
        int lcg = 47;
        for (int i = 0; i < pixels * 3; i++) {
            lcg = lcg * 1664525 + 1013904223;
            view.put((lcg >>> 16) / 65535f);
        }
    }

    private static String hash(ByteBuffer frame) throws Exception {
        MessageDigest digest = MessageDigest.getInstance("SHA-256");
        digest.update(frame.duplicate());
        return HexFormat.of().formatHex(digest.digest());
    }

    public static void main(String[] args) throws Exception {
        if (args.length != 4 || !CPU.isCurrentThreadCpuTimeSupported())
            throw new IllegalArgumentException("<width> <height> <repeat> <with-existing-grade: true|false>");
        int w = Integer.parseInt(args[0]), h = Integer.parseInt(args[1]), runs = Integer.parseInt(args[2]);
        int n = Math.multiplyExact(w, h);
        if (w < 1 || h < 1 || runs < 1 || n > 30_000_000) throw new IllegalArgumentException();
        boolean ordinary = Boolean.parseBoolean(args[3]);
        if (!CPU.isThreadCpuTimeEnabled()) CPU.setThreadCpuTimeEnabled(true);
        ByteBuffer frame = ByteBuffer.allocateDirect(Math.multiplyExact(n, 12)).order(ByteOrder.nativeOrder());
        int shortRun = Math.min(n, 98304);
        for (int i = 0; i < 12; i++) {
            seed(frame, shortRun);
            draw(frame, shortRun, 1, ordinary, WITH_LOOK && (i & 1) != 0);
        }
        seed(frame, n);
        String input = hash(frame);
        String[] previous = new String[2];
        System.out.println("abi,width,height,ordinary,look,run,cpu_ms,wall_ms,sha256");
        for (int i = 0; i < runs; i++) {
            for (int j = 0; j < (WITH_LOOK ? 2 : 1); j++) {
                int look = WITH_LOOK ? (i + j) % 2 : 0;
                seed(frame, n);
                long start = System.nanoTime(), cpu = CPU.getCurrentThreadCpuTime();
                draw(frame, w, h, ordinary, look == 1);
                long elapsedCpu = CPU.getCurrentThreadCpuTime() - cpu, elapsedWall = System.nanoTime() - start;
                String result = hash(frame);
                if ((ordinary || look == 1) == result.equals(input)) throw new AssertionError("incorrect bypass");
                if (previous[look] != null && !previous[look].equals(result)) throw new AssertionError("unstable");
                previous[look] = result;
                if (result.equals(previous[1 - look])) throw new AssertionError("missing effect");
                System.out.printf(Locale.ROOT, "%d,%d,%d,%b,%d,%d,%.6f,%.6f,%s%n",
                        GRADE.getParameterCount(), w, h, ordinary, look, i + 1,
                        elapsedCpu / 1e6, elapsedWall / 1e6, result);
            }
        }
    }
}
