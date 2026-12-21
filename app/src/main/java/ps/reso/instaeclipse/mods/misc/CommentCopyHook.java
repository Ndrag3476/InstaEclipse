package ps.reso.instaeclipse.mods.misc;
import ps.reso.instaeclipse.utils.core.DexKitQueryCache;

import ps.reso.instaeclipse.utils.core.IgModels;

import android.app.Activity;
import android.content.ClipData;
import android.content.ClipboardManager;
import android.content.Context;
import android.os.Handler;
import android.os.Looper;
import android.widget.Toast;

import org.luckypray.dexkit.DexKitBridge;
import org.luckypray.dexkit.query.FindClass;
import org.luckypray.dexkit.query.FindMethod;
import org.luckypray.dexkit.query.matchers.ClassMatcher;
import org.luckypray.dexkit.query.matchers.MethodMatcher;
import org.luckypray.dexkit.result.ClassData;
import org.luckypray.dexkit.result.MethodData;

import java.lang.reflect.Field;
import java.util.ArrayList;
import java.util.List;

import ps.reso.instaeclipse.compat.XC_MethodHook;
import ps.reso.instaeclipse.compat.XposedBridge;
import ps.reso.instaeclipse.compat.XposedHelpers;
import ps.reso.instaeclipse.R;
import ps.reso.instaeclipse.utils.dialog.IeDialog;
import ps.reso.instaeclipse.utils.dialog.TextSelectDialog;
import ps.reso.instaeclipse.utils.feature.FeatureCatalog;
import ps.reso.instaeclipse.utils.core.DexKitCache;
import ps.reso.instaeclipse.utils.feature.FeatureFlags;
import ps.reso.instaeclipse.utils.feature.FeatureStatusTracker;
import ps.reso.instaeclipse.utils.i18n.I18n;
import ps.reso.instaeclipse.utils.log.ModuleLog;

public class CommentCopyHook {

    private static final Handler MAIN = new Handler(Looper.getMainLooper());
    private static volatile Activity currentActivity = null;

    private static final String CACHE_KEY = "CommentCopy_ShowMenu";
    /** Catalog keys served by this hook besides Copy comment. */
    static final String SELECT_TEXT = "select_text";
    static final String GIF_NAME = "comment_gif_name";
    private static final String CACHE_RESOLVER_KEY = "CommentCopy_Resolver";

    // ── Install ───────────────────────────────────────────────────────────────
    //
    // Instagram rewrote comments on top of a modern MVVM/reducer architecture in newer builds;
    // the classic GestureDetector.onLongPress handlers this hook originally targeted (found via
    // the "fb_comment_long_press" string) become dead code once a build migrates - their
    // GestureDetector gets constructed but never actually receives touch events (confirmed by
    // live tracing on a build that had already migrated).
    // So the new mechanism is tried FIRST, and the old one kept as a fallback for any
    // Instagram version that hasn't migrated yet - never assume the newer architecture is
    // universal, always have a path back to what worked before.
    //
    // New mechanism: the trigger is Dcq.FmJ(String commentId, String mediaId, float, boolean)
    // - the concrete implementation of the shared LX/mxm interface. Dcq itself is obfuscated
    // and renames every build, but it's found without DexKit at all: it's the field on the
    // stable, non-obfuscated effect-handler class whose type has a method matching that exact
    // (String,String,float,boolean)V shape.
    // To get the actual comment MODEL (not just its id), the same repository lookup chain
    // Dcq.FmJ itself uses is replicated:
    //   1) Dcq's MediaCommentListRepository-typed field (stable class name, found by reflection)
    //   2) a field on that repository whose type exposes a public no-arg getValue() (a
    //      Kotlin State/Lazy-style holder - the method name itself is preserved since it's a
    //      real SDK interface, so this survives Dcq's own field/class renaming)
    //   3) the static resolver method (LX/DjK;->A01 in this build) that turns
    //      (thatValue, commentId, mediaId) into the comment model (LX/EGL;) - found via
    //      DexKit's addCaller from the already-resolved Dcq.FmJ, so renames of DjK/EGL don't
    //      break discovery either.
    // Which String field of the resolved model holds the text: see CommentText.
    private static final String EFFECT_HANDLER_CLASS =
            "com.instagram.comments.mvvm.view.fragment.CommentViewUiEffectHandler$handleCommentUiEffects$1";
    private static final String REPO_CLASS =
            "com.instagram.comments.mvvm.data.MediaCommentListRepository";

    private static java.lang.reflect.Field repoField;   // Dcq -> MediaCommentListRepository
    private static java.lang.reflect.Method resolverMethod; // static (Object,String,String) -> EGL

