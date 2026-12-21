/* Field-key fingerprint approach adapted from HushGram MediaBridges.kt.
 * Copyright 2026 HushGram contributors, https://github.com/SysAdminDoc/HushGram
 * SPDX-License-Identifier: GPL-3.0-only. Uses DexKit at runtime, not Morphe bridge stubs.
 */
package ps.reso.instaeclipse.mods.media;
import ps.reso.instaeclipse.utils.core.DexKitQueryCache;

import ps.reso.instaeclipse.utils.core.IgModels;
import ps.reso.instaeclipse.utils.core.DexKitCache;

import android.content.Context;

import org.json.JSONArray;
import org.json.JSONObject;

import org.luckypray.dexkit.DexKitBridge;
import org.luckypray.dexkit.query.FindMethod;
import org.luckypray.dexkit.query.matchers.MethodMatcher;
import org.luckypray.dexkit.result.MethodData;

import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.lang.reflect.Modifier;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.IdentityHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

import ps.reso.instaeclipse.utils.log.ModuleLog;

/** Resolved against the loaded APK. The DexKit result is cached per Instagram version + module build (DexKitCache). */
public final class SelectedMediaAdapter implements SelectedMediaSnapshot.Access {
    private static final String CACHE_BINDINGS = "MediaAdapter.bindings";
    private static final String CACHE_STORY_CLASS = "MediaAdapter.storyClass";
    private static final String CACHE_STORY_METHOD = "MediaAdapter.storyMethod";
    private static volatile SelectedMediaAdapter installed;
    private final Map<String, List<Method>> bindings = new HashMap<>();
    private final Class<?> mediaClass;
    private Class<?> reelItemClass;
    private Method reelItemMedia;

    private SelectedMediaAdapter(Class<?> mediaClass) { this.mediaClass = mediaClass; }

    static synchronized void install(DexKitBridge bridge, ClassLoader loader) {
        IgModels.ensure(bridge, loader);
        if (installed != null && installed.mediaClass.getClassLoader() == loader) return;
        long t0 = android.os.SystemClock.elapsedRealtime();
        try {
            if (DexKitCache.isCacheValid()) {
                SelectedMediaAdapter restored = restore(loader);
                if (restored != null) {
                    installed = restored;
                    ModuleLog.line("(InstaEclipse | MediaAdapter) restored from cache bindings=" + restored.bindings.size()
                            + " story=" + (restored.reelItemMedia != null));
                    return;
                }
            }
            SelectedMediaAdapter adapter = new SelectedMediaAdapter(loader.loadClass(IgModels.mediaClassName()));
            adapter.loadCached(loader);
            // Resolve only what the cache did not restore. This used to be all-or-nothing, so one
            // binding that no longer decoded meant 13 properties were resolved through DexKit on
            // every launch - 9.6 s of a warm start on the owner's device, every time.
            // Properties this Instagram build does not have (4 of the 17 on 457) never get a
            // binding, so "resolve what the cache did not restore" kept searching DexKit for them
            // on every launch. A clean search that finds nothing is remembered like a hit.
            Set<String> absent = loadAbsent();
            Set<String> newlyAbsent = new LinkedHashSet<>();
            int attempted = 0;
            for (String key : pending(new String[]{"video_dash_manifest", "video_versions", "image_versions2",
                    "carousel_media", "user", "has_audio", "media_type", "original_media_type",
                    "is_story_image_with_music"}, adapter.bindings.keySet(), absent)) {
                attempted++;
                if (adapter.resolve(bridge, loader, IgModels.mediaClassName(), key) && !adapter.bindings.containsKey(key)) newlyAbsent.add(key);
            }
            for (String key : pending(new String[]{"username"}, adapter.bindings.keySet(), absent)) {
                attempted++;
                if (adapter.resolve(bridge, loader, IgModels.userClassName(), key) && !adapter.bindings.containsKey(key)) newlyAbsent.add(key);
            }
            for (String key : pending(new String[]{"url", "width", "height", "frame_rate", "codecs", "bitrate"},
                    adapter.bindings.keySet(), absent)) {
                attempted++;
                boolean clean = true;
                for (String type : MediaClassNames.IMMUTABLE_PANDO_VIDEO_VERSION) clean &= adapter.resolve(bridge, loader, type, key) || adapter.bindings.containsKey(key);
                for (String type : MediaClassNames.VIDEO_VERSION) clean &= adapter.resolve(bridge, loader, type, key) || adapter.bindings.containsKey(key);
                if (clean && !adapter.bindings.containsKey(key)) newlyAbsent.add(key);
            }
            for (String key : pending(new String[]{"candidates"}, adapter.bindings.keySet(), absent)) {
                attempted++;
                if (adapter.resolve(bridge, loader, "com.instagram.model.mediasize.ImmutablePandoImageInfo", key)
                        && !adapter.bindings.containsKey(key)) newlyAbsent.add(key);
            }
            if (adapter.reelItemMedia == null && !absent.contains(STORY_ITEM)) {
                attempted++;
                if (adapter.resolveStoryItem(bridge, loader) && adapter.reelItemMedia == null) newlyAbsent.add(STORY_ITEM);
            }
            if (attempted > 0) {
                adapter.saveCached();
                absent.addAll(newlyAbsent);
                saveAbsent(absent);
            }
            adapter.named(loader, IgModels.mediaClassName(), "id", "getId");
            for (String type : new String[]{"com.instagram.common.typedurl.ImageUrl",
                    MediaClassNames.VIDEO_VERSION_INTF[0], MediaClassNames.VIDEO_VERSION_INTF[1]}) {
                adapter.named(loader, type, "url", "getUrl");
                adapter.named(loader, type, "width", "getWidth");
                adapter.named(loader, type, "height", "getHeight");
            }
            installed = adapter;
            persist(adapter);
            ModuleLog.line("(InstaEclipse | MediaAdapter) resolved properties=" + adapter.bindings.size()
                    + " manifest=" + adapter.bindings.containsKey("video_dash_manifest")
                    + " direct=" + adapter.bindings.containsKey("video_versions")
                    + " story=" + (adapter.reelItemMedia != null)
                    + " hashed=" + (IgModels.accessor(adapter.mediaClass) != null)
                    + " searched=" + attempted + " absent=" + absent
                    + " in " + (android.os.SystemClock.elapsedRealtime() - t0) + " ms");
        } catch (Throwable ignored) {
            installed = null;
            ModuleLog.line("(InstaEclipse | MediaAdapter) installation unavailable");
        }
    }

