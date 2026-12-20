package ps.reso.instaeclipse.mods.media;

import android.app.ActivityOptions;
import android.app.PendingIntent;
import android.app.Service;
import android.content.Intent;
import android.net.Uri;
import android.os.Binder;
import android.os.Build;
import android.os.Handler;
import android.os.IBinder;
import android.os.Looper;
import android.os.Parcel;
import android.os.Parcelable;
import android.os.RemoteException;

import java.util.LinkedHashMap;
import java.util.Map;
import java.util.UUID;

import ps.reso.instaeclipse.utils.ipc.BrokerPayload;
import ps.reso.instaeclipse.utils.ipc.CompanionBridge;

/** Only this broker is exported. Tokens target private components and cannot be filled in. */
public final class DownloadBrokerService extends Service {
    @Override public void onCreate() {
        super.onCreate();
        FrameSessionCache.cleanupOrphans(getCacheDir());
    }
    private final Handler expiry = new Handler(Looper.getMainLooper());
    private final IBinder broker = new Binder() {
        @Override protected boolean onTransact(int code, Parcel data, Parcel reply, int flags) throws RemoteException {
            if (code == INTERFACE_TRANSACTION) { reply.writeString(CompanionBridge.DESCRIPTOR); return true; }
            if (code < CompanionBridge.DOWNLOAD || code > CompanionBridge.ACTIVITY) return super.onTransact(code, data, reply, flags);
            // onBind cannot authenticate its eventual callers. Check the actual transaction UID.
            // The reason (copy not approved / public patch key) crosses back so Instagram can say what to do.
            if (!CompanionBridge.isTrustedCaller(DownloadBrokerService.this, Binder.getCallingUid()))
                throw ps.reso.instaeclipse.utils.core.IpcSecurity.denied(DownloadBrokerService.this, Binder.getCallingUid());
            if (reply == null || data.dataSize() > BrokerPayload.MAX_PARCEL_BYTES || data.hasFileDescriptors())
                throw new IllegalArgumentException("Invalid companion request");
            data.enforceInterface(CompanionBridge.DESCRIPTOR);
            Intent target;
            if (code == CompanionBridge.DOWNLOAD) {
                String json = BrokerPayload.request(data.readString()).toJson();
                target = new Intent(DownloadBrokerService.this, DownloadSaveService.class)
                        .putExtra(DownloadSaveService.EXTRA_REQUEST, json);
            } else if (code == CompanionBridge.LEGACY) {
                android.os.Bundle values = ps.reso.instaeclipse.utils.ipc.LegacyBrokerPayload.validate(
                        data.readBundle(android.os.Bundle.class.getClassLoader()));
                target = new Intent(DownloadBrokerService.this, DownloadSaveService.class).putExtras(values);
            } else {
                String name = data.readString();
                int count = data.readInt();
                if (count < 0 || count > 4) throw new IllegalArgumentException("Invalid companion request");
                Map<String, String> extras = new LinkedHashMap<>();
                for (int i = 0; i < count; i++) {
                    String key = data.readString(), value = data.readString();
                    if (key == null || value == null || extras.put(key, value) != null)
                        throw new IllegalArgumentException("Invalid companion request");
                }
                extras = BrokerPayload.activity(name, extras);
                // Config and data imports go back to the app that asked (official Instagram or a trusted clone).
                if (BrokerPayload.IMPORT.equals(name) || BrokerPayload.DATA_IMPORT.equals(name)) {
                    String caller = CompanionBridge.trustedCallerPackage(DownloadBrokerService.this, Binder.getCallingUid());
                    if (caller != null) {
                        extras = new LinkedHashMap<>(extras);
                        extras.put("target_package", caller);
                    }
                }
                // A screen opened from Instagram gets a task of its own: Back closes it and lands in
                // Instagram again, never in the InstaEclipse app that may sit in the usual task.
                target = new Intent().setClassName(DownloadBrokerService.this, name).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK
                        | Intent.FLAG_ACTIVITY_NEW_DOCUMENT | Intent.FLAG_ACTIVITY_MULTIPLE_TASK);
                for (Map.Entry<String, String> item : extras.entrySet()) {
                    if (BrokerPayload.LOCATION.equals(name)) target.putExtra(item.getKey(),
                            BrokerPayload.coordinate(item.getValue(), item.getKey().equals("lat") ? 90 : 180));
                    else target.putExtra(item.getKey(), item.getValue());
                }
                // "Patch again" from a copy's menu: always that copy, as the verified caller.
                if (BrokerPayload.PATCHER.equals(name)) {
                    String caller = CompanionBridge.trustedCallerPackage(DownloadBrokerService.this, Binder.getCallingUid());
                    if (caller == null) throw new IllegalArgumentException("Invalid companion request");
                    target.putExtra(ps.reso.instaeclipse.utils.patcher.PatcherActivity.EXTRA_USE_INSTALLED, true)
                            .putExtra(ps.reso.instaeclipse.utils.patcher.PatcherActivity.EXTRA_PACKAGE, caller);
                }
            }
            if (data.dataAvail() != 0) throw new IllegalArgumentException("Invalid companion request");
            target.setData(new Uri.Builder().scheme("instaeclipse-broker").authority("job")
                    .appendPath(UUID.randomUUID().toString()).build());
            long identity = Binder.clearCallingIdentity();
            try {
                int tokenFlags = PendingIntent.FLAG_IMMUTABLE | PendingIntent.FLAG_ONE_SHOT;
                PendingIntent token;
                if (code == CompanionBridge.ACTIVITY) {
                    ActivityOptions options = ActivityOptions.makeBasic();
                    // API 35 creator opt-in, while keeping compilation/API 28 compatibility.
                    if (Build.VERSION.SDK_INT >= 35) {
                        try { ActivityOptions.class.getMethod("setPendingIntentCreatorBackgroundActivityStartMode", int.class)
                                .invoke(options, 1); } catch (ReflectiveOperationException error) {
                            throw new IllegalStateException("Companion launch unavailable");
                        }
                    }
                    token = PendingIntent.getActivity(DownloadBrokerService.this, 0, target, tokenFlags, options.toBundle());
                } else token = PendingIntent.getForegroundService(DownloadBrokerService.this, 0, target, tokenFlags);
                // No persistent download queue holds signed URLs, and an unused token expires here.
                // One exception: when a companion download fails, DownloadSaveService keeps its
                // request in the companion's private Media Center index (media_center.db, never
                // backed up) so "Try again" can resend it. It is kept only until the link's own
                // oe= expiry and at most 6 hours, then deleted (MediaRetry.until, purgeRetries);
                // a successful save or deleting the entry removes it sooner.
                expiry.postDelayed(token::cancel, 30_000);
                reply.writeNoException();
                token.writeToParcel(reply, Parcelable.PARCELABLE_WRITE_RETURN_VALUE);
                return true;
            } finally { Binder.restoreCallingIdentity(identity); }
        }
    };
    @Override public IBinder onBind(Intent intent) { return broker; }
    @Override public int onStartCommand(Intent intent, int flags, int startId) {
        stopSelfResult(startId);
        return START_NOT_STICKY;
    }
}
