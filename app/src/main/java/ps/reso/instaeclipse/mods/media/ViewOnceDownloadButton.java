package ps.reso.instaeclipse.mods.media;

import android.annotation.SuppressLint;
import android.content.Context;
import android.content.res.ColorStateList;
import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.drawable.BitmapDrawable;
import android.graphics.drawable.Drawable;
import android.net.Uri;
import android.os.Build;
import android.os.SystemClock;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.view.ViewParent;
import android.view.ViewTreeObserver;
import android.widget.FrameLayout;
import android.widget.ImageButton;
import android.widget.ImageView;
import android.widget.TextView;

import org.luckypray.dexkit.DexKitBridge;
import org.luckypray.dexkit.query.FindMethod;
import org.luckypray.dexkit.query.matchers.MethodMatcher;
import org.luckypray.dexkit.result.MethodData;

import java.io.File;
import java.io.FileOutputStream;
import java.lang.ref.WeakReference;
import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.lang.reflect.Modifier;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Collections;
import java.util.IdentityHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.WeakHashMap;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicBoolean;

import ps.reso.instaeclipse.R;
import ps.reso.instaeclipse.compat.XC_MethodHook;
import ps.reso.instaeclipse.compat.XposedBridge;
import ps.reso.instaeclipse.utils.core.DexKitCache;
import ps.reso.instaeclipse.utils.core.DexKitQueryCache;
import ps.reso.instaeclipse.utils.core.IgModels;
import ps.reso.instaeclipse.utils.core.SafeReflect;
import ps.reso.instaeclipse.utils.download.DownloadRequest;
import ps.reso.instaeclipse.utils.feature.FeatureCatalog;
import ps.reso.instaeclipse.utils.feature.FeatureFlags;
import ps.reso.instaeclipse.utils.feature.FeatureStatusTracker;
import ps.reso.instaeclipse.utils.i18n.I18n;
import ps.reso.instaeclipse.utils.log.ModuleLog;
import ps.reso.instaeclipse.utils.ui.ResIds;
import ps.reso.instaeclipse.utils.users.UserUtils;

/**
 * Download button in the View Once (direct visual message) viewer, controlled by {@link #KEY}.
 *
 * <p>Hooks {@code DirectVisualMessageViewerController}'s item-bind method (resolved by its stable
 * {@code directVisualViewerSummaryLogger} / {@code screenCaptureManager} strings and cached in
 * {@link DexKitCache}). The button sits in a {@link FrameLayout} above Instagram's
 * {@code TouchInterceptorFrameLayout} so taps never trigger tap-to-advance or hold-to-pause, and
 * tracks the viewer header's position, visibility and fade alpha on every frame.
 *
 * <p>On tap, playback pauses while any download dialog is open and resumes once it closes. Media is
 * captured through {@link SelectedMediaDownloads} when the item carries a native {@code Media}
 * model, with fallbacks to the visual item's video source, local file, {@code ImageUrl}, or the
 * already-decoded image view bitmap (for encrypted/ephemeral media).
 */
public final class ViewOnceDownloadButton {

    public static final String KEY = "download_button_view_once";
    private static final String TAG = "(InstaEclipse | ViewOnceDL) ";
    private static final String BUTTON_TAG = "ie_view_once_download";
    private static final String CONTROLLER_CLASS =
            "instagram.features.direct.visual.internal.DirectVisualMessageViewerController";
    private static final String MEDIA_TYPE_CLASS = "com.instagram.model.mediatype.MediaType";
    private static final String IMAGE_URL_CLASS = "com.instagram.common.typedurl.ImageUrl";
    private static final String TOUCH_INTERCEPTOR_CLASS =
            "com.instagram.common.ui.widget.touchinterceptorlayout.TouchInterceptorFrameLayout";
    private static final String PROGRESS_IMAGE_CLASS =
            "com.instagram.common.ui.widget.imageview.IgProgressImageView";

    private static final String CACHE_BIND = "ViewOnceDownload.bind";
    private static final String CACHE_PAUSE = "ViewOnceDownload.pause";
    private static final String CACHE_RESUME = "ViewOnceDownload.resume";

    private static final WeakHashMap<View, WeakReference<ActionButton>> BUTTONS = new WeakHashMap<>();
    private static final Set<String> LOGGED = ConcurrentHashMap.newKeySet();

    private static volatile Method currentItemMethod;
    private static volatile Method pauseMethod;
    private static volatile Method resumeMethod;
    private static volatile Field contentViewField;
    private static volatile Field rootViewField;
    private static volatile Field viewerContainerField;
    private static volatile Field viewerInfoField;
    private static volatile Field contentHolderField;
    private static volatile Class<?> mediaTypeClass;
    private static volatile Class<?> imageUrlClass;
    private static volatile long lastTapMs;

    private ViewOnceDownloadButton() {}

    static boolean on() {
        return FeatureCatalog.on(KEY);
    }

    private static void once(String key, String line) {
        if (LOGGED.add(key)) ModuleLog.line(TAG + line);
    }