    /** Serializes the resolved map once, so later processes skip all DexKit queries. */
    private static void persist(SelectedMediaAdapter adapter) {
        try {
            if (adapter.bindings.size() < 10) return; // partial/failed resolution: do not poison the cache
            JSONObject root = new JSONObject();
            for (Map.Entry<String, List<Method>> entry : adapter.bindings.entrySet()) {
                JSONArray methods = new JSONArray();
                for (Method method : entry.getValue()) methods.put(DexKitCache.encodeMethod(method));
                root.put(entry.getKey(), methods);
            }
            DexKitCache.saveString(CACHE_BINDINGS, root.toString());
            DexKitCache.saveString(CACHE_STORY_CLASS,
                    adapter.reelItemClass == null ? "" : adapter.reelItemClass.getName());
            DexKitCache.saveString(CACHE_STORY_METHOD,
                    adapter.reelItemMedia == null ? "" : DexKitCache.encodeMethod(adapter.reelItemMedia));
        } catch (Throwable t) {
            ModuleLog.line("(InstaEclipse | MediaAdapter) cache save failed: " + t);
        }
    }

    /** Rebuilds the adapter from descriptors; null falls back to the DexKit path. */
    private static SelectedMediaAdapter restore(ClassLoader loader) {
        try {
            String json = DexKitCache.loadString(CACHE_BINDINGS);
            if (json == null || json.isEmpty()) return null;
            JSONObject root = new JSONObject(json);
            SelectedMediaAdapter adapter = new SelectedMediaAdapter(loader.loadClass(IgModels.mediaClassName()));
            for (java.util.Iterator<String> keys = root.keys(); keys.hasNext(); ) {
                String key = keys.next();
                JSONArray methods = root.optJSONArray(key);
                if (methods == null) return null;
                List<Method> decoded = new ArrayList<>(methods.length());
                for (int i = 0; i < methods.length(); i++) {
                    Method method = DexKitCache.decodeMethod(methods.getString(i), loader);
                    if (method == null) return null;
                    decoded.add(method);
                }
                adapter.bindings.put(key, decoded);
            }
            if (adapter.bindings.size() < 10) return null;
            String storyClass = DexKitCache.loadString(CACHE_STORY_CLASS);
            String storyMethod = DexKitCache.loadString(CACHE_STORY_METHOD);
            if (storyClass != null && !storyClass.isEmpty()) adapter.reelItemClass = loader.loadClass(storyClass);
            if (storyMethod != null && !storyMethod.isEmpty()) adapter.reelItemMedia = DexKitCache.decodeMethod(storyMethod, loader);
            return adapter;
        } catch (Throwable t) {
            ModuleLog.line("(InstaEclipse | MediaAdapter) cache restore failed: " + t);
            return null;
        }
    }

