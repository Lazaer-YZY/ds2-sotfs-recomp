package com.ds2recomp.android;

import java.io.BufferedReader;
import java.io.FileReader;
import java.io.IOException;

/**
 * The game library is built for ARMv8.2 (app/CMakeLists.txt DS2_ANDROID_MARCH: LSE atomics, RCpc, dot product, FP16),
 * so an ARMv8.0 CPU (Cortex-A53/A73 phones such as the Snapdragon 685 of issue #54) stops with SIGILL at the first
 * native call. This finds those CPUs from /proc/cpuinfo so the app can say so instead.
 *
 * Only "atomics" (LSE) is checked: the kernel has reported it since Linux 4.3, while "lrcpc" and "asimddp" only appear
 * from 4.15 / 4.17, so checking them would turn away the Snapdragon 845 / 855 phones (kernels 4.9 / 4.14) that run the
 * game. Every ARMv8.2 core has LSE, and no ARMv8.0 core has it.
 */
final class CpuSupport {
    private CpuSupport() {}

    private static String cached;
    private static boolean checked;

    /** Null when the CPU can run the game (or /proc/cpuinfo says nothing), else the player-facing reason. */
    static synchronized String unsupportedReason() {
        if (checked) return cached;
        checked = true;
        Boolean lacks;
        try (BufferedReader in = new BufferedReader(new FileReader("/proc/cpuinfo"))) {
            lacks = lacksAtomics(in);
        } catch (IOException | SecurityException e) {
            return null;
        }
        if (lacks == null || !lacks) return null;
        cached = "This phone's CPU is not supported. The game needs an ARMv8.2 CPU (Snapdragon 845, 7xx or newer, "
            + "or a chip with Cortex-A55/A75 cores or newer); this one is ARMv8.0 (Cortex-A53/A73 cores only), "
            + "which lacks instructions the game uses throughout.";
        android.util.Log.w("ds2recomp", "cpu: no LSE atomics in /proc/cpuinfo, ARMv8.0: not supported");
        return cached;
    }

    /** True if a "Features" line lacks "atomics", false if all have it, null with no "Features" line. */
    static Boolean lacksAtomics(BufferedReader in) throws IOException {
        int featureLines = 0;
        boolean missing = false;
        String line;
        while ((line = in.readLine()) != null) {
            if (!line.startsWith("Features")) continue;
            featureLines++;
            int colon = line.indexOf(':');
            String features = " " + (colon >= 0 ? line.substring(colon + 1) : line).trim() + " ";
            if (!features.contains(" atomics ")) missing = true;
        }
        return featureLines == 0 ? null : missing;
    }
}