    static void install(DexKitBridge bridge, ClassLoader cl) {
        IgModels.ensure(bridge, cl);
        SelectedMediaAdapter.install(bridge, cl);
        Class<?> controllerClass;
        try {
            controllerClass = cl.loadClass(CONTROLLER_CLASS);
        } catch (Throwable t) {
            ModuleLog.line(TAG + "❌ controller class missing");
            FeatureStatusTracker.setMissing("ViewOnceDownloadButton",
                    "the View Once viewer was not found in this Instagram version");
            return;
        }
        try { mediaTypeClass = cl.loadClass(MEDIA_TYPE_CLASS); } catch (Throwable ignored) {}
        try { imageUrlClass = cl.loadClass(IMAGE_URL_CLASS); } catch (Throwable ignored) {}

        contentViewField = findField(controllerClass, "contentView");
        rootViewField = findField(controllerClass, "rootView");
        viewerContainerField = findField(controllerClass, "viewerContainer");
        viewerInfoField = findField(controllerClass, "viewerInfoContainer");
        contentHolderField = findField(controllerClass, "contentHolder");
        currentItemMethod = resolveCurrentItemMethod(controllerClass);

        Method bindMethod = resolveBindMethod(bridge, cl, controllerClass);
        if (bindMethod == null) {
            ModuleLog.line(TAG + "❌ bind method not found");
            FeatureStatusTracker.setMissing("ViewOnceDownloadButton",
                    "the View Once viewer binder was not found in this Instagram version");
            return;
        }
        resolvePauseResume(bridge, cl, controllerClass);

        try {
            XposedBridge.hookMethod(bindMethod, new XC_MethodHook() {
                @Override
                protected void afterHookedMethod(MethodHookParam param) {
                    ps.reso.instaeclipse.utils.core.JitGuard.tick(param.method);
                    Object controller = controllerFromArgs(param, controllerClass);
                    if (controller == null) return;
                    try {
                        if (!on()) {
                            detachFor(controller);
                            return;
                        }
                        bindController(controller);
                    } catch (Throwable t) {
                        once("bind-err", "bind failed: " + t);
                    }
                }
            });
            FeatureStatusTracker.setHooked("ViewOnceDownloadButton");
            ModuleLog.line(TAG + "✅ hooked " + bindMethod.getName()
                    + " item=" + (currentItemMethod != null ? currentItemMethod.getName() : "scan")
                    + " pause=" + (pauseMethod != null ? pauseMethod.getName() : "-")
                    + " resume=" + (resumeMethod != null ? resumeMethod.getName() : "-"));
        } catch (Throwable t) {
            ModuleLog.line(TAG + "❌ hook failed: " + t);
            FeatureStatusTracker.setBroken("ViewOnceDownloadButton", String.valueOf(t));
        }
    }

    private static Field findField(Class<?> cls, String name) {
        for (Class<?> c = cls; c != null && c != Object.class; c = c.getSuperclass()) {
            try {
                Field f = c.getDeclaredField(name);
                f.setAccessible(true);
                return f;
            } catch (NoSuchFieldException ignored) {}
        }
        return null;
    }

    private static Object readField(Object obj, Field f) {
        if (obj == null || f == null) return null;
        try { return f.get(obj); } catch (Throwable ignored) { return null; }
    }

    private static Object controllerFromArgs(XC_MethodHook.MethodHookParam param, Class<?> controllerClass) {
        if (controllerClass.isInstance(param.thisObject)) return param.thisObject;
        if (param.args != null) {
            for (Object arg : param.args) {
                if (controllerClass.isInstance(arg)) return arg;
            }
        }
        return null;
    }

    private static Method resolveBindMethod(DexKitBridge bridge, ClassLoader cl, Class<?> controllerClass) {
        if (DexKitCache.isCacheValid()) {
            Method cached = DexKitCache.loadMethod(CACHE_BIND, cl);
            if (cached != null && cached.getDeclaringClass() == controllerClass) return cached;
        }
        if (bridge == null) return null;
        for (String marker : new String[]{"directVisualViewerSummaryLogger", "screenCaptureManager"}) {
            try {
                List<MethodData> hits = DexKitQueryCache.findMethod(bridge, FindMethod.create().matcher(
                        MethodMatcher.create()
                                .declaredClass(CONTROLLER_CLASS)
                                .usingStrings(marker)
                                .paramCount(1)
                                .returnType("void")));
                for (MethodData md : hits) {
                    if (!md.isMethod()) continue;
                    Method m = md.getMethodInstance(cl);
                    if (Modifier.isStatic(m.getModifiers())
                            && m.getParameterCount() == 1
                            && m.getParameterTypes()[0] == controllerClass) {
                        DexKitCache.saveMethod(CACHE_BIND, m);
                        return m;
                    }
                }
            } catch (Throwable t) {
                ModuleLog.line(TAG + "⚠️ bind lookup (" + marker + "): " + t);
            }
        }
        return null;
    }

    /**
     * Static 1-arg accessor on the controller returning the visual item model (a class holding
     * both {@code MediaType} and {@code ImageUrl} fields).
     */
    private static Method resolveCurrentItemMethod(Class<?> controllerClass) {
        if (mediaTypeClass == null || imageUrlClass == null) return null;
        for (Method m : controllerClass.getDeclaredMethods()) {
            if (!Modifier.isStatic(m.getModifiers()) || m.getParameterCount() != 1) continue;
            if (m.getParameterTypes()[0] != controllerClass) continue;
            Class<?> ret = m.getReturnType();
            if (ret.isPrimitive() || ret == void.class || ret == String.class) continue;
            if (hasFieldOfType(ret, mediaTypeClass) && hasFieldOfType(ret, imageUrlClass)) {
                m.setAccessible(true);
                return m;
            }
        }
        return null;
    }

    private static boolean hasFieldOfType(Class<?> cls, Class<?> wanted) {
        for (Class<?> c = cls; c != null && c != Object.class; c = c.getSuperclass()) {
            for (Field f : SafeReflect.fields(c)) {
                if (!Modifier.isStatic(f.getModifiers()) && wanted.isAssignableFrom(f.getType())) return true;
            }
        }
        return false;
    }

