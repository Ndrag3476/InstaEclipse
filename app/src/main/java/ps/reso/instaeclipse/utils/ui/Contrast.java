package ps.reso.instaeclipse.utils.ui;

/** WCAG 2.x contrast helpers (pure; ContrastTest). */
public final class Contrast {
    private Contrast() {}

    public static double luminance(int argb) {
        double r = channel((argb >> 16) & 0xFF), g = channel((argb >> 8) & 0xFF), b = channel(argb & 0xFF);
        return 0.2126 * r + 0.7152 * g + 0.0722 * b;
    }

    public static double ratio(int a, int b) {
        double la = luminance(a), lb = luminance(b);
        return (Math.max(la, lb) + 0.05) / (Math.min(la, lb) + 0.05);
    }

    /** Black or white, whichever contrasts better on {@code bg}. */
    public static int on(int bg) {
        return ratio(0xFF000000, bg) >= ratio(0xFFFFFFFF, bg) ? 0xFF000000 : 0xFFFFFFFF;
    }

    /**
     * {@code fg} moved toward white (dark backgrounds) or black (light backgrounds) in small steps
     * until it reaches {@code min} contrast on {@code bg}; unchanged when it already does.
     */
    public static int ensure(int fg, int bg, double min) {
        int target = luminance(bg) < 0.5 ? 0xFFFFFFFF : 0xFF000000;
        int c = fg | 0xFF000000;
        for (int step = 1; step <= 20 && ratio(c, bg) < min; step++) c = mix(fg | 0xFF000000, target, step / 20.0);
        return c;
    }

    private static int mix(int a, int b, double t) {
        int r = (int) Math.round(((a >> 16) & 0xFF) * (1 - t) + ((b >> 16) & 0xFF) * t);
        int g = (int) Math.round(((a >> 8) & 0xFF) * (1 - t) + ((b >> 8) & 0xFF) * t);
        int bl = (int) Math.round((a & 0xFF) * (1 - t) + (b & 0xFF) * t);
        return 0xFF000000 | (r << 16) | (g << 8) | bl;
    }

    private static double channel(int c) {
        double s = c / 255.0;
        return s <= 0.03928 ? s / 12.92 : Math.pow((s + 0.055) / 1.055, 2.4);
    }
}