    /**
     * Media Center: what Instagram knows about the post being downloaded (its date, short code,
     * caption start and author), sent to the companion's index. Read-only, never fails the download.
     */
    static void note(Context context, SelectedMediaAdapter adapter, Object media) {
        if (!ps.reso.instaeclipse.utils.feature.FeatureFlags.mediaCenter) return;
        try {
            String id = string(val(adapter, media, "id"));
            if (id == null) id = string(val(adapter, media, "pk"));
            Object taken = val(adapter, media, "taken_at");
            long takenMs = taken instanceof Number n ? n.longValue() * (n.longValue() < 100_000_000_000L ? 1000L : 1L) : 0;
            String code = string(val(adapter, media, "code"));
            String caption = null;
            Object cap = val(adapter, media, "caption");
            if (cap instanceof String c) caption = c;
            else if (cap != null) caption = string(val(adapter, cap, "text"));
            if (caption != null && caption.length() > 280) caption = caption.substring(0, 280);
            String author = null, pic = null;
            Object user = val(adapter, media, "user");
            if (user != null) {
                author = string(val(adapter, user, "username"));
                pic = string(val(adapter, user, "profile_pic_url"));
            }
            ps.reso.instaeclipse.mediacenter.MediaIndex.note(context, id, code, caption, takenMs, author, pic);
        } catch (Throwable ignored) { }
    }

    private static Object val(SelectedMediaAdapter adapter, Object receiver, String property) {
        try { return adapter.read(receiver, property).value; } catch (Throwable t) { return null; }
    }

    private static String string(Object v) {
        return v instanceof String s && !s.isEmpty() ? s : v instanceof Number n ? String.valueOf(n.longValue()) : null;
    }

    static SelectedMediaSnapshot capture(Object media) throws Exception {
        return capture(null, media, "post");
    }

    static SelectedMediaSnapshot capture(Context context, Object media, String type) throws Exception {
        return capture(context, media, type, null);
    }

    static SelectedMediaSnapshot capture(Context context, Object media, String type, String fallbackOwner) throws Exception {
        SelectedMediaAdapter adapter = installed;
        if (adapter == null) throw new IllegalStateException("Media adapter unavailable for this Instagram build");
        if (!adapter.mediaClass.isInstance(media)) throw new IllegalStateException("Selected media is unresolved");
        boolean story = "story".equals(type);
        if (context != null) note(context, adapter, media);
        SelectedMediaSnapshot.Access access = new SelectedMediaSnapshot.Access() {
            @Override public SelectedMediaSnapshot.Value read(Object receiver, String property) throws Exception {
                return adapter.read(receiver, property);
            }

            @Override public String originalVideo(Object receiver) {
                if (context == null || !adapter.mediaClass.isInstance(receiver)) return null;
                return story ? StoryDownloadHook.originalVideoFromSelected(receiver)
                        : FeedVideoDownloadHook.bestVideoUrlFromMedia(receiver);
            }

            @Override public OriginalMediaSelection.Plan originalPlan(Object receiver, String progressive) {
                return FeedVideoDownloadHook.originalPlan(receiver, progressive);
            }

            @Override public OriginalMediaSelection.Audio audio(Object receiver, Object post) {
                Object[] source = FeedVideoDownloadHook.audioSource(receiver, post);
                return source == null ? null : new OriginalMediaSelection.Audio((String) source[0],
                        (Boolean) source[1], ((Number) source[2]).longValue(),
                        ((Number) source[3]).longValue(), (Boolean) source[4]);
            }

            @Override public String originalImage(Object receiver, boolean carouselChild) {
                if (context == null || !adapter.mediaClass.isInstance(receiver)) return null;
                return story ? StoryDownloadHook.originalImageFromSelected(context, receiver)
                        : FeedVideoDownloadHook.originalImageFromSelected(context, receiver, carouselChild);
            }
        };
        SelectedMediaSnapshot result;
        Boolean previous = ForceReelQualityHook.RAW.get();
        ForceReelQualityHook.RAW.set(Boolean.TRUE);
        try { result = SelectedMediaSnapshot.capture(media, access, fallbackOwner); }
        finally { if (previous == null) ForceReelQualityHook.RAW.remove(); else ForceReelQualityHook.RAW.set(previous); }
        ModuleLog.line("(InstaEclipse | MediaAdapter) snapshot video=" + result.video + " manifest="
                + (result.manifest != null) + " direct=" + result.renditions.size()
                + " carousel=" + result.children.size());
        return result;
    }