    public void install(DexKitBridge bridge, ClassLoader classLoader) {
        ps.reso.instaeclipse.mods.media.CommentMedia.trackCommentSheet(bridge, classLoader);
        // Track current Activity for showing dialogs
        try {
            XposedHelpers.findAndHookMethod(Activity.class, "onResume", new XC_MethodHook() {
                @Override protected void afterHookedMethod(MethodHookParam p) { ps.reso.instaeclipse.utils.core.JitGuard.tick(p.method);
                    currentActivity = (Activity) p.thisObject;
                }
            });
            XposedHelpers.findAndHookMethod(Activity.class, "onDestroy", new XC_MethodHook() {
                @Override protected void afterHookedMethod(MethodHookParam p) { ps.reso.instaeclipse.utils.core.JitGuard.tick(p.method);
                    if (currentActivity == p.thisObject) currentActivity = null;
                }
            });
        } catch (Throwable t) {
            ModuleLog.line("(InstaEclipse | CopyComment): ⚠️ Activity tracker – " + t);
        }

        // IG 459+: put our rows inside Instagram's own long-press menu. Independent of the
        // GFE hook below, which stays as the fallback (and the only path on older versions).
        try {
            installNativeMenu(bridge, classLoader);
        } catch (Throwable t) {
            ModuleLog.line("(InstaEclipse | CopyComment): ⚠️ native menu – " + t);
        }

        // Cache path - try the new mechanism's cache, then the old mechanism's
        if (DexKitCache.isCacheValid()) {
            java.lang.reflect.Method cachedFmj = DexKitCache.loadMethod(CACHE_KEY, classLoader);
            java.lang.reflect.Method cachedResolver = DexKitCache.loadMethod(CACHE_RESOLVER_KEY, classLoader);
            if (cachedFmj != null && cachedResolver != null
                    && resolveRepoField(cachedFmj.getDeclaringClass())) {
                resolverMethod = cachedResolver;
                resolverMethod.setAccessible(true);
                XposedBridge.hookMethod(cachedFmj, SHOW_MENU_HOOK);
                ModuleLog.line("(InstaEclipse | CopyComment): ✅ Hooked (cached, new) "
                        + cachedFmj.getDeclaringClass().getName() + "." + cachedFmj.getName());
                FeatureStatusTracker.setHooked("CopyComment");
                return;
            }

            List<java.lang.reflect.Method> cachedLongPress =
                    DexKitCache.loadMethods(CACHE_KEY_OLD, classLoader);
            if (cachedLongPress != null && !cachedLongPress.isEmpty()) {
                for (java.lang.reflect.Method m : cachedLongPress) {
                    XposedBridge.hookMethod(m, LONG_PRESS_HOOK);
                }
                ModuleLog.line("(InstaEclipse | CopyComment): ✅ Hooked (cached, legacy) – "
                        + cachedLongPress.size() + " method(s)");
                FeatureStatusTracker.setHooked("CopyComment");
                return;
            }
        }

        try {
            if (findAndHookNew(bridge, classLoader)) return;
        } catch (Throwable t) {
            ModuleLog.line("(InstaEclipse | CopyComment): ⚠️ new-architecture path failed, "
                    + "falling back to legacy – " + t);
        }

        try {
            findAndHookOld(bridge, classLoader);
        } catch (Throwable t) {
            ModuleLog.line("(InstaEclipse | CopyComment): ❌ install – " + t.getMessage());
        }
    }

    private boolean findAndHookNew(DexKitBridge bridge, ClassLoader classLoader) {
        try {
            Class<?> effectHandlerClass = classLoader.loadClass(EFFECT_HANDLER_CLASS);

            java.lang.reflect.Method fmj = null;
            for (java.lang.reflect.Field f : effectHandlerClass.getDeclaredFields()) {
                Class<?> t = f.getType();
                for (java.lang.reflect.Method cand : t.getDeclaredMethods()) {
                    Class<?>[] p = cand.getParameterTypes();
                    if (cand.getReturnType() == void.class && p.length == 4
                            && p[0] == String.class && p[1] == String.class
                            && p[2] == float.class && p[3] == boolean.class) {
                        fmj = cand;
                        break;
                    }
                }
                if (fmj != null) break;
            }

            if (fmj == null) {
                ModuleLog.line("(InstaEclipse | CopyComment): ❌ Dcq.FmJ-equivalent not found "
                        + "(older Instagram version? falling back to legacy)");
                return false;
            }
            fmj.setAccessible(true);

            if (!resolveRepoField(fmj.getDeclaringClass())) {
                ModuleLog.line("(InstaEclipse | CopyComment): ❌ repository field not found on "
                        + fmj.getDeclaringClass().getName());
                return false;
            }

            List<MethodData> callees = DexKitQueryCache.findMethod(bridge, FindMethod.create()
                    .matcher(MethodMatcher.create()
                            .paramCount(3)
                            .addCaller(MethodMatcher.create(fmj))));

            for (MethodData md : callees) {
                try {
                    java.lang.reflect.Method cm = md.getMethodInstance(classLoader);
                    if (!java.lang.reflect.Modifier.isStatic(cm.getModifiers())) continue;
                    Class<?>[] p = cm.getParameterTypes();
                    if (p[1] != String.class || p[2] != String.class) continue;
                    if (cm.getReturnType() == void.class || cm.getReturnType().isPrimitive()) continue;
                    resolverMethod = cm;
                    resolverMethod.setAccessible(true);
                    break;
                } catch (Throwable ignored) {}
            }

            if (resolverMethod == null) {
                ModuleLog.line("(InstaEclipse | CopyComment): ❌ resolver method not found among FmJ's callees");
                return false;
            }

            XposedBridge.hookMethod(fmj, SHOW_MENU_HOOK);
            DexKitCache.saveMethod(CACHE_KEY, fmj);
            DexKitCache.saveMethod(CACHE_RESOLVER_KEY, resolverMethod);
            FeatureStatusTracker.setHooked("CopyComment");
            ModuleLog.line("(InstaEclipse | CopyComment): ✅ Hooked " + fmj.getDeclaringClass().getName()
                    + "." + fmj.getName() + " (resolver=" + resolverMethod.getDeclaringClass().getName()
                    + "." + resolverMethod.getName() + ")");
            return true;
        } catch (Throwable t) {
            ModuleLog.line("(InstaEclipse | CopyComment): ❌ findAndHookNew – " + t);
            return false;
        }
    }

