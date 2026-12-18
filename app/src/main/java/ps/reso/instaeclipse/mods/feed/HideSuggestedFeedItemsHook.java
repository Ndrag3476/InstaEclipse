package ps.reso.instaeclipse.mods.feed;
import ps.reso.instaeclipse.utils.core.DexKitQueryCache;

import org.luckypray.dexkit.DexKitBridge;
import org.luckypray.dexkit.query.FindMethod;
import org.luckypray.dexkit.query.matchers.MethodMatcher;
import org.luckypray.dexkit.result.MethodData;

import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.lang.reflect.Modifier;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;

import ps.reso.instaeclipse.compat.XC_MethodHook;
import ps.reso.instaeclipse.compat.XposedBridge;
import ps.reso.instaeclipse.utils.core.DexKitCache;
import ps.reso.instaeclipse.utils.core.StringTables;
import ps.reso.instaeclipse.utils.core.IgModels;
import ps.reso.instaeclipse.utils.feature.FeatureFlags;
import ps.reso.instaeclipse.utils.feature.FeatureStatusTracker;
import ps.reso.instaeclipse.utils.log.ModuleLog;

public class HideSuggestedFeedItemsHook {

    private static final String CACHE_KEY_PARSER = "FeedItemParserClass";
    private static final String CACHE_KEY_HAS_LIKED = "MediaHasLikedGetter";

    // Feed-item kind enum constant names of suggestion units: a single
    // suggested post ("EXPLORE_STORY", JSON "explore_story", whose Media is
    // nested one level down) and the suggested-account rows. Every name was
    // verified present in IG 457's feed-item kind enum (the enum class's
    // <clinit> pairs each JSON key with this constant name).
    // Threads kinds are deliberately absent - they keep their own flag and
    // slot check below - as are MEDIA / MIXED_UNCONNECTED and every other
    // kind.
    //
    // A kind match alone NEVER nulls a unit. EXPLORE_STORY is also the kind
    // of regular explore-feed units - a cold first page can be EXPLORE_STORY
    // throughout - so nulling on the kind alone emptied the whole feed (no
    // bound views, pagination never triggered, skeleton forever). A unit is
    // nulled only when the kind matches AND an inner positive marker is
    // present: the mark Instagram itself puts on the post
    // ({@link #suggestionMarker}) for EXPLORE_STORY, or kind + no Media at
    // all for the account rows.
    private static final Set<String> SUGGESTION_KINDS = Collections.unmodifiableSet(
            new HashSet<>(Arrays.asList(
                    "EXPLORE_STORY",
                    "SUGGESTED_USERS", "SUGGESTED_TOP_ACCOUNTS", "SUGGESTED_PRODUCERS",
                    "SUGGESTED_PRODUCERS_V2", "SUGGESTED_CLOSE_FRIENDS", "SUGGESTED_BUSINESSES",
                    "SUGGESTED_SHOPS", "SUGGESTED_HASHTAGS", "SUGGESTED_SHAREABLE_LISTS",
                    "FOLLOW_CHAIN_USERS", "TYA_SUGGESTIONS_IN_FEED_UNIT")));

    // The suggested-account rows of {@link #SUGGESTION_KINDS}: rows of
    // accounts/shops/hashtags carrying no post. The kind plus "no Media
    // direct or nested" positively identifies such a row (a post wrapper
    // always carries its Media one level down at most).
    private static final Set<String> ACCOUNT_SUGGESTION_KINDS = Collections.unmodifiableSet(
            new HashSet<>(Arrays.asList(
                    "SUGGESTED_USERS", "SUGGESTED_TOP_ACCOUNTS", "SUGGESTED_PRODUCERS",
                    "SUGGESTED_PRODUCERS_V2", "SUGGESTED_CLOSE_FRIENDS", "SUGGESTED_BUSINESSES",
                    "SUGGESTED_SHOPS", "SUGGESTED_HASHTAGS", "SUGGESTED_SHAREABLE_LISTS",
                    "FOLLOW_CHAIN_USERS", "TYA_SUGGESTIONS_IN_FEED_UNIT")));