    /** Only a unique captured Media is accepted. No method probing, global last-item or URL buffer. */
    static Object findSelectedMedia(Object holder) {
        SelectedMediaAdapter adapter = installed;
        return adapter == null ? null : uniqueObject(holder, adapter.mediaClass, 4);
    }

    static Object findSelectedMediaAcross(Object... holders) {
        SelectedMediaAdapter adapter = installed;
        return adapter == null ? null : uniqueAcross(holders, adapter.mediaClass, 4);
    }

    static Object findPostMenuMedia(Object handler, Class<?> creatorType) {
        SelectedMediaAdapter adapter = installed;
        return adapter == null ? null : menuMedia(handler, creatorType, adapter.mediaClass);
    }

    /**
     * 457 keeps the selected Media in a Media-typed field of the menu creator. 458 moved it:
     * the click handler reads it through its own static accessor ({@code static Media A00(Handler)},
     * guarded by "clipsItem") or through a kotlin Lazy field. Each step stays on objects the
     * tapped menu owns, so it cannot reach other posts the way a deep walk can.
     */
    static Object menuMedia(Object handler, Class<?> creatorType, Class<?> mediaType) {
        Object media = ownedMenuMedia(handler, creatorType, mediaType);
        if (media != null) return media;
        Object creator = creatorType == null ? null : uniqueDirectTypedField(handler, creatorType);
        for (Object owner : new Object[]{handler, creator}) {
            if (owner == null) continue;
            media = ownAccessorMedia(owner, mediaType);
            if (media == null) media = uniqueDirectTypedField(owner, mediaType);
            if (media == null) media = initializedLazyMedia(owner, mediaType);
            if (media != null) return media;
        }
        return null;
    }

    /** Unique non-null result of the holder class's own {@code static Media x(HolderClass)} accessors. */
    static Object ownAccessorMedia(Object holder, Class<?> mediaType) {
        if (holder == null || mediaType == null) return null;
        Object selected = null;
        for (Class<?> c = holder.getClass(); c != null && c != Object.class; c = c.getSuperclass()) {
            Method[] methods;
            try { methods = c.getDeclaredMethods(); } catch (Throwable t) { continue; }
            for (Method m : methods) {
                if (!Modifier.isStatic(m.getModifiers()) || m.getReturnType() != mediaType) continue;
                Class<?>[] p = m.getParameterTypes();
                if (p.length != 1 || p[0] != c) continue;
                Object value;
                try {
                    m.setAccessible(true);
                    value = m.invoke(null, holder);
                } catch (Throwable ignored) { continue; } // lateinit guard: not this menu's path
                if (value == null) continue;
                if (selected != null && selected != value) return null;
                selected = value;
            }
        }
        return selected;
    }

    /** Unique Media held by an already-initialized kotlin Lazy field. Never forces a Lazy. */
    static Object initializedLazyMedia(Object holder, Class<?> mediaType) {
        if (holder == null || mediaType == null) return null;
        Object selected = null;
        try {
            for (Class<?> c = holder.getClass(); c != null && c != Object.class; c = c.getSuperclass()) {
                for (Field field : c.getDeclaredFields()) {
                    if (Modifier.isStatic(field.getModifiers()) || !field.getType().isInterface()) continue;
                    field.setAccessible(true);
                    Object lazy = field.get(holder);
                    Object value = lazy == null ? null : initializedLazyValue(field.getType(), lazy);
                    if (!mediaType.isInstance(value)) continue;
                    if (selected != null && selected != value) return null;
                    selected = value;
                }
            }
        } catch (Throwable ignored) { return null; }
        return selected;
    }

    /** kotlin.Lazy shape after R8: getValue()Object plus exactly one abstract ()Z (isInitialized). */
    static Object initializedLazyValue(Class<?> iface, Object lazy) {
        Method getValue = null, initialized = null;
        int booleans = 0;
        for (Method m : iface.getMethods()) {
            if (m.getParameterCount() != 0 || Modifier.isStatic(m.getModifiers())) continue;
            if (m.getName().equals("getValue") && m.getReturnType() == Object.class) getValue = m;
            else if (m.getReturnType() == boolean.class && Modifier.isAbstract(m.getModifiers())) { initialized = m; booleans++; }
        }
        if (getValue == null || booleans != 1) return null;
        try {
            if (!Boolean.TRUE.equals(initialized.invoke(lazy))) return null;
            return getValue.invoke(lazy);
        } catch (Throwable ignored) { return null; }
    }

