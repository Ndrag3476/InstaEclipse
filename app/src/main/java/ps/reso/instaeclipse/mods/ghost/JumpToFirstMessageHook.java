package ps.reso.instaeclipse.mods.ghost;

import android.annotation.SuppressLint;
import android.app.Activity;
import android.content.Context;
import android.content.ContextWrapper;
import android.os.Handler;
import android.os.Looper;
import android.view.View;
import android.view.ViewGroup;
import android.view.ViewParent;
import android.widget.Toast;
import android.widget.ViewAnimator;

import java.lang.reflect.Field;
import java.lang.reflect.InvocationHandler;
import java.lang.reflect.Method;
import java.lang.reflect.Proxy;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.HashSet;
import java.util.IdentityHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.WeakHashMap;

import ps.reso.instaeclipse.R;
import ps.reso.instaeclipse.utils.feature.FeatureFlags;
import ps.reso.instaeclipse.utils.feature.FeatureStatusTracker;
import ps.reso.instaeclipse.utils.ghost.CurrentThreadTracker;
import ps.reso.instaeclipse.utils.i18n.I18n;
import ps.reso.instaeclipse.utils.log.ModuleLog;

/**
 * Jump to the first message of a DM thread (#244).
 *
 * <p>Registers a "jump" entry in the thread header menu. Tapping it repeatedly drives the
 * thread's message RecyclerView to its oldest end until Instagram has loaded every older page:
 * each tick steps the list a pixel off its old end and back (Instagram only asks for an older
 * page on a real scroll toward that end, not on a jump), then layout-scrolls to the old-end row.
 * Progress is judged by the adapter's row count and by the oldest loaded message's timestamp,
 * so a page still counts when the list lets its newest rows go. When Instagram's own
 * load-more/retry row is showing at the old end it is tapped; when it stops offering pages and
 * nothing has changed for a while, the first message is scrolled into place at the top.
 *
 * <p>Fail-safe: if no message list can be found, nothing is touched - no synthetic input is
 * ever dispatched into the thread. The list is re-found every tick while its adapter holds
 * no rows yet, and every wait, page, and exit is logged.
 *
 * <p>The host thread screen may run adapter-less: its RecyclerView keeps a layout manager
 * while the visible rows are rendered by a sibling surface, so every adapter count reads
 * zero even though messages are on screen. For that shape the pager drops counting and
 * drives the layout manager to its old end each tick, judging progress by the bound views
 * themselves. Which end is the old end comes from the layout manager's own reversed-layout
 * flag (read generically, never from a class name): reversed layouts put the oldest row at
 * the last index, normal layouts at index 0. Landing proof in that mode is stamp-based -
 * the bound view at the top of the list carries the oldest message stamp seen this run.
 * A first-visible index on its own never counts as proof: on a reversed list, index 0 is
 * the newest side, so it proves the opposite end.
 *
 * <p>On IG 457 the thread screen's fading-edge RecyclerView is only a shell in that mode:
 * the host clears its adapter and puts a full-size ComposeView right after it in the same
 * parent, and the messages are that ComposeView's LazyColumn. When the shell binds no row
 * at all, the pager therefore reaches the Compose lazy list state behind that ComposeView
 * (keyed tag first, then a bounded field-graph search) and drives it to the old-end item
 * (last item on a reversed layout, item 0 otherwise) on every measured tick, judging
 * progress by the visible item keys changing. The counted
 * (adapter) path above is unchanged and always wins when rows are counted. Compose
 * landing proof is judged at finish only and is movement-based (see
 * [composeLandingProof]): a scroll-to-item must have completed (or suspended) this
 * run, the bound top item's identity must have changed from the initial capture in
 * a snapshot taken after such a call, its host row must have distinctly changed
 * from the initial row while its first-visible index moved closer to the old-end
 * target (see [boundRowProgressedTowardOldEnd]), and it must sit at the top of
 * the visible range; when a bound stamp is readable it must also be the oldest
 * bound stamp seen. A host row number (window-relative on IG 457, so the same
 * landing reads row 21 -> 16 from a scrolled-down start and row 0 -> 16 from a
 * fresh open) or a first-visible index on its own never proves landing.
 */
public class JumpToFirstMessageHook {

    private static final Handler MAIN = new Handler(Looper.getMainLooper());

    /** How often the list is driven to its old end and looked at again. */
    private static final long TICK_MS = 450;
    /** Ticks with nothing new in a row before the chat counts as fully loaded. */
    private static final int STALL_TICKS = 24;
    /** The longest a page shown as loading is waited for, in ticks (about a minute). */
    private static final int LOADING_TICKS = (int) (60_000 / TICK_MS);
    /** Taps on Instagram's retry/load-more row before the jump stops asking. */
    private static final int END_TAPS = 3;
    /** Ticks between two of those taps, so Instagram has time to show the page loading. */
    private static final int TAP_GAP = 4;
    /** Pixels the list steps off its old end and back to ask for an older page. */
    private static final int ASK_STEP = 1;
    /** Layout passes a found row is waited for before it is left where the list put it. */
    private static final int TOP_TRIES = 5;
    /** Overall cap for one jump, as before. */
    private static final long CAP_MS = 5 * 60_000L;
    /** Ticks spent re-finding the message list while its adapter holds no rows yet. */
    private static final int LIST_WAIT_TICKS = (int) (60_000 / TICK_MS);
    /** Ticks between progress log lines while waiting, or paging, so a stall is visible. */
    private static final int LIST_LOG_TICKS = 8;
    /** How deep under a row Instagram's old-end row is looked for. */
    private static final int END_DEPTH = 3;

    /** Instagram's row at a chat's old end: a page loading, load more, retry, or nothing more. */
    private static final String LOAD_MORE_CLASS = "com.instagram.ui.widget.loadmore.LoadMoreButton";
    private static final String RECYCLER_VIEW_CLASS = "androidx.recyclerview.widget.RecyclerView";
    /** Compose host classes; their names are retained (not obfuscated) in the host build. */
    private static final String COMPOSE_VIEW_CLASS = "androidx.compose.ui.platform.ComposeView";
    private static final String ANDROID_COMPOSE_VIEW_CLASS = "androidx.compose.ui.platform.AndroidComposeView";
    private static final String LAZY_LIST_STATE_CLASS = "androidx.compose.foundation.lazy.LazyListState";
    /**
     * Keyed tag the host puts its message-list holder on the message ComposeView with
     * (IG 457 dex: the thread binder calls setTag(0x7f0b1329, holder) on the ComposeView
     * it adds after the fading-edge RecyclerView). Accelerator only - the bounded
     * field-graph search below is the generic path and needs no tag id.
     */
    private static final int MESSAGE_LIST_TAG_ID = 2131432233;
    /** Field-graph search bounds, so a miss stays a bounded walk on the main thread. */
    private static final int GRAPH_MAX_NODES = 6000;
    private static final int GRAPH_MAX_DEPTH = 10;
    private static final int GRAPH_MAX_COLLECTION = 256;
    /** Ticks before a ComposeView whose searches missed is searched again. */
    private static final int COMPOSE_RETRY_TICKS = 40;
    private static final int END_NONE = -1;
    private static final int END_EMPTY = 0;
    private static final int END_LOADING = 1;
    private static final int END_MORE = 2;
    private static final int END_RETRY = 3;

    private static int threadHeaderId, actionBarEndId;
    private static volatile Runnable running;

    /** Element class -> its timestamp field (direct, or nested one level down). */
    private static final Map<Class<?>, Field> TIME_FIELDS =
            Collections.synchronizedMap(new WeakHashMap<>());
    private static final Map<Class<?>, Field[]> TIME_NESTED =
            Collections.synchronizedMap(new WeakHashMap<>());
    /** Element classes already known to carry no readable time, so ticks don't rescan them. */
    private static final Set<Class<?>> NO_TIME =
            Collections.synchronizedSet(Collections.newSetFromMap(new WeakHashMap<>()));
    /** Layout-manager class -> its reversed-layout reading, when a method decided it. */
    private static final Map<Class<?>, ReverseInfo> REVERSE_INFOS =
            Collections.synchronizedMap(new WeakHashMap<>());

    public void install() {
        CurrentThreadTracker.addListener((activity, threadId) -> {
            if (!FeatureFlags.jumpToFirstMessage) return;
            final int[] tries = {0};
            MAIN.postDelayed(new Runnable() {
                @Override
                public void run() {
                    if (inject(activity)) return;
                    if (++tries[0] < 15) MAIN.postDelayed(this, 300);
                    else ModuleLog.line("(InstaEclipse | JumpFirst) ⚠️ gave up: header=" + (threadHeaderId != 0 && activity.findViewById(threadHeaderId) != null)
                            + " unsentBtn=" + (activity.getWindow().getDecorView().findViewWithTag("ie_unsent_btn") != null)
                            + " endBtns=" + (actionBarEndId != 0 && activity.findViewById(actionBarEndId) != null));
                }
            }, 300);
        });
        ModuleLog.line("(InstaEclipse | JumpFirst) ✅ installed");
    }

    @SuppressLint("DiscouragedApi")
    /** Returns true once the entry is in the thread menu (or can't be placed in this screen). */
    static boolean inject(Activity a) {
        try {
            if (threadHeaderId == 0) {
                threadHeaderId = a.getResources().getIdentifier("direct_thread_header", "id", a.getPackageName());
                actionBarEndId = a.getResources().getIdentifier("action_bar_end_action_buttons", "id", a.getPackageName());
            }
            View header = threadHeaderId != 0 ? a.findViewById(threadHeaderId) : null;
            // Header may be Compose (457): registration still proceeds - ThreadHeaderMenu
            // falls back to its header long-press gesture when no View button can be placed.
            if (header == null && !ThreadHeaderMenu.has(a, "jump")) {
                if (ThreadHeaderMenu.add(a, "jump", I18n.t(a, R.string.ig_jump_first_message), () -> toggle(a))) {
                    FeatureStatusTracker.setHooked("JumpToFirstMessage");
                    ModuleLog.line("(InstaEclipse | JumpFirst) ✅ added to the thread menu (fallback)");
                }
                return true;
            }
            if (ThreadHeaderMenu.has(a, "jump")) {
                FeatureStatusTracker.setHooked("JumpToFirstMessage");
                return true;
            }
            if (ThreadHeaderMenu.add(a, "jump", I18n.t(a, R.string.ig_jump_first_message), () -> toggle(a))) {
                FeatureStatusTracker.setHooked("JumpToFirstMessage");
                ModuleLog.line("(InstaEclipse | JumpFirst) ✅ added to the thread menu");
            }
            return true;
        } catch (Throwable t) {
            ModuleLog.line("(InstaEclipse | JumpFirst) ⚠️ inject: " + t);
            return true;
        }
    }

    private static void toggle(Activity a) {
        run(a, null);
    }

    /** Jumps to the first message; {@code onDone} runs once it is reached, the list is missing,
     *  or the cap hits - not when the user stops it. Tapping again stops. */
    static void run(Activity a, Runnable onDone) {
        if (running != null) {
            MAIN.removeCallbacks(running);
            running = null;
            if (onDone == null) {
                ModuleLog.line("(InstaEclipse | JumpFirst) jump stopped (tap again)");
                ps.reso.instaeclipse.utils.toast.IeToast.makeText(a, I18n.t(a, R.string.ig_jump_first_stopped), Toast.LENGTH_SHORT).show();
                return;
            }
            // The chat export takes over from a jump that is still going.
        }
        ModuleLog.line("(InstaEclipse | JumpFirst) jump start requested (tap) hasCallback=" + (onDone != null));
        final View decor = a.getWindow().getDecorView();
        PagerRun pager = new PagerRun(a, decor, onDone);
        running = pager;
        MAIN.post(pager);
    }

    /** One jump: drives one list to its old end until nothing older loads, then puts the
     *  first message at the top. One tick per look; the list is re-read every tick. */
    private static final class PagerRun implements Runnable {
        private final Activity activity;
        private final View root;
        private final Runnable onDone;
        private final long startedAt = System.currentTimeMillis();
        private View list;
        private ListSearch lastSearch;
        private boolean hasList;
        private boolean announced;
        private int listWaitTicks;
        /** Which end the oldest message sits at once the rows have shown it: 0 unknown, 1 first row, 2 last row. */
        private int oldSide;
        private int lastCount = -1;
        private long lastOldestStamp;
        private int stalls;
        private int waits;
        private int taps;
        private int lastTapTick = -TAP_GAP;
        private int tickNo;
        private int lastEnd = END_NONE;
        private boolean done;
        /** Whether the current snapshot came from a counted list (adapter rows visible). */
        private boolean counted;
        private boolean countFreeAnnounced;
        private int lastFirstVisible = -1;
        private View lastBoundView;
        private long lastBoundStamp;
        /** Compose lazy-list state found for this run, cached until its view detaches. */
        private Object composeState;
        private View composeView;
        private String composeSource = "none";
        private boolean composeAnnounced;
        private boolean composeBaselineSet;
        private boolean composeScrollDisabled;
        private boolean composeScrollSuspended;
        private String composeScrollMethod = "none";
        private String composeLastScrollLog;
        private int lastComposeFirstVisible = Integer.MIN_VALUE;
        private int lastComposeMinIndex = Integer.MIN_VALUE;
        private String lastComposeFirstKey;
        /** Oldest bound-view stamp seen this run (0 = none read yet); landing compares to it. */
        private long oldestBoundStampSeen;
        /** Host row number of the first Compose top item seen, and the smallest seen since.
         *  The smallest-seen row is diagnostics and the already-at-top check only, never
         *  a landing-proof leg (on a reversed list it latches at the starting row). */
        private int initialComposeRow = -1;
        private int oldestComposeRowSeen = -1;
        /** Initial bound-top capture on the first Compose tick: full key identity,
         *  stamp, first-visible index and scroll method, plus whether the drive
         *  target was already inside the visible range at that moment. Landing
         *  proof compares against this capture; it is never proof on its own. */
        private boolean initialCaptured;
        private String initialComposeKey;
        private int initialComposeFirstVisible = -1;
        private long initialBoundStamp = -1;
        private String initialComposeScrollMethod = "none";
        private boolean composeTargetBoundAtInitial;
        /** A Compose scroll-to-item completed sync or suspended this run, and the
         *  bound top item's identity changed in a snapshot taken after such a call. */
        private boolean composeScrollInvoked;
        private boolean composeBoundChangedAfterScroll;
        /** The bound top row distinctly changed from [initialComposeRow] and the
         *  first-visible index moved closer to the old-end target in a snapshot
         *  taken after such a call (see [boundRowProgressedTowardOldEnd]). */
        private boolean composeBoundRowProgressedAfterScroll;
        /** Count-free layout scroll-to-position succeeded at least once this run. */
        private boolean countFreeScrollInvoked;
        /** Last tick's reversed/target/bound-stamp reading, for terminal lines without a snapshot. */
        private boolean lastReversedKnown;
        private boolean lastReversed;
        private String lastReverseSource = "none";
        private int lastTargetIndex = -1;
        private long lastBoundStampLog;
        /** ComposeViews whose graph search already missed, keyed by identity to tick no. */
        private final Map<View, Integer> composeMissedAtTick = new IdentityHashMap<>();