    // inventory_source values Instagram counts as unconnected (a post put in
    // the feed from an account the viewer has no tie to). Every value was
    // verified present in IG 457's dex string table.
    private static final Set<String> UNCONNECTED_SOURCES = Collections.unmodifiableSet(
            new HashSet<>(Arrays.asList(
                    "mixed_unconnected", "recommended_in_feed_recs", "explore_story",
                    "explore_unconnected", "recommended_end_of_feed_recs")));

    // Safety valve (feed-empty guard), above every suggestion rule and always
    // on: after this many suggestion nulls in a row with no intervening
    // pass-through unit, the rest of the burst passes untouched for
    // VALVE_WINDOW_NANOS and a WARNING is logged. 8 sits above a plausible
    // legit streak of suggested posts inside a mixed page yet trips well
    // before a whole page is nulled, so a wrong predicate can never leave
    // the feed with no bound views to paginate from.
    private static final int MAX_CONSECUTIVE_SUGGESTION_NULLS = 8;
    private static final long VALVE_WINDOW_NANOS = 3_000_000_000L;
    private static final Object VALVE_LOCK = new Object();
    private static volatile long valveUntilNanos;
    private static int consecutiveSuggestionNulls;
    private static long suggestionNullCount;
    private static final Set<String> FIRST_HIT_LOGGED =
            Collections.newSetFromMap(new ConcurrentHashMap<>());

    // "has_liked" getter: Media.()Boolean on IG 447+, LiveTreeMediaDict.()Boolean on <= 446 (436)
    // - reached through the Media field of that type. Resolved once at install (#249).
    private static volatile Method hasLikedGetter;
    /** IG 458+: no typed getter; read "has_liked" through the model's generic accessor. */
    private static volatile Class<?> hashedMediaClass;

    /**
     * Per-result-class reflection shape, resolved once per class (2.11 cache).
     * {@code verifiedUnion} is the type guard (2.6): only the FeedItem union
     * class declares both Media-typed slots and Threads/TextApp-typed slots.
     * On IG 457 the hooked parser returns variant wrapper objects for most
     * units (Media nested inside them), so any unverified result type must
     * pass through untouched - never null it. {@code allFields} caches every
     * accessible declared field for the one-level nested-Media search the
     * liked-post check uses on wrapper-form units (same one-level field
     * unwrap already used inside {@code isLiked}). {@code enumFields} caches
     * the instance enum-typed slots (the item's kind lives in one of them);
     * a value whose constant name is in {@link #SUGGESTION_KINDS} is only the
     * first gate - a suggested post additionally needs Instagram's own
     * suggestion mark on its Media ({@code suggestionMarker}), and a
     * suggested-account row additionally needs no Media at all. The kind
     * alone never nulls a unit; any other value, a null slot or a reflection
     * failure falls through to the checks below untouched.
     */
    private static final class FeedItemShape {
        final boolean verifiedUnion;
        final Field[] mediaFields;
        final Field[] threadsFields;
        final Field[] allFields;
        final Field[] enumFields;

        FeedItemShape(boolean verifiedUnion, Field[] mediaFields, Field[] threadsFields,
                      Field[] allFields, Field[] enumFields) {
            this.verifiedUnion = verifiedUnion;
            this.mediaFields = mediaFields;
            this.threadsFields = threadsFields;
            this.allFields = allFields;
            this.enumFields = enumFields;
        }
    }

    private static final ConcurrentHashMap<Class<?>, FeedItemShape> SHAPES = new ConcurrentHashMap<>();

    private static FeedItemShape shapeFor(Class<?> clazz) {
        FeedItemShape shape = SHAPES.get(clazz);
        if (shape != null) return shape;
        shape = resolveShape(clazz);
        FeedItemShape prev = SHAPES.putIfAbsent(clazz, shape);
        return prev != null ? prev : shape;
    }