    /** Short reason for a failed {@link #findPostMenuMedia}, for the log only. */
    static String describeMiss(Object handler, Class<?> creatorType) {
        SelectedMediaAdapter adapter = installed;
        if (adapter == null) return "adapter not resolved";
        if (creatorType == null) return "menu creator class not resolved";
        Object creator = uniqueDirectTypedField(handler, creatorType);
        String accessor = (ownAccessorMedia(handler, adapter.mediaClass) != null ? " handlerAccessor=yes" : "")
                + (initializedLazyMedia(handler, adapter.mediaClass) != null ? " handlerLazy=yes" : "");
        if (creator == null) return "no unique creator field" + accessor;
        int n = 0;
        try {
            for (Class<?> c = creator.getClass(); c != null && c != Object.class; c = c.getSuperclass())
                for (Field f : c.getDeclaredFields())
                    if (!Modifier.isStatic(f.getModifiers()) && f.getType() == adapter.mediaClass) {
                        f.setAccessible(true);
                        if (f.get(creator) != null) n++;
                    }
        } catch (Throwable ignored) {}
        return (n == 0 ? "creator has no Media" : n + " Media fields on creator") + accessor;
    }

    /**
     * The id of a Media ("&lt;media pk&gt;_&lt;owner pk&gt;"), or null for other objects.
     * Use it instead of Media.getId(), which IG 457 removed. (Port)
     */
    public static String idOf(Object media) {
        if (media == null || !IgModels.isMediaClass(media.getClass().getName())) return null;
        SelectedMediaAdapter adapter = installed;
        if (adapter != null) {
            try {
                if (adapter.read(media, "id").value instanceof String id && !id.isEmpty()) return id;
            } catch (Exception ignored) { }
        }
        // Builds where the adapter did not install still have Media.getId().
        try {
            return media.getClass().getMethod("getId").invoke(media) instanceof String id && !id.isEmpty() ? id : null;
        } catch (ReflectiveOperationException | RuntimeException ignored) {
            return null;
        }
    }

    static Object ownedMenuMedia(Object handler, Class<?> creatorType, Class<?> mediaType) {
        // The tapped feed menu owns its selected Media. Its unrelated fragment and
        // listener fields can reach other posts and must not affect this selection.
        Object creator = uniqueDirectTypedField(handler, creatorType);
        return creator == null ? null : uniqueDirectTypedField(creator, mediaType);
    }

    static Object findReelMenuMedia(Object handler, Class<?> ownerType) {
        SelectedMediaAdapter adapter = installed;
        return adapter == null ? null : ownedDirectMedia(handler, ownerType, adapter.mediaClass);
    }

    static Object ownedDirectMedia(Object handler, Class<?> ownerType, Class<?> mediaType) {
        // Used only with the runtime-resolved native Reel option dispatcher owner.
        if (handler == null || ownerType == null || !ownerType.isInstance(handler)) return null;
        return uniqueDirectTypedField(handler, mediaType);
    }

    private static Object uniqueDirectTypedField(Object holder, Class<?> type) {
        if (holder == null || type == null) return null;
        Object selected = null;
        try {
            for (Class<?> c = holder.getClass(); c != null && c != Object.class; c = c.getSuperclass()) {
                for (Field field : c.getDeclaredFields()) {
                    if (Modifier.isStatic(field.getModifiers()) || field.getType() != type) continue;
                    field.setAccessible(true);
                    Object value = field.get(holder);
                    if (value == null) continue;
                    if (selected != null && selected != value) return null;
                    selected = value;
                }
            }
        } catch (Throwable ignored) { return null; }
        return selected;
    }

    /** The Media of a story's ReelItem, or null when the story model wasn't resolved. */
    static Object mediaOfReelItem(Object item) throws Exception {
        SelectedMediaAdapter adapter = installed;
        if (adapter == null || adapter.reelItemMedia == null || item == null) return null;
        return adapter.reelItemMedia.invoke(item);
    }

    static Object findStoryMedia(Method dispatcher, Object receiver, Object[] args) throws Exception {
        SelectedMediaAdapter adapter = installed;
        if (adapter == null || adapter.reelItemMedia == null) return null;
        Object item = ownedStoryItem(dispatcher, receiver, args, adapter.reelItemClass);
        // Stop at ReelItem; nested wrappers and its secondary Media field are not selection.
        return item == null ? null : adapter.reelItemMedia.invoke(item);
    }

