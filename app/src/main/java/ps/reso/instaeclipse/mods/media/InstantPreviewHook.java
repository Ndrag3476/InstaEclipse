package ps.reso.instaeclipse.mods.media;

import android.app.Activity;
import android.graphics.Bitmap;
import android.graphics.Outline;
import android.view.View;
import android.view.ViewOutlineProvider;
import android.widget.ImageView;
import android.widget.LinearLayout;

import org.luckypray.dexkit.query.FindClass;
import org.luckypray.dexkit.query.enums.StringMatchType;
import org.luckypray.dexkit.query.matchers.ClassMatcher;
import org.luckypray.dexkit.result.ClassData;

import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.lang.reflect.Modifier;
import java.lang.reflect.Proxy;

import ps.reso.instaeclipse.R;
import ps.reso.instaeclipse.Xposed.Module;
import ps.reso.instaeclipse.compat.XC_MethodHook;
import ps.reso.instaeclipse.compat.XposedBridge;
import ps.reso.instaeclipse.utils.core.DexKitQueryCache;
import ps.reso.instaeclipse.utils.core.JitGuard;
import ps.reso.instaeclipse.utils.dialog.IeDialog;
import ps.reso.instaeclipse.utils.feature.FeatureCatalog;
import ps.reso.instaeclipse.utils.feature.FeatureStatusTracker;
import ps.reso.instaeclipse.utils.i18n.I18n;
import ps.reso.instaeclipse.utils.log.ModuleLog;

/**
 * Look at an Instant before it is sent. The shutter normally sends right away: when the photo is
 * ready, a small coroutine hands it to the camera's "captured" callback, which uploads it. That
 * coroutine step is held while our dialog is open. Send runs it as is. Cancel also runs it, but
 * with a callback that does nothing, so the camera still cleans up after itself and is ready for
 * the next photo. Photos only; a recorded video is sent as usual.
 */
public class InstantPreviewHook {

    private static final String TAG = "(InstaEclipse | InstantPreview) ";
    private static final String STATUS = "InstantsPreview";
    private static final String VIEW_MODEL =
            "com.instagram.quicksnap.camera.domain.QuickSnapCameraViewModel";
    private static final String STEP_PREFIX =
            "com.instagram.quicksnap.camera.ui.QuickSnapCameraShutterButtonComponent$processCapturedFrame$";

    private Field photo;      // the captured Bitmap
    private Field stillId;    // Long id of the full-size still kept for this photo, may be null inside
    private Field camera;     // the shutter component
    private Field captured;   // in the shutter component: the callback that uploads the photo

    public void install(ClassLoader cl) {
        try {
            Class<?> step = findStep(cl);
            if (step == null) {
                ModuleLog.line(TAG + "⚠️ capture step not found");
                FeatureStatusTracker.setMissing(STATUS, "the Instants camera was not found in this Instagram version");
                return;
            }
            Method run = step.getDeclaredMethod("invokeSuspend", Object.class);
            run.setAccessible(true);
            XposedBridge.hookMethod(run, new XC_MethodHook() {
                @Override protected void beforeHookedMethod(MethodHookParam p) { JitGuard.tick(p.method);
                    if (!FeatureCatalog.on("instants_preview")) return;
                    try {
                        Object self = p.thisObject;
                        Bitmap shot = (Bitmap) photo.get(self);
                        Activity act = InstantUploadHook.currentActivity();
                        if (shot == null || shot.isRecycled() || act == null || act.isFinishing()) return;
                        Object[] args = p.args.clone();
                        FeedVideoDownloadHook.mainHandler.post(() -> show(act, run, self, args, shot));
                        p.setResult(unit(cl));
                    } catch (Throwable t) {
                        ModuleLog.line(TAG + "⚠️ hold: " + t);
                    }
                }
            });
            FeatureStatusTracker.setHooked("InstantsPreview");
            ModuleLog.line(TAG + "✅ capture step hooked");
        } catch (Throwable t) {
            ModuleLog.line(TAG + "⚠️ install: " + t);
            FeatureStatusTracker.setBroken(STATUS);
        }
    }

    private static Object unit(ClassLoader cl) throws Throwable {
        return Class.forName("kotlin.Unit", false, cl).getField("INSTANCE").get(null);
    }

    private Class<?> findStep(ClassLoader cl) {
        try {
            Class<?> c = Class.forName(STEP_PREFIX + "1$job$1$1", false, cl);
            if (bind(c)) return c;
        } catch (Throwable ignored) {}
        if (Module.dexKitBridge == null) {
            FeatureStatusTracker.lookupFailed();
            return null;
        }
        try {
            for (ClassData cd : DexKitQueryCache.findClass(Module.dexKitBridge, FindClass.create().matcher(
                    ClassMatcher.create().className(STEP_PREFIX, StringMatchType.StartsWith)))) {
                Class<?> c = cd.getInstance(cl);
                if (bind(c)) return c;
            }
        } catch (Throwable t) {
            ModuleLog.line(TAG + "⚠️ search: " + t);
        }
        return null;
    }

