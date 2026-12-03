package dk.ice.glacier.util;

public final class Numbers {
    private Numbers() { }

    public static double round2(double v) {
        return Math.round(v * 100) / 100.0;
    }
}