    static Object ownedStoryItem(Method dispatcher, Object receiver, Object[] args, Class<?> itemType) {
        if (dispatcher == null || args == null || itemType == null) return null;
        Class<?> ownerType = dispatcher.getDeclaringClass();
        Class<?>[] parameterTypes = dispatcher.getParameterTypes();
        if (parameterTypes.length != args.length) return null;
        Set<Object> owners = Collections.newSetFromMap(new IdentityHashMap<>());
        Set<Object> targets = Collections.newSetFromMap(new IdentityHashMap<>());
        if (!Modifier.isStatic(dispatcher.getModifiers())) {
            if (!ownerType.isInstance(receiver)) return null;
            owners.add(receiver);
        }
        for (int i = 0; i < args.length; i++) {
            if (parameterTypes[i] == ownerType && args[i] != null) {
                if (!ownerType.isInstance(args[i])) return null;
                owners.add(args[i]);
            } else if (parameterTypes[i] == itemType && args[i] != null) {
                if (!itemType.isInstance(args[i])) return null;
                targets.add(args[i]);
            }
        }
        if (owners.size() > 1 || targets.size() > 1) return null;
        // The native overflow dispatcher reads its own direct ReelItem field. Its other
        // controller/listener arguments can reach preloaded Stories and are not selection.
        // Static helpers receive the same declaring-class owner as an explicit argument.
        try {
            for (Object owner : owners) {
                for (Class<?> c = ownerType; c != null && c != Object.class; c = c.getSuperclass()) {
                    for (Field field : c.getDeclaredFields()) {
                        if (Modifier.isStatic(field.getModifiers()) || field.getType() != itemType) continue;
                        field.setAccessible(true);
                        Object value = field.get(owner);
                        if (value != null) targets.add(value);
                    }
                }
            }
        } catch (Throwable ignored) { return null; }
        return targets.size() == 1 ? targets.iterator().next() : null;
    }
    private static final String CACHE_KEYS = "MediaAdapter_keys";

    /** Persists the resolved getters so a warm start never queries DexKit for them. */
    private void saveCached() {
        if (bindings.isEmpty()) return;
        StringBuilder keys = new StringBuilder();
        for (Map.Entry<String, List<Method>> e : bindings.entrySet()) {
            if (e.getValue().isEmpty()) continue;
            ps.reso.instaeclipse.utils.core.DexKitCache.saveMethods("MediaAdapter_b_" + e.getKey(), e.getValue());
            if (keys.length() > 0) keys.append('|');
            keys.append(e.getKey());
        }
        ps.reso.instaeclipse.utils.core.DexKitCache.saveString("MediaAdapter_story",
                reelItemMedia == null ? "" : "1");
        if (reelItemMedia != null) ps.reso.instaeclipse.utils.core.DexKitCache.saveMethod("MediaAdapter_storyItem", reelItemMedia);
        ps.reso.instaeclipse.utils.core.DexKitCache.saveString(CACHE_KEYS, keys.toString());
    }

    /**
     * Restores every binding that still decodes against this build, and names the ones that do
     * not so the next launch's log says which property to look at. The caller re-resolves only
     * what is missing afterwards.
     */
    private void loadCached(ClassLoader loader) {
        try {
            if (!ps.reso.instaeclipse.utils.core.DexKitCache.isCacheValid()) return;
            String keys = ps.reso.instaeclipse.utils.core.DexKitCache.loadString(CACHE_KEYS);
            if (keys == null || keys.isEmpty()) {
                ModuleLog.line("(InstaEclipse | MediaAdapter) no cached bindings yet");
                return;
            }
            int restored = 0;
            List<String> stale = new ArrayList<>();
            for (String key : keys.split("\\|")) {
                List<Method> ms = ps.reso.instaeclipse.utils.core.DexKitCache.loadMethods("MediaAdapter_b_" + key, loader);
                if (ms == null || ms.isEmpty()) {
                    stale.add(key);
                    continue;
                }
                for (Method m : ms) add(key, m);
                restored++;
            }
            if ("1".equals(ps.reso.instaeclipse.utils.core.DexKitCache.loadString("MediaAdapter_story"))) {
                Method story = ps.reso.instaeclipse.utils.core.DexKitCache.loadMethod("MediaAdapter_storyItem", loader);
                if (story != null) {
                    reelItemClass = story.getDeclaringClass();
                    reelItemMedia = story;
                    reelItemMedia.setAccessible(true);
                } else {
                    stale.add("story_item");
                }
            }
            ModuleLog.line("(InstaEclipse | MediaAdapter) bindings from cache keys=" + restored
                    + (stale.isEmpty() ? "" : " stale=" + stale));
        } catch (Throwable t) {
            bindings.clear();
            reelItemClass = null;
            reelItemMedia = null;
            ModuleLog.line("(InstaEclipse | MediaAdapter) cached bindings unusable: " + t);
        }
    }

