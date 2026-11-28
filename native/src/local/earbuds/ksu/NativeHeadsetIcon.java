package local.earbuds.ksu;

import android.bluetooth.BluetoothDevice;
import android.bluetooth.BluetoothProfile;
import android.content.Context;
import android.os.Handler;
import android.os.HandlerThread;
import android.os.Process;
import android.util.Log;

import java.lang.reflect.Field;
import java.lang.reflect.InvocationHandler;
import java.lang.reflect.Method;
import java.lang.reflect.Proxy;
import java.util.Collection;
import java.util.List;

final class NativeHeadsetIcon {
    private static final long SYSTEM_UI_VERSION = 202602260L;
    private static final String SLOT = "wireless_headset";
    private final Handler main;
    private final Handler worker;
    private final Object cachedDevices;
    private final Object iconController;
    private final Object slots;
    private final Method getCachedDevices;
    private final Field deviceField;
    private final Method getProfiles;
    private final Method getProfileId;
    private final Method isConnectedProfile;
    private final Method getHolder;
    private final Method isVisible;
    private final Method setVisibility;
    private final Runnable readConnection = this::readConnection;
    private boolean connected;
    private boolean readFailed;
    private Object shownByModule;

    static void start(Context application, Handler main) {
        new HandlerThread("HuaweiEarbudsStatus", Process.THREAD_PRIORITY_BACKGROUND) {
            @Override protected void onLooperPrepared() {
                try {
                    if (application.getPackageManager().getPackageInfo(application.getPackageName(), 0)
                            .getLongVersionCode() != SYSTEM_UI_VERSION) {
                        quitSafely();
                        return;
                    }
                    Handler worker = new Handler(getLooper());
                    main.post(() -> {
                        try {
                            new NativeHeadsetIcon(application, main, worker);
                            Log.i(NativeEntry.TAG, "Watching Bluetooth audio for the native headset icon");
                        } catch (ReflectiveOperationException | RuntimeException | LinkageError failure) {
                            Log.w(NativeEntry.TAG, "Cannot attach native headset status", failure);
                            quitSafely();
                        }
                    });
                } catch (Exception | LinkageError failure) {
                    Log.w(NativeEntry.TAG, "Cannot verify SystemUI for headset status", failure);
                    quitSafely();
                }
            }
        }.start();
    }

    private NativeHeadsetIcon(Context application, Handler main, Handler worker) throws ReflectiveOperationException {
        this.main = main;
        this.worker = worker;
        ClassLoader systemUi = application.getClassLoader();
        Object component = application.getClass().getField("mSysUIComponent").get(application);
        Object bluetooth = providedBy(component, "bluetoothControllerImplProvider");
        iconController = providedBy(component, "statusBarIconControllerImplProvider");
        Object queue = providedBy(component, "provideCommandQueueProvider");

        Object localBluetooth = bluetooth.getClass().getField("mLocalBluetoothManager").get(bluetooth);
        cachedDevices = localBluetooth.getClass().getField("mCachedDeviceManager").get(localBluetooth);
        getCachedDevices = cachedDevices.getClass().getMethod("getCachedDevicesCopy");
        Class<?> cached = systemUi.loadClass("com.android.settingslib.bluetooth.CachedBluetoothDevice");
        Class<?> profile = systemUi.loadClass("com.android.settingslib.bluetooth.LocalBluetoothProfile");
        deviceField = cached.getField("mDevice");
        getProfiles = cached.getMethod("getProfiles");
        getProfileId = profile.getMethod("getProfileId");
        isConnectedProfile = cached.getMethod("isConnectedProfile", profile);

        slots = iconController.getClass().getField("mStatusBarIconList").get(iconController);
        getHolder = slots.getClass().getMethod("getIconHolder", int.class, String.class);
        isVisible = getHolder.getReturnType().getMethod("isVisible");
        setVisibility = iconController.getClass().getMethod("setIconVisibility", String.class, boolean.class);

        Class<?> queueCallbacks = systemUi.loadClass("com.android.systemui.statusbar.CommandQueue$Callbacks");
        Object iconListener = listener(queueCallbacks, (proxy, method, args) -> {
            if ((connected || shownByModule != null)
                    && ("setIcon".equals(method.getName()) || "removeIcon".equals(method.getName()))
                    && SLOT.equals(args[0])) {
                main.post(this::updateIcon);
            }
            return null;
        });
        Class<?> bluetoothCallback = systemUi.loadClass("com.android.systemui.statusbar.policy.BluetoothController$Callback");
        Object bluetoothListener = listener(bluetoothCallback, (proxy, method, args) -> {
            if ("onBluetoothDevicesChanged".equals(method.getName()) || "onBluetoothStateChange".equals(method.getName())) {
                scheduleRead();
            }
            return null;
        });
        queue.getClass().getMethod("addCallback", queueCallbacks).invoke(queue, iconListener);
        try {
            bluetooth.getClass().getMethod("addCallback", Object.class).invoke(bluetooth, bluetoothListener);
        } catch (ReflectiveOperationException failure) {
            queue.getClass().getMethod("removeCallback", queueCallbacks).invoke(queue, iconListener);
            throw failure;
        }
        scheduleRead();
    }