    private static void resolvePauseResume(DexKitBridge bridge, ClassLoader cl, Class<?> controllerClass) {
        if (DexKitCache.isCacheValid()) {
            Method p = DexKitCache.loadMethod(CACHE_PAUSE, cl);
            Method r = DexKitCache.loadMethod(CACHE_RESUME, cl);
            if (p != null && r != null && p.getDeclaringClass() == controllerClass
                    && r.getDeclaringClass() == controllerClass) {
                pauseMethod = p;
                resumeMethod = r;
                return;
            }
        }
        if (bridge == null) return;
        Field timerField = findField(controllerClass, "photoTimerController");
        if (timerField == null) return;
        try {
            String fieldDesc = "L" + CONTROLLER_CLASS.replace('.', '/') + ";->" + timerField.getName()
                    + ":L" + timerField.getType().getName().replace('.', '/') + ";";
            List<MethodData> candidates = DexKitQueryCache.findMethod(bridge, FindMethod.create().matcher(
                    MethodMatcher.create()
                            .declaredClass(CONTROLLER_CLASS)
                            .paramTypes("java.lang.String")
                            .returnType("void")
                            .addUsingField(fieldDesc)));
            List<Method> pair = new ArrayList<>();
            for (MethodData md : candidates) {
                if (!md.isMethod()) continue;
                Method m = md.getMethodInstance(cl);
                if (!Modifier.isStatic(m.getModifiers()) && m.getParameterCount() == 1
                        && m.getParameterTypes()[0] == String.class) {
                    m.setAccessible(true);
                    pair.add(m);
                }
            }
            if (pair.size() != 2) return;
            Method foundResume = null;
            // The 0-arg method using "resume" delegates directly to resume(String).
            List<MethodData> resumeCallers = DexKitQueryCache.findMethod(bridge, FindMethod.create().matcher(
                    MethodMatcher.create()
                            .declaredClass(CONTROLLER_CLASS)
                            .usingStrings("resume")
                            .paramCount(0)
                            .returnType("void")));
            for (MethodData caller : resumeCallers) {
                for (MethodData invoked : caller.getInvokes()) {
                    if (!CONTROLLER_CLASS.equals(invoked.getClassName())) continue;
                    for (Method m : pair) {
                        if (m.getName().equals(invoked.getName())) {
                            foundResume = m;
                            break;
                        }
                    }
                    if (foundResume != null) break;
                }
                if (foundResume != null) break;
            }
            if (foundResume != null) {
                Method foundPause = pair.get(0).equals(foundResume) ? pair.get(1) : pair.get(0);
                pauseMethod = foundPause;
                resumeMethod = foundResume;
                DexKitCache.saveMethod(CACHE_PAUSE, foundPause);
                DexKitCache.saveMethod(CACHE_RESUME, foundResume);
            }
        } catch (Throwable t) {
            ModuleLog.line(TAG + "⚠️ pause/resume lookup: " + t);
        }
    }

    private static View rootViewOf(Object controller) {
        for (Field f : new Field[]{contentViewField, rootViewField, viewerContainerField, viewerInfoField}) {
            Object v = readField(controller, f);
            if (v instanceof View view) return view;
        }
        return null;
    }

    private static void detachFor(Object controller) {
        View root = rootViewOf(controller);
        if (root == null) return;
        WeakReference<ActionButton> ref = BUTTONS.remove(root);
        ActionButton btn = ref == null ? null : ref.get();
        if (btn != null) btn.remove();
    }

    private static void bindController(Object controller) {
        View root = rootViewOf(controller);
        if (root == null) return;
        WeakReference<ActionButton> ref = BUTTONS.get(root);
        ActionButton btn = ref == null ? null : ref.get();
        if (btn == null) {
            btn = new ActionButton(root, controller);
            BUTTONS.put(root, new WeakReference<>(btn));
        } else {
            btn.controller = new WeakReference<>(controller);
        }
        btn.retries = 0;
        btn.refresh();
    }

    private static Object currentItem(Object controller) {
        if (controller == null) return null;
        Method getter = currentItemMethod;
        if (getter != null) {
            try {
                return getter.invoke(null, controller);
            } catch (Throwable t) {
                once("item-get", "currentItem failed: " + t);
            }
        }
        // Fallback: scan for the item-list holder (holds List<Item> + current int index).
        if (mediaTypeClass == null || imageUrlClass == null) return null;
        for (Field f : SafeReflect.fields(controller.getClass())) {
            if (Modifier.isStatic(f.getModifiers()) || f.getType().isPrimitive()) continue;
            Object holder = readField(controller, f);
            if (holder == null) continue;
            String cn = holder.getClass().getName();
            if (!cn.startsWith("X.") && !cn.startsWith("com.instagram.")) continue;
            for (Method m : holder.getClass().getDeclaredMethods()) {
                if (Modifier.isStatic(m.getModifiers()) || m.getParameterCount() != 0) continue;
                Class<?> ret = m.getReturnType();
                if (!ret.isPrimitive() && hasFieldOfType(ret, mediaTypeClass) && hasFieldOfType(ret, imageUrlClass)) {
                    try {
                        m.setAccessible(true);
                        Object item = m.invoke(holder);
                        if (item != null) return item;
                    } catch (Throwable ignored) {}
                }
            }
        }
        return null;
    }

    private static boolean pausePlayback(Object controller) {
        Method m = pauseMethod;
        if (m == null || controller == null) return false;
        try {
            m.invoke(controller, "ie_download");
            return true;
        } catch (Throwable t) {
            once("pause-err", "pause failed: " + t);
            return false;
        }
    }

    private static void resumePlayback(Object controller) {
        Method m = resumeMethod;
        if (m == null || controller == null) return;
        View root = rootViewOf(controller);
        if (root == null || !root.isAttachedToWindow()) return;
        try {
            m.invoke(controller, "ie_download");
        } catch (Throwable t) {
            once("resume-err", "resume failed: " + t);
        }
    }

    // ---- Download tap handler -----------------------------------------------

