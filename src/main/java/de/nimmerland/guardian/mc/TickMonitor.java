package de.nimmerland.guardian.mc;

import de.nimmerland.guardian.core.RollingStats;
import java.lang.management.GarbageCollectorMXBean;
import java.lang.management.ManagementFactory;
import java.util.List;

/** Measures tick duration and interval. Two nanoTime calls per tick; everything else once per second. */
public final class TickMonitor {
    private final RollingStats tickMs = new RollingStats(100);
    private final RollingStats intervalMs = new RollingStats(100);
    private final RollingStats msptMinute = new RollingStats(60);
    private final List<GarbageCollectorMXBean> gcs = ManagementFactory.getGarbageCollectorMXBeans();
    private long tickStart, lastTickStart;
    private long gcCountBase, gcTimeBase, gcWindowStart = System.currentTimeMillis();
    private long gcCountPerMin, gcTimePerMin;

    public void pre() {
        long now = System.nanoTime();
        if (lastTickStart != 0) intervalMs.add((now - lastTickStart) / 1e6);
        lastTickStart = now;
        tickStart = now;
    }

    public void post() {
        if (tickStart != 0) tickMs.add((System.nanoTime() - tickStart) / 1e6);
    }

    /** Called once per second. */
    public double secondSample() {
        double m = tickMs.mean();
        msptMinute.add(m);
        long now = System.currentTimeMillis();
        if (now - gcWindowStart >= 60_000) {
            long c = 0, t = 0;
            for (GarbageCollectorMXBean g : gcs) { c += Math.max(0, g.getCollectionCount()); t += Math.max(0, g.getCollectionTime()); }
            gcCountPerMin = c - gcCountBase; gcTimePerMin = t - gcTimeBase;
            gcCountBase = c; gcTimeBase = t; gcWindowStart = now;
        }
        return m;
    }

    public double mspt() { return tickMs.mean(); }
    public double msptP95() { return tickMs.percentile(0.95); }
    public double msptMinuteAvg() { return msptMinute.mean(); }
    public double tps() { double i = intervalMs.mean(); return i <= 0 ? 20 : Math.min(20, 1000 / Math.max(50, i)); }
    public long gcCountPerMin() { return gcCountPerMin; }
    public long gcTimePerMin() { return gcTimePerMin; }

    public static String memory() {
        Runtime r = Runtime.getRuntime();
        long used = (r.totalMemory() - r.freeMemory()) >> 20, max = r.maxMemory() >> 20;
        return used + "/" + max + " MB (" + (max == 0 ? 0 : used * 100 / max) + "%)";
    }
}