    private static FeedItemShape resolveShape(Class<?> clazz) {
        List<Field> mediaFields = new ArrayList<>();
        List<Field> threadsFields = new ArrayList<>();
        List<Field> allFields = new ArrayList<>();
        List<Field> enumFields = new ArrayList<>();
        for (Field f : clazz.getDeclaredFields()) {
            String typeName = f.getType().getSimpleName();
            boolean isMedia = typeName.equals("Media") || IgModels.isMediaClass(f.getType().getName());
            // Instance enum slots only: the kind fields. Static enum slots
            // would be the constants of some other enum, never this item's kind.
            boolean isEnumKind = !Modifier.isStatic(f.getModifiers())
                    && Enum.class.isAssignableFrom(f.getType());
            // Threads-in-feed cross-promo unit types (ThreadsInFeedUnit...,
            // TextApp...UnitDictImpl, XDTTextApp...UnitDictImpl) - matched by
            // simple name since these are stable, unobfuscated GraphQL-generated
            // class names, unlike the surrounding obfuscated field names.
            boolean isThreadsUnit = typeName.contains("Threads")
                    || typeName.startsWith("TextApp") || typeName.startsWith("XDTTextApp");
            try {
                f.setAccessible(true);
            } catch (Throwable ignored) {
                continue;
            }
            allFields.add(f);
            if (isMedia) mediaFields.add(f);
            else if (isThreadsUnit) threadsFields.add(f);
            if (isEnumKind) enumFields.add(f);
        }
        boolean verifiedUnion = !mediaFields.isEmpty() && !threadsFields.isEmpty();
        return new FeedItemShape(verifiedUnion,
                mediaFields.toArray(new Field[0]), threadsFields.toArray(new Field[0]),
                allFields.toArray(new Field[0]), enumFields.toArray(new Field[0]));
    }

    /**
     * The name of the item's suggestion kind, or null: the first enum slot
     * whose constant name is in {@link #SUGGESTION_KINDS}. This is only the
     * gate - it never nulls a unit by itself (see the call site). Null
     * values, non-matching kinds (MEDIA and the union's other enum slots
     * included) and reflection failures all answer null.
     */
    private static String suggestionKindName(Object result, FeedItemShape shape) {
        for (Field f : shape.enumFields) {
            try {
                Object value = f.get(result);
                if (value instanceof Enum<?> kind && SUGGESTION_KINDS.contains(kind.name())) {
                    return kind.name();
                }
            } catch (Throwable ignored) {}
        }
        return null;
    }

    /**
     * Instagram's own suggestion mark on a post, as a diagnostic string, or
     * null when the post carries no mark: its inventory_source naming an
     * unconnected source (a value in {@link #UNCONNECTED_SOURCES}, a
     * "recommended_" prefix or an "_unconnected" suffix), or its
     * is_ayf_media flag set. Both fields were verified on IG 457's Media
     * (typed getters reading exactly these field-name hashes). A post whose
     * values cannot be read (no accessor, unset field) answers null - the
     * caller then passes the unit through untouched (fail-safe).
     */
    private static String suggestionMarker(Object media) {
        if (media == null) return null;
        try {
            String source = IgModels.readString(media, "inventory_source");
            if (source != null) {
                String s = source.trim().toLowerCase(Locale.ROOT);
                if (UNCONNECTED_SOURCES.contains(s) || s.startsWith("recommended_")
                        || s.endsWith("_unconnected")) {
                    return "inventory_source=" + s;
                }
            }
            if (Boolean.TRUE.equals(IgModels.readBoolean(media, "is_ayf_media"))) {
                return "is_ayf_media=true";
            }
        } catch (Throwable ignored) {}
        return null;
    }

    private static boolean isValveActive() {
        return System.nanoTime() < valveUntilNanos;
    }

    private static void logFirstHit(String key, String message) {
        if (FIRST_HIT_LOGGED.add(key)) ModuleLog.line(message);
    }

    /** A unit the suggestion rule let through: the consecutive streak ends. */
    private static void noteSuggestionPass() {
        synchronized (VALVE_LOCK) {
            if (System.nanoTime() >= valveUntilNanos) consecutiveSuggestionNulls = 0;
        }
    }