    /** The step holds the Bitmap, the Long id and the shutter component with the 8 argument callback. */
    private boolean bind(Class<?> step) {
        Field bitmap = null, id = null, owner = null, callback = null;
        for (Field f : step.getDeclaredFields()) {
            if (Modifier.isStatic(f.getModifiers())) continue;
            if (f.getType() == Bitmap.class) bitmap = f;
            else if (f.getType() == Long.class) id = f;
            else if (!f.getType().isPrimitive() && !f.getType().getName().startsWith("java.")) {
                for (Field inner : f.getType().getDeclaredFields()) {
                    if (Modifier.isStatic(inner.getModifiers()) || !isCallback(inner.getType())) continue;
                    owner = f;
                    callback = inner;
                }
            }
        }
        if (bitmap == null || owner == null) return false;
        for (Field f : new Field[]{bitmap, id, owner, callback}) if (f != null) f.setAccessible(true);
        photo = bitmap;
        stillId = id;
        camera = owner;
        captured = callback;
        return true;
    }

    private static boolean isCallback(Class<?> type) {
        if (!type.isInterface()) return false;
        for (Method m : type.getDeclaredMethods()) {
            if ("invoke".equals(m.getName()) && m.getParameterCount() == 8) return true;
        }
        return false;
    }

    // ── The dialog ────────────────────────────────────────────────────────────

    private void show(Activity act, Method run, Object step, Object[] args, Bitmap shot) {
        final boolean[] send = {false};
        try {
            Bitmap picked = InstantUploadHook.photoToSend();
            IeDialog dlg = new IeDialog(act)
                    .title(I18n.t(act, R.string.instants_preview_title))
                    .message(I18n.t(act, R.string.instants_preview_message));
            dlg.view(picture(act, dlg, picked != null ? picked : shot));
            dlg.secondary(I18n.t(act, R.string.ig_dialog_cancel), () -> { });
            dlg.primary(I18n.t(act, R.string.instants_preview_send), () -> send[0] = true);
            dlg.onDismiss(() -> {
                if (send[0]) resume(run, step, args);
                else drop(run, step, args);
            });
            dlg.show();
        } catch (Throwable t) {
            // Never send a photo the user could not look at.
            ModuleLog.line(TAG + "⚠️ dialog: " + t);
            drop(run, step, args);
        }
    }

    private static View picture(Activity act, IeDialog dlg, Bitmap bmp) {
        ImageView iv = new ImageView(act);
        iv.setImageBitmap(bmp);
        iv.setAdjustViewBounds(true);
        iv.setMaxHeight(Math.round(act.getResources().getDisplayMetrics().heightPixels * 0.45f));
        iv.setContentDescription(I18n.t(act, R.string.instants_preview_title));
        iv.setOutlineProvider(new ViewOutlineProvider() {
            @Override public void getOutline(View v, Outline o) {
                o.setRoundRect(0, 0, v.getWidth(), v.getHeight(), dlg.dp(16));
            }
        });
        iv.setClipToOutline(true);
        LinearLayout box = new LinearLayout(act);
        box.setGravity(android.view.Gravity.CENTER);
        box.setPadding(0, dlg.dp(12), 0, dlg.dp(4));
        box.addView(iv, new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT));
        return box;
    }

    private static void resume(Method run, Object step, Object[] args) {
        try {
            XposedBridge.invokeOriginalMethod(run, step, args);
            ModuleLog.line(TAG + "sent");
        } catch (Throwable t) {
            ModuleLog.line(TAG + "⚠️ send: " + t);
        }
    }

    private void drop(Method run, Object step, Object[] args) {
        Object owner = null, original = null;
        try {
            owner = camera.get(step);
            original = captured.get(owner);
            Object unit = unit(step.getClass().getClassLoader());
            captured.set(owner, Proxy.newProxyInstance(step.getClass().getClassLoader(),
                    new Class<?>[]{captured.getType()}, (proxy, method, a) -> switch (method.getName()) {
                        case "hashCode" -> System.identityHashCode(proxy);
                        case "equals" -> proxy == a[0];
                        case "toString" -> "InstantPreview";
                        default -> unit;
                    }));
            XposedBridge.invokeOriginalMethod(run, step, args);
            ModuleLog.line(TAG + "cancelled");
        } catch (Throwable t) {
            ModuleLog.line(TAG + "⚠️ cancel: " + t);
        } finally {
            try {
                if (original != null) captured.set(owner, original);
            } catch (Throwable t) {
                ModuleLog.line(TAG + "⚠️ restore: " + t);
            }
        }
        releaseStill(original, step);
    }

    /** Lets the camera free the full-size still it kept for the photo that is not sent. */
    private void releaseStill(Object callback, Object step) {
        try {
            Object id = stillId == null ? null : stillId.get(step);
            if (id == null || callback == null) return;
            for (Field f : callback.getClass().getDeclaredFields()) {
                f.setAccessible(true);
                Object vm = f.get(callback);
                if (vm == null || !VIEW_MODEL.equals(vm.getClass().getName())) continue;
                for (Method m : vm.getClass().getDeclaredMethods()) {
                    Class<?>[] t = m.getParameterTypes();
                    if (Modifier.isStatic(m.getModifiers()) && m.getReturnType() == void.class
                            && t.length == 2 && t[0] == vm.getClass() && t[1] == Long.class) {
                        m.setAccessible(true);
                        m.invoke(null, vm, id);
                        return;
                    }
                }
            }
        } catch (Throwable t) {
            ModuleLog.line(TAG + "⚠️ release: " + t);
        }
    }
}
