package local.earbuds.ksu;

import android.bluetooth.BluetoothAdapter;
import android.content.ContentProvider;
import android.content.ContentValues;
import android.content.pm.PackageManager;
import android.database.Cursor;
import android.net.Uri;
import android.os.Binder;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;

import java.util.Arrays;
import java.util.HexFormat;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.FutureTask;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;

public final class NativePanelProvider extends ContentProvider {
    private static final String MILINK = "com.milink.service";
    private static final byte[] MI_CERT = HexFormat.of().parseHex(
            "c9009d01ebf9f5d0302bc71b2fe9aa9a47a432bba17308a3111b75d7b2149025");
    private final Handler main = new Handler(Looper.getMainLooper());

    @Override public boolean onCreate() {
        return true;
    }

    @Override public Bundle call(String method, String address, Bundle extras) {
        requireMiLink();
        if (!BluetoothAdapter.checkBluetoothAddress(address)) throw new IllegalArgumentException("Invalid earbud address");
        Bundle args = extras == null ? Bundle.EMPTY : extras;
        if (Looper.myLooper() == main.getLooper()) return apply(method, address, args);
        FutureTask<Bundle> result = new FutureTask<>(() -> apply(method, address, args));
        main.post(result);
        try {
            return result.get(750, TimeUnit.MILLISECONDS);
        } catch (InterruptedException interrupted) {
            result.cancel(false);
            Thread.currentThread().interrupt();
            return Bundle.EMPTY;
        } catch (ExecutionException | TimeoutException unavailable) {
            result.cancel(false);
            return Bundle.EMPTY;
        }
    }

    private void requireMiLink() {
        PackageManager packages = getContext().getPackageManager();
        try {
            if (packages.getPackageUid(MILINK, 0) == Binder.getCallingUid()
                    && packages.hasSigningCertificate(MILINK, MI_CERT, PackageManager.CERT_INPUT_SHA256)) {
                return;
            }
        } catch (PackageManager.NameNotFoundException ignored) {
            // MiLink is absent or belongs to a different Android user.
        }
        throw new SecurityException("Native panel calls require the Xiaomi MiLink package");
    }

    private Bundle apply(String method, String address, Bundle args) {
        if (EarbudsService.isHandoffActive(getContext())) {
            Bundle state = new Bundle();
            state.putBoolean("paused", true);
            state.putString("status", EarbudsService.HANDOFF_STATUS);
            return state;
        }
        EarbudsService service = EarbudsService.current;
        if (service == null) return Bundle.EMPTY;
        for (EarbudsService.Session session : service.devices()) {
            if (!session.model.nativeDetail() || !address.equals(session.device.getAddress())) continue;
            int mode = args.getInt("mode", -1);
            switch (method) {
                case "state" -> session.nativePanelRead();
                case "refresh" -> { if (!session.busy()) session.refreshNative(); }
                case "anc" -> session.setAnc(checked(mode, 3), HuaweiProtocol.UNKNOWN);
                case "spatial" -> session.setSpatialMode(checked(mode, 3));
                case "anc_level", "transparency_level" -> {
                    int activeMode = "anc_level".equals(method) ? 1 : 2;
                    if (mode >= 0 && session.anc != null && session.anc.mode() == activeMode) {
                        session.setAnc(activeMode, mode);
                    }
                }
                case "gesture" -> {
                    HuaweiProtocol.Gesture[] gestures = HuaweiProtocol.Gesture.values();
                    HuaweiProtocol.Gesture gesture = gestures[checked(mode, gestures.length)];
                    int side = checked(args.getInt("side", -1), 2);
                    int action = args.getInt("action", -1);
                    if (Arrays.stream(gesture.codes(session.model)).noneMatch(code -> code == action)) {
                        throw new IllegalArgumentException("Invalid gesture action");
                    }
                    session.setGesture(gesture, side, action);
                }
                default -> throw new IllegalArgumentException("Invalid earbud operation");
            }
            Bundle state = new Bundle();
            state.putBoolean("ready", session.ready);
            state.putBoolean("busy", session.busy());
            state.putString("status", session.status);
            state.putInt("anc", session.anc == null ? -1 : session.anc.mode());
            state.putInt("anc_level", session.anc == null ? -1 : session.anc.level());
            state.putInt("spatial", session.spatialMode);
            HuaweiProtocol.Battery battery = session.battery;
            if (battery != null) {
                putBattery(state, "left", battery.left());
                putBattery(state, "right", battery.right());
                putBattery(state, "case", battery.chargingCase());
            }
            session.gestures.forEach((gesture, tick) ->
                    state.putIntArray(gesture.name(), new int[]{tick.left(), tick.right()}));
            return state;
        }
        return Bundle.EMPTY;
    }

    private static int checked(int value, int limit) {
        if (value < 0 || value >= limit) throw new IllegalArgumentException("Invalid earbud setting value");
        return value;
    }

    private static void putBattery(Bundle state, String key, HuaweiProtocol.Pod pod) {
        if (pod != null) state.putString(key, pod.label());
    }

    @Override public Cursor query(Uri uri, String[] projection, String selection, String[] args, String sort) {
        throw new UnsupportedOperationException();
    }

    @Override public String getType(Uri uri) {
        return null;
    }

    @Override public Uri insert(Uri uri, ContentValues values) {
        throw new UnsupportedOperationException();
    }

    @Override public int delete(Uri uri, String selection, String[] args) {
        throw new UnsupportedOperationException();
    }

    @Override public int update(Uri uri, ContentValues values, String selection, String[] args) {
        throw new UnsupportedOperationException();
    }
}