    /** True when the search ran without throwing (so a miss is permanent for this build). */
    private boolean resolveStoryItem(DexKitBridge bridge, ClassLoader loader) {
        try {
            String type = "com.instagram.model.reels.ReelItem";
            Set<Method> matches = new LinkedHashSet<>();
            for (MethodData data : DexKitQueryCache.findMethod(bridge, FindMethod.create().matcher(MethodMatcher.create()
                    .declaredClass(type).paramCount(0).returnType(IgModels.mediaClassName())
                    .usingEqStrings(List.of("Required value was null."))))) {
                Method method = data.getMethodInstance(loader);
                if (!Modifier.isStatic(method.getModifiers())) matches.add(method);
            }
            if (matches.size() == 1) {
                reelItemClass = loader.loadClass(type);
                reelItemMedia = matches.iterator().next();
                reelItemMedia.setAccessible(true);
            }
            return true;
        } catch (Throwable ignored) {
            return false;
        }
    }

    static Object uniqueObject(Object holder, Class<?> type, int depth) {
        return uniqueAcross(new Object[]{holder}, type, depth);
    }

    private static final class Node {
        final Object value;
        final int depth;
        Node(Object value, int depth) { this.value = value; this.depth = depth; }
    }

    static Object uniqueAcross(Object[] holders, Class<?> type, int depth) {
        Set<Object> seen = Collections.newSetFromMap(new IdentityHashMap<>());
        Set<Object> found = Collections.newSetFromMap(new IdentityHashMap<>());
        java.util.ArrayDeque<Node> queue = new java.util.ArrayDeque<>();
        for (Object holder : holders) if (holder != null) queue.add(new Node(holder, depth));
        // Breadth first: an alias is always expanded with its greatest remaining depth.
        // Reaching the work bound fails closed; it must not hide an unvisited second item.
        while (!queue.isEmpty()) {
            Node node = queue.removeFirst();
            Object holder = node.value;
            if (!seen.add(holder)) continue;
            if (seen.size() >= 128) return null;
            if (type.isInstance(holder)) {
                found.add(holder);
                if (found.size() > 1) return null;
                continue;
            }
            if (node.depth == 0) continue;
            String name = holder.getClass().getName();
            if (name.startsWith("java.") || name.startsWith("android.") || name.startsWith("androidx.")) continue;
            for (Class<?> c = holder.getClass(); c != null && c != Object.class; c = c.getSuperclass()) {
                for (Field f : c.getDeclaredFields()) {
                    if (Modifier.isStatic(f.getModifiers()) || f.getType().isPrimitive()) continue;
                    try {
                        f.setAccessible(true);
                        Object value = f.get(holder);
                        if (value != null) queue.addLast(new Node(value, node.depth - 1));
                    } catch (Throwable ignored) { }
                }
            }
        }
        return found.size() == 1 ? found.iterator().next() : null;
    }
    private void named(ClassLoader loader, String type, String key, String name) {
        try {
            Method method = loader.loadClass(type).getMethod(name);
            if (method.getParameterCount() == 0 && !Modifier.isStatic(method.getModifiers())) add(key, method);
        } catch (Throwable ignored) { }
    }

    private static final String STORY_ITEM = "story_item";
    private static final String CACHE_ABSENT = "MediaAdapter_absent";

    /** Keys from {@code wanted} that still need a DexKit search: not bound, not known to be absent. */
    static List<String> pending(String[] wanted, Set<String> bound, Set<String> absent) {
        List<String> out = new ArrayList<>();
        for (String key : wanted) if (!bound.contains(key) && !absent.contains(key)) out.add(key);
        return out;
    }

    static Set<String> parseKeys(String joined) {
        Set<String> out = new LinkedHashSet<>();
        if (joined != null) for (String k : joined.split("\\|")) if (!k.isEmpty()) out.add(k);
        return out;
    }

    static String joinKeys(Set<String> keys) { return String.join("|", keys); }

    private static Set<String> loadAbsent() {
        if (!ps.reso.instaeclipse.utils.core.DexKitCache.isCacheValid()) return new LinkedHashSet<>();
        return parseKeys(ps.reso.instaeclipse.utils.core.DexKitCache.loadString(CACHE_ABSENT));
    }

    private static void saveAbsent(Set<String> absent) {
        ps.reso.instaeclipse.utils.core.DexKitCache.saveString(CACHE_ABSENT, joinKeys(absent));
    }

