package android.os;

/** Host-JVM android.os.SystemClock: the mockable jar leaves native methods bodiless, which
 *  throws UnsatisfiedLinkError on a plain JVM. Wall/nano clocks are enough for install timing. */
public final class SystemClock {
    private SystemClock() { }

    public static long elapsedRealtime() {
        return System.currentTimeMillis();
    }

    public static long elapsedRealtimeNanos() {
        return System.nanoTime();
    }

    public static long uptimeMillis() {
        return System.currentTimeMillis();
    }

    public static long currentThreadTimeMillis() {
        return System.currentTimeMillis();
    }

    public static boolean setCurrentTimeMillis(long millis) {
        return false;
    }

    public static void sleep(long millis) {
        try {
            Thread.sleep(millis);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
    }
}
