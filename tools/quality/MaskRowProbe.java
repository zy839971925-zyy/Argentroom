// SPDX-License-Identifier: GPL-3.0-only
// Measure actual mask rows from an existing Gradle build. This is not an ART or export test.
import com.argentroom.app.masks.BlendMode;
import com.argentroom.app.masks.Mask;
import com.argentroom.app.masks.MaskComponent;
import com.argentroom.app.masks.MaskRaster;
import java.lang.invoke.MethodHandle;
import java.lang.invoke.MethodHandles;
import java.lang.management.ManagementFactory;
import java.lang.management.ThreadMXBean;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.security.MessageDigest;
import java.util.Arrays;
import java.util.HexFormat;
import java.util.LinkedHashMap;
import java.util.Locale;

public final class MaskRowProbe {
    private static final int WIDTH = 5856;
    private static final int HEIGHT = 3909;
    private static final ThreadMXBean CLOCK = ManagementFactory.getThreadMXBean();
    private static final MethodHandle KERNEL;
    private static volatile int sample;
    static {
        // Kotlin's internal functions may have module suffixes. Require the
        // original signature and exactly one match instead of guessing.
        var rows = Arrays.stream(MaskRaster.class.getDeclaredMethods())
            .filter(m -> m.getName().split("\\$", 2)[0].equals("rasterizeRow"))
            .filter(m -> Arrays.equals(m.getParameterTypes(),
                new Class<?>[] {Mask.class, int.class, int.class, int.class, float[].class}))
            .toList();
        if (rows.size() != 1) throw new AssertionError("Expected one MaskRaster.rasterizeRow");
        try {
            KERNEL = MethodHandles.publicLookup().unreflect(rows.get(0)).bindTo(MaskRaster.INSTANCE);
        } catch (IllegalAccessException error) {
            throw new AssertionError(error);
        }
    }

    private static Mask.Component add(MaskComponent shape) {
        return new Mask.Component(BlendMode.ADD, shape, false, 1f);
    }

    private static Mask mask(Mask.Component... parts) {
        return new Mask(Arrays.asList(parts), false, .97f, null, null);
    }

    private static void run(String tag, Mask mask, int width, int height, boolean hash) throws Throwable {
        var row = new float[width];
        var digest = MessageDigest.getInstance("SHA-256");
        var bytes = ByteBuffer.allocate(width * Float.BYTES).order(ByteOrder.LITTLE_ENDIAN);
        var floats = bytes.asFloatBuffer();
        int seed = 0;
        long begin = CLOCK.getCurrentThreadCpuTime();
        long start = System.nanoTime();
        for (int y = 0; y < height; ++y) {
            KERNEL.invokeExact(mask, width, height, y, row);
            if (hash) {
                floats.rewind();
                floats.put(row);
                digest.update(bytes.array());
            }
            seed = 31 * seed + Float.floatToRawIntBits(row[(y * 37) % width]);
        }
        long elapsed = System.nanoTime() - start;
        long cpu = CLOCK.getCurrentThreadCpuTime() - begin;
        sample = seed;
        if (width == WIDTH) {
            System.out.printf(Locale.ROOT, "%s %08x %.4f %.4f %s%n", tag, seed,
                cpu * 1e-6, elapsed * 1e-6, hash ? HexFormat.of().formatHex(digest.digest()) : "-");
        }
    }

    public static void main(String[] args) throws Throwable {
        if (!CLOCK.isCurrentThreadCpuTimeSupported() || !CLOCK.isThreadCpuTimeEnabled()) {
            throw new AssertionError("Thread CPU clock unavailable");
        }
        var axis = add(new MaskComponent.Radial(.48f, .51f, .24f, .37f, .4f, 0f));
        var tilt = add(new MaskComponent.Radial(.48f, .51f, .24f, .37f, .4f, 38.75f));
        var grad = add(new MaskComponent.Linear(.14f, .63f, .87f, .1f));
        var rim = new Mask.Component(BlendMode.SUBTRACT,
            new MaskComponent.Radial(.55f, .38f, .19f, .61f, .0008f, -14.05f), true, .86f);
        var cases = new LinkedHashMap<String, Mask>();
        cases.put("axis", mask(axis));
        cases.put("tilt", mask(tilt));
        cases.put("gradient", mask(grad));
        cases.put("blend", mask(tilt, rim, grad));
        for (int i = 0; i < 3; ++i) {
            for (var c : cases.entrySet()) run(c.getKey(), c.getValue(), 768, 512, false);
        }
        for (var c : cases.entrySet()) {
            run(c.getKey(), c.getValue(), WIDTH, HEIGHT, true);
            for (int i = 0; i < 2; ++i) run(c.getKey(), c.getValue(), WIDTH, HEIGHT, false);
        }
    }
}