    // ── Legacy fallback (pre-MVVM Instagram versions) ───────────────────────────

    private static final String CACHE_KEY_OLD = "CommentCopy_LongPress";

    private void findAndHookOld(DexKitBridge bridge, ClassLoader classLoader) {
        List<MethodData> found = DexKitQueryCache.findMethod(bridge, FindMethod.create()
                .matcher(MethodMatcher.create()
                        .name("onLongPress")
                        .usingStrings("fb_comment_long_press")
                )
        );

        if (found.isEmpty()) {
            found = DexKitQueryCache.findMethod(bridge, FindMethod.create()
                    .matcher(MethodMatcher.create()
                            .name("onLongPress")
                            .usingStrings("comment_row_component")
                    )
            );
        }

        if (found.isEmpty()) {
            List<ClassData> classes = DexKitQueryCache.findClass(bridge, FindClass.create()
                    .matcher(ClassMatcher.create()
                            .usingStrings("fb_comment_long_press")
                    )
            );
            for (ClassData cd : classes) {
                found.addAll(DexKitQueryCache.findMethod(bridge, FindMethod.create()
                        .matcher(MethodMatcher.create()
                                .declaredClass(cd.getName())
                                .name("onLongPress")
                        )
                ));
            }
        }

        if (found.isEmpty()) {
            ModuleLog.line("(InstaEclipse | CopyComment): ❌ legacy onLongPress not found via DexKit either");
            return;
        }

        List<java.lang.reflect.Method> hooked = new ArrayList<>();
        for (MethodData md : found) {
            try {
                java.lang.reflect.Method m = md.getMethodInstance(classLoader);
                XposedBridge.hookMethod(m, LONG_PRESS_HOOK);
                hooked.add(m);
                ModuleLog.line("(InstaEclipse | CopyComment): ✅ Hooked (legacy) "
                        + md.getClassName() + ".onLongPress");
            } catch (Throwable t) {
                ModuleLog.line("(InstaEclipse | CopyComment): ❌ legacy hook – " + t.getMessage());
            }
        }

        if (!hooked.isEmpty()) {
            DexKitCache.saveMethods(CACHE_KEY_OLD, hooked);
            FeatureStatusTracker.setHooked("CopyComment");
        }
    }

    private static final XC_MethodHook LONG_PRESS_HOOK = new XC_MethodHook() {
        @Override
        protected void beforeHookedMethod(MethodHookParam param) { ps.reso.instaeclipse.utils.core.JitGuard.tick(param.method);
            if (!FeatureFlags.enableCopyComment && !FeatureCatalog.on(SELECT_TEXT)) return;
            try {
                String text = extractCommentTextLegacy(param.thisObject);
                if (text == null || text.trim().isEmpty()) return;

                Context ctx = currentActivity;
                if (ctx == null) return;

                showCopyPopup(ctx, text.trim());
            } catch (Throwable t) {
                ModuleLog.line("(InstaEclipse | CopyComment): ❌ legacy hook body – " + t);
            }
        }
    };

    private static final String CACHE_ITEM_CLASS = "CommentCopy_ItemClass";
    private static final String CACHE_TEXT_FIELD = "CommentCopy_TextField";