        PagerRun(Activity activity, View root, Runnable onDone) {
            this.activity = activity;
            this.root = root;
            this.onDone = onDone;
        }

        @Override
        public void run() {
            if (done) {
                ModuleLog.line("(InstaEclipse | JumpFirst) tick ignored: jump already finished");
                return;
            }
            if (running != this) {
                ModuleLog.line("(InstaEclipse | JumpFirst) tick ignored: jump stopped or superseded");
                return;
            }
            if (System.currentTimeMillis() - startedAt > CAP_MS) {
                ModuleLog.line("(InstaEclipse | JumpFirst) ⚠️ jump timed out: ticks=" + tickNo
                        + " count=" + lastCount + " stalls=" + stalls
                        + " reversed=" + reversedLabel(lastReversedKnown, lastReversed)
                        + " reverseSource=" + lastReverseSource
                        + " targetIndex=" + lastTargetIndex + " boundStamp=" + lastBoundStampLog
                        + " initialRow=" + initialComposeRow
                        + " boundRow=" + parseRowFromKey(lastComposeFirstKey)
                        + " scrollInvoked=" + (composeScrollInvoked || countFreeScrollInvoked)
                        + " boundChangedAfterScroll=" + composeBoundChangedAfterScroll
                        + " boundRowProgressedAfterScroll=" + composeBoundRowProgressedAfterScroll
                        + " " + describeSearch());
                if (hasList && list != null) {
                    Snapshot timedOut = acquireSnapshot();
                    finish(timedOut != null ? timedOut : readSnapshot(list), true);
                } else abortNotFound("timed out still waiting for the list");
                return;
            }
            tickNo++;
            Snapshot snap = acquireSnapshot();
            if (snap == null) {
                hasList = false;
                listWaitTicks++;
                if (listWaitTicks == 1 || listWaitTicks % LIST_LOG_TICKS == 0) {
                    ModuleLog.line("(InstaEclipse | JumpFirst) waiting for message list: tick=" + tickNo
                            + " waitedTicks=" + listWaitTicks + " " + describeSearch());
                }
                if (listWaitTicks >= LIST_WAIT_TICKS) {
                    abortNotFound("no usable list after waiting");
                } else {
                    MAIN.postDelayed(this, TICK_MS);
                }
                return;
            }
            lastReversedKnown = snap.reversedKnown;
            lastReversed = snap.reversed;
            lastReverseSource = snap.reverseSource;
            lastTargetIndex = targetIndexFor(snap);
            lastBoundStampLog = snap.boundStamp > 0 ? snap.boundStamp : snap.boundFirstStamp;
            trackBoundStamp(snap.boundStamp);
            trackBoundStamp(snap.boundFirstStamp);
            trackBoundStamp(snap.boundLastStamp);
            if (!hasList) {
                hasList = true;
                listWaitTicks = 0;
                ModuleLog.line("(InstaEclipse | JumpFirst) message list found: class="
                        + list.getClass().getName() + " count=" + snap.count
                        + " countSource=" + snap.countSource + " countFree=" + snap.countFree
                        + " compose=" + snap.composeSource
                        + " composeFirstVisible=" + snap.composeFirstVisible
                        + " lm=" + classNameOf(layoutManagerOf(list))
                        + " reversed=" + reversedLabel(snap.reversedKnown, snap.reversed)
                        + " reverseSource=" + snap.reverseSource
                        + " targetIndex=" + lastTargetIndex
                        + " boundStamp=" + lastBoundStampLog
                        + " adapter=" + snap.adapterClass
                        + " candidates=" + (lastSearch == null ? 0 : lastSearch.candidates)
                        + " nested=" + (lastSearch == null ? 0 : lastSearch.nestedCandidates));
                if (!announced) {
                    announced = true;
                    ps.reso.instaeclipse.utils.toast.IeToast.makeText(activity,
                            I18n.t(activity, R.string.ig_jump_first_loading), Toast.LENGTH_SHORT).show();
                }
            }
            boolean isCounted = snap.count > 0;
            if (isCounted != counted) {
                ModuleLog.line("(InstaEclipse | JumpFirst) list mode changed: counted=" + isCounted
                        + " count=" + snap.count + " countSource=" + snap.countSource
                        + " reversed=" + reversedLabel(snap.reversedKnown, snap.reversed)
                        + " reverseSource=" + snap.reverseSource
                        + " targetIndex=" + lastTargetIndex + " boundStamp=" + lastBoundStampLog);
                counted = isCounted;
            }
            if (isCounted) {
                boolean olderPage = snap.oldestStamp > 0
                        && (lastOldestStamp == 0 || snap.oldestStamp < lastOldestStamp);
                int prevCount = lastCount;
                if (snap.count != lastCount || olderPage) {
                    if (prevCount >= 0 && snap.count != prevCount) {
                        ModuleLog.line("(InstaEclipse | JumpFirst) paging progress: tick=" + tickNo
                                + " count=" + prevCount + "->" + snap.count
                                + " oldestPos=" + snap.oldestPos + " olderPage=" + olderPage);
                    }
                    stalls = 0;
                    waits = 0;
                    taps = 0;
                    lastEnd = END_NONE;
                } else {
                    lastEnd = endState(list);
                    if (lastEnd == END_LOADING && waits < LOADING_TICKS) {
                        waits++;
                    } else if ((lastEnd == END_RETRY || lastEnd == END_MORE) && taps < END_TAPS
                            && tickNo - lastTapTick >= TAP_GAP && pressEnd(list)) {
                        taps++;
                        lastTapTick = tickNo;
                        stalls = 0;
                    } else {
                        stalls++;
                    }
                }
                if (tickNo % LIST_LOG_TICKS == 0 && snap.count == prevCount) {
                    ModuleLog.line("(InstaEclipse | JumpFirst) paging: tick=" + tickNo + " count=" + snap.count
                            + " stalls=" + stalls + " waits=" + waits + " end=" + lastEnd);
                }
            } else if (snap.composeState != null) {
                composeTick(snap);
            } else {
                countFreeTick(snap);
            }
            lastCount = snap.count;
            if (snap.oldestStamp > 0) lastOldestStamp = snap.oldestStamp;
            if (stalls >= STALL_TICKS) {
                boolean stoppedShort = lastEnd == END_LOADING || lastEnd == END_RETRY || lastEnd == END_MORE;
                finish(snap, stoppedShort);
                return;
            }
            if (counted) toOldest(snap);
            MAIN.postDelayed(this, TICK_MS);
        }

        /**
         * One count-free tick: every count source reads zero (an adapter-less host list),
         * so the layout manager is driven to its old end and progress is judged by the
         * bound views - the bound row changing, or its message stamp getting older.
         * The old end is the last index on a reversed layout and index 0 otherwise; with
         * no count known, a reversed tick drives to the farthest visible index it has.
         * The old-end row keeps the counted mode's loading wait and bounded retry taps;
         * a stall for long enough finishes the jump, and landing is then judged only by
         * the topmost bound view's stamp (see [countFreeLandingProof]).
         */
        private void countFreeTick(Snapshot snap) {
            int target = targetIndexFor(snap);
            if (!countFreeAnnounced) {
                countFreeAnnounced = true;
                ModuleLog.line("(InstaEclipse | JumpFirst) count-free fallback engaged: no count source"
                        + " reports rows, driving the layout manager to its old end and judging"
                        + " progress by bound-view stamps reversed="
                        + reversedLabel(snap.reversedKnown, snap.reversed)
                        + " reverseSource=" + snap.reverseSource
                        + " targetIndex=" + target + " boundStamp=" + snap.boundStamp
                        + " (" + describeSearch() + ")");
            }
            if (jumpToPosition(target)) countFreeScrollInvoked = true;
            boolean progressed = false;
            if (snap.firstVisiblePos >= 0 && snap.firstVisiblePos != lastFirstVisible) progressed = true;
            if (snap.boundView != null && snap.boundView != lastBoundView) progressed = true;
            if (snap.boundStamp > 0 && lastBoundStamp > 0 && snap.boundStamp < lastBoundStamp) progressed = true;
            if (snap.firstVisiblePos >= 0) lastFirstVisible = snap.firstVisiblePos;
            if (snap.boundView != null) lastBoundView = snap.boundView;
            if (snap.boundStamp > 0) lastBoundStamp = snap.boundStamp;
            if (progressed) {
                ModuleLog.line("(InstaEclipse | JumpFirst) count-free progress: tick=" + tickNo
                        + " firstVisible=" + snap.firstVisiblePos
                        + " boundStamp=" + snap.boundStamp);
                stalls = 0;
                waits = 0;
                taps = 0;
                lastEnd = END_NONE;
            } else {
                lastEnd = endState(list);
                if (lastEnd == END_LOADING && waits < LOADING_TICKS) {
                    waits++;
                } else if ((lastEnd == END_RETRY || lastEnd == END_MORE) && taps < END_TAPS
                        && tickNo - lastTapTick >= TAP_GAP && pressEnd(list)) {
                    taps++;
                    lastTapTick = tickNo;
                    stalls = 0;
                } else {
                    stalls++;
                }
            }
            if (tickNo % LIST_LOG_TICKS == 0) {
                ModuleLog.line("(InstaEclipse | JumpFirst) count-free paging: tick=" + tickNo
                        + " firstVisible=" + snap.firstVisiblePos
                        + " lastVisible=" + snap.lastVisiblePos
                        + " bound=" + (snap.boundView == null ? "none"
                                : snap.boundView.getClass().getSimpleName())
                        + " boundTop=" + (snap.boundView == null ? -1 : snap.boundView.getTop())
                        + " boundStamp=" + snap.boundStamp
                        + " boundFirstStamp=" + snap.boundFirstStamp
                        + " boundLastStamp=" + snap.boundLastStamp
                        + " oldestBoundStampSeen=" + oldestBoundStampSeen
                        + " reversed=" + reversedLabel(snap.reversedKnown, snap.reversed)
                        + " reverseSource=" + snap.reverseSource
                        + " targetIndex=" + target
                        + " scrollInvoked=" + countFreeScrollInvoked
                        + " stalls=" + stalls + " waits=" + waits + " end=" + lastEnd
                        + " " + describeSearch());
            }
        }