    private static void onDownloadTap(View button, Object controller) {
        if (button == null || controller == null) return;
        long now = SystemClock.elapsedRealtime();
        if (now - lastTapMs < 700) return;
        lastTapMs = now;

        Context ctx = InlineDownloadButtons.activityOf(button);
        Object item = currentItem(controller);
        if (item == null) {
            SelectedMediaDownloads.unavailable(ctx, new IllegalStateException("No active View Once item"));
            return;
        }

        final boolean paused = pausePlayback(controller);
        final WeakReference<Object> controllerRef = new WeakReference<>(controller);
        final AtomicBoolean resumed = new AtomicBoolean(false);
        Runnable onDone = () -> {
            if (paused && resumed.compareAndSet(false, true)) {
                resumePlayback(controllerRef.get());
            }
        };

        String owner = extractOwner(item, button);
        // 1. Native Media model (full InstaEclipse downloader: quality, audio, frame picker, collections).
        Object media = findMediaObject(item);
        Throwable lastError = null;
        if (media != null) {
            try {
                SelectedMediaDownloads.Captured captured = SelectedMediaDownloads.capture(ctx, media, "dm", owner);
                if (captured.video != null || captured.photoUrl != null) {
                    SelectedMediaDownloads.showPost(ctx, captured, -1, onDone);
                    return;
                }
            } catch (Throwable t) {
                lastError = t;
                ModuleLog.line(TAG + "Media capture fallback: " + t.getMessage());
            }
        }

        boolean video = isVideoItem(item);
        String mediaId = extractMediaId(item, media);

        // 2. Video fallbacks (local file path, DASH manifest, or direct VideoSource URLs).
        if (video) {
            File localVideo = findLocalFile(item);
            if (localVideo != null) {
                String filename = FeedVideoDownloadHook.buildFilename(owner, "dm", mediaId, true);
                SelectedMediaDownloads.saveLocalFile(ctx, localVideo, filename, "video/mp4", owner, false);
                onDone.run();
                return;
            }
            VideoFallback vf = extractVideoFallback(item);
            if (vf != null && (vf.manifest != null || !vf.renditions.isEmpty())) {
                String filename = FeedVideoDownloadHook.buildFilename(owner, "dm", mediaId, true);
                DownloadRequest.Options opts = new DownloadRequest.Options(
                        FeatureFlags.downloaderQualityMaxShortSide,
                        FeatureFlags.downloaderCompatibility,
                        FeatureFlags.downloaderAllowFallback);
                DownloadRequest req = new DownloadRequest(mediaId, owner, filename, vf.manifest,
                        vf.renditions, opts, DownloadRequest.AudioExpectation.UNKNOWN);
                SelectedMediaDownloads.startVideo(ctx, req);
                onDone.run();
                return;
            }
        }

        // 3. Photo fallback via ImageUrl field on the visual item (skip encrypted E2EE blobs).
        String photoUrl = extractImageUrl(item);
        if (photoUrl != null && !isEncryptedMediaUrl(photoUrl)) {
            String filename = FeedVideoDownloadHook.buildFilename(owner, "dm", mediaId, false);
            if (photoUrl.startsWith("http://") || photoUrl.startsWith("https://")) {
                SelectedMediaDownloads.saveDirectPhoto(ctx, photoUrl, filename, owner);
                onDone.run();
                return;
            }
            File localPhoto = localFileFromRef(photoUrl);
            if (localPhoto != null) {
                SelectedMediaDownloads.saveLocalFile(ctx, localPhoto, filename, "image/jpeg", owner, false);
                onDone.run();
                return;
            }
        }

        // 4. In-memory bitmap fallback (encrypted/E2EE photos already decoded into IgProgressImageView).
        if (!video) {
            Bitmap bmp = extractDisplayedBitmap(controller);
            if (bmp != null) {
                saveBitmapAsync(ctx, bmp, owner, mediaId);
                onDone.run();
                return;
            }
        }

        SelectedMediaDownloads.unavailable(ctx, lastError);
        onDone.run();
    }

    private static Object findMediaObject(Object item) {
        if (item == null) return null;
        for (Class<?> c = item.getClass(); c != null && c != Object.class; c = c.getSuperclass()) {
            for (Field f : SafeReflect.fields(c)) {
                if (Modifier.isStatic(f.getModifiers()) || f.getType().isPrimitive()) continue;
                Object v = readField(item, f);
                if (IgModels.isMedia(v)) return v;
            }
        }
        return null;
    }

    static boolean isVideoTypeName(String enumName) {
        return enumName != null && enumName.toUpperCase(Locale.ROOT).contains("VIDEO");
    }

    private static boolean isVideoItem(Object item) {
        if (item == null || mediaTypeClass == null) return false;
        for (Class<?> c = item.getClass(); c != null && c != Object.class; c = c.getSuperclass()) {
            for (Field f : SafeReflect.fields(c)) {
                if (Modifier.isStatic(f.getModifiers())) continue;
                if (mediaTypeClass.isAssignableFrom(f.getType())) {
                    Object v = readField(item, f);
                    if (v instanceof Enum<?> e) return isVideoTypeName(e.name());
                }
            }
        }
        return false;
    }

    private static String extractOwner(Object item, View button) {
        if (item != null) {
            for (Class<?> c = item.getClass(); c != null && c != Object.class; c = c.getSuperclass()) {
                for (Field f : SafeReflect.fields(c)) {
                    if (Modifier.isStatic(f.getModifiers()) || f.getType().isPrimitive()) continue;
                    Object v = readField(item, f);
                    if (IgModels.isUser(v)) {
                        String u = UserUtils.callUsernameGetter(v);
                        if (u != null && !u.isEmpty()) return DownloadFiles.segment(u, 64);
                    }
                }
            }
        }
        // Fallback to the header attribution text if User wasn't populated.
        if (button instanceof ActionButton ab) {
            String headerUser = ab.headerUsername();
            if (headerUser != null) return DownloadFiles.segment(headerUser, 64);
        }
        return "view_once";
    }