    /**
     * Accounts for one suggestion null about to happen. Returns false - 
     * pass the unit through untouched instead - while the safety valve is
     * latched, and trips the valve (with a WARNING log) when
     * {@link #MAX_CONSECUTIVE_SUGGESTION_NULLS} nulls already happened in a
     * row. The first null of each kind+marker pair logs a diagnostic line
     * with the running counts.
     */
    private static boolean noteSuggestionNull(String kind, String marker) {
        String logLine = null;
        boolean allowed;
        synchronized (VALVE_LOCK) {
            long now = System.nanoTime();
            if (now < valveUntilNanos) {
                allowed = false;
            } else if (consecutiveSuggestionNulls >= MAX_CONSECUTIVE_SUGGESTION_NULLS) {
                valveUntilNanos = now + VALVE_WINDOW_NANOS;
                consecutiveSuggestionNulls = 0;
                logLine = "(InstaEclipse | HideSuggested): ⚠️ safety valve tripped after "
                        + MAX_CONSECUTIVE_SUGGESTION_NULLS + " consecutive suggestion nulls (last kind="
                        + kind + ", marker=" + marker + ", total=" + suggestionNullCount
                        + "); passing units through untouched for 3s";
                allowed = false;
            } else {
                consecutiveSuggestionNulls++;
                suggestionNullCount++;
                allowed = true;
                logFirstHit(kind + "|" + marker,
                        "(InstaEclipse | HideSuggested): hiding kind=" + kind + " marker=" + marker
                                + " consecutive=" + consecutiveSuggestionNulls
                                + " total=" + suggestionNullCount);
            }
        }
        if (logLine != null) ModuleLog.line(logLine);
        return allowed;
    }

    /** First non-null value among {@code target}'s Media-typed slots, or null. */
    private static Object firstMediaValue(Object target, Field[] mediaFields) {
        for (Field f : mediaFields) {
            try {
                Object value = f.get(target);
                if (value != null) return value;
            } catch (Throwable ignored) {}
        }
        return null;
    }

    /**
     * One-level nested Media search for wrapper-form units: the first field
     * value whose own class declares a Media-typed slot holding a non-null
     * Media. Same slot criterion as the direct scan; depth is exactly one
     * level (the unwrap {@code isLiked} already performs).
     */
    private static Object findNestedMedia(Object result, FeedItemShape shape) {
        for (Field f : shape.allFields) {
            Object nested;
            try {
                nested = f.get(result);
            } catch (Throwable ignored) {
                continue;
            }
            if (nested == null) continue;
            Object media = firstMediaValue(nested, shapeFor(nested.getClass()).mediaFields);
            if (media != null) return media;
        }
        return null;
    }