        /**
         * One Compose-list tick: the fading-edge RecyclerView binds no row because the
         * messages are the sibling ComposeView's LazyColumn, so the lazy list state is
         * driven to its old-end item on every measured tick. The old-end
         * item is the last index on a reversed layout and index 0 otherwise (see
         * [targetIndexFor]); with no total known, a reversed tick drives to the farthest
         * visible index it has, stepping toward the end as older pages load. Progress is
         * judged by the visible item keys changing (an older page changes the top item's
         * key). Landing proof is movement-based and judged at finish only (see
         * [composeLandingProof]), never as a per-tick drive gate: the four proof
         * signals can all hold mid-drive as soon as the first older page lands, while
         * stepping to the farthest visible index must continue until the stall check
         * has seen no newer page for a while. Instagram's own older-page loading keys
         * off that same scroll position, so no synthetic input is needed.
         */
        private void composeTick(Snapshot snap) {
            int target = targetIndexFor(snap);
            int boundRow = parseRowFromKey(snap.composeFirstKey);
            snap.composeBoundRow = boundRow;
            if (boundRow >= 0) {
                if (initialComposeRow < 0) initialComposeRow = boundRow;
                if (oldestComposeRowSeen < 0 || boundRow < oldestComposeRowSeen) {
                    oldestComposeRowSeen = boundRow;
                }
            }
            captureInitialCompose(snap, target, boundRow);
            // Movement is only credited to a scroll invoked on an earlier tick:
            // this tick's own drive call happens below, after these latches.
            if (composeScrollInvoked && boundIdentityChanged(snap)) {
                composeBoundChangedAfterScroll = true;
            }
            if (composeScrollInvoked && boundRowProgressedTowardOldEnd(snap)) {
                composeBoundRowProgressedAfterScroll = true;
            }
            if (!composeAnnounced) {
                composeAnnounced = true;
                ModuleLog.line("(InstaEclipse | JumpFirst) compose list engaged: source=" + snap.composeSource
                        + " state=" + snap.composeState.getClass().getName()
                        + " view=" + (composeView == null ? "none" : composeView.getClass().getName())
                        + " reversed=" + reversedLabel(snap.reversedKnown, snap.reversed)
                        + " reverseSource=" + snap.reverseSource
                        + " targetIndex=" + target + " boundStamp=" + snap.boundStamp
                        + " boundRow=" + boundRow
                        + " initialRow=" + initialComposeRow
                        + " initialKey=" + initialComposeKey
                        + " initialBoundStamp=" + initialBoundStamp
                        + " initialFirstVisible=" + initialComposeFirstVisible
                        + " initialScrollMethod=" + initialComposeScrollMethod
                        + " targetBoundAtInitial=" + composeTargetBoundAtInitial
                        + " scrollInvoked=" + composeScrollInvoked
                        + " boundView=none (" + describeSearch() + ")");
            }
            if (!composeScrollDisabled && snap.composeMeasured) {
                driveComposeToFirst(snap, target);
            } else if (!composeScrollDisabled && tickNo % LIST_LOG_TICKS == 0) {
                ModuleLog.line("(InstaEclipse | JumpFirst) compose scroll skipped: state not measured yet"
                        + " firstVisible=" + snap.composeFirstVisible
                        + " visible=" + snap.composeVisibleCount
                        + " reversed=" + reversedLabel(snap.reversedKnown, snap.reversed)
                        + " targetIndex=" + target + " boundStamp=" + snap.boundStamp
                        + " boundRow=" + boundRow);
            }
            boolean progressed = snap.composeFirstVisible != lastComposeFirstVisible
                    || snap.composeMinIndex != lastComposeMinIndex
                    || (snap.composeFirstKey != null
                            && !snap.composeFirstKey.equals(lastComposeFirstKey));
            lastComposeFirstVisible = snap.composeFirstVisible;
            lastComposeMinIndex = snap.composeMinIndex;
            lastComposeFirstKey = snap.composeFirstKey;
            if (!composeBaselineSet) {
                composeBaselineSet = true;
                stalls = 0;
            } else if (progressed) {
                ModuleLog.line("(InstaEclipse | JumpFirst) compose progress: tick=" + tickNo
                        + " firstVisible=" + snap.composeFirstVisible
                        + " minIndex=" + snap.composeMinIndex
                        + " firstKey=" + ps.reso.instaeclipse.utils.log.LogRedact.id(snap.composeFirstKey)
                        + " reversed=" + reversedLabel(snap.reversedKnown, snap.reversed)
                        + " targetIndex=" + target + " boundStamp=" + snap.boundStamp
                        + " boundRow=" + boundRow + " oldestRowSeen=" + oldestComposeRowSeen
                        + " initialRow=" + initialComposeRow
                        + " scrollInvoked=" + composeScrollInvoked
                        + " boundChangedAfterScroll=" + composeBoundChangedAfterScroll
                        + " boundRowProgressedAfterScroll=" + composeBoundRowProgressedAfterScroll);
                stalls = 0;
                waits = 0;
                taps = 0;
                lastEnd = END_NONE;
            } else {
                stalls++;
            }
            if (tickNo % LIST_LOG_TICKS == 0) {
                ModuleLog.line("(InstaEclipse | JumpFirst) compose paging: tick=" + tickNo
                        + " firstVisible=" + snap.composeFirstVisible
                        + " firstOffset=" + snap.composeFirstOffset
                        + " minIndex=" + snap.composeMinIndex + " maxIndex=" + snap.composeMaxIndex
                        + " visible=" + snap.composeVisibleCount + " total=" + snap.composeTotal
                        + " firstKey=" + ps.reso.instaeclipse.utils.log.LogRedact.id(snap.composeFirstKey)
                        + " reversed=" + reversedLabel(snap.reversedKnown, snap.reversed)
                        + " reverseSource=" + snap.reverseSource
                        + " targetIndex=" + target + " boundStamp=" + snap.boundStamp
                        + " boundRow=" + boundRow + " oldestRowSeen=" + oldestComposeRowSeen
                        + " initialRow=" + initialComposeRow
                        + " initialKey=" + initialComposeKey
                        + " scrollInvoked=" + composeScrollInvoked
                        + " boundChangedAfterScroll=" + composeBoundChangedAfterScroll
                        + " boundRowProgressedAfterScroll=" + composeBoundRowProgressedAfterScroll
                        + " scrollMethod=" + composeScrollMethod
                        + " scrollDisabled=" + composeScrollDisabled
                        + " scrollSuspended=" + composeScrollSuspended
                        + " source=" + snap.composeSource
                        + " stalls=" + stalls + " " + describeSearch());
            }
        }

        /**
         * Drives the lazy list state to [targetIndex] through its own suspend scroll
         * method, invoked with a dummy continuation. The host's scroll-to-item block only
         * sets the scroll position and returns, so on a measured list the call completes
         * without suspending; that completion (or a real suspension) is logged from the
         * return value. A suspended or failed call disables Compose scrolling for this
         * run instead of piling up abandoned continuations - the state reads that judge
         * progress and landing stay live either way.
         */
        private void driveComposeToFirst(Snapshot snap, int targetIndex) {
            ScrollOutcome out = scrollLazyListToItem(snap.composeState, targetIndex);
            composeScrollMethod = out.method;
            if (out.completedSync || out.suspended) composeScrollInvoked = true;
            String outcome = "targetIndex=" + targetIndex
                    + " reversed=" + reversedLabel(snap.reversedKnown, snap.reversed)
                    + " boundStamp=" + snap.boundStamp
                    + " boundRow=" + snap.composeBoundRow
                    + " initialRow=" + initialComposeRow
                    + " scrollInvoked=" + composeScrollInvoked
                    + " method=" + out.method + " completedSync=" + out.completedSync
                    + " result=" + out.resultClass + " error=" + out.error;
            if (out.suspended) {
                composeScrollSuspended = true;
                composeScrollDisabled = true;
                ModuleLog.line("(InstaEclipse | JumpFirst) ⚠️ compose scrollToItem(" + targetIndex
                        + ") suspended async: "
                        + outcome + ": not retrying this run, landing judged by state reads only");
                composeLastScrollLog = outcome;
            } else if (out.failed) {
                composeScrollDisabled = true;
                ModuleLog.line("(InstaEclipse | JumpFirst) ⚠️ compose scrollToItem(" + targetIndex
                        + ") failed: " + outcome
                        + ": compose scrolling disabled this run");
                composeLastScrollLog = outcome;
            } else if (!outcome.equals(composeLastScrollLog)) {
                ModuleLog.line("(InstaEclipse | JumpFirst) compose scrollToItem(" + targetIndex + "): " + outcome);
                composeLastScrollLog = outcome;
            }
        }

        /**
         * Attaches the cached (or newly found) Compose lazy-list reading to [snap].
         * The state is re-found only while none is cached or its ComposeView detached
         * (thread closed or recomposed); readings themselves are taken fresh each tick.
         */
        private void attachCompose(Snapshot snap) {
            if (composeState != null && composeView != null
                    && !composeView.isAttachedToWindow()) {
                ModuleLog.line("(InstaEclipse | JumpFirst) compose list detached, re-searching: view="
                        + composeView.getClass().getName());
                composeState = null;
                composeView = null;
                composeSource = "none";
                composeBaselineSet = false;
                lastComposeFirstVisible = Integer.MIN_VALUE;
                lastComposeMinIndex = Integer.MIN_VALUE;
                lastComposeFirstKey = null;
            }
            if (composeState == null) {
                ComposeHit hit = findComposeList(root, list, composeMissedAtTick, tickNo);
                if (hit == null) return;
                composeState = hit.state;
                composeView = hit.view;
                composeSource = hit.source;
            }
            ComposeInfo info = readComposeInfo(composeState);
            snap.composeState = composeState;
            snap.composeSource = composeSource;
            snap.composeFirstVisible = info.firstVisible;
            snap.composeFirstOffset = info.firstOffset;
            snap.composeFirstSource = info.firstVisibleSource;
            snap.composeMinIndex = info.minIndex;
            snap.composeMaxIndex = info.maxIndex;
            snap.composeVisibleCount = info.visibleCount;
            snap.composeTotal = info.total;
            snap.composeFirstKey = info.firstKey;
            snap.composeMeasured = info.measured;
        }

        /**
         * Re-finds the message list under [root] and reads it. A counted candidate (some
         * count source holds rows) always wins the tick. When none does but a candidate
         * with a layout manager exists, that biggest candidate serves a count-free
         * snapshot instead of stalling the pager in the wait. Null only when no candidate
         * with a layout manager exists at all, so the caller waits and searches again.
         */
        private Snapshot acquireSnapshot() {
            lastSearch = searchMessageList(root, activity);
            if (lastSearch.list == null) {
                if (lastSearch.biggest == null || layoutManagerOf(lastSearch.biggest) == null) {
                    if (hasList) {
                        ModuleLog.line("(InstaEclipse | JumpFirst) message list lost, re-searching: "
                                + lastSearch.describe());
                        list = null;
                    }
                    return null;
                }
                list = lastSearch.biggest;
                Snapshot snap = readCountFreeSnapshot(list);
                // Bound-view precedence: the Compose list behind the shell is used only
                // when the host RecyclerView binds no first row at all (its adapter-less
                // shell shape). A bound first row keeps the count-free path above.
                if (snap.boundFirstView == null) attachCompose(snap);
                return snap;
            }
            list = lastSearch.list;
            return readSnapshot(list);
        }

        /** Terminal exit when no usable list appeared: logged, callback runs, thread untouched. */
        private void abortNotFound(String reason) {
            if (done) {
                ModuleLog.line("(InstaEclipse | JumpFirst) abort ignored: jump already finished");
                return;
            }
            done = true;
            list = null;
            hasList = false;
            if (running == this) running = null;
            ModuleLog.line("(InstaEclipse | JumpFirst) ⚠️ message list not found: not jumping (" + reason
                    + ", waitedTicks=" + listWaitTicks
                    + ", reversed=" + reversedLabel(lastReversedKnown, lastReversed)
                    + " reverseSource=" + lastReverseSource
                    + " targetIndex=" + lastTargetIndex + " boundStamp=" + lastBoundStampLog
                    + " initialRow=" + initialComposeRow
                    + " boundRow=" + parseRowFromKey(lastComposeFirstKey)
                    + " scrollInvoked=" + (composeScrollInvoked || countFreeScrollInvoked)
                    + " boundChangedAfterScroll=" + composeBoundChangedAfterScroll
                    + " boundRowProgressedAfterScroll=" + composeBoundRowProgressedAfterScroll
                    + ", " + describeSearch() + ")");
            if (onDone != null) onDone.run();
        }

