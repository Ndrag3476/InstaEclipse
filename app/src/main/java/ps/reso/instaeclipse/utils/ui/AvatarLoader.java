package ps.reso.instaeclipse.utils.ui;

import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.os.Handler;
import android.os.Looper;
import android.util.LruCache;
import android.view.View;
import android.widget.ImageView;

import androidx.core.graphics.drawable.RoundedBitmapDrawable;
import androidx.core.graphics.drawable.RoundedBitmapDrawableFactory;

import java.io.InputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/**
 * Contributors' pictures. Decodes off the main thread and keeps them in
 * memory; the view keeps its placeholder when a picture can't be loaded.
 */
public final class AvatarLoader {

    private AvatarLoader() {}

    // ~6 MB of decoded avatars is plenty for a short credits list.
    private static final LruCache<String, Bitmap> CACHE = new LruCache<String, Bitmap>(6 * 1024 * 1024) {
        @Override protected int sizeOf(String key, Bitmap value) { return value.getByteCount(); }
    };
    private static final ExecutorService POOL = Executors.newFixedThreadPool(3);
    private static final Handler MAIN = new Handler(Looper.getMainLooper());

    /** Load {@code url} into {@code target} with rounded corners. The target is tagged with the URL so a
     *  late response for a reused view is ignored. */
    public static void load(final String url, final ImageView target) {
        if (url != null) load(target, url);
    }

    /** The same with several addresses for one picture: the next one is asked when the one before has none. */
    public static void load(final ImageView target, final String... urls) {
        if (target == null || urls.length == 0) return;
        final String url = urls[0];
        target.setTag(url);

        Bitmap cached = CACHE.get(url);
        if (cached != null) { apply(target, cached); return; }

        POOL.execute(() -> {
            Bitmap got = null;
            for (int i = 0; got == null && i < urls.length; i++) got = fetch(urls[i]);
            final Bitmap bmp = got;
            if (bmp == null) return;
            CACHE.put(url, bmp);
            MAIN.post(() -> {
                if (url.equals(target.getTag())) apply(target, bmp);
            });
        });
    }

    private static void apply(ImageView iv, Bitmap bmp) {
        RoundedBitmapDrawable d = RoundedBitmapDrawableFactory.create(iv.getResources(), bmp);
        d.setCornerRadius(bmp.getWidth() * 0.28f);
        d.setAntiAlias(true);
        iv.setImageTintList(null);
        iv.setImageDrawable(d);
        iv.setVisibility(View.VISIBLE);
    }

    private static Bitmap fetch(String url) {
        HttpURLConnection conn = null;
        try {
            conn = (HttpURLConnection) new URL(url).openConnection();
            conn.setInstanceFollowRedirects(true); // github.com/<user>.png 302s to the CDN
            conn.setConnectTimeout(8000);
            conn.setReadTimeout(8000);
            conn.setRequestProperty("User-Agent", "InstaEclipse");
            if (conn.getResponseCode() != HttpURLConnection.HTTP_OK) return null;
            try (InputStream in = conn.getInputStream()) {
                Bitmap b = BitmapFactory.decodeStream(in);
                return b == null || b.getWidth() > 1024 || b.getHeight() > 1024 ? null : b;
            }
        } catch (Throwable ignored) {
            return null;
        } finally {
            if (conn != null) conn.disconnect();
        }
    }
}