    private static String extractCommentTextLegacy(Object gestureListener) {
        if (DexKitCache.isCacheValid()) {
            String itemClass = DexKitCache.loadString(CACHE_ITEM_CLASS);
            String textField = DexKitCache.loadString(CACHE_TEXT_FIELD);
            if (itemClass != null && textField != null) {
                try {
                    Object item = findItemByClass(gestureListener, itemClass);
                    if (item == null) return null;
                    Field tf = item.getClass().getDeclaredField(textField);
                    tf.setAccessible(true);
                    String val = (String) tf.get(item);
                    return (val != null && !val.isEmpty()) ? val : null;
                } catch (Throwable ignored) {
                }
            }
        }

        return discoverAndCacheLegacy(gestureListener);
    }

    private static Object findItemByClass(Object gestureListener, String targetClassName) {
        try {
            for (Field f1 : gestureListener.getClass().getDeclaredFields()) {
                if (!isObfuscatedObject(f1)) continue;
                f1.setAccessible(true);
                Object holder = f1.get(gestureListener);
                if (holder == null) continue;
                for (Field f2 : holder.getClass().getDeclaredFields()) {
                    if (!isObfuscatedObject(f2)) continue;
                    f2.setAccessible(true);
                    Object item = f2.get(holder);
                    if (item != null && item.getClass().getName().equals(targetClassName))
                        return item;
                }
            }
        } catch (Throwable ignored) {}
        return null;
    }

    private static String discoverAndCacheLegacy(Object gestureListener) {
        try {
            ClassLoader cl = gestureListener.getClass().getClassLoader();
            Class<?> userClass = Class.forName(IgModels.userClassName(), false, cl);

            for (Field f1 : gestureListener.getClass().getDeclaredFields()) {
                if (!isObfuscatedObject(f1)) continue;
                f1.setAccessible(true);
                Object holder = f1.get(gestureListener);
                if (holder == null) continue;

                for (Field f2 : holder.getClass().getDeclaredFields()) {
                    if (!isObfuscatedObject(f2)) continue;
                    f2.setAccessible(true);
                    Object item = f2.get(holder);
                    if (item == null) continue;
                    if (!hasFieldOfType(item.getClass(), userClass)) continue;

                    String[] found = findTextFieldLegacy(item);
                    if (found != null) {
                        DexKitCache.saveString(CACHE_ITEM_CLASS, item.getClass().getName());
                        DexKitCache.saveString(CACHE_TEXT_FIELD, found[0]);
                        ModuleLog.line("(InstaEclipse | CopyComment): cached (legacy) "
                                + item.getClass().getName() + "." + found[0]);
                        return found[1];
                    }
                    return null;
                }
            }
        } catch (Throwable t) {
            ModuleLog.line("(InstaEclipse | CopyComment): ❌ legacy discover – " + t);
        }
        return null;
    }

    private static String[] findTextFieldLegacy(Object item) {
        String bestName = null;
        String bestVal  = null;
        for (Field f : item.getClass().getDeclaredFields()) {
            if (f.getType() != String.class) continue;
            try {
                f.setAccessible(true);
                String val = (String) f.get(item);
                if (val == null || val.isEmpty()) continue;
                if (val.matches("\\d+")) continue;
                if (val.matches("\\d+_\\d+")) continue;
                if (val.startsWith("http")) continue;
                if (bestVal == null || val.length() > bestVal.length()) {
                    bestName = f.getName();
                    bestVal  = val;
                }
            } catch (Throwable ignored) {}
        }
        return (bestName != null) ? new String[]{bestName, bestVal} : null;
    }

    private static boolean isObfuscatedObject(Field f) {
        Class<?> t = f.getType();
        if (t.isPrimitive() || t == String.class) return false;
        String n = t.getName();
        return !n.startsWith("android.") && !n.startsWith("java.")
                && !n.startsWith("kotlin.") && !n.startsWith("androidx.");
    }

    private static boolean hasFieldOfType(Class<?> clazz, Class<?> target) {
        for (Field f : clazz.getDeclaredFields()) {
            if (target.isAssignableFrom(f.getType())) return true;
        }
        return false;
    }

    private static boolean resolveRepoField(Class<?> dcqClass) {
        try {
            Class<?> repoClass = dcqClass.getClassLoader().loadClass(REPO_CLASS);
            for (java.lang.reflect.Field f : dcqClass.getDeclaredFields()) {
                if (f.getType() == repoClass) {
                    f.setAccessible(true);
                    repoField = f;
                    return true;
                }
            }
        } catch (Throwable ignored) {}
        return false;
    }

    // Finds a field on `repo` whose type has a public no-arg "getValue" method (a Kotlin
    // State/Lazy-style holder) that yields an instance of targetType - the repository has
    // several such holders (loading state, ui state, etc.), so the resolver's own expected
    // parameter type disambiguates which one is the actual comment cache.
    private static Object resolveHeldValue(Object repo, Class<?> targetType) {
        for (java.lang.reflect.Field f : repo.getClass().getDeclaredFields()) {
            try {
                java.lang.reflect.Method getValue = f.getType().getMethod("getValue");
                f.setAccessible(true);
                Object holder = f.get(repo);
                if (holder == null) continue;
                Object value = getValue.invoke(holder);
                if (targetType.isInstance(value)) return value;
            } catch (NoSuchMethodException ignored) {
            } catch (Throwable ignored) {}
        }
        return null;
    }