        private void finish(Snapshot snap, boolean stoppedShort) {
            if (done) {
                ModuleLog.line("(InstaEclipse | JumpFirst) finish ignored: jump already finished");
                return;
            }
            done = true;
            if (running == this) running = null;
            int target = targetIndexFor(snap);
            long boundStamp = snap.boundStamp > 0 ? snap.boundStamp : snap.boundFirstStamp;
            int position = snap.oldestPos >= 0 ? snap.oldestPos : oldEndPos(snap);
            String landing = "none";
            if (snap.count > 0 && position >= 0) {
                landing = "countedStampMin";
                boolean scrolled = jumpToPosition(position);
                alignTop(position, snap.messageRows);
                ModuleLog.line("(InstaEclipse | JumpFirst) jump landed: position=" + position
                        + " scrolled=" + scrolled
                        + " reversed=" + reversedLabel(snap.reversedKnown, snap.reversed)
                        + " reverseSource=" + snap.reverseSource
                        + " targetIndex=" + target + " boundStamp=" + boundStamp
                        + " initialRow=" + initialComposeRow
                        + " boundRow=" + snap.composeBoundRow
                        + " scrollInvoked=" + (composeScrollInvoked || countFreeScrollInvoked)
                        + " boundChangedAfterScroll=" + composeBoundChangedAfterScroll
                        + " boundRowProgressedAfterScroll=" + composeBoundRowProgressedAfterScroll
                        + " oldestStamp=" + snap.oldestStamp);
            } else if (snap.composeState != null) {
                int boundRow = parseRowFromKey(snap.composeFirstKey);
                snap.composeBoundRow = boundRow;
                if (boundRow >= 0 && oldestComposeRowSeen < 0) oldestComposeRowSeen = boundRow;
                captureInitialCompose(snap, target, boundRow);
                if (composeScrollInvoked && boundIdentityChanged(snap)) {
                    composeBoundChangedAfterScroll = true;
                }
                if (composeScrollInvoked && boundRowProgressedTowardOldEnd(snap)) {
                    composeBoundRowProgressedAfterScroll = true;
                }
                if (composeLandingProof(snap)) {
                    landing = "proof";
                    ModuleLog.line("(InstaEclipse | JumpFirst) compose landing proof: state="
                            + snap.composeState.getClass().getName()
                            + " source=" + snap.composeSource
                            + " firstVisible=" + snap.composeFirstVisible
                            + " visible=" + snap.composeVisibleCount
                            + " total=" + snap.composeTotal
                            + " firstKey=" + ps.reso.instaeclipse.utils.log.LogRedact.id(snap.composeFirstKey)
                            + " reversed=" + reversedLabel(snap.reversedKnown, snap.reversed)
                            + " reverseSource=" + snap.reverseSource
                            + " targetIndex=" + target + " boundStamp=" + boundStamp
                            + " boundRow=" + boundRow + " oldestRowSeen=" + oldestComposeRowSeen
                            + " initialRow=" + initialComposeRow
                            + " initialKey=" + initialComposeKey
                            + " initialBoundStamp=" + initialBoundStamp
                            + " initialFirstVisible=" + initialComposeFirstVisible
                            + " scrollInvoked=" + composeScrollInvoked
                            + " boundChangedAfterScroll=" + composeBoundChangedAfterScroll
                            + " boundRowProgressedAfterScroll=" + composeBoundRowProgressedAfterScroll
                            + " scrollMethod=" + composeScrollMethod);
                } else if (composeAlreadyAtTop(snap)) {
                    landing = "alreadyTopNoTravel";
                    ModuleLog.line("(InstaEclipse | JumpFirst) compose already at first message"
                            + " (no travel needed): state="
                            + snap.composeState.getClass().getName()
                            + " source=" + snap.composeSource
                            + " firstVisible=" + snap.composeFirstVisible
                            + " visible=" + snap.composeVisibleCount
                            + " total=" + snap.composeTotal
                            + " firstKey=" + ps.reso.instaeclipse.utils.log.LogRedact.id(snap.composeFirstKey)
                            + " reversed=" + reversedLabel(snap.reversedKnown, snap.reversed)
                            + " reverseSource=" + snap.reverseSource
                            + " targetIndex=" + target + " boundStamp=" + boundStamp
                            + " boundRow=" + boundRow + " oldestRowSeen=" + oldestComposeRowSeen
                            + " initialRow=" + initialComposeRow
                            + " initialKey=" + initialComposeKey
                            + " initialBoundStamp=" + initialBoundStamp
                            + " initialFirstVisible=" + initialComposeFirstVisible
                            + " scrollInvoked=" + composeScrollInvoked
                            + " boundChangedAfterScroll=" + composeBoundChangedAfterScroll
                            + " boundRowProgressedAfterScroll=" + composeBoundRowProgressedAfterScroll
                            + " scrollMethod=" + composeScrollMethod
                            + " (not a landing proof)");
                } else {
                    ModuleLog.line("(InstaEclipse | JumpFirst) ⚠️ compose finish without landing proof:"
                            + " firstVisible=" + snap.composeFirstVisible
                            + " minIndex=" + snap.composeMinIndex
                            + " visible=" + snap.composeVisibleCount
                            + " scrollMethod=" + composeScrollMethod
                            + " scrollDisabled=" + composeScrollDisabled
                            + " scrollSuspended=" + composeScrollSuspended
                            + " reversed=" + reversedLabel(snap.reversedKnown, snap.reversed)
                            + " reverseSource=" + snap.reverseSource
                            + " targetIndex=" + target + " boundStamp=" + boundStamp
                            + " boundRow=" + boundRow + " oldestRowSeen=" + oldestComposeRowSeen
                            + " initialRow=" + initialComposeRow
                            + " initialKey=" + initialComposeKey
                            + " initialBoundStamp=" + initialBoundStamp
                            + " initialFirstVisible=" + initialComposeFirstVisible
                            + " scrollInvoked=" + composeScrollInvoked
                            + " boundChangedAfterScroll=" + composeBoundChangedAfterScroll
                            + " boundRowProgressedAfterScroll=" + composeBoundRowProgressedAfterScroll
                            + " source=" + snap.composeSource + " (no landing proof)");
                }
            } else if (snap.countFree) {
                View topView = topmostBoundView(snap);
                long topStamp = topView == null ? 0 : stampOfBoundView(list, topView);
                if (countFreeLandingProof(snap)) {
                    landing = "countFreeStampMin";
                    int alignPos = snap.reversedKnown && snap.reversed
                            ? snap.lastVisiblePos : 0;
                    if (alignPos >= 0) alignTop(alignPos, snap.messageRows);
                    ModuleLog.line("(InstaEclipse | JumpFirst) count-free landing proof: bound top view="
                            + topView.getClass().getSimpleName()
                            + " top=" + topView.getTop()
                            + " stamp=" + topStamp
                            + " oldestBoundStampSeen=" + oldestBoundStampSeen
                            + " reversed=" + reversedLabel(snap.reversedKnown, snap.reversed)
                            + " reverseSource=" + snap.reverseSource
                            + " targetIndex=" + target + " boundStamp=" + boundStamp
                            + " initialRow=" + initialComposeRow
                            + " boundRow=" + snap.composeBoundRow
                            + " scrollInvoked=" + countFreeScrollInvoked
                            + " firstVisible=" + snap.firstVisiblePos);
                } else {
                    ModuleLog.line("(InstaEclipse | JumpFirst) ⚠️ count-free finish without stamp landing"
                            + " proof: topView=" + (topView == null ? "none"
                                    : topView.getClass().getSimpleName())
                            + " topStamp=" + topStamp
                            + " oldestBoundStampSeen=" + oldestBoundStampSeen
                            + " firstVisible=" + snap.firstVisiblePos
                            + " reversed=" + reversedLabel(snap.reversedKnown, snap.reversed)
                            + " reverseSource=" + snap.reverseSource
                            + " targetIndex=" + target + " boundStamp=" + boundStamp
                            + " initialRow=" + initialComposeRow
                            + " boundRow=" + snap.composeBoundRow
                            + " scrollInvoked=" + countFreeScrollInvoked
                            + " (no landing proof)");
                }
            }
            ModuleLog.line("(InstaEclipse | JumpFirst) jump finished: count=" + snap.count
                    + " firstPos=" + snap.oldestPos + " stoppedShort=" + stoppedShort
                    + " countSource=" + snap.countSource + " countFree=" + snap.countFree
                    + " landing=" + landing
                    + " reversed=" + reversedLabel(snap.reversedKnown, snap.reversed)
                    + " reverseSource=" + snap.reverseSource
                    + " targetIndex=" + target + " boundStamp=" + boundStamp
                    + " initialBoundStamp=" + initialBoundStamp
                    + " oldestBoundStampSeen=" + oldestBoundStampSeen
                    + " boundRow=" + snap.composeBoundRow
                    + " oldestRowSeen=" + oldestComposeRowSeen
                    + " initialRow=" + initialComposeRow
                    + " initialKey=" + initialComposeKey
                    + " initialFirstVisible=" + initialComposeFirstVisible
                    + " scrollInvoked=" + (composeScrollInvoked || countFreeScrollInvoked)
                    + " boundChangedAfterScroll=" + composeBoundChangedAfterScroll
                    + " boundRowProgressedAfterScroll=" + composeBoundRowProgressedAfterScroll
                    + " composeFirstVisible=" + snap.composeFirstVisible
                    + " composeSource=" + snap.composeSource
                    + " " + describeSearch());
            ps.reso.instaeclipse.utils.toast.IeToast.makeText(activity,
                    I18n.t(activity, stoppedShort ? R.string.ig_jump_first_stopped : R.string.ig_jump_first_done),
                    Toast.LENGTH_SHORT).show();
            if (onDone != null) onDone.run();
        }

        private void trackBoundStamp(long stamp) {
            if (stamp > 0 && (oldestBoundStampSeen == 0 || stamp < oldestBoundStampSeen)) {
                oldestBoundStampSeen = stamp;
            }
        }

        /** This snapshot's layout direction, falling back to a fresh manager reading. */
        private boolean reversedOf(Snapshot snap) {
            if (snap.reversedKnown) return snap.reversed;
            return isReversed();
        }

        /**
         * The old-end index to drive to. Counted rows latch their side from the stamps
         * themselves ([oldEndPos]); a Compose list uses its total when known and steps
         * to the farthest visible index on a reversed layout when it is not; a
         * count-free list steps to its farthest visible index the same way. Normal
         * layouts target index 0 in every mode.
         */
        private int targetIndexFor(Snapshot snap) {
            if (snap.count > 0) return oldEndPos(snap);
            boolean reversed = reversedOf(snap);
            if (snap.composeState != null) {
                if (!reversed) return 0;
                if (snap.composeTotal > 0) return snap.composeTotal - 1;
                return Math.max(snap.composeMaxIndex, 0);
            }
            if (snap.countFree) {
                if (!reversed) return 0;
                return Math.max(snap.lastVisiblePos, 0);
            }
            return -1;
        }

        /** Snapshot's bound stamp: the bound view's stamp, else the first bound view's. */
        private long boundStampOfSnapshot(Snapshot snap) {
            return snap.boundStamp > 0 ? snap.boundStamp : snap.boundFirstStamp;
        }

        /**
         * Captures the run's initial bound-top state once: full first key identity,
         * host row, bound stamp, first-visible index and scroll method, and whether
         * the drive target already sat inside the visible range. Later proof and
         * already-at-top judgements compare against this capture only.
         */
        private void captureInitialCompose(Snapshot snap, int target, int boundRow) {
            if (initialCaptured) return;
            if (snap.composeFirstKey == null && boundRow < 0) return;
            initialCaptured = true;
            initialComposeKey = snap.composeFirstKey;
            if (boundRow >= 0) initialComposeRow = boundRow;
            initialComposeFirstVisible = snap.composeFirstVisible;
            initialBoundStamp = boundStampOfSnapshot(snap);
            initialComposeScrollMethod = composeScrollMethod;
            composeTargetBoundAtInitial = snap.composeMinIndex >= 0
                    && target >= snap.composeMinIndex && target <= snap.composeMaxIndex;
        }

        /**
         * Whether this snapshot's bound first item differs from the initial capture:
         * full key identity first (the key carries the message id, which is global
         * even when its row number is window-relative), else bound stamp, else row.
         */
        private boolean boundIdentityChanged(Snapshot snap) {
            if (initialComposeKey != null && snap.composeFirstKey != null) {
                return !snap.composeFirstKey.equals(initialComposeKey);
            }
            long stamp = boundStampOfSnapshot(snap);
            if (initialBoundStamp > 0 && stamp > 0) return stamp != initialBoundStamp;
            int row = parseRowFromKey(snap.composeFirstKey);
            return initialComposeRow >= 0 && row >= 0 && row != initialComposeRow;
        }

        /**
         * Whether this snapshot's bound top row has progressed toward the old end
         * from the initial capture. The host row number is window-relative on
         * device, so it has no fixed direction against the initial row: the same
         * genuine landing reads row 21 -> 16 from a scrolled-down start (through
         * 10 -> 18) and row 0 -> 16 from a fresh open (through 10 -> 18), so
         * row > initial passes only the fresh landing and row < initial only the
         * scrolled-down one. Progress therefore keeps the row leg as a distinct
         * row change and judges direction in compose index space, by the
         * first-visible index sitting strictly closer to the old-end target
         * ([targetIndexFor]) than the initial capture did:
         *
         *   reversed=true  (oldest = last index; target = total - 1 when a total
         *                   is known, else the farthest visible index):
         *                   row != initialRow AND
         *                   |firstVisible - target| < |initialFirstVisible - target|
         *                   (device landings: |17 - 27| < |0 - 27| from both starts;
         *                   already at the oldest window: row and firstVisible
         *                   unchanged, so progress stays false)
         *   reversed=false (oldest = index 0; target = 0):
         *                   row != initialRow AND
         *                   |firstVisible - 0| < |initialFirstVisible - 0|
         *                   (the first-visible index moved down toward index 0)
         *
         * One rule for both layouts: distance to the old-end target shrank.
         * Unreadable or unchanged rows, an unreadable initial or current
         * first-visible index, an unreadable target, or a layout direction that
         * cannot be read never count as progress. The bound stamp is not a
         * progress signal here: on device it reads 0 on every tick, and where it
         * is readable [composeLandingProof] already requires it to equal the
         * oldest bound stamp seen while [boundIdentityChanged] already falls
         * back to it when no key reads. No row number and no first-visible index
         * proves landing on this leg alone; it is only one of the four legs in
         * [composeLandingProof].
         */
        private boolean boundRowProgressedTowardOldEnd(Snapshot snap) {
            int row = parseRowFromKey(snap.composeFirstKey);
            if (row < 0 || initialComposeRow < 0 || row == initialComposeRow) return false;
            boolean known = snap.reversedKnown;
            boolean reversed = snap.reversed;
            if (!known) {
                ReverseInfo info = reverseInfoOf(layoutManagerOf(list));
                known = info.known;
                reversed = info.reversed;
            }
            if (!known) return false;
            if (initialComposeFirstVisible < 0 || snap.composeFirstVisible < 0) return false;
            if (reversed) {
                int target = targetIndexFor(snap);
                if (target < 0) return false;
                return Math.abs(snap.composeFirstVisible - target)
                        < Math.abs(initialComposeFirstVisible - target);
            }
            return Math.abs(snap.composeFirstVisible)
                    < Math.abs(initialComposeFirstVisible);
        }

        /**
         * Compose landing proof, judged at finish only. All four legs must hold:
         * a scroll-to-item was invoked this run (completed sync or suspended);
         * the bound top item's identity changed from the initial capture in a
         * snapshot taken after such an invocation, and the top item in this
         * snapshot is still that changed item; its host row distinctly changed
         * from the initial row while its first-visible index moved closer to the
         * old-end target (see [boundRowProgressedTowardOldEnd]); and that item
         * is the top of the visible range. When a bound stamp is readable on
         * both sides it must additionally be the oldest bound stamp seen this
         * run; an unreadable stamp (0) never blocks proof. The smallest row
         * seen this run is deliberately not a leg: host rows are window-relative
         * and oscillate during the drive, so the minimum (or any fixed direction
         * against the initial row) depends on the starting row -- a fresh open
         * starts at row 0 and a scrolled-down start at row 21, yet both land on
         * row 16. The first item's pixel offset is not a leg either: on device
         * it read 0 at the newest end and hundreds of pixels at the landed
         * oldest end, so it cannot separate the two ends. No row number and no
         * first-visible index proves landing on its own: row 0 or
         * firstVisible == 0 with distance to a reversed target unchanged is no
         * progress, and every leg above must hold for the proof line to print.
         */
        private boolean composeLandingProof(Snapshot snap) {
            if (!composeScrollInvoked) return false;
            if (!initialCaptured || !composeBoundChangedAfterScroll
                    || !boundIdentityChanged(snap)) return false;
            if (!composeBoundRowProgressedAfterScroll
                    || !boundRowProgressedTowardOldEnd(snap)) return false;
            if (snap.composeVisibleCount <= 0 || snap.composeMinIndex < 0
                    || snap.composeFirstVisible != snap.composeMinIndex) return false;
            long stamp = boundStampOfSnapshot(snap);
            return stamp <= 0 || oldestBoundStampSeen <= 0
                    || stamp == oldestBoundStampSeen;
        }

        /**
         * Already at the first message, judged at finish only (never a landing
         * proof): the bound top item never changed from the initial capture, no
         * older row or stamp ever arrived this run, and the drive target was
         * already bound at capture. With no readable total or bound stamp this
         * cannot by itself separate that case from a window that never moved;
         * the landing frame comparison is the arbiter there.
         */
        private boolean composeAlreadyAtTop(Snapshot snap) {
            if (!initialCaptured) return false;
            if (boundIdentityChanged(snap)) return false;
            if (initialComposeRow >= 0 && oldestComposeRowSeen >= 0
                    && oldestComposeRowSeen < initialComposeRow) return false;
            if (initialBoundStamp > 0 && oldestBoundStampSeen > 0
                    && oldestBoundStampSeen < initialBoundStamp) return false;
            return composeTargetBoundAtInitial;
        }