    private static String extractMediaId(Object item, Object media) {
        if (media != null) {
            String id = SelectedMediaAdapter.idOf(media);
            if (id != null && !id.isEmpty()) return DownloadFiles.segment(id.split("_")[0], 64);
        }
        if (item != null) {
            for (Class<?> c = item.getClass(); c != null && c != Object.class; c = c.getSuperclass()) {
                for (Field f : SafeReflect.fields(c)) {
                    if (Modifier.isStatic(f.getModifiers()) || f.getType() != String.class) continue;
                    Object v = readField(item, f);
                    if (v instanceof String s && isMediaIdCandidate(s)) {
                        return DownloadFiles.segment(s.split("_")[0], 64);
                    }
                }
            }
        }
        return String.valueOf(System.currentTimeMillis());
    }

    static boolean isMediaIdCandidate(String s) {
        if (s == null || s.length() < 8 || s.length() > 45) return false;
        String head = s.split("_")[0];
        if (head.length() < 8 || head.length() > 24) return false;
        for (int i = 0; i < head.length(); i++) {
            char ch = head.charAt(i);
            if (ch < '0' || ch > '9') return false;
        }
        return true;
    }

    private static String extractImageUrl(Object item) {
        if (item == null || imageUrlClass == null) return null;
        for (Class<?> c = item.getClass(); c != null && c != Object.class; c = c.getSuperclass()) {
            for (Field f : SafeReflect.fields(c)) {
                if (Modifier.isStatic(f.getModifiers())) continue;
                if (imageUrlClass.isAssignableFrom(f.getType())) {
                    Object v = readField(item, f);
                    if (v == null) continue;
                    try {
                        Object u = v.getClass().getMethod("getUrl").invoke(v);
                        if (u instanceof String s && !s.isEmpty()) return s;
                    } catch (Throwable ignored) {}
                }
            }
        }
        return null;
    }

    private static File findLocalFile(Object item) {
        if (item == null) return null;
        for (Class<?> c = item.getClass(); c != null && c != Object.class; c = c.getSuperclass()) {
            for (Field f : SafeReflect.fields(c)) {
                if (Modifier.isStatic(f.getModifiers()) || f.getType() != String.class) continue;
                Object v = readField(item, f);
                if (v instanceof String s) {
                    File file = localFileFromRef(s);
                    if (file != null) return file;
                }
            }
        }
        return null;
    }

    static File localFileFromRef(String ref) {
        if (ref == null || ref.isEmpty()) return null;
        String path = ref.startsWith("file://") ? ref.substring("file://".length()) : ref;
        if (!path.startsWith("/")) return null;
        File f = new File(path);
        return f.isFile() && f.length() > 0 ? f : null;
    }

    static final class VideoFallback {
        final String manifest;
        final List<DownloadRequest.Rendition> renditions;

        VideoFallback(String manifest, List<DownloadRequest.Rendition> renditions) {
            this.manifest = manifest;
            this.renditions = renditions;
        }
    }

    /**
     * Walks the visual item (depth <= 2) to gather a DASH manifest and/or progressive video
     * renditions from its video-source model when the item has no full {@code Media} object.
     */
    static VideoFallback extractVideoFallback(Object item) {
        if (item == null) return null;
        String manifest = null;
        List<DownloadRequest.Rendition> renditions = new ArrayList<>();
        Set<String> seenUrls = new java.util.HashSet<>();
        Set<Object> visited = Collections.newSetFromMap(new IdentityHashMap<>());
        ArrayDeque<Object[]> queue = new ArrayDeque<>();
        queue.add(new Object[]{item, 0});

        while (!queue.isEmpty() && visited.size() < 80) {
            Object[] node = queue.poll();
            Object cur = node[0];
            int depth = (int) node[1];
            if (cur == null || !visited.add(cur)) continue;

            for (Class<?> c = cur.getClass(); c != null && c != Object.class; c = c.getSuperclass()) {
                for (Field f : SafeReflect.fields(c)) {
                    if (Modifier.isStatic(f.getModifiers()) || f.getType().isPrimitive()) continue;
                    Object val = readField(cur, f);
                    if (val == null) continue;
                    if (val instanceof String s) {
                        if (manifest == null && s.contains("<MPD") && s.length() <= DownloadRequest.MAX_MANIFEST_CHARS) {
                            manifest = s;
                        } else if (isVideoHttpUrl(s) && seenUrls.add(s)) {
                            renditions.add(new DownloadRequest.Rendition(s, 0, 0, 0, "", 0));
                        }
                    } else if (val instanceof Uri uri) {
                        String s = uri.toString();
                        if (isVideoHttpUrl(s) && seenUrls.add(s)) {
                            renditions.add(new DownloadRequest.Rendition(s, 0, 0, 0, "", 0));
                        }
                    } else if (val instanceof List<?> list && list.size() <= 64) {
                        for (Object elem : list) {
                            if (elem == null) continue;
                            DownloadRequest.Rendition r = readVideoVersion(elem);
                            if (r != null && seenUrls.add(r.url)) renditions.add(r);
                        }
                    } else if (depth < 2) {
                        String cn = val.getClass().getName();
                        if (cn.startsWith("X.") || cn.startsWith("com.instagram.")) {
                            queue.add(new Object[]{val, depth + 1});
                        }
                    }
                }
            }
        }
        return (manifest == null && renditions.isEmpty()) ? null : new VideoFallback(manifest, renditions);
    }

    static boolean isEncryptedMediaUrl(String url) {
        if (url == null) return false;
        String path = url.split("\\?", 2)[0].toLowerCase(Locale.ROOT);
        return path.endsWith(".enc") || url.toLowerCase(Locale.ROOT).contains("armadillo");
    }

    static boolean isVideoHttpUrl(String s) {
        if (s == null || (!s.startsWith("https://") && !s.startsWith("http://"))) return false;
        String lower = s.toLowerCase(Locale.ROOT);
        return lower.contains(".mp4") || lower.contains("video") || lower.contains("xpv_progressive");
    }