    private static final XC_MethodHook SHOW_MENU_HOOK = new XC_MethodHook() {
        @Override
        protected void beforeHookedMethod(MethodHookParam param) { ps.reso.instaeclipse.utils.core.JitGuard.tick(param.method);
            boolean copy = FeatureFlags.enableCopyComment;
            boolean select = FeatureCatalog.on(SELECT_TEXT);
            boolean gifName = FeatureCatalog.on(GIF_NAME);
            if (!copy && !select && !gifName) return;
            try {
                Activity ctx = currentActivity;
                if (ctx == null) return;
                if (!nativeMenu) ModuleLog.line("(InstaEclipse | CopyComment): long-press (" + param.method.getName() + ")");

                String commentId = (String) param.args[0];
                String mediaId = (String) param.args[1];
                gfeCommentId = commentId; // for file names of downloads from IG's own menu

                Object repo = repoField.get(param.thisObject);
                if (repo == null) return;
                Object heldValue = resolveHeldValue(repo, resolverMethod.getParameterTypes()[0]);
                if (heldValue == null) return;

                Object comment = resolverMethod.invoke(null, heldValue, commentId, mediaId);
                if (comment == null) return;

                // #242: image / GIF comments get a Download button (GIF-only comments have no text)
                java.util.List<String> media = ps.reso.instaeclipse.mods.media.CommentMedia.urls(ctx, comment);
                String text = commentText(comment, !media.isEmpty());
                // Show comment GIF names: the GIF / sticker title, shown as its own row that copies it
                String gif = gifName ? ps.reso.instaeclipse.mods.media.CommentMedia.gifTitle(comment) : null;
                if (gifName) ModuleLog.line("(InstaEclipse | CommentGifName): long-press media=" + media.size()
                        + " title=" + (gif == null ? "none" : "\"" + gif + "\""));
                if (gif != null && gif.equals(text == null ? null : text.trim())) text = null; // the title, not what they wrote
                if (!copy) media = java.util.Collections.emptyList(); // download rows belong to Copy comment
                if (!copy && !select) text = null;
                if ((text == null || text.trim().isEmpty()) && media.isEmpty() && gif == null) return;

                String[] names = media.isEmpty() ? new String[2] // {commenter, post author} for the file name
                        : ps.reso.instaeclipse.mods.media.CommentMedia.names(comment, mediaId, heldValue, repo, param.thisObject);
                final String fText = text == null ? "" : text.trim();
                final java.util.List<String> fMedia = media;
                if (!nativeMenu) {
                    showCopyPopup(ctx, fText, fMedia, commentId, names, gif);
                    return;
                }
                // Our rows normally land in Instagram's own menu (installNativeMenu). Only when
                // that menu didn't get them shortly after this long-press, show our own dialog.
                final long pressedAt = android.os.SystemClock.uptimeMillis();
                ModuleLog.line("(InstaEclipse | CopyComment): long-press, waiting for Instagram's menu");
                MAIN.postDelayed(() -> {
                    if (nativeShownAt >= pressedAt) return;
                    ModuleLog.line("(InstaEclipse | CopyComment): Instagram's menu had no rows of ours, showing dialog");
                    showCopyPopup(ctx, fText, fMedia, commentId, names, gif);
                }, 700);
            } catch (Throwable t) {
                ModuleLog.line("(InstaEclipse | CopyComment): ❌ hook body – " + t);
            }
        }
    };

    // ── IG 459+: rows inside Instagram's own long-press menu ────────────────────
    //
    // On 459 a comment long-press (CommentListViewModel.GFE) emits a UI effect that the
    // stable-named CommentViewUiEffectHandler$handleCommentUiEffects$1 hands to a popup builder
    // (X.0CZL.A05(Fragment, comment, ?, List actions, float y) on 459). The builder turns the
    // action list into IgdsContextMenu rows with a static mapper (X.0lNo.A01(Context, List)
    // -> List on 459) and shows them in a PopupWindow next to the comment. We hook:
    //   1) the builder (found by reflection: the handler field whose type has a
    //      void (Fragment, ?, ?, List, float) method), to remember which comment it is for;
    //   2) the mapper (DexKit: static (Context, List) -> List called by the builder), and
    //      append our rows to its result, built with the same row class IG uses.
    // The same idea as MyInsta's comment menu patch (rows appended to IG's own list).

    private static final String CACHE_MENU_MAPPER = "CommentCopy_MenuMapper";
    private static volatile boolean nativeMenu = false;
    private static volatile long nativeShownAt = 0;
    private static volatile String gfeCommentId;
    private static volatile java.lang.ref.WeakReference<Object> menuComment = new java.lang.ref.WeakReference<>(null);
    private static volatile java.lang.ref.WeakReference<Object> menuFragment = new java.lang.ref.WeakReference<>(null);