        /** The visually topmost bound row among the count-free probe views, or null. */
        private View topmostBoundView(Snapshot snap) {
            View top = null;
            View[] views = {snap.boundView, snap.boundFirstView, snap.boundLastView};
            for (View view : views) {
                if (view != null && (top == null || view.getTop() < top.getTop())) top = view;
            }
            return top;
        }

        /**
         * Count-free landing proof: the topmost bound view sits at the top of the list
         * and carries the oldest bound-view stamp seen this run. No stamp, no proof.
         */
        private boolean countFreeLandingProof(Snapshot snap) {
            View top = topmostBoundView(snap);
            if (top == null || list == null) return false;
            long stamp = stampOfBoundView(list, top);
            if (stamp <= 0 || oldestBoundStampSeen <= 0 || stamp != oldestBoundStampSeen) {
                return false;
            }
            return top.getTop() - list.getPaddingTop() <= 0;
        }

        /** The row at the old end: the end the oldest message sits toward, else the end the
         *  layout puts it at. Latched once the rows themselves have shown it. */
        private int oldEndPos(Snapshot snap) {
            if (snap.count <= 0) return -1;
            if (oldSide == 0 && snap.oldestPos >= 0 && snap.newestPos >= 0
                    && snap.oldestPos != snap.newestPos) {
                oldSide = snap.oldestPos < snap.newestPos ? 1 : 2;
            }
            if (oldSide != 0) return oldSide == 1 ? 0 : snap.count - 1;
            return reversedOf(snap) ? snap.count - 1 : 0;
        }

        private boolean isReversed() {
            ReverseInfo info = reverseInfoOf(layoutManager());
            return info.known && info.reversed;
        }

        /**
         * Asks Instagram for an older page if the list is at its old end, then scrolls it there.
         * Instagram requests an older page only from a scroll that moves toward the old end with
         * that end's row on screen; sitting at the end leaves no room to move that way, so the
         * list steps off the end and straight back before the layout jump.
         */
        private void toOldest(Snapshot snap) {
            try {
                int end = oldEndPos(snap);
                if (end < 0) {
                    ModuleLog.line("(InstaEclipse | JumpFirst) ⚠️ toOldest skipped: no old end (count=" + snap.count + ")");
                    return;
                }
                int toward = end == 0 ? -ASK_STEP : ASK_STEP;
                list.scrollBy(0, -toward);
                list.scrollBy(0, toward);
                jumpToPosition(end);
            } catch (Throwable t) {
                ModuleLog.line("(InstaEclipse | JumpFirst) ⚠️ toOldest: " + t);
            }
        }

        private boolean jumpToPosition(int position) {
            try {
                Object manager = layoutManager();
                if (manager == null) {
                    ModuleLog.line("(InstaEclipse | JumpFirst) ⚠️ scrollToPosition skipped: no layout manager");
                    return false;
                }
                manager.getClass().getMethod("scrollToPosition", int.class).invoke(manager, position);
                return true;
            } catch (Throwable t) {
                ModuleLog.line("(InstaEclipse | JumpFirst) ⚠️ scrollToPosition: " + t);
                return false;
            }
        }

        /**
         * Scrolls [position]'s row, with the rows right above it that hold no message (a date
         * stamp, the chat's start), to the top of the list. Retried over a few layout passes
         * while the list hasn't laid the row out yet.
         */
        private void alignTop(final int position, final Set<Integer> messageRows) {
            MAIN.post(new Runnable() {
                private int tries = TOP_TRIES;

                @Override
                public void run() {
                    boolean aligned = alignTopOnce(position, messageRows);
                    if (!aligned && --tries > 0) MAIN.post(this);
                    else if (!aligned) ModuleLog.line("(InstaEclipse | JumpFirst) ⚠️ align top gave up: position=" + position);
                }
            });
        }

        private boolean alignTopOnce(int position, Set<Integer> messageRows) {
            try {
                Object manager = layoutManager();
                if (manager == null) {
                    ModuleLog.line("(InstaEclipse | JumpFirst) ⚠️ align top skipped: no layout manager");
                    return true;
                }
                Method find = manager.getClass().getMethod("findViewByPosition", int.class);
                View row = (View) find.invoke(manager, position);
                if (row == null) return false;
                // Which way the rows above run depends on the layout; read it off the screen.
                int step = 0;
                for (int side : new int[]{1, -1}) {
                    View next = (View) find.invoke(manager, position + side);
                    if (next != null && next.getTop() < row.getTop()) {
                        step = side;
                        break;
                    }
                }
                View top = row;
                if (step != 0) {
                    for (int at = position + step; !messageRows.contains(at); at += step) {
                        View above = (View) find.invoke(manager, at);
                        if (above == null || above.getTop() >= top.getTop()) break;
                        top = above;
                    }
                }
                int by = top.getTop() - list.getPaddingTop();
                if (by != 0) list.scrollBy(0, by);
            } catch (Throwable t) {
                ModuleLog.line("(InstaEclipse | JumpFirst) ⚠️ align top: " + t);
            }
            return true;
        }

        private Object layoutManager() {
            return layoutManagerOf(list);
        }

        /** The last search as one diagnostic line: candidates, best and biggest counts, and
         *  the biggest candidate's layout manager and adapter classes. */
        private String describeSearch() {
            return lastSearch == null ? new ListSearch().describe() : lastSearch.describe();
        }
    }

    /** What one look at the list found: its row count, and the oldest/newest loaded messages
     *  with the rows that hold them. Stamps are 0 and positions -1 when they can't be read. */
    private static final class Snapshot {
        int count;
        String countSource = "none";
        String adapterClass = "none";
        long oldestStamp;
        int oldestPos = -1;
        long newestStamp;
        int newestPos = -1;
        final Set<Integer> messageRows = new HashSet<>();
        /** Layout direction of the list's manager, read generically (see [reverseInfoOf]). */
        boolean reversedKnown;
        boolean reversed;
        String reverseSource = "none";
        /** Count-free probe fields, filled only by [readCountFreeSnapshot]. */
        boolean countFree;
        int firstVisiblePos = -1;
        int lastVisiblePos = -1;
        View boundView;
        View boundFirstView;
        View boundLastView;
        long boundStamp;
        long boundFirstStamp;
        long boundLastStamp;
        /** Compose lazy-list probe fields, filled only when a state was attached. */
        Object composeState;
        String composeSource = "none";
        int composeFirstVisible = -1;
        int composeFirstOffset = -1;
        String composeFirstSource = "none";
        int composeMinIndex = -1;
        int composeMaxIndex = -1;
        int composeVisibleCount;
        int composeTotal = -1;
        String composeFirstKey;
        boolean composeMeasured;
        /** Host row number parsed from the top item's key, or -1 when unreadable. */
        int composeBoundRow = -1;
    }

    private static Snapshot readSnapshot(View list) {
        Snapshot snap = new Snapshot();
        try {
            CountInfo info = countInfoOf(list);
            Object adapter = info.adapter;
            snap.count = info.count;
            snap.countSource = info.source;
            snap.adapterClass = classNameOf(info.adapter);
            ReverseInfo reverse = reverseInfoOf(layoutManagerOf(list));
            snap.reversedKnown = reverse.known;
            snap.reversed = reverse.reversed;
            snap.reverseSource = reverse.source;
            if (adapter == null || snap.count <= 0) return snap;
            List<?> items = itemListOf(adapter, snap.count);
            if (items == null) return snap;
            int n = Math.min(items.size(), snap.count);
            for (int i = 0; i < n; i++) {
                Object element = items.get(i);
                if (element == null) continue;
                long stamp = stampOf(element);
                if (stamp <= 0) continue;
                snap.messageRows.add(i);
                if (snap.oldestPos < 0 || stamp < snap.oldestStamp) {
                    snap.oldestStamp = stamp;
                    snap.oldestPos = i;
                }
                if (snap.newestPos < 0 || stamp > snap.newestStamp) {
                    snap.newestStamp = stamp;
                    snap.newestPos = i;
                }
            }
        } catch (Throwable t) {
            // What was found so far stands.
            ModuleLog.line("(InstaEclipse | JumpFirst) ⚠️ readSnapshot: " + t);
        }
        return snap;
    }

    /**
     * A count-free look at [list]: no count source reports rows, so the layout manager's
     * visible range and the views bound at the first visible position and at position 0
     * carry the progress signal. Stamps come from the bound rows' holders when they can
     * be read; unreadable stamps stay 0 and the positions/views alone judge progress.
     */
    private static Snapshot readCountFreeSnapshot(View list) {
        Snapshot snap = new Snapshot();
        snap.countFree = true;
        try {
            CountInfo info = countInfoOf(list);
            snap.count = info.count;
            snap.countSource = info.source;
            snap.adapterClass = classNameOf(info.adapter);
            Object manager = layoutManagerOf(list);
            if (manager == null) return snap;
            ReverseInfo reverse = reverseInfoOf(manager);
            snap.reversedKnown = reverse.known;
            snap.reversed = reverse.reversed;
            snap.reverseSource = reverse.source;
            snap.firstVisiblePos = visiblePositionOf(manager, "findFirstVisibleItemPosition");
            snap.lastVisiblePos = visiblePositionOf(manager, "findLastVisibleItemPosition");
            int boundPos = snap.firstVisiblePos >= 0 ? snap.firstVisiblePos : 0;
            snap.boundView = findViewByPositionOf(manager, boundPos);
            snap.boundFirstView = findViewByPositionOf(manager, 0);
            snap.boundLastView = snap.lastVisiblePos >= 0
                    ? findViewByPositionOf(manager, snap.lastVisiblePos) : null;
            snap.boundStamp = stampOfBoundView(list, snap.boundView);
            snap.boundFirstStamp = snap.boundFirstView == snap.boundView
                    ? snap.boundStamp : stampOfBoundView(list, snap.boundFirstView);
            snap.boundLastStamp = snap.boundLastView == null || snap.boundLastView == snap.boundView
                    ? snap.boundStamp : stampOfBoundView(list, snap.boundLastView);
        } catch (Throwable t) {
            ModuleLog.line("(InstaEclipse | JumpFirst) ⚠️ readCountFreeSnapshot: " + t);
        }
        return snap;
    }

    /** A layout manager's first/last visible item position by method name, or -1. */
    private static int visiblePositionOf(Object manager, String method) {
        try {
            Object value = manager.getClass().getMethod(method).invoke(manager);
            return value instanceof Number ? ((Number) value).intValue() : -1;
        } catch (Throwable ignored) {
            return -1;
        }
    }

    /** The view bound at [position], or null when the layout manager has none bound. */
    private static View findViewByPositionOf(Object manager, int position) {
        try {
            Object value = manager.getClass()
                    .getMethod("findViewByPosition", int.class).invoke(manager, position);
            return value instanceof View ? (View) value : null;
        } catch (Throwable ignored) {
            return null;
        }
    }

    /** A bound row's message stamp via its holder, best effort; 0 when unreadable. */
    private static long stampOfBoundView(View list, View bound) {
        if (bound == null) return 0;
        try {
            Object holder = list.getClass().getMethod("getChildViewHolder", View.class)
                    .invoke(list, bound);
            return holder == null ? 0 : stampOf(holder);
        } catch (Throwable ignored) {
            return 0;
        }
    }

    /** A lazy list state found behind a ComposeView, with how it was reached. */
    private static final class ComposeHit {
        View view;
        Object state;
        String source = "none";
    }

    /** One reading of a lazy list state: measured layout, visible range, first key. */
    private static final class ComposeInfo {
        boolean measured;
        int firstVisible = -1;
        int firstOffset = -1;
        String firstVisibleSource = "none";
        int minIndex = -1;
        int maxIndex = -1;
        int visibleCount;
        int total = -1;
        String firstKey;
    }

    /** Outcome of one reflective scroll-to-item call on a lazy list state. */
    private static final class ScrollOutcome {
        String method = "none";
        String resultClass = "none";
        String error = "none";
        boolean completedSync;
        boolean suspended;
        boolean failed;
    }

    /**
     * Finds the message LazyColumn's state under [root]: every ComposeView is a
     * candidate, ranked with the one sitting right after the fading-edge RecyclerView
     * in the same parent first (the host adds it there on IG 457), then by area. At
     * most three candidates are searched per call; a view whose search missed is
     * retried only after [COMPOSE_RETRY_TICKS] ticks. Null when no candidate yields a
     * state, so the caller keeps the count-free bound-view path.
     */
    private static ComposeHit findComposeList(View root, View fading,
                                              Map<View, Integer> missedAtTick, int tickNo) {
        try {
            List<View> views = new ArrayList<>();
            collectComposeViews(root, views);
            Collections.sort(views, (a, b) -> {
                boolean sa = isSiblingAfter(a, fading);
                boolean sb = isSiblingAfter(b, fading);
                if (sa != sb) return sa ? -1 : 1;
                long aa = (long) a.getWidth() * a.getHeight();
                long ab = (long) b.getWidth() * b.getHeight();
                return Long.compare(ab, aa);
            });
            int tried = 0;
            for (View view : views) {
                if (tried >= 3) break;
                Integer missed = missedAtTick.get(view);
                if (missed != null && tickNo - missed < COMPOSE_RETRY_TICKS) continue;
                tried++;
                ComposeHit hit = hitOnComposeView(view, fading);
                if (hit != null) return hit;
                missedAtTick.put(view, tickNo);
            }
            if (tickNo == 1 || tickNo % LIST_LOG_TICKS == 0) {
                ModuleLog.line("(InstaEclipse | JumpFirst) compose list search miss: composeViews="
                        + views.size() + " tried=" + tried
                        + " fadingParent=" + (fading == null ? "none" : classNameOf(fading.getParent())));
            }
            return null;
        } catch (Throwable t) {
            ModuleLog.line("(InstaEclipse | JumpFirst) ⚠️ findComposeList: " + t);
            return null;
        }
    }