    public void install(DexKitBridge bridge, ClassLoader classLoader) {
        XC_MethodHook filterHook = new XC_MethodHook() {
            @Override
            protected void afterHookedMethod(MethodHookParam param) { ps.reso.instaeclipse.utils.core.JitGuard.tick(param.method);
                if (!FeatureFlags.hideSuggestionsInFeed && !FeatureFlags.hideThreadsSuggestions
                        && !FeatureFlags.hideLikedPosts && !FeatureFlags.hidePaidPartnerships) return;

                Object result = param.getResult();
                if (result == null) return;

                // Safety valve latch: while tripped, every unit passes
                // untouched (all rules below stand down for the window).
                if (isValveActive()) return;

                // Type guard (2.6): only ever null results of the verified
                // FeedItem union class. Unverified result types (e.g. the
                // variant wrappers IG 457 returns instead of the union) are
                // passed through untouched - nulling them removed every real
                // post from the cold-parsed feed. Field handles come from the
                // per-class cache (2.11); no per-item reflection scan.
                FeedItemShape shape = shapeFor(result.getClass());
                if (!shape.verifiedUnion) return;

                // Positive identification only (B10b DEV-1 retest): never null
                // an item merely because its direct Media slot is empty. On
                // IG 457 most units arrive as variant wrappers whose Media is
                // nested one level down inside a payload field, so "direct
                // Media == null" also matches ordinary posts - that reading
                // emptied the whole cold feed. An item is nulled only when
                // positively identified, in this precedence:
                //  (s) a suggestion unit, positively marked only - 
                //      suggested-account kinds: the kind matches AND no Media
                //      is present direct or nested (account rows carry no
                //      post, a post wrapper always carries its Media);
                //      EXPLORE_STORY: the Media inside the unit (direct, else
                //      nested one level) carries Instagram's own suggestion
                //      mark (suggestionMarker). The kind alone also names
                //      regular explore units, so it never nulls by itself;
                //      hidden only when hideSuggestionsInFeed is on, and
                //      never past the safety valve (8 consecutive suggestion
                //      nulls pass the rest of the burst through untouched).
                //  (a) direct Media slot populated -> a post; hidden only by
                //      the liked-post rule below.
                //  (b) a Threads/TextApp unit slot populated -> positively a
                //      Threads cross-promo unit (the slot's type names it);
                //      hidden only when hideThreadsSuggestions is on.
                //  (c) liked post: a Media found direct (a) or nested one
                //      level in a wrapper field AND has_liked true; hidden
                //      only when hideLikedPosts is on.
                // No positive marker (kind enum null or naming any other
                // kind, no direct/nested liked Media, no Threads slot):
                // pass untouched (fail-safe) instead of risking an empty feed.
                if (FeatureFlags.hideSuggestionsInFeed) {
                    String kind = suggestionKindName(result, shape);
                    String marker = null;
                    String explorePassWhy = null;
                    if (kind != null) {
                        if (ACCOUNT_SUGGESTION_KINDS.contains(kind)) {
                            if (firstMediaValue(result, shape.mediaFields) == null
                                    && findNestedMedia(result, shape) == null) {
                                marker = "kind+noMedia";
                            }
                        } else {
                            Object unitMedia = firstMediaValue(result, shape.mediaFields);
                            if (unitMedia == null) unitMedia = findNestedMedia(result, shape);
                            marker = suggestionMarker(unitMedia);
                            if (marker == null) {
                                explorePassWhy = unitMedia == null ? "noMedia" : "noMarker";
                            }
                        }
                    }
                    if (marker != null && noteSuggestionNull(kind, marker)) {
                        param.setResult(null);
                        return;
                    }
                    if (explorePassWhy != null) {
                        logFirstHit("PASS|EXPLORE_STORY|" + explorePassWhy,
                                "(InstaEclipse | HideSuggested): EXPLORE_STORY passed (marker absent: "
                                        + explorePassWhy + ") kind=EXPLORE_STORY");
                    }
                    noteSuggestionPass();
                }

                Object media = firstMediaValue(result, shape.mediaFields);
                if (media != null) {
                    // Real post: only hidden when "Hide liked posts" is on and you already liked it.
                    // Applied at parse time, so a post liked now disappears on the next refresh.
                    if (FeatureFlags.hideLikedPosts && isLiked(media)) param.setResult(null);
                    // Paid partnership / sponsored (boosted) posts (#275).
                    else if (PaidPartnershipFilter.shouldHide(media)) param.setResult(null);
                    return;
                }

                boolean isThreadsUnit = false;
                for (Field f : shape.threadsFields) {
                    try {
                        if (f.get(result) != null) { isThreadsUnit = true; break; }
                    } catch (Throwable ignored) {}
                }
                if (isThreadsUnit) {
                    if (FeatureFlags.hideThreadsSuggestions) param.setResult(null);
                    return;
                }

                if (!FeatureFlags.hideLikedPosts && !FeatureFlags.hidePaidPartnerships) return;
                // Wrapper form with no direct Media: a nested Media proves a
                // post (pass), unless that Media is positively liked (has_liked)
                // or positively a paid partnership / sponsored post.
                Object nestedMedia = findNestedMedia(result, shape);
                if (nestedMedia != null && ((FeatureFlags.hideLikedPosts && isLiked(nestedMedia))
                        || PaidPartnershipFilter.shouldHide(nestedMedia))) param.setResult(null);
                // No Media direct or nested, no Threads slot: unidentified
                // unit - pass untouched.
            }
        };

        resolveHasLikedGetter(bridge, classLoader);
        PaidPartnershipFilter.install(bridge, classLoader);

        if (DexKitCache.isCacheValid()) {
            String cached = DexKitCache.loadString(CACHE_KEY_PARSER);
            if (cached != null) {
                try {
                    hookBridgeMethod(cached, classLoader, filterHook);
                    markHookedForEnabledFlags();
                    return;
                } catch (Throwable t) {
                    ModuleLog.line("(InstaEclipse | HideSuggested): ⚠️ Cache hook failed: " + t.getMessage());
                }
            }
        }

        try {
            // StringTables: on 458 these literals live in the shared X.0000 string table, and a
            // plain usingStrings() query would match the table itself (and hook nothing useful).
            List<MethodData> methods = StringTables.findMethodUsingStrings(bridge, null,
                    "clips_netego", "suggested_users", "Unknown FeedItem Type");
            // 458 dropped "Unknown FeedItem Type"; the FeedItem parser is the JSON parser that
            // reads the "clips_netego" key. Enum initialisers use that string too, so require
            // the parser method name.
            if (methods.isEmpty()) {
                methods = StringTables.findMethodUsingStrings(bridge,
                        m -> m.name("unsafeParseFromJson"), "clips_netego");
            }
            if (methods.isEmpty()) {
                methods = StringTables.findMethodUsingStrings(bridge, null, "clips_netego", "media_or_ad");
            }
            if (methods.isEmpty()) {
                methods = StringTables.findMethodUsingStrings(bridge, null,
                        "clips_netego", "stories_netego", "bloks_netego");
            }

            if (methods.isEmpty()) {
                ModuleLog.line("(InstaEclipse | HideSuggested): ❌ FeedItem parser not found.");
                FeatureStatusTracker.setMissing("HideSuggestionsInFeed");
                FeatureStatusTracker.setMissing("HideThreadsSuggestions");
                FeatureStatusTracker.setMissing("HideLikedPosts");
                FeatureStatusTracker.setMissing("HidePaidPartnerships");
                return;
            }

            String targetClass = null;
            for (MethodData md : methods) {
                if (hasParserBridge(md.getClassName(), classLoader)) {
                    targetClass = md.getClassName();
                    break;
                }
            }
            if (targetClass == null) {
                ModuleLog.line("(InstaEclipse | HideSuggested): ❌ FeedItem parser not found ("
                        + methods.size() + " candidates without a parser bridge).");
                        FeatureStatusTracker.setMissing("HideSuggestionsInFeed");
                        FeatureStatusTracker.setMissing("HideThreadsSuggestions");
                        FeatureStatusTracker.setMissing("HideLikedPosts");
                        FeatureStatusTracker.setMissing("HidePaidPartnerships");
                return;
            }
            DexKitCache.saveString(CACHE_KEY_PARSER, targetClass);
            hookBridgeMethod(targetClass, classLoader, filterHook);
            markHookedForEnabledFlags();
            ModuleLog.line("(InstaEclipse | HideSuggested): ✅ Hooked: " + targetClass);

        } catch (Throwable t) {
            ModuleLog.line("(InstaEclipse | HideSuggested): ❌ Exception: " + t.getMessage());
        }
    }