    private static void installNativeMenu(DexKitBridge bridge, ClassLoader cl) throws Throwable {
        Class<?> handler;
        try {
            handler = cl.loadClass(EFFECT_HANDLER_CLASS);
        } catch (ClassNotFoundException e) {
            ModuleLog.line("(InstaEclipse | CopyComment): native menu not available (no effect handler)");
            return;
        }
        Class<?> fragmentClass = cl.loadClass("androidx.fragment.app.Fragment");
        java.lang.reflect.Method builder = null;
        for (Field f : handler.getDeclaredFields()) {
            Class<?> t = f.getType();
            if (t.isPrimitive() || t.isInterface() || t.getName().startsWith("java.")) continue;
            for (java.lang.reflect.Method m : t.getDeclaredMethods()) {
                Class<?>[] p = m.getParameterTypes();
                if (m.getReturnType() == void.class && p.length == 5
                        && fragmentClass.isAssignableFrom(p[0]) && p[3] == List.class && p[4] == float.class
                        && !java.lang.reflect.Modifier.isStatic(m.getModifiers())) {
                    builder = m;
                    break;
                }
            }
            if (builder != null) break;
        }
        if (builder == null) {
            ModuleLog.line("(InstaEclipse | CopyComment): native menu not available (no popup builder)");
            return;
        }

        java.lang.reflect.Method mapper = DexKitCache.isCacheValid() ? DexKitCache.loadMethod(CACHE_MENU_MAPPER, cl) : null;
        if (mapper == null) {
            if (bridge == null) return;
            for (MethodData md : DexKitQueryCache.findMethod(bridge, FindMethod.create()
                    .matcher(MethodMatcher.create()
                            .paramTypes(Context.class, List.class)
                            .returnType(List.class)
                            .addCaller(MethodMatcher.create(builder))))) {
                try {
                    java.lang.reflect.Method m = md.getMethodInstance(cl);
                    if (!java.lang.reflect.Modifier.isStatic(m.getModifiers())) continue;
                    mapper = m;
                    break;
                } catch (Throwable ignored) {}
            }
            if (mapper == null) {
                ModuleLog.line("(InstaEclipse | CopyComment): native menu not available (no row mapper in "
                        + builder.getDeclaringClass().getName() + "." + builder.getName() + ")");
                return;
            }
            DexKitCache.saveMethod(CACHE_MENU_MAPPER, mapper);
        }

        XposedBridge.hookMethod(builder, new XC_MethodHook() {
            @Override protected void beforeHookedMethod(MethodHookParam p) { ps.reso.instaeclipse.utils.core.JitGuard.tick(p.method);
                menuFragment = new java.lang.ref.WeakReference<>(p.args[0]);
                menuComment = new java.lang.ref.WeakReference<>(p.args[1]);
            }
        });
        XposedBridge.hookMethod(mapper, new XC_MethodHook() {
            @Override protected void afterHookedMethod(MethodHookParam p) { ps.reso.instaeclipse.utils.core.JitGuard.tick(p.method);
                try {
                    if (!(p.getResult() instanceof List<?> rows) || rows.isEmpty()) return;
                    List<?> extra = nativeRows((Context) p.args[0], rows.get(0).getClass());
                    if (extra.isEmpty()) return;
                    List<Object> out = new ArrayList<>(rows);
                    out.addAll(extra);
                    p.setResult(out);
                    nativeShownAt = android.os.SystemClock.uptimeMillis();
                    ModuleLog.line("(InstaEclipse | CopyComment): added " + extra.size() + " row(s) to Instagram's comment menu");
                } catch (Throwable t) {
                    ModuleLog.line("(InstaEclipse | CopyComment): ❌ native rows – " + t);
                }
            }
        });
        nativeMenu = true;
        FeatureStatusTracker.setHooked("CopyComment");
        ModuleLog.line("(InstaEclipse | CopyComment): ✅ Hooked Instagram's comment menu "
                + builder.getDeclaringClass().getName() + "." + builder.getName() + " / "
                + mapper.getDeclaringClass().getName() + "." + mapper.getName());
    }