    /** Whether [view] sits in [fading]'s parent right after it (the IG 457 shape). */
    private static boolean isSiblingAfter(View view, View fading) {
        try {
            if (view == null || fading == null) return false;
            ViewParent parent = view.getParent();
            if (parent == null || parent != fading.getParent()) return false;
            if (!(parent instanceof ViewGroup)) return false;
            ViewGroup group = (ViewGroup) parent;
            return group.indexOfChild(view) == group.indexOfChild(fading) + 1;
        } catch (Throwable ignored) {
            return false;
        }
    }

    /**
     * The state behind one ComposeView, by its keyed/plain tags first (cheap), then a
     * bounded field-graph walk from the view. The walk only follows host/compose
     * objects (obfuscated X.* classes and androidx.compose.*), collections and arrays,
     * and stops at the first object whose class is the lazy list state - holder fields
     * are matched by the value's class, never by obfuscated field names.
     */
    private static ComposeHit hitOnComposeView(View view, View fading) {
        try {
            for (Object tag : tagsOf(view)) {
                if (tag == null) continue;
                Object state = findStateInGraph(tag, 3);
                if (state != null) {
                    ComposeHit hit = new ComposeHit();
                    hit.view = view;
                    hit.state = state;
                    hit.source = "tag:" + tag.getClass().getName()
                            + " siblingAfterRv=" + isSiblingAfter(view, fading);
                    ModuleLog.line("(InstaEclipse | JumpFirst) compose list found via tag: view="
                            + view.getClass().getName() + " tag=" + tag.getClass().getName()
                            + " state=" + state.getClass().getName()
                            + " siblingAfterRv=" + isSiblingAfter(view, fading)
                            + " area=" + ((long) view.getWidth() * view.getHeight()));
                    return hit;
                }
            }
            Object state = findStateInGraph(view, GRAPH_MAX_DEPTH);
            if (state != null) {
                ComposeHit hit = new ComposeHit();
                hit.view = view;
                hit.state = state;
                hit.source = "graph siblingAfterRv=" + isSiblingAfter(view, fading);
                ModuleLog.line("(InstaEclipse | JumpFirst) compose list found via graph: view="
                        + view.getClass().getName() + " state=" + state.getClass().getName()
                        + " siblingAfterRv=" + isSiblingAfter(view, fading)
                        + " area=" + ((long) view.getWidth() * view.getHeight()));
                return hit;
            }
            return null;
        } catch (Throwable t) {
            ModuleLog.line("(InstaEclipse | JumpFirst) ⚠️ hitOnComposeView: " + t);
            return null;
        }
    }

    /** A view's plain tag and its message-list keyed tag, when readable. */
    private static List<Object> tagsOf(View view) {
        List<Object> tags = new ArrayList<>();
        try {
            tags.add(view.getTag());
        } catch (Throwable ignored) {
            // Plain tag unreadable: the keyed tag and the graph still apply.
        }
        try {
            Method getTag = view.getClass().getMethod("getTag", int.class);
            Object keyed = getTag.invoke(view, MESSAGE_LIST_TAG_ID);
            if (keyed != null) tags.add(keyed);
        } catch (Throwable ignored) {
            // No keyed-tag getter on this host shape: graph search still applies.
        }
        return tags;
    }

    /**
     * Breadth-first field walk from [root] for an object of the lazy list state class.
     * Bounded by [GRAPH_MAX_NODES] expanded objects and [maxDepth] hops; identity
     * visited set breaks cycles. Only host (X.*) and compose objects are expanded,
     * plus collection/array elements they hold - framework, context and view graphs
     * are never walked. Null when the bounded walk finds no state.
     */
    private static Object findStateInGraph(Object root, int maxDepth) {
        try {
            ArrayDeque<Object[]> queue = new ArrayDeque<>();
            Set<Object> visited = Collections.newSetFromMap(new IdentityHashMap<>());
            Map<Class<?>, List<Field>> fieldsByClass = new HashMap<>();
            enqueueGraphValue(queue, visited, root, 0, maxDepth, true);
            int expanded = 0;
            while (!queue.isEmpty() && expanded < GRAPH_MAX_NODES) {
                Object[] entry = queue.poll();
                Object current = entry[0];
                int depth = (Integer) entry[1];
                if (current == null) continue;
                if (LAZY_LIST_STATE_CLASS.equals(current.getClass().getName())) return current;
                expanded++;
                List<Field> fields = fieldsByClass.get(current.getClass());
                if (fields == null) {
                    fields = allFields(current.getClass());
                    fieldsByClass.put(current.getClass(), fields);
                }
                for (Field field : fields) {
                    Object value;
                    try {
                        field.setAccessible(true);
                        value = field.get(current);
                    } catch (Throwable ignored) {
                        continue;
                    }
                    if (value == null) continue;
                    if (LAZY_LIST_STATE_CLASS.equals(value.getClass().getName())) return value;
                    enqueueGraphValue(queue, visited, value, depth + 1, maxDepth, false);
                }
            }
            return null;
        } catch (Throwable t) {
            ModuleLog.line("(InstaEclipse | JumpFirst) ⚠️ compose graph search: " + t);
            return null;
        }
    }

    /** Queues [value] for expansion when it is a walkable host/compose object, a
     *  bounded slice of a collection/array, or (for the root) anything at all. */
    private static void enqueueGraphValue(ArrayDeque<Object[]> queue, Set<Object> visited,
                                          Object value, int depth, int maxDepth, boolean isRoot) {
        if (value == null || depth > maxDepth || visited.contains(value)) return;
        if (value instanceof java.util.Collection) {
            int taken = 0;
            for (Object element : (java.util.Collection<?>) value) {
                if (++taken > GRAPH_MAX_COLLECTION) break;
                enqueueGraphValue(queue, visited, element, depth, maxDepth, false);
            }
            return;
        }
        if (value instanceof Map) {
            int taken = 0;
            for (Object element : ((Map<?, ?>) value).values()) {
                if (++taken > GRAPH_MAX_COLLECTION) break;
                enqueueGraphValue(queue, visited, element, depth, maxDepth, false);
            }
            return;
        }
        if (value instanceof Object[]) {
            Object[] array = (Object[]) value;
            for (int i = 0; i < array.length && i < GRAPH_MAX_COLLECTION; i++) {
                enqueueGraphValue(queue, visited, array[i], depth, maxDepth, false);
            }
            return;
        }
        String name = value.getClass().getName();
        if (isRoot || name.startsWith("X.") || name.startsWith("androidx.compose.")) {
            if (visited.add(value)) queue.add(new Object[]{value, depth});
        }
    }

    /** Every ComposeView/AndroidComposeView among [view]'s descendants, recursively. */
    private static void collectComposeViews(View view, List<View> out) {
        if (view == null) return;
        if (isComposeView(view)) out.add(view);
        if (view instanceof ViewGroup) {
            ViewGroup group = (ViewGroup) view;
            for (int i = 0; i < group.getChildCount(); i++) {
                collectComposeViews(group.getChildAt(i), out);
            }
        }
    }

    private static boolean isComposeView(View view) {
        for (Class<?> type = view.getClass(); type != null; type = type.getSuperclass()) {
            String name = type.getName();
            if (COMPOSE_VIEW_CLASS.equals(name) || ANDROID_COMPOSE_VIEW_CLASS.equals(name)) {
                return true;
            }
        }
        return false;
    }

    /**
     * One reading of a lazy list state. Instagram renames everything in it with each version,
     * except the class names, so the members are found by their shape (see [LazyListShape]).
     * Anything unreadable stays -1/none and the count-free path judges instead - never a guess.
     */
    private static ComposeInfo readComposeInfo(Object state) {
        ComposeInfo info = new ComposeInfo();
        try {
            LazyListShape shape = LazyListShape.of(state.getClass());
            info.firstVisible = shape.firstVisible(state);
            if (info.firstVisible >= 0) info.firstVisibleSource = "method";
            info.firstOffset = shape.firstOffset(state);
            Object layout = shape.layout(state);
            if (layout == null) return info;
            info.measured = true;
            info.total = zeroIntMethod(layout, "getTotalItemsCount");
            List<?> visible = visibleItemsOf(layout);
            if (visible != null && !visible.isEmpty()) {
                info.visibleCount = visible.size();
                int[] indexes = LazyListShape.indexes(visible, info.firstVisible);
                if (indexes != null) {
                    info.minIndex = indexes[0];
                    info.maxIndex = indexes[indexes.length - 1];
                }
                info.firstKey = itemKeyOf(visible.get(0));
            }
            if (info.firstVisible < 0 && info.minIndex >= 0) {
                info.firstVisible = info.minIndex;
                info.firstVisibleSource = "visibleList";
            }
        } catch (Throwable t) {
            ModuleLog.line("(InstaEclipse | JumpFirst) ⚠️ readComposeInfo: " + t);
        }
        return info;
    }

    /** The layout object's visible-items list: stock getter, else its list field. */
    private static List<?> visibleItemsOf(Object layout) {
        Object value = zeroObjectMethod(layout, "getVisibleItemsInfo");
        if (value instanceof List) return (List<?>) value;
        List<?> fallback = null;
        for (Field field : allFields(layout.getClass())) {
            if (!List.class.isAssignableFrom(field.getType())) continue;
            try {
                field.setAccessible(true);
                Object fieldValue = field.get(layout);
                if (fieldValue instanceof List) {
                    List<?> list = (List<?>) fieldValue;
                    if (!list.isEmpty()) return list;
                    if (fallback == null) fallback = list;
                }
            } catch (Throwable ignored) {
                // Unreadable field: keep looking, fail-safe to no list.
            }
        }
        return fallback;
    }

    /** A visible item's key (the host keys rows by message-list row id), truncated. */
    private static String itemKeyOf(Object item) {
        Object key = fieldObjectByName(item, "key", "A0F");
        if (key == null) return null;
        String text = String.valueOf(key);
        return text.length() > 96 ? text.substring(0, 96) : text;
    }

    /** First no-arg method among [names] returning a number, or -1. */
    private static int zeroIntMethod(Object target, String... names) {
        Object value = zeroObjectMethod(target, names);
        return value instanceof Number ? ((Number) value).intValue() : -1;
    }

    /** First no-arg method among [names] found on [target]'s class, or null. */
    private static Object zeroObjectMethod(Object target, String... names) {
        if (target == null) return null;
        for (String name : names) {
            Method method;
            try {
                method = target.getClass().getMethod(name);
            } catch (Throwable ignored) {
                try {
                    method = target.getClass().getDeclaredMethod(name);
                } catch (Throwable ignored2) {
                    continue;
                }
            }
            try {
                method.setAccessible(true);
                return method.invoke(target);
            } catch (Throwable ignored) {
                // Try the next candidate name.
            }
        }
        return null;
    }

    /** First field among [names] found on [target]'s hierarchy, or null. */
    private static Object fieldObjectByName(Object target, String... names) {
        if (target == null) return null;
        for (String name : names) {
            for (Class<?> type = target.getClass(); type != null && type != Object.class;
                 type = type.getSuperclass()) {
                try {
                    Field field = type.getDeclaredField(name);
                    field.setAccessible(true);
                    return field.get(target);
                } catch (Throwable ignored) {
                    // Next hierarchy level / next candidate name.
                }
            }
        }
        return null;
    }

    /**
     * Invokes the state's suspend scroll-to-item(index, 0) with a dummy continuation
     * and reports how the call ended. The method is located by name (IG 457 obfuscated
     * A04 first - dex: LazyListState$scrollToItem$2 whose invokeSuspend only sets the
     * scroll position and returns Unit - then the stock name), else by shape: one
     * continuation-shaped parameter plus integer parameters. The dummy continuation
     * never resumes anything itself; if the host machinery suspends for real, the
     * returned sentinel is not Unit, this reports suspended, and the caller stops
     * invoking instead of abandoning continuations every tick.
     */
    private static ScrollOutcome scrollLazyListToItem(Object state, int index) {
        ScrollOutcome out = new ScrollOutcome();
        try {
            // The list's own "go to this item now": it takes effect with the next layout, no coroutine.
            Method request = LazyListShape.of(state.getClass()).request;
            if (request != null) {
                out.method = request.getName();
                request.invoke(state, index, 0);
                out.completedSync = true;
                out.resultClass = "void";
                return out;
            }
            Method method = findScrollMethod(state.getClass());
            if (method == null) {
                out.failed = true;
                out.error = "no scroll-to-item method shape on " + state.getClass().getName();
                return out;
            }
            out.method = method.getName();
            Class<?>[] params = method.getParameterTypes();
            Object continuation = null;
            for (Class<?> param : params) {
                if (isContinuationShape(param)) {
                    continuation = dummyContinuation(param,
                            state.getClass().getClassLoader());
                    break;
                }
            }
            if (continuation == null) {
                out.failed = true;
                out.error = "no continuation parameter on " + out.method;
                return out;
            }
            Object[] args = new Object[params.length];
            int intsSeen = 0;
            for (int i = 0; i < params.length; i++) {
                if (params[i] == int.class || params[i] == Integer.class) {
                    args[i] = intsSeen++ == 0 ? index : 0;
                } else if (isContinuationShape(params[i])) {
                    args[i] = continuation;
                } else {
                    args[i] = defaultValueOf(params[i]);
                }
            }
            try {
                method.setAccessible(true);
            } catch (Throwable ignored) {
                // Public methods invoke fine without forcing access.
            }
            Object result = method.invoke(state, args);
            out.resultClass = result == null ? "null" : result.getClass().getName();
            out.completedSync = result == null
                    || "kotlin.Unit".equals(result.getClass().getName());
            out.suspended = result != null && !out.completedSync;
            return out;
        } catch (Throwable t) {
            out.failed = true;
            Throwable cause = t;
            while (cause instanceof java.lang.reflect.InvocationTargetException
                    && cause.getCause() != null) {
                cause = cause.getCause();
            }
            out.error = cause.getClass().getName() + ": " + cause.getMessage();
            return out;
        }
    }