    private static DownloadRequest.Rendition readVideoVersion(Object elem) {
        try {
            Method getUrl = elem.getClass().getMethod("getUrl");
            Object u = getUrl.invoke(elem);
            if (!(u instanceof String url) || (!url.startsWith("https://") && !url.startsWith("http://"))) return null;
            int w = readIntGetter(elem, "getWidth");
            int h = readIntGetter(elem, "getHeight");
            return new DownloadRequest.Rendition(url, w, h, 0, "", 0);
        } catch (Throwable ignored) {
            return null;
        }
    }

    private static int readIntGetter(Object obj, String name) {
        try {
            Object v = obj.getClass().getMethod(name).invoke(obj);
            return v instanceof Number n && n.intValue() > 0 ? n.intValue() : 0;
        } catch (Throwable ignored) {
            return 0;
        }
    }

    /** Extracts a safe immutable copy of the displayed photo bitmap from the viewer's image view. */
    private static Bitmap extractDisplayedBitmap(Object controller) {
        Object holder = readField(controller, contentHolderField);
        if (holder == null) return null;
        for (Class<?> c = holder.getClass(); c != null && c != Object.class; c = c.getSuperclass()) {
            for (Field f : SafeReflect.fields(c)) {
                if (Modifier.isStatic(f.getModifiers())) continue;
                if (!PROGRESS_IMAGE_CLASS.equals(f.getType().getName())) continue;
                Object progressImg = readField(holder, f);
                if (progressImg == null) continue;
                try {
                    Object igImg = progressImg.getClass().getMethod("getIgImageView").invoke(progressImg);
                    if (!(igImg instanceof ImageView iv)) continue;
                    Drawable d = iv.getDrawable();
                    if (d instanceof BitmapDrawable bd && bd.getBitmap() != null && !bd.getBitmap().isRecycled()) {
                        Bitmap src = bd.getBitmap();
                        return src.copy(Bitmap.Config.ARGB_8888, false);
                    }
                    if (d != null && d.getIntrinsicWidth() > 0 && d.getIntrinsicHeight() > 0) {
                        Bitmap copy = Bitmap.createBitmap(d.getIntrinsicWidth(), d.getIntrinsicHeight(), Bitmap.Config.ARGB_8888);
                        Canvas canvas = new Canvas(copy);
                        d.setBounds(0, 0, canvas.getWidth(), canvas.getHeight());
                        d.draw(canvas);
                        return copy;
                    }
                } catch (Throwable t) {
                    once("bmp-err", "bitmap fallback failed: " + t);
                }
            }
        }
        return null;
    }

    private static void saveBitmapAsync(Context ctx, Bitmap bitmap, String owner, String mediaId) {
        Context app = ctx.getApplicationContext();
        String filename = FeedVideoDownloadHook.buildFilename(owner, "dm", mediaId, false);
        FeedVideoDownloadHook.executor.submit(() -> {
            File temp = null;
            try {
                temp = File.createTempFile("ie_viewonce_", ".jpg", app.getCacheDir());
                try (FileOutputStream out = new FileOutputStream(temp)) {
                    if (!bitmap.compress(Bitmap.CompressFormat.JPEG, 95, out)) {
                        throw new java.io.IOException("Could not encode View Once photo");
                    }
                }
                SelectedMediaDownloads.saveLocalFile(app, temp, filename, "image/jpeg", owner, true);
                temp = null; // owned by saveLocalFile now
            } catch (Throwable t) {
                ModuleLog.line(TAG + "bitmap save failed: " + t);
                SelectedMediaDownloads.unavailable(app, t);
            } finally {
                bitmap.recycle();
                if (temp != null) temp.delete();
            }
        });
    }

    // ---- Pure layout math (unit-tested on JVM) ------------------------------

    /**
     * Horizontal window position for the download button inside the header bar.
     *
     * <p>In LTR, sits {@code gapPx} to the left of {@code endBoundaryX}; in RTL, sits {@code gapPx}
     * to the right of {@code endBoundaryX}. Clamped to remain inside {@code [headerLeft, headerRight - buttonWidth]}.
     */
    static int computeButtonWindowX(boolean rtl, int headerLeft, int headerWidth,
                                    int endBoundaryX, int gapPx, int buttonWidth) {
        int raw = rtl ? endBoundaryX + gapPx : endBoundaryX - gapPx - buttonWidth;
        int minX = headerLeft;
        int maxX = Math.max(headerLeft, headerLeft + headerWidth - buttonWidth);
        return Math.max(minX, Math.min(maxX, raw));
    }

    // ---- Floating header button (above TouchInterceptorFrameLayout) ---------