    private void scheduleRead() {
        if (!worker.hasCallbacks(readConnection)) worker.postDelayed(readConnection, 150);
    }

    private void readConnection() {
        try {
            boolean present = hasConnectedHeadset();
            readFailed = false;
            main.post(() -> {
                connected = present;
                updateIcon();
            });
        } catch (ReflectiveOperationException | RuntimeException | LinkageError failure) {
            if (!readFailed) Log.w(NativeEntry.TAG, "Cannot read connected headsets", failure);
            readFailed = true;
        }
    }

    private boolean hasConnectedHeadset() throws ReflectiveOperationException {
        // The controller's aggregate device list updates asynchronously after its callbacks.
        for (Object cached : (Collection<?>) getCachedDevices.invoke(cachedDevices)) {
            BluetoothDevice device = (BluetoothDevice) deviceField.get(cached);
            List<?> profiles = (List<?>) getProfiles.invoke(cached);
            if (profiles.isEmpty()) continue;
            if (HuaweiProtocol.Model.match(device.getName()) == null
                    && HuaweiProtocol.Model.match(device.getAlias()) == null) continue;
            for (Object profile : profiles) {
                int id = (int) getProfileId.invoke(profile);
                if ((id == BluetoothProfile.A2DP || id == BluetoothProfile.HEADSET || id == BluetoothProfile.LE_AUDIO)
                        && (boolean) isConnectedProfile.invoke(cached, profile)) return true;
            }
        }
        return false;
    }

    private void updateIcon() {
        if (!connected && shownByModule == null) return;
        try {
            Object holder = getHolder.invoke(slots, 0, SLOT);
            if (connected) {
                if (holder != null && !(boolean) isVisible.invoke(holder)) {
                    setVisibility.invoke(iconController, SLOT, true);
                    shownByModule = holder;
                }
            } else {
                // SystemUI replaces the holder when the system publishes an update to this slot.
                if (holder == shownByModule) setVisibility.invoke(iconController, SLOT, false);
                shownByModule = null;
            }
        } catch (ReflectiveOperationException | RuntimeException | LinkageError failure) {
            Log.w(NativeEntry.TAG, "Cannot update native headset icon", failure);
        }
    }

    private static Object providedBy(Object component, String name) throws ReflectiveOperationException {
        Field field = component.getClass().getField(name);
        return field.getType().getMethod("get").invoke(field.get(component));
    }

    private static Object listener(Class<?> type, InvocationHandler handler) {
        return Proxy.newProxyInstance(type.getClassLoader(), new Class<?>[]{type}, (proxy, method, args) ->
                switch (method.getName()) {
                    case "equals" -> proxy == args[0];
                    case "hashCode" -> System.identityHashCode(proxy);
                    case "toString" -> type.getName() + " (Huawei earbuds)";
                    default -> handler.invoke(proxy, method, args);
                });
    }
}