    /**
     * The scroll-to-item method on a lazy list state class: IG 457's obfuscated name
     * first (A04 - its sibling A03 is the animated variant, whose block suspends per
     * frame, so it is excluded from the shape scan), then the stock name, then any
     * method with the same shape (exactly one continuation parameter and at least
     * one int, non-void, non-static). Null when nothing matches - scrolling then
     * stays inert and the state reads alone judge the jump.
     */
    private static Method findScrollMethod(Class<?> stateClass) {
        String[] preferred = {"A04", "scrollToItem"};
        for (String name : preferred) {
            for (Method method : stateClass.getDeclaredMethods()) {
                if (name.equals(method.getName()) && isScrollShape(method)) return method;
            }
        }
        for (Method method : stateClass.getDeclaredMethods()) {
            if ("A03".equals(method.getName())) continue;
            if (isScrollShape(method)) return method;
        }
        return null;
    }

    private static boolean isScrollShape(Method method) {
        try {
            if (java.lang.reflect.Modifier.isStatic(method.getModifiers())) return false;
            if (method.getReturnType() == void.class) return false;
            if (method.getName().contains("$")) return false;
            Class<?>[] params = method.getParameterTypes();
            if (params.length < 2 || params.length > 4) return false;
            int continuations = 0;
            int ints = 0;
            for (Class<?> param : params) {
                if (isContinuationShape(param)) continuations++;
                else if (param == int.class || param == Integer.class) ints++;
            }
            return continuations == 1 && ints >= 1;
        } catch (Throwable ignored) {
            return false;
        }
    }

    /** Whether [type] is a coroutine continuation shape: an interface carrying
     *  getContext() and resumeWith(Object). Matched by shape, not by (obfuscated)
     *  class name, so any host build's continuation interface qualifies. */
    private static boolean isContinuationShape(Class<?> type) {
        try {
            if (!type.isInterface()) return false;
            type.getMethod("resumeWith", Object.class);
            type.getMethod("getContext");
            return true;
        } catch (Throwable ignored) {
            return false;
        }
    }

    /** A no-op continuation over [type]: getContext yields the empty context when one
     *  can be found (stock name, then the IG 457 singleton LX/01sw;.A00 from dex),
     *  resumeWith only logs. A host that suspends for real gets one logged resume at
     *  most per abandoned call, and the caller stops invoking after that. */
    private static Object dummyContinuation(Class<?> type, ClassLoader loader) {
        return Proxy.newProxyInstance(loader == null ? ClassLoader.getSystemClassLoader() : loader,
                new Class<?>[]{type}, new DummyContinuation(loader));
    }

    private static final class DummyContinuation implements InvocationHandler {
        private final ClassLoader loader;
        private static Object emptyContext;
        private static boolean emptyContextTried;
        private static boolean emptyContextLogged;

        DummyContinuation(ClassLoader loader) {
            this.loader = loader;
        }

        @Override
        public Object invoke(Object proxy, Method method, Object[] args) {
            String name = method.getName();
            if ("getContext".equals(name)) return emptyContext();
            if ("resumeWith".equals(name)) {
                Object result = args == null || args.length == 0 ? null : args[0];
                ModuleLog.line("(InstaEclipse | JumpFirst) compose continuation resumed: result="
                        + (result == null ? "null" : result.getClass().getName()));
                return null;
            }
            if ("toString".equals(name)) return "JumpDummyContinuation";
            if ("hashCode".equals(name)) return System.identityHashCode(proxy);
            if ("equals".equals(name)) return proxy == (args == null ? null : args[0]);
            return null;
        }

        private Object emptyContext() {
            if (emptyContextTried) return emptyContext;
            emptyContextTried = true;
            ClassLoader useLoader = loader == null
                    ? ClassLoader.getSystemClassLoader() : loader;
            String[][] candidates = {
                    {"kotlin.coroutines.EmptyCoroutineContext", "INSTANCE"},
                    {"X.01sw", "A00"},
            };
            for (String[] candidate : candidates) {
                try {
                    Class<?> type = Class.forName(candidate[0], false, useLoader);
                    Field field;
                    try {
                        field = type.getField(candidate[1]);
                    } catch (Throwable ignored) {
                        field = type.getDeclaredField(candidate[1]);
                        field.setAccessible(true);
                    }
                    Object value = field.get(null);
                    if (value != null) {
                        emptyContext = value;
                        return value;
                    }
                } catch (Throwable ignored) {
                    // Next candidate: the host shape differs, stay fail-safe.
                }
            }
            if (!emptyContextLogged) {
                emptyContextLogged = true;
                ModuleLog.line("(InstaEclipse | JumpFirst) ⚠️ compose dummy continuation: no empty"
                        + " coroutine context found, getContext() returns null");
            }
            return null;
        }
    }

    private static Object defaultValueOf(Class<?> type) {
        if (!type.isPrimitive()) return null;
        if (type == boolean.class) return false;
        if (type == char.class) return '\0';
        if (type == long.class) return 0L;
        if (type == float.class) return 0f;
        if (type == double.class) return 0d;
        return 0;
    }

    private static Object adapterOf(View list) {
        try {
            return list.getClass().getMethod("getAdapter").invoke(list);
        } catch (Throwable ignored) {
            return null;
        }
    }

    private static int countOf(Object adapter) {
        try {
            Object value = adapter.getClass().getMethod("getItemCount").invoke(adapter);
            return value instanceof Number ? ((Number) value).intValue() : 0;
        } catch (Throwable ignored) {
            return 0;
        }
    }

    private static Object layoutManagerOf(View list) {
        try {
            return list.getClass().getMethod("getLayoutManager").invoke(list);
        } catch (Throwable ignored) {
            return null;
        }
    }

    private static String classNameOf(Object value) {
        return value == null ? "none" : value.getClass().getName();
    }

    /** One reversed-layout reading: whether it was obtained, its value, and how. */
    private static final class ReverseInfo {
        boolean known;
        boolean reversed;
        String source = "none";
    }

    private static String reversedLabel(boolean known, boolean reversed) {
        return known ? Boolean.toString(reversed) : "unknown";
    }

    /**
     * The layout manager's reversed-layout flag, read generically so no manager class
     * name is ever assumed. Stock no-arg boolean accessors come first (the descriptor
     * is checked, not just the name), then a structural scan of the manager hierarchy
     * for any no-arg boolean method whose name carries "reverse", then a boolean field
     * whose name carries "reverse". Unknown when nothing matches - callers then log
     * the direction as unknown instead of guessing an end.
     */
    private static ReverseInfo reverseInfoOf(Object manager) {
        ReverseInfo info = new ReverseInfo();
        if (manager == null) return info;
        Class<?> managerClass = manager.getClass();
        synchronized (REVERSE_INFOS) {
            ReverseInfo cached = REVERSE_INFOS.get(managerClass);
            if (cached != null) return cached;
        }
        String[] stockNames = {"getReverseLayout", "isLayoutReversed"};
        for (String name : stockNames) {
            try {
                Method method = managerClass.getMethod(name);
                if (method.getParameterCount() != 0
                        || method.getReturnType() != boolean.class) continue;
                Object value = method.invoke(manager);
                if (value instanceof Boolean) {
                    info.known = true;
                    info.reversed = (Boolean) value;
                    info.source = "method:" + name;
                    synchronized (REVERSE_INFOS) {
                        REVERSE_INFOS.put(managerClass, info);
                    }
                    return info;
                }
            } catch (Throwable ignored) {
                // Next candidate name / structural scan below.
            }
        }
        for (Class<?> type = managerClass; type != null && type != Object.class;
             type = type.getSuperclass()) {
            for (Method method : type.getDeclaredMethods()) {
                if (java.lang.reflect.Modifier.isStatic(method.getModifiers())) continue;
                if (method.getParameterCount() != 0
                        || method.getReturnType() != boolean.class
                        || !method.getName().toLowerCase().contains("reverse")) continue;
                try {
                    method.setAccessible(true);
                    Object value = method.invoke(manager);
                    if (value instanceof Boolean) {
                        info.known = true;
                        info.reversed = (Boolean) value;
                        info.source = "methodScan:" + method.getName();
                        synchronized (REVERSE_INFOS) {
                            REVERSE_INFOS.put(managerClass, info);
                        }
                        return info;
                    }
                } catch (Throwable ignored) {
                    // Keep scanning; a failing candidate decides nothing.
                }
            }
        }
        for (Class<?> type = managerClass; type != null && type != Object.class;
             type = type.getSuperclass()) {
            for (Field field : type.getDeclaredFields()) {
                if (field.getType() != boolean.class
                        || !field.getName().toLowerCase().contains("reverse")) continue;
                try {
                    field.setAccessible(true);
                    Object value = field.get(manager);
                    if (value instanceof Boolean) {
                        info.known = true;
                        info.reversed = (Boolean) value;
                        info.source = "field:" + field.getName();
                        return info;
                    }
                } catch (Throwable ignored) {
                    // Keep scanning; unreadable fields decide nothing.
                }
            }
        }
        return info;
    }

    /**
     * The host row number inside a visible item's key (the part after "ROW:" up to the
     * next separator), or -1 when the key carries none. On IG 457 this number is
     * window-relative (a loaded window's top row reads row 0 at either end), so it
     * is only ever used together with the full key identity, never as proof alone.
     */
    private static int parseRowFromKey(String key) {
        if (key == null) return -1;
        int at = key.indexOf("ROW:");
        if (at < 0) return -1;
        int start = at + "ROW:".length();
        int value = 0;
        boolean any = false;
        for (int i = start; i < key.length(); i++) {
            char c = key.charAt(i);
            if (c < '0' || c > '9') break;
            value = value * 10 + (c - '0');
            any = true;
        }
        return any ? value : -1;
    }

    /** What one count probe found: the row count, which source reported it, and the
     *  adapter it came through (null on an adapter-less host list). */
    private static final class CountInfo {
        int count;
        String source = "none";
        Object adapter;
        boolean adapterFromField;
    }

    /** An adapter lookup result: the adapter itself, and whether the field path found it. */
    private static final class AdapterRef {
        Object adapter;
        boolean fromField;
    }

    /**
     * A list's row count from the first source that reports rows, in this order: the
     * adapter's own item count (the adapter reached through the getter, or through the
     * RecyclerView superclass's adapter field when the getter yields nothing), the layout
     * manager's item count, the largest list the adapter itself holds, then a list
     * adapter's current list. The winning source is named in [CountInfo.source] so the
     * log shows where the count came from. Zero (source "none") when no source reports
     * rows, so the caller falls back to the count-free probe rather than waiting forever.
     */
    private static CountInfo countInfoOf(View list) {
        CountInfo info = new CountInfo();
        AdapterRef ref = adapterRefOf(list);
        info.adapter = ref.adapter;
        info.adapterFromField = ref.fromField;
        if (ref.adapter != null) {
            int count = countOf(ref.adapter);
            if (count > 0) {
                info.count = count;
                info.source = ref.fromField ? "adapterField.getItemCount" : "adapter.getItemCount";
                return info;
            }
        }
        Object manager = layoutManagerOf(list);
        if (manager != null) {
            int count = countOf(manager);
            if (count > 0) {
                info.count = count;
                info.source = "lm.getItemCount";
                return info;
            }
        }
        if (ref.adapter != null) {
            int count = largestListFieldSizeOf(ref.adapter);
            if (count > 0) {
                info.count = count;
                info.source = "adapter.listField";
                return info;
            }
        }
        if (ref.adapter != null) {
            int count = currentListCountOf(ref.adapter);
            if (count > 0) {
                info.count = count;
                info.source = "adapter.getCurrentList";
                return info;
            }
        }
        return info;
    }

    /**
     * The list's adapter: the getter first; when it yields nothing, the declared adapter
     * field on the RecyclerView superclass chain (read even when null - a host that
     * cleared its adapter is adapter-less, and no other field should be guessed at).
     * Only when no such field is declared at all (a renamed-field build) does the bounded
     * scan below look for a superclass field holding an adapter-shaped value.
     */
    private static AdapterRef adapterRefOf(View list) {
        AdapterRef ref = new AdapterRef();
        Object adapter = adapterOf(list);
        if (adapter != null) {
            ref.adapter = adapter;
            return ref;
        }
        for (Class<?> type = list.getClass(); type != null && type != Object.class;
             type = type.getSuperclass()) {
            Field field;
            try {
                field = type.getDeclaredField("mAdapter");
            } catch (Throwable ignored) {
                continue;
            }
            ref.fromField = true;
            try {
                field.setAccessible(true);
                ref.adapter = field.get(list);
            } catch (Throwable ignored) {
                // Declared but unreadable: treated as no adapter, never guessed.
            }
            return ref;
        }
        for (Class<?> type = list.getClass().getSuperclass(); type != null && type != Object.class;
             type = type.getSuperclass()) {
            for (Field field : type.getDeclaredFields()) {
                Object value;
                try {
                    field.setAccessible(true);
                    value = field.get(list);
                } catch (Throwable ignored) {
                    continue;
                }
                if (value == null || !looksLikeAdapter(value)) continue;
                ref.adapter = value;
                ref.fromField = true;
                return ref;
            }
        }
        return ref;
    }

    /** Whether [value] walks and quacks like a list adapter - and not like a layout
     *  manager, which also reports an item count but is never the adapter. */
    private static boolean looksLikeAdapter(Object value) {
        if (value instanceof View) return false;
        try {
            Method count = value.getClass().getMethod("getItemCount");
            if (count.getReturnType() == void.class) return false;
        } catch (Throwable ignored) {
            return false;
        }
        if (hasPublicMethod(value.getClass(), "findViewByPosition", int.class)) return false;
        return hasPublicMethod(value.getClass(), "getItemViewType", int.class);
    }

    private static boolean hasPublicMethod(Class<?> type, String name, Class<?>... params) {
        try {
            type.getMethod(name, params);
            return true;
        } catch (Throwable ignored) {
            return false;
        }
    }

    /** Size of the largest list held in the adapter's own fields, or 0 when it holds none. */
    private static int largestListFieldSizeOf(Object adapter) {
        int largest = 0;
        for (Field field : allFields(adapter.getClass())) {
            Object value;
            try {
                field.setAccessible(true);
                value = field.get(adapter);
            } catch (Throwable ignored) {
                continue;
            }
            if (value instanceof List) largest = Math.max(largest, ((List<?>) value).size());
        }
        return largest;
    }