    /** Our rows for the comment whose menu is being built, as IG row objects; empty when none apply. */
    private static List<Object> nativeRows(Context hostCtx, Class<?> rowClass) {
        List<Object> out = new ArrayList<>();
        boolean copy = FeatureFlags.enableCopyComment;
        boolean select = copy || FeatureCatalog.on(SELECT_TEXT);
        boolean gifName = FeatureCatalog.on(GIF_NAME);
        if (!copy && !select && !gifName) return out;
        Object comment = menuComment.get();
        if (comment == null) return out;
        Object fragment = menuFragment.get();
        final Context ctx = currentActivity != null ? currentActivity : hostCtx;
        if (ctx == null) return out;

        List<String> media = ps.reso.instaeclipse.mods.media.CommentMedia.urls(ctx, comment);
        String text = commentText(comment, !media.isEmpty());
        final String gif = gifName ? ps.reso.instaeclipse.mods.media.CommentMedia.gifTitle(comment) : null;
        if (gif != null && gif.equals(text == null ? null : text.trim())) text = null; // the title, not what they wrote
        final String body = text == null ? "" : text.trim();
        if (gifName) ModuleLog.line("(InstaEclipse | CommentGifName): menu media=" + media.size()
                + " title=" + (gif == null ? "none" : "\"" + gif + "\""));

        if (copy && !media.isEmpty()) {
            String[] names = ps.reso.instaeclipse.mods.media.CommentMedia.names(comment, null, fragment, comment);
            final String commentId = gfeCommentId;
            add(out, rowClass, I18n.t(ctx, R.string.ig_dl_title), () ->
                    ps.reso.instaeclipse.mods.media.CommentMedia.download(ctx, media, commentId, names[0], names[1]));
            add(out, rowClass, I18n.t(ctx, R.string.ig_comment_copy_media_link), () -> copyToClipboard(ctx, media.get(0)));
        }
        if (copy && !body.isEmpty())
            add(out, rowClass, I18n.t(ctx, R.string.ig_comment_copy_title), () -> copyToClipboard(ctx, body));
        if (select && !body.isEmpty())
            add(out, rowClass, I18n.t(ctx, R.string.feed_select_text), () -> TextSelectDialog.show(ctx, body));
        if (copy && !body.isEmpty())
            add(out, rowClass, I18n.t(ctx, R.string.ig_translate_text), () ->
                    ps.reso.instaeclipse.utils.core.TextTranslator.translate(ctx, body));
        if (gif != null)
            add(out, rowClass, I18n.t(ctx, R.string.feed_comment_gif_name_row, gif), () -> copyToClipboard(ctx, gif));
        return out;
    }

    /**
     * Builds one IG menu row (X.0gLQ on 459: Drawable, Drawable, click, Integer, String label,
     * String, booleans) by parameter type: the first String is the label, the one parameter
     * that is an interface gets a proxy that runs our action, everything else null/false.
     * IG builds rows without icons the same way (its own accessibility "close" row).
     */
    private static void add(List<Object> out, Class<?> rowClass, String label, Runnable action) {
        java.lang.reflect.Constructor<?> best = null;
        for (java.lang.reflect.Constructor<?> c : rowClass.getDeclaredConstructors())
            if (best == null || c.getParameterCount() > best.getParameterCount()) best = c;
        if (best == null) throw new IllegalStateException("no row constructor on " + rowClass.getName());
        Class<?>[] types = best.getParameterTypes();
        Object[] args = new Object[types.length];
        boolean labelSet = false, clickSet = false;
        for (int i = 0; i < types.length; i++) {
            Class<?> t = types[i];
            if (t == boolean.class) args[i] = false;
            else if (t == int.class) args[i] = 0;
            else if (t == long.class) args[i] = 0L;
            else if (t == float.class) args[i] = 0f;
            else if (t == String.class && !labelSet) { args[i] = label; labelSet = true; }
            else if (t.isInterface() && !clickSet && !t.getName().startsWith("java.")) {
                args[i] = clickProxy(t, action);
                clickSet = true;
            }
        }
        if (!labelSet || !clickSet) throw new IllegalStateException("unexpected row shape " + best);
        try {
            best.setAccessible(true);
            out.add(best.newInstance(args));
        } catch (Throwable t) {
            throw new IllegalStateException("row " + rowClass.getName() + ": " + t);
        }
    }

    /** IG's click interface (X.0qkn on 459: one boolean "enabled" method, one void "run"). */
    private static Object clickProxy(Class<?> type, Runnable action) {
        return java.lang.reflect.Proxy.newProxyInstance(type.getClassLoader(), new Class<?>[]{type}, (proxy, m, a) -> {
            switch (m.getName()) {
                case "equals": return a != null && a.length == 1 && proxy == a[0];
                case "hashCode": return System.identityHashCode(proxy);
                case "toString": return "InstaEclipse comment row";
            }
            Class<?> r = m.getReturnType();
            if (r == boolean.class) return true;
            if (r == void.class) {
                // after IG's popup has closed
                MAIN.post(() -> {
                    try { action.run(); }
                    catch (Throwable t) { ModuleLog.line("(InstaEclipse | CopyComment): ❌ row action – " + t); }
                });
                return null;
            }
            if (r == int.class) return 0;
            if (r == long.class) return 0L;
            if (r == float.class) return 0f;
            return null;
        });
    }

    // ── Comment text extraction from the resolved model ─────────────────────────

    private static final String CACHE_COMMENT_TEXT = "CommentCopy_CommentText";