    private static void resolveHasLikedGetter(DexKitBridge bridge, ClassLoader classLoader) {
        IgModels.ensure(bridge, classLoader);
        try {
            if (DexKitCache.isCacheValid()) {
                Method cached = DexKitCache.loadMethod(CACHE_KEY_HAS_LIKED, classLoader);
                if (cached != null) { hasLikedGetter = cached; return; }
            }
            for (String owner : new String[]{IgModels.mediaClassName(),
                    "com.instagram.feed.media.LiveTreeMediaDict"}) {
                List<MethodData> found;
                try {
                    found = DexKitQueryCache.findMethod(bridge, FindMethod.create().matcher(MethodMatcher.create()
                            .declaredClass(owner)
                            .usingEqStrings(java.util.List.of("has_liked"))
                            .returnType("java.lang.Boolean")
                            .paramCount(0)));
                } catch (Throwable t) { continue; }
                if (found.size() != 1) continue;
                Method m = found.get(0).getMethodInstance(classLoader);
                m.setAccessible(true);
                hasLikedGetter = m;
                DexKitCache.saveMethod(CACHE_KEY_HAS_LIKED, m);
                ModuleLog.line("(InstaEclipse | HideLiked): ✅ has_liked getter " + owner + "." + m.getName());
                return;
            }
            try {
                Class<?> media = IgModels.mediaClass(classLoader);
                if (media != null && IgModels.accessor(media) != null) {
                    hashedMediaClass = media;
                    ModuleLog.line("(InstaEclipse | HideLiked): ✅ has_liked via " + IgModels.accessor(media).getName() + "(hash)");
                    return;
                }
            } catch (Throwable ignored) {
            }
            ModuleLog.line("(InstaEclipse | HideLiked): ❌ has_liked getter not found");
        } catch (Throwable t) {
            ModuleLog.line("(InstaEclipse | HideLiked): ❌ " + t.getMessage());
        }
    }