    /** Size of the list a list adapter currently shows, or 0 when it is not one. */
    private static int currentListCountOf(Object adapter) {
        try {
            Object current = adapter.getClass().getMethod("getCurrentList").invoke(adapter);
            return current instanceof List ? ((List<?>) current).size() : 0;
        } catch (Throwable ignored) {
            return 0;
        }
    }

    /**
     * The list an adapter keeps its rows in: the one holding as many items as the adapter
     * counts. A plain array with room to spare also counts when its first [count] slots are
     * exactly the filled ones. Null when no such list is found; the jump then falls back to
     * row counts alone.
     */
    private static List<?> itemListOf(Object adapter, int count) {
        if (adapter == null || count <= 0) return null;
        try {
            Object current = adapter.getClass().getMethod("getCurrentList").invoke(adapter);
            if (current instanceof List && ((List<?>) current).size() == count) return (List<?>) current;
        } catch (Throwable ignored) {
            // Not a list adapter.
        }
        List<Object> level = new ArrayList<>();
        level.add(adapter);
        // The adapter itself, then one hop into the holders it keeps.
        for (int depth = 0; depth < 2 && !level.isEmpty(); depth++) {
            List<Object> next = new ArrayList<>();
            for (Object holder : level) {
                for (Field f : allFields(holder.getClass())) {
                    Object value;
                    try {
                        f.setAccessible(true);
                        value = f.get(holder);
                    } catch (Throwable ignored) {
                        continue;
                    }
                    if (value instanceof List && ((List<?>) value).size() == count) return (List<?>) value;
                    if (value instanceof Object[]) {
                        Object[] array = (Object[]) value;
                        if (filledTo(array, count)) {
                            List<Object> rows = new ArrayList<>(count);
                            for (int i = 0; i < count; i++) rows.add(array[i]);
                            return rows;
                        }
                    }
                    if (value != null && depth == 0 && !isLeaf(value)) next.add(value);
                }
            }
            level = next;
        }
        return null;
    }

    private static boolean filledTo(Object[] array, int count) {
        if (array.length < count) return false;
        for (int i = 0; i < count; i++) if (array[i] == null) return false;
        return array.length == count || array[count] == null;
    }

    /** Values a hop into a holder must not follow: the whole app, and the views themselves. */
    private static boolean isLeaf(Object value) {
        return value instanceof android.content.Context
                || value instanceof View
                || value instanceof String
                || value instanceof Number
                || value instanceof Boolean
                || fromJava(value.getClass());
    }

    /** A class of Java itself, or an array of one. Class.getPackageName needs Android 12. */
    static boolean fromJava(Class<?> type) {
        while (type.isArray()) type = type.getComponentType();
        return type.isPrimitive() || type.getName().startsWith("java.");
    }

    /** A message's send time in epoch millis (any of seconds/millis/micros), or 0. */
    private static long stampOf(Object element) {
        try {
            Field direct = timeFieldFor(element.getClass());
            if (direct != null) return epochMillis(direct.get(element));
            Field[] nested = nestedTimeFieldFor(element.getClass());
            if (nested != null) {
                Object inner = nested[0].get(element);
                return inner == null ? 0 : epochMillis(nested[1].get(inner));
            }
            if (NO_TIME.contains(element.getClass())) return 0;
            // One level down, once per element class.
            for (Field f : allFields(element.getClass())) {
                Object value;
                try {
                    f.setAccessible(true);
                    value = f.get(element);
                } catch (Throwable ignored) {
                    continue;
                }
                if (value == null || isLeaf(value)) continue;
                long stamp = epochMillisOf(value);
                if (stamp > 0) return stamp;
            }
            NO_TIME.add(element.getClass());
        } catch (Throwable ignored) {
        }
        return 0;
    }

    private static long epochMillisOf(Object holder) {
        Field direct = timeFieldFor(holder.getClass());
        if (direct == null) return 0;
        try {
            return epochMillis(direct.get(holder));
        } catch (Throwable ignored) {
            return 0;
        }
    }

    /** Normalizes a stored time (seconds, millis or micros since 1970) to epoch millis.
     *  0 for anything that is not a plausible time in this century. */
    private static long epochMillis(Object value) {
        long raw;
        if (value instanceof Number) {
            raw = ((Number) value).longValue();
        } else if (value instanceof String) {
            String text = ((String) value).trim();
            if (text.isEmpty() || text.length() > 18) return 0;
            try {
                raw = Long.parseLong(text);
            } catch (NumberFormatException ignored) {
                return 0;
            }
        } else {
            return 0;
        }
        if (raw <= 0) return 0;
        long millis = raw >= 100_000_000_000_000L ? raw / 1000
                : raw >= 100_000_000_000L ? raw
                : raw * 1000;
        // 2000-01-01 .. 2100-01-01; ids and counters fall outside.
        return millis >= 946_684_800_000L && millis < 4_102_444_800_000L ? millis : 0;
    }

    private static Field timeFieldFor(Class<?> type) {
        synchronized (TIME_FIELDS) {
            if (TIME_FIELDS.containsKey(type)) return TIME_FIELDS.get(type);
        }
        Field best = null;
        int bestScore = -1;
        for (Field f : allFields(type)) {
            String name = f.getName().toLowerCase();
            int score;
            if (name.contains("timestamp")) score = 3;
            else if (name.contains("time")) score = 2;
            else if (f.getType() == long.class || f.getType() == Long.class) score = 1;
            else continue;
            if (score > bestScore) {
                bestScore = score;
                best = f;
            }
        }
        try {
            if (best != null) best.setAccessible(true);
        } catch (Throwable ignored) {
            best = null;
        }
        synchronized (TIME_FIELDS) {
            TIME_FIELDS.put(type, best);
        }
        return best;
    }

    private static Field[] nestedTimeFieldFor(Class<?> type) {
        synchronized (TIME_NESTED) {
            if (TIME_NESTED.containsKey(type)) return TIME_NESTED.get(type);
        }
        Field[] found = null;
        outer:
        for (Field f : allFields(type)) {
            Class<?> inner = f.getType();
            if (inner.isPrimitive() || inner == String.class || inner == Number.class
                    || fromJava(inner)) continue;
            Field direct = timeFieldFor(inner);
            if (direct != null) {
                try {
                    f.setAccessible(true);
                } catch (Throwable ignored) {
                    continue;
                }
                found = new Field[]{f, direct};
                break outer;
            }
        }
        synchronized (TIME_NESTED) {
            TIME_NESTED.put(type, found);
        }
        return found;
    }

    private static List<Field> allFields(Class<?> type) {
        List<Field> fields = new ArrayList<>();
        for (Class<?> c = type; c != null && c != Object.class; c = c.getSuperclass()) {
            Collections.addAll(fields, c.getDeclaredFields());
        }
        return fields;
    }

    /** What Instagram's row at the old end shows, by the child it displays; END_NONE when
     *  no such row is on screen. */
    private static int endState(View list) {
        try {
            ViewAnimator row = endRow(list);
            return row == null ? END_NONE : row.getDisplayedChild();
        } catch (Throwable t) {
            ModuleLog.line("(InstaEclipse | JumpFirst) ⚠️ endState: " + t);
            return END_NONE;
        }
    }

    /** Taps what the old-end row shows (load more / retry) through Instagram's own listener. */
    private static boolean pressEnd(View list) {
        try {
            ViewAnimator row = endRow(list);
            View shown = row == null ? null : row.getCurrentView();
            View tappable = shown == null ? null : firstListened(shown);
            if (tappable == null) return false;
            ModuleLog.line("(InstaEclipse | JumpFirst) tapping Instagram's old-end row (child " + row.getDisplayedChild() + ")");
            return tappable.performClick();
        } catch (Throwable t) {
            ModuleLog.line("(InstaEclipse | JumpFirst) ⚠️ pressEnd: " + t);
            return false;
        }
    }

    private static ViewAnimator endRow(View list) {
        if (!(list instanceof ViewGroup)) return null;
        ViewGroup rows = (ViewGroup) list;
        for (int i = 0; i < rows.getChildCount(); i++) {
            ViewAnimator found = endRowIn(rows.getChildAt(i), END_DEPTH);
            if (found != null) return found;
        }
        return null;
    }

    private static ViewAnimator endRowIn(View view, int depth) {
        if (view.getVisibility() != View.VISIBLE) return null;
        if (view instanceof ViewAnimator && isInstanceOf(view.getClass(), LOAD_MORE_CLASS)) {
            return (ViewAnimator) view;
        }
        if (depth <= 0 || !(view instanceof ViewGroup)) return null;
        ViewGroup group = (ViewGroup) view;
        for (int i = 0; i < group.getChildCount(); i++) {
            ViewAnimator found = endRowIn(group.getChildAt(i), depth - 1);
            if (found != null) return found;
        }
        return null;
    }

    /** [view] or the first view under it with a click listener. */
    private static View firstListened(View view) {
        if (view.hasOnClickListeners()) return view;
        if (!(view instanceof ViewGroup)) return null;
        ViewGroup group = (ViewGroup) view;
        for (int i = 0; i < group.getChildCount(); i++) {
            View found = firstListened(group.getChildAt(i));
            if (found != null) return found;
        }
        return null;
    }

    private static boolean isInstanceOf(Class<?> type, String name) {
        for (Class<?> c = type; c != null; c = c.getSuperclass()) {
            if (c.getName().equals(name)) return true;
        }
        return false;
    }

    /** What one search of the thread screen found: the usable list (some count source
     *  holds rows), how many lists were seen and how many of them nest inside another
     *  list, and the biggest list overall - with its layout manager and adapter classes
     *  and the count source that reported its rows - for the log when none is usable. */
    private static final class ListSearch {
        View list;
        int candidates;
        int nestedCandidates;
        int bestCount;
        String bestSource = "none";
        View biggest;
        int biggestCount;
        String biggestSource = "none";
        boolean biggestAdapterFromField;
        String biggestLmClass = "none";
        String biggestAdapterClass = "none";
        String biggestParentClass = "none";

        String describe() {
            return "candidates=" + candidates
                    + " nested=" + nestedCandidates
                    + " bestCount=" + bestCount
                    + " bestSource=" + bestSource
                    + " biggestClass=" + (biggest == null ? "none" : biggest.getClass().getName())
                    + " biggestCount=" + biggestCount
                    + " biggestSource=" + biggestSource
                    + " biggestLm=" + biggestLmClass
                    + " biggestAdapter=" + biggestAdapterClass
                    + " biggestAdapterField=" + biggestAdapterFromField
                    + " biggestParent=" + biggestParentClass;
        }
    }

    /** One RecyclerView candidate with where it sits: nested under another RecyclerView
     *  (insideRecycler) and the class of the view holding it. */
    private static final class CandidateInfo {
        View view;
        boolean nested;
        String parentClass = "none";
    }

    /**
     * Searches [root] for the message list: the biggest RecyclerView holding rows, in any
     * thread mode. The walk descends recursively through every descendant - including a
     * RecyclerView's own children, past item decorations and clip-path views - so a list
     * nested inside another list (for example under a fading-edge container) is collected
     * and scored as its own candidate by area and row count; the biggest candidate's
     * parent class is kept for the log. Ties go to the candidate running in the thread
     * [activity]'s own context. When no candidate holds rows yet, [ListSearch.list] stays
     * null and the caller falls back to the count-free probe on the biggest candidate.
     */
    private static ListSearch searchMessageList(View root, Activity activity) {
        ListSearch search = new ListSearch();
        List<CandidateInfo> found = new ArrayList<>();
        collectCandidates(root, "none", false, found);
        search.candidates = found.size();
        long bestArea = -1;
        boolean bestInActivity = false;
        long biggestArea = -1;
        for (CandidateInfo candidate : found) {
            View view = candidate.view;
            if (candidate.nested) search.nestedCandidates++;
            long area = (long) view.getWidth() * view.getHeight();
            CountInfo info = countInfoOf(view);
            int count = info.count;
            boolean inActivity = inActivityContext(view, activity);
            if (area > biggestArea) {
                biggestArea = area;
                search.biggest = view;
                search.biggestCount = count;
                search.biggestSource = info.source;
                search.biggestAdapterFromField = info.adapterFromField;
                search.biggestLmClass = classNameOf(layoutManagerOf(view));
                search.biggestAdapterClass = classNameOf(info.adapter);
                search.biggestParentClass = candidate.parentClass;
            }
            if (count <= 0) continue;
            boolean better = search.list == null || area > bestArea
                    || (area == bestArea && inActivity && !bestInActivity);
            if (better) {
                search.list = view;
                search.bestCount = count;
                search.bestSource = info.source;
                bestArea = area;
                bestInActivity = inActivity;
            }
        }
        return search;
    }

    /** Whether [view]'s context chain reaches the thread [activity] itself. */
    private static boolean inActivityContext(View view, Activity activity) {
        Context context = view.getContext();
        while (context != null) {
            if (context == activity) return true;
            if (!(context instanceof ContextWrapper)) return false;
            context = ((ContextWrapper) context).getBaseContext();
        }
        return false;
    }

    /**
     * Every RecyclerView among [view]'s descendants, recursively: a RecyclerView's own
     * children are walked too, so a list nested inside another list (under item views,
     * decorations or clip-path views) is collected as its own candidate and flagged
     * nested. [parentClass] is the holding view's class for the diagnostic log.
     */
    private static void collectCandidates(View view, String parentClass, boolean insideRecycler,
                                          List<CandidateInfo> out) {
        if (view == null) return;
        boolean isRecycler = isInstanceOf(view.getClass(), RECYCLER_VIEW_CLASS);
        if (isRecycler) {
            CandidateInfo info = new CandidateInfo();
            info.view = view;
            info.nested = insideRecycler;
            info.parentClass = parentClass;
            out.add(info);
        }
        if (view instanceof ViewGroup) {
            ViewGroup group = (ViewGroup) view;
            for (int i = 0; i < group.getChildCount(); i++) {
                collectCandidates(group.getChildAt(i), view.getClass().getSimpleName(),
                        insideRecycler || isRecycler, out);
            }
        }
    }
}