    @SuppressLint("AppCompatCustomView")
    private static final class ActionButton extends ImageButton
            implements View.OnAttachStateChangeListener, View.OnLayoutChangeListener,
            ViewTreeObserver.OnPreDrawListener {

        final WeakReference<View> root;
        WeakReference<Object> controller;
        WeakReference<View> header = new WeakReference<>(null);
        WeakReference<View> anchor = new WeakReference<>(null);
        WeakReference<ViewTreeObserver> observer = new WeakReference<>(null);

        final int[] headerPos = new int[2];
        final int[] anchorPos = new int[2];
        final int[] hostPos = new int[2];
        final int[] buttonPos = new int[2];
        final int[] childPos = new int[2];

        int origStart, origTop, origEnd, origBottom, reservedEnd;
        int retries;
        boolean updating;

        ActionButton(View rootView, Object controller) {
            super(rootView.getContext());
            this.root = new WeakReference<>(rootView);
            this.controller = new WeakReference<>(controller);
            setTag(BUTTON_TAG);
            String label = I18n.t(getContext(), R.string.ig_dl_title);
            setContentDescription(label);
            if (Build.VERSION.SDK_INT >= 26) setTooltipText(label);
            setScaleType(ImageView.ScaleType.CENTER_INSIDE);
            int pad = dp(12);
            setPadding(pad, pad, pad, pad);
            applyIcon(Color.WHITE);
            TypedValue tv = new TypedValue();
            if (getContext().getTheme().resolveAttribute(android.R.attr.selectableItemBackgroundBorderless, tv, true)
                    && tv.resourceId != 0) {
                setBackgroundResource(tv.resourceId);
            } else {
                setBackgroundColor(Color.TRANSPARENT);
            }
            setElevation(dp(8));
            setOnClickListener(v -> onDownloadTap(v, this.controller.get()));
            rootView.addOnAttachStateChangeListener(this);
            rootView.addOnLayoutChangeListener(this);
        }

        private void applyIcon(int tint) {
            int iconRes = ResIds.drawable(getContext(), "instagram_download_pano_outline_24");
            if (iconRes == 0) iconRes = ResIds.drawable(getContext(), "instagram_download_outline_24");
            if (iconRes != 0) {
                setImageResource(iconRes);
                setImageTintList(ColorStateList.valueOf(tint));
                return;
            }
            Drawable fallback = ps.reso.instaeclipse.utils.dialog.DialogUtils.moduleIcon(R.drawable.ic_download, tint);
            if (fallback != null) setImageDrawable(fallback);
        }

        int dp(int v) {
            return Math.round(v * getResources().getDisplayMetrics().density);
        }

        String headerUsername() {
            View a = anchor.get();
            TextView tv = firstText(a, 0);
            if (tv == null || tv.getText() == null) return null;
            String s = tv.getText().toString().trim();
            return s.matches("[A-Za-z0-9._]{1,30}") ? s : null;
        }

        void refresh() {
            if (updating) return;
            updating = true;
            try {
                View rootView = root.get();
                Object ctrl = controller.get();
                if (!on() || rootView == null || ctrl == null || !rootView.isAttachedToWindow()) {
                    remove();
                    return;
                }
                View headerView = findHeader(rootView, ctrl);
                if (headerView == null) {
                    if (retries < 15) {
                        retries++;
                        rootView.postDelayed(this::refresh, 80);
                    }
                    return;
                }
                retries = 0;
                FrameLayout host = findHostFrame(headerView);
                if (host == null) return;

                View attrView = findByName(headerView, "visual_message_viewer_attribution");
                if (attrView == null || !attrView.isShown()) attrView = headerView;

                if (anchor.get() != attrView) {
                    releaseSpace();
                    anchor = new WeakReference<>(attrView);
                    origStart = attrView.getPaddingStart();
                    origTop = attrView.getPaddingTop();
                    origEnd = attrView.getPaddingEnd();
                    origBottom = attrView.getPaddingBottom();
                    reservedEnd = origEnd + dp(56);
                    attrView.setPaddingRelative(origStart, origTop, reservedEnd, origBottom);
                    attrView.addOnLayoutChangeListener(this);
                }

                headerView.getLocationInWindow(headerPos);
                host.getLocationInWindow(hostPos);
                attrView.getLocationInWindow(anchorPos);

                int size = dp(48);
                int topMargin = Math.max(0, (anchorPos[1] - hostPos[1] - host.getPaddingTop())
                        + (attrView.getHeight() - size) / 2);
                boolean rtl = host.getLayoutDirection() == View.LAYOUT_DIRECTION_RTL;
                int boundaryX = computeEndBoundaryX(headerView, attrView, rtl);
                int targetX = computeButtonWindowX(rtl, headerPos[0], headerView.getWidth(), boundaryX, dp(4), size);

                FrameLayout.LayoutParams lp = new FrameLayout.LayoutParams(size, size, Gravity.TOP | Gravity.START);
                lp.topMargin = topMargin;
                lp.leftMargin = Math.max(0, targetX - hostPos[0] - host.getPaddingLeft());

                if (getParent() != host) {
                    if (getParent() instanceof ViewGroup oldParent) oldParent.removeView(this);
                    host.addView(this, lp);
                    once("vo-added", "View Once download button added");
                } else if (getLayoutParams() instanceof FrameLayout.LayoutParams cur) {
                    if (cur.topMargin != lp.topMargin || cur.leftMargin != lp.leftMargin || cur.width != size) {
                        setLayoutParams(lp);
                    }
                }

                TextView sampleText = firstText(attrView, 0);
                int tint = sampleText != null ? sampleText.getCurrentTextColor() : Color.WHITE;
                setImageTintList(ColorStateList.valueOf(tint));

                header = new WeakReference<>(headerView);
                ViewTreeObserver vto = rootView.getViewTreeObserver();
                if (observer.get() != vto) {
                    stopFollowing();
                    if (vto.isAlive()) {
                        vto.addOnPreDrawListener(this);
                        observer = new WeakReference<>(vto);
                    }
                }
                bringToFront();
            } catch (Throwable t) {
                once("refresh-err", "refresh failed: " + t);
                remove();
            } finally {
                updating = false;
            }
        }

        /**
         * Finds the inner edge of any visible control sitting on the end side of {@code attrView}
         * inside {@code headerView} (such as a close or overflow icon), falling back to the header's
         * own end edge when nothing sits there.
         */
        private int computeEndBoundaryX(View headerView, View attrView, boolean rtl) {
            headerView.getLocationInWindow(headerPos);
            attrView.getLocationInWindow(anchorPos);
            int headerEnd = rtl
                    ? headerPos[0] + headerView.getPaddingEnd()
                    : headerPos[0] + headerView.getWidth() - headerView.getPaddingEnd();
            if (!(headerView instanceof ViewGroup group) || attrView == headerView) {
                return rtl ? headerPos[0] + origEnd : headerPos[0] + headerView.getWidth() - origEnd;
            }
            int boundary = headerEnd;
            int attrStart = anchorPos[0];
            int attrEnd = anchorPos[0] + attrView.getWidth();
            for (int i = 0; i < group.getChildCount(); i++) {
                View child = group.getChildAt(i);
                if (child == attrView || child == this || !child.isShown() || child.getWidth() <= 0) continue;
                if (isDescendant(attrView, child)) continue;
                child.getLocationInWindow(childPos);
                int cLeft = childPos[0];
                int cRight = cLeft + child.getWidth();
                if (!rtl && cLeft >= attrEnd - dp(4)) {
                    boundary = Math.min(boundary, cLeft);
                } else if (rtl && cRight <= attrStart + dp(4)) {
                    boundary = Math.max(boundary, cRight);
                }
            }
            return boundary;
        }

        private static boolean isDescendant(View target, View possibleAncestor) {
            for (ViewParent p = target.getParent(); p instanceof View v; p = v.getParent()) {
                if (v == possibleAncestor) return true;
            }
            return false;
        }

        private View findHeader(View rootView, Object ctrl) {
            View cur = rootView;
            for (int i = 0; i < 6 && cur != null; i++) {
                for (String name : new String[]{"viewer_info_header", "direct_visual_timeline_viewer_info_header"}) {
                    View found = findByName(cur, name);
                    if (found != null && found.isShown() && found.getHeight() > 0) return found;
                }
                ViewParent p = cur.getParent();
                cur = p instanceof View v ? v : null;
            }
            Object info = readField(ctrl, viewerInfoField);
            if (info instanceof View v && v.isShown() && v.getHeight() > 0) return v;
            return null;
        }

        /**
         * Picks the nearest {@link FrameLayout} above {@code TouchInterceptorFrameLayout} so clicks
         * land on our button without being intercepted by the viewer's gesture controller.
         */
        private static FrameLayout findHostFrame(View view) {
            FrameLayout host = null;
            boolean passedInterceptor = false;
            int depth = 0;
            for (ViewParent p = view.getParent(); depth < 16 && p instanceof View; p = p.getParent(), depth++) {
                if (TOUCH_INTERCEPTOR_CLASS.equals(p.getClass().getName())) {
                    passedInterceptor = true;
                    host = null;
                } else if (p instanceof FrameLayout fl && host == null) {
                    host = fl;
                    if (passedInterceptor) return host;
                }
            }
            return host;
        }

        private View findByName(View scope, String idName) {
            int id = ResIds.id(getContext(), idName);
            return id == 0 ? null : scope.findViewById(id);
        }

        private static TextView firstText(View view, int depth) {
            if (view instanceof TextView tv) return tv;
            if (depth >= 4 || !(view instanceof ViewGroup g)) return null;
            for (int i = 0; i < Math.min(g.getChildCount(), 12); i++) {
                TextView found = firstText(g.getChildAt(i), depth + 1);
                if (found != null) return found;
            }
            return null;
        }

        @Override
        public boolean onPreDraw() {
            View rootView = root.get();
            View headerView = header.get();
            View anchorView = anchor.get();
            if (!on() || rootView == null || controller.get() == null || !rootView.isAttachedToWindow()
                    || headerView == null || anchorView == null || !headerView.isAttachedToWindow()) {
                remove();
                return true;
            }
            // Mirror header visibility & fade alpha (e.g. when holding to pause hides chrome).
            float alpha = effectiveAlpha(headerView);
            boolean visible = headerView.isShown() && alpha > 0.05f;
            setVisibility(visible ? View.VISIBLE : View.INVISIBLE);
            setAlpha(alpha);
            if (visible && getWidth() > 0 && getHeight() > 0 && getParent() != null) {
                headerView.getLocationInWindow(headerPos);
                anchorView.getLocationInWindow(anchorPos);
                getLocationInWindow(buttonPos);
                boolean rtl = headerView.getLayoutDirection() == View.LAYOUT_DIRECTION_RTL;
                int boundaryX = computeEndBoundaryX(headerView, anchorView, rtl);
                int targetX = computeButtonWindowX(rtl, headerPos[0], headerView.getWidth(), boundaryX, dp(4), getWidth());
                int targetY = anchorPos[1] + (anchorView.getHeight() - getHeight()) / 2;
                int dx = targetX - buttonPos[0];
                int dy = targetY - buttonPos[1];
                if (dx != 0) setTranslationX(getTranslationX() + dx);
                if (dy != 0) setTranslationY(getTranslationY() + dy);
            }
            return true;
        }

        private float effectiveAlpha(View v) {
            float a = v.getAlpha();
            View stop = getParent() instanceof View pv ? pv : null;
            for (ViewParent p = v.getParent(); p instanceof View pv && pv != stop; p = pv.getParent()) {
                a *= pv.getAlpha();
            }
            return a;
        }

        private void stopFollowing() {
            ViewTreeObserver vto = observer.get();
            observer.clear();
            if (vto != null && vto.isAlive()) vto.removeOnPreDrawListener(this);
        }

        private void releaseSpace() {
            View a = anchor.get();
            anchor.clear();
            if (a != null) {
                a.removeOnLayoutChangeListener(this);
                if (a.getPaddingStart() == origStart && a.getPaddingTop() == origTop
                        && a.getPaddingEnd() == reservedEnd && a.getPaddingBottom() == origBottom) {
                    a.setPaddingRelative(origStart, origTop, origEnd, origBottom);
                }
            }
        }

        void remove() {
            stopFollowing();
            header.clear();
            releaseSpace();
            if (getParent() instanceof ViewGroup parent) parent.removeView(this);
        }

        @Override
        public void onViewAttachedToWindow(View v) {
            v.post(this::refresh);
        }

        @Override
        public void onViewDetachedFromWindow(View v) {
            remove();
        }

        @Override
        public void onLayoutChange(View v, int l, int t, int r, int b, int ol, int ot, int or, int ob) {
            refresh();
        }
    }
}