    public static boolean isLiked(Object media) {
        Method getter = hasLikedGetter;
        if (media == null) return false;
        if (getter == null) return isLikedHashed(media);
        try {
            Object target = media;
            Class<?> owner = getter.getDeclaringClass();
            if (!owner.isInstance(media)) {
                target = null;
                for (Field f : media.getClass().getDeclaredFields()) {
                    if (!owner.isAssignableFrom(f.getType())) continue;
                    f.setAccessible(true);
                    target = f.get(media);
                    break;
                }
                if (target == null) return false;
            }
            return Boolean.TRUE.equals(getter.invoke(target));
        } catch (Throwable ignored) {
            return false;
        }
    }

    private static boolean isLikedHashed(Object media) {
        Class<?> owner = hashedMediaClass;
        if (owner == null) return false;
        try {
            Object target = media;
            if (!owner.isInstance(media)) {
                target = null;
                for (Field f : media.getClass().getDeclaredFields()) {
                    if (!owner.isAssignableFrom(f.getType())) continue;
                    f.setAccessible(true);
                    target = f.get(media);
                    break;
                }
                if (target == null) return false;
            }
            return Boolean.TRUE.equals(IgModels.readBoolean(target, "has_liked"));
        } catch (Throwable ignored) {
            return false;
        }
    }

    /** True when the class has the bridge parse methods this hook attaches to. */
    private static boolean hasParserBridge(String className, ClassLoader classLoader) {
        try {
            for (Method m : Class.forName(className, false, classLoader).getDeclaredMethods()) {
                if (m.isBridge() && m.getName().equals("unsafeParseFromJson")) return true;
            }
        } catch (Throwable ignored) {
        }
        return false;
    }

    private void hookBridgeMethod(String className, ClassLoader classLoader, XC_MethodHook hook)
            throws ClassNotFoundException {
        Class<?> clazz = Class.forName(className, false, classLoader);
        for (Method m : clazz.getDeclaredMethods()) {
            if (m.isBridge()) {
                XposedBridge.hookMethod(m, hook);
            }
        }
    }

    // Mark the feature(s) as hooked as soon as the filter is successfully attached, rather
    // than waiting for a matching feed item to actually be filtered at runtime. The status
    // toast is built ~1.5s after the main activity's onCreate - whether a suggestion/Threads
    // unit has scrolled into the feed by then is essentially random, so gating the status on
    // that produced a false ❌ even when the hook was installed and working correctly.
    private void markHookedForEnabledFlags() {
        FeatureStatusTracker.setHooked("HideSuggestionsInFeed");
        FeatureStatusTracker.setHooked("HideThreadsSuggestions");
        if (hasLikedGetter != null || hashedMediaClass != null) FeatureStatusTracker.setHooked("HideLikedPosts");
        else FeatureStatusTracker.setMissing("HideLikedPosts");
        if (PaidPartnershipFilter.isReady()) FeatureStatusTracker.setHooked("HidePaidPartnerships");
    }
}