    /**
     * Looks {@code key} up on {@code type}. Returns true when the search ran cleanly (no errors),
     * i.e. whatever it found, or did not find, will be the same on the next launch of this build.
     */
    private boolean resolve(DexKitBridge bridge, ClassLoader loader, String type, String key) {
        // Schema-key tables also match <clinit>()V. Filter its DEX metadata BEFORE trying
        // Java reflection: DexKit cannot turn a class initializer into a java.lang.Method.
        Resolution result = new Resolution();
        collectCandidates(bridge, loader, type, key, false, result);
        collectCandidates(bridge, loader, type, key, true, result);
        if (result.errors != 0) return false;
        if (result.matches.size() != 1) return true;
        try {
            Method method = result.matches.iterator().next();
            add(key, method);
            // Resolve the interface declaration from this build's concrete Pando getter;
            // it dispatches correctly when a sibling non-Pando implementation is returned.
            for (Class<?> iface : method.getDeclaringClass().getInterfaces()) {
                try { add(key, iface.getMethod(method.getName())); } catch (Throwable ignored) { }
            }
        } catch (Throwable ignored) { }
        return true;
    }

    private static final class Resolution {
        final Set<Method> matches = new LinkedHashSet<>();
        int errors;
    }

    private void collectCandidates(DexKitBridge bridge, ClassLoader loader, String type,
            String key, boolean numeric, Resolution result) {
        try {
            MethodMatcher matcher = MethodMatcher.create().declaredClass(type).paramCount(0);
            if (numeric) matcher.usingNumbers(key.hashCode());
            else matcher.usingEqStrings(List.of(key));
            List<MethodData> candidates = DexKitQueryCache.findMethod(bridge, FindMethod.create().matcher(matcher));
            for (MethodData data : candidates) {
                try {
                    Method method = getterCandidate(key, data.getName(), data.getReturnTypeName(),
                            data.getParamCount(), data.getModifiers(), () -> data.getMethodInstance(loader));
                    if (method != null) result.matches.add(method);
                } catch (Throwable ignored) {
                    result.errors++;
                }
            }
        } catch (Throwable ignored) {
            result.errors++;
        }
    }

    private static boolean acceptable(String key, Method method) {
        if (Modifier.isStatic(method.getModifiers()) || method.getReturnType() == void.class) return false;
        Class<?> rt = method.getReturnType();
        return switch (key) {
            case "video_versions", "carousel_media", "candidates" -> List.class.isAssignableFrom(rt);
            case "video_dash_manifest", "url", "username", "codecs" -> rt == String.class;
            case "has_audio", "is_story_image_with_music" -> rt == Boolean.class || rt == boolean.class;
            case "width", "height", "frame_rate", "bitrate", "media_type", "original_media_type" ->
                    Number.class.isAssignableFrom(rt) || rt == int.class || rt == long.class || rt == float.class || rt == double.class;
            default -> !rt.isPrimitive();
        };
    }

    @FunctionalInterface interface MethodLookup { Method get() throws Throwable; }

    static Method getterCandidate(String key, String name, String returnType,
            int parameterCount, int modifiers, MethodLookup lookup) throws Throwable {
        if (name == null || name.startsWith("<") || "void".equals(returnType)
                || parameterCount != 0 || Modifier.isStatic(modifiers)) return null;
        Method method = lookup.get();
        return acceptable(key, method) ? method : null;
    }

    private void add(String key, Method method) {
        method.setAccessible(true);
        List<Method> methods = bindings.computeIfAbsent(key, ignored -> new ArrayList<>());
        if (!methods.contains(method)) methods.add(method);
    }

    @Override public SelectedMediaSnapshot.Value read(Object receiver, String property) throws Exception {
        if (receiver == null) return SelectedMediaSnapshot.Value.missing();
        List<Method> candidates = bindings.get(property);
        if (candidates == null) return hashed(receiver, property);
        Method selected = null;
        for (Method candidate : candidates) {
            if (!candidate.getDeclaringClass().isInstance(receiver)) continue;
            if (selected != null && !selected.getName().equals(candidate.getName()))
                throw new IllegalStateException("Ambiguous media property: " + property);
            selected = candidate;
        }
        if (selected == null) return hashed(receiver, property);
        try { return SelectedMediaSnapshot.Value.of(selected.invoke(receiver)); }
        catch (Throwable ignored) { throw new IllegalStateException("Media property read failed: " + property); }
    }

    /**
     * Instagram 458 removed the typed getters (Media has no getId() and no per-field getters);
     * each model answers {@code Object x(int)} keyed by the JSON field name's hashCode().
     * The value belongs to this exact receiver, so it is as safe as a typed getter.
     */
    static SelectedMediaSnapshot.Value hashed(Object receiver, String property) {
        if (!IgModels.readable(receiver)) return SelectedMediaSnapshot.Value.missing();
        return SelectedMediaSnapshot.Value.of(IgModels.read(receiver, property));
    }
}