    /** What the person wrote, also when Instagram shows a translation of it. */
    private static String commentText(Object model, boolean hasMedia) {
        List<CommentText.Field> fields = new ArrayList<>();
        for (Field f : model.getClass().getDeclaredFields()) {
            if (f.getType() != String.class || java.lang.reflect.Modifier.isStatic(f.getModifiers())) continue;
            try {
                f.setAccessible(true);
                fields.add(new CommentText.Field(f.getName(), (String) f.get(model)));
            } catch (Throwable ignored) {}
        }
        CommentText.Pick p = CommentText.pick(fields, DexKitCache.isCacheValid() ? DexKitCache.loadString(CACHE_COMMENT_TEXT) : null);
        if (p == null) return null;
        // With a picture or GIF the only text can be something else, such as its title.
        if (p.sure() && !hasMedia) DexKitCache.saveString(CACHE_COMMENT_TEXT, p.field().name());
        return p.field().value();
    }

    // ── Copy popup ────────────────────────────────────────────────────────────

    private static void showCopyPopup(final Context ctx, final String text) {
        showCopyPopup(ctx, text, java.util.Collections.emptyList(), null, new String[2], null);
    }

    private static void showCopyPopup(final Context ctx, final String text,
                                      final java.util.List<String> media, final String commentId,
                                      final String[] names, final String gifTitle) {
        MAIN.post(() -> {
            try {
                IeDialog dlg = new IeDialog(ctx).title(I18n.t(ctx, R.string.ig_comment_copy_title));
                if (!text.isEmpty()) dlg.quote(text, 5);

                java.util.List<CharSequence> labels = new java.util.ArrayList<>();
                java.util.List<Runnable> actions = new java.util.ArrayList<>();
                java.util.List<Integer> icons = new java.util.ArrayList<>();
                if (!media.isEmpty()) {
                    icons.add(R.drawable.ic_ui_download);
                    labels.add(I18n.t(ctx, R.string.ig_dl_title));
                    actions.add(() -> ps.reso.instaeclipse.mods.media.CommentMedia.download(ctx, media, commentId, names[0], names[1]));
                    // GIF / photo comments: copy the media link (Android can't put an animated GIF on the clipboard)
                    icons.add(R.drawable.ic_ui_link);
                    labels.add(I18n.t(ctx, R.string.ig_comment_copy_media_link));
                    actions.add(() -> copyToClipboard(ctx, media.get(0)));
                }
                boolean copy = FeatureFlags.enableCopyComment;
                if (!text.isEmpty() && copy) {
                    icons.add(R.drawable.ic_ui_content_copy);
                    labels.add(I18n.t(ctx, R.string.ig_comment_copy_full));
                    actions.add(() -> copyToClipboard(ctx, text));
                }
                if (!text.isEmpty() && (copy || FeatureCatalog.on(SELECT_TEXT))) {
                    icons.add(R.drawable.ic_ui_text_aa);
                    labels.add(I18n.t(ctx, copy ? R.string.ig_comment_select_part : R.string.feed_select_text));
                    actions.add(() -> TextSelectDialog.show(ctx, text));
                }
                if (!text.isEmpty() && copy) {
                    // Translate (#233): hand the text to the user's translation app.
                    icons.add(R.drawable.ic_ui_external);
                    labels.add(I18n.t(ctx, R.string.ig_translate_text));
                    actions.add(() -> ps.reso.instaeclipse.utils.core.TextTranslator.translate(ctx, text));
                }
                if (gifTitle != null) {
                    icons.add(R.drawable.ic_ui_sticker_face);
                    labels.add(I18n.t(ctx, R.string.feed_comment_gif_name_row, gifTitle));
                    actions.add(() -> copyToClipboard(ctx, gifTitle));
                }
                if (labels.isEmpty()) return;
                dlg.choicesWithIcons(labels.toArray(new CharSequence[0]),
                        icons.stream().mapToInt(Integer::intValue).toArray(), -1, which -> actions.get(which).run());
                dlg.show();
            } catch (Throwable t) {
                ModuleLog.line("(InstaEclipse | CopyComment): ❌ Popup – " + t.getMessage());
            }
        });
    }

    // ── Clipboard ─────────────────────────────────────────────────────────────

    private static void copyToClipboard(final Context ctx, final String text) {
        try {
            ClipboardManager cm = (ClipboardManager)
                    ctx.getSystemService(Context.CLIPBOARD_SERVICE);
            if (cm != null) {
                cm.setPrimaryClip(ClipData.newPlainText("comment", text));
                MAIN.post(() ->
                        ps.reso.instaeclipse.utils.toast.IeToast.makeText(ctx, I18n.t(ctx, R.string.ig_toast_comment_copied),
                                Toast.LENGTH_SHORT).show());
            }
        } catch (Throwable t) {
            ModuleLog.line("(InstaEclipse | CopyComment): ❌ Copy – " + t.getMessage());
        }
    }
}
