package local.earbuds.ksu;

import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.app.Service;
import android.bluetooth.BluetoothA2dp;
import android.bluetooth.BluetoothAdapter;
import android.bluetooth.BluetoothDevice;
import android.bluetooth.BluetoothHeadset;
import android.bluetooth.BluetoothManager;
import android.bluetooth.BluetoothProfile;
import android.bluetooth.BluetoothSocket;
import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.content.pm.PackageManager;
import android.os.Handler;
import android.os.IBinder;
import android.os.Looper;
import android.os.ParcelUuid;
import android.os.SystemClock;

import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.util.ArrayList;
import java.util.EnumMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.TimeUnit;
import java.util.function.Predicate;
import java.util.stream.Collectors;

public final class EarbudsService extends Service {
    static final String PREFS = "earbuds";
    static final String ENABLED = "monitor";
    static final String ALERTS = "alerts";
    private static final String HANDOFF = "official_app_handoff";
    static final String HANDOFF_STATUS = "已暂停联动，可在耳机应用恢复";
    private static final long IDLE_MS = 8_000L;
    private static final long PANEL_GAP_MS = 4_000L;
    static final List<Runnable> observers = new ArrayList<>();
    private static int visiblePanels;
    static EarbudsService current;
    private static final String MONITOR_CHANNEL = "monitor";
    private static final String CONNECT_CHANNEL = "connections";
    private static final int FOREGROUND_ID = 1;
    private static final String BATTERY_CHANGED = "android.bluetooth.device.action.BATTERY_LEVEL_CHANGED";
    private static final String BATTERY_LEVEL = "android.bluetooth.device.extra.BATTERY_LEVEL";
    private static final UUID SPP = UUID.fromString("00001101-0000-1000-8000-00805f9b34fb");
    private final Handler main = new Handler(Looper.getMainLooper());
    private final Map<String, Session> sessions = new LinkedHashMap<>();
    private final Map<Integer, BluetoothProfile> profiles = new LinkedHashMap<>();
    private final Set<Integer> pendingProfiles = new HashSet<>();
    private BluetoothAdapter adapter;
    private NotificationManager notifications;
    private String lastMonitorMessage;

    private final BluetoothProfile.ServiceListener profileListener = new BluetoothProfile.ServiceListener() {
        @Override public void onServiceConnected(int type, BluetoothProfile proxy) {
            if (current != EarbudsService.this) {
                adapter.closeProfileProxy(type, proxy);
                return;
            }
            pendingProfiles.remove(type);
            profiles.put(type, proxy);
            detectConnected();
        }

        @Override public void onServiceDisconnected(int type) {
            profiles.remove(type);
            pendingProfiles.add(type);
        }
    };

    private final BroadcastReceiver bluetoothEvents = new BroadcastReceiver() {
        @Override public void onReceive(Context context, Intent intent) {
            String action = intent.getAction();
            if (BluetoothAdapter.ACTION_STATE_CHANGED.equals(action)) {
                if (intent.getIntExtra(BluetoothAdapter.EXTRA_STATE, -1) == BluetoothAdapter.STATE_ON) {
                    detectConnected();
                } else {
                    for (String address : List.copyOf(sessions.keySet())) remove(address);
                }
                return;
            }

            BluetoothDevice device = intent.getParcelableExtra(BluetoothDevice.EXTRA_DEVICE, BluetoothDevice.class);
            if (device == null) return;
            if (BATTERY_CHANGED.equals(action)) {
                if (hasConnectedAudio(device)) add(device);
                Session session = sessions.get(device.getAddress());
                int level = intent.getIntExtra(BATTERY_LEVEL, HuaweiProtocol.UNKNOWN);
                if (level < 0 || level > 100) level = HuaweiProtocol.UNKNOWN;
                if (session != null && session.systemBattery != level) {
                    session.systemBattery = level;
                    if (session.notified && session.battery == null) connectionNotification(session);
                    changed();
                }
                return;
            }
            if (BluetoothDevice.ACTION_ACL_DISCONNECTED.equals(action)) {
                if (intent.getIntExtra(BluetoothDevice.EXTRA_TRANSPORT, BluetoothDevice.TRANSPORT_BREDR)
                        != BluetoothDevice.TRANSPORT_LE) remove(device.getAddress());
                return;
            }
            int state = intent.getIntExtra(BluetoothProfile.EXTRA_STATE, -1);
            if (state == BluetoothProfile.STATE_CONNECTED) add(device);
            if (state == BluetoothProfile.STATE_DISCONNECTED) {
                String address = device.getAddress();
                Session session = sessions.get(address);
                if (session != null) main.postDelayed(() -> {
                    if (sessions.get(address) == session && !hasConnectedAudio(device)) remove(address);
                }, 800);
            }
        }
    };

    @Override public void onCreate() {
        super.onCreate();
        current = this;
        notifications = getSystemService(NotificationManager.class);
        notifications.createNotificationChannel(new NotificationChannel(
                MONITOR_CHANNEL, "耳机监听", NotificationManager.IMPORTANCE_LOW));
        notifications.createNotificationChannel(new NotificationChannel(
                CONNECT_CHANNEL, "耳机连接提醒", NotificationManager.IMPORTANCE_HIGH));
        adapter = getSystemService(BluetoothManager.class).getAdapter();
        IntentFilter filter = new IntentFilter(BluetoothA2dp.ACTION_CONNECTION_STATE_CHANGED);
        filter.addAction(BluetoothHeadset.ACTION_CONNECTION_STATE_CHANGED);
        filter.addAction(BluetoothDevice.ACTION_ACL_DISCONNECTED);
        filter.addAction(BluetoothAdapter.ACTION_STATE_CHANGED);
        filter.addAction(BATTERY_CHANGED);
        registerReceiver(bluetoothEvents, filter, Context.RECEIVER_EXPORTED);
    }

    @Override public int onStartCommand(Intent intent, int flags, int startId) {
        if (!canMonitor(this) || adapter == null) {
            stopSelf();
            return START_NOT_STICKY;
        }
        lastMonitorMessage = monitorMessage();
        startForeground(FOREGROUND_ID, monitorNotification(lastMonitorMessage));
        bindProfile(BluetoothProfile.A2DP);
        bindProfile(BluetoothProfile.HEADSET);
        detectConnected();
        return START_STICKY;
    }

    private void bindProfile(int type) {
        if (!profiles.containsKey(type) && pendingProfiles.add(type)
                && !adapter.getProfileProxy(this, profileListener, type)) pendingProfiles.remove(type);
    }

    private boolean hasConnectedAudio(BluetoothDevice device) {
        if (!hasBluetoothPermission(this)) return false;
        return profiles.values().stream()
                .anyMatch(profile -> profile.getConnectionState(device) == BluetoothProfile.STATE_CONNECTED);
    }

    static boolean hasBluetoothPermission(Context context) {
        return context.checkSelfPermission(android.Manifest.permission.BLUETOOTH_CONNECT)
                == PackageManager.PERMISSION_GRANTED;
    }

    static boolean canMonitor(Context context) {
        return hasBluetoothPermission(context)
                && context.getSharedPreferences(PREFS, MODE_PRIVATE).getBoolean(ENABLED, false);
    }

    static boolean isHandoffActive(Context context) {
        return context.getSharedPreferences(PREFS, MODE_PRIVATE).getBoolean(HANDOFF, false);
    }

    static void setHandoff(Context context, boolean paused) {
        context.getSharedPreferences(PREFS, MODE_PRIVATE).edit().putBoolean(HANDOFF, paused).apply();
        EarbudsService service = current;
        if (service == null) return;
        for (Session session : service.sessions.values()) {
            if (paused) {
                session.stop();
                session.clearReadback();
                session.status = HANDOFF_STATUS;
            } else {
                session.connect();
            }
        }
        service.clearConnectionNotifications();
        service.changed();
    }

    List<Session> devices() {
        return List.copyOf(sessions.values());
    }

    static void appPanelOpened() {
        visiblePanels++;
        if (current != null) {
            for (Session session : current.sessions.values()) session.refresh();
        }
    }

    static void appPanelClosed() {
        visiblePanels--;
        if (visiblePanels == 0 && current != null) {
            for (Session session : current.sessions.values()) session.deferIdle();
        }
    }

    void detectConnected() {
        if (!hasBluetoothPermission(this) || adapter == null || !adapter.isEnabled()) return;
        for (BluetoothProfile profile : profiles.values()) {
            for (BluetoothDevice device : profile.getConnectedDevices()) add(device);
        }
        changed();
    }

    private void add(BluetoothDevice device) {
        if (!hasBluetoothPermission(this) || device.getBondState() != BluetoothDevice.BOND_BONDED) return;
        HuaweiProtocol.Model model = HuaweiProtocol.Model.match(device.getName());
        if (model == null) model = HuaweiProtocol.Model.match(device.getAlias());
        if (model == null || sessions.containsKey(device.getAddress())) return;
        Session session = new Session(device, model);
        sessions.put(device.getAddress(), session);
        updateMonitorMessage();
        session.connect();
        changed();
        main.postDelayed(() -> {
            if (sessions.get(device.getAddress()) == session && !session.notified) {
                connectionNotification(session);
            }
        }, 2300);
    }

    private void remove(String address) {
        Session session = sessions.remove(address);
        if (session == null) return;
        session.stop();
        notifications.cancel(address, 2);
        updateMonitorMessage();
        changed();
    }

    @Override public void onDestroy() {
        current = null;
        unregisterReceiver(bluetoothEvents);
        for (Session session : sessions.values()) {
            session.stop();
            notifications.cancel(session.device.getAddress(), 2);
        }
        sessions.clear();
        profiles.forEach((type, proxy) -> adapter.closeProfileProxy(type, proxy));
        profiles.clear();
        main.removeCallbacksAndMessages(null);
        stopForeground(STOP_FOREGROUND_REMOVE);
        signalObservers();
        super.onDestroy();
    }

    @Override public IBinder onBind(Intent intent) {
        return null;
    }

    static void signalObservers() {
        for (Runnable observer : List.copyOf(observers)) observer.run();
    }

    private void changed() {
        if (current == this) signalObservers();
    }

    private void updateMonitorMessage() {
        String message = monitorMessage();
        if (!message.equals(lastMonitorMessage)) {
            lastMonitorMessage = message;
            notifications.notify(FOREGROUND_ID, monitorNotification(message));
        }
    }

    private String monitorMessage() {
        return sessions.isEmpty() ? "等待已配对的耳机连接"
                : String.join(" · ", sessions.values().stream().map(session -> session.model.label)
                        .collect(Collectors.toList()));
    }

    private Notification monitorNotification(String message) {
        return new Notification.Builder(this, MONITOR_CHANNEL)
                .setSmallIcon(R.drawable.ic_earbuds)
                .setContentTitle(getString(R.string.app_name))
                .setContentText(message)
                .setOngoing(true)
                .setContentIntent(panelIntent())
                .build();
    }

    private PendingIntent panelIntent() {
        return PendingIntent.getActivity(this, 0, new Intent(this, QuickPanelActivity.class),
                PendingIntent.FLAG_IMMUTABLE | PendingIntent.FLAG_UPDATE_CURRENT);
    }

    private void connectionNotification(Session session) {
        if (!getSharedPreferences(PREFS, MODE_PRIVATE).getBoolean(ALERTS, true)) return;
        if (!notifications.areNotificationsEnabled()) return;
        String content = session.battery != null ? session.battery.label()
                : session.systemBattery >= 0 ? "设备电量 " + session.systemBattery + "%" : "打开耳机面板查看";
        notifications.notify(session.device.getAddress(), 2, new Notification.Builder(this, CONNECT_CHANNEL)
                .setSmallIcon(R.drawable.ic_earbuds)
                .setContentTitle(session.model.label + " 已连接")
                .setContentText(content)
                .setStyle(new Notification.BigTextStyle().bigText(content))
                .setOnlyAlertOnce(true)
                .setContentIntent(panelIntent())
                .build());
        session.notified = true;
    }

    void clearConnectionNotifications() {
        for (String address : sessions.keySet()) notifications.cancel(address, 2);
    }

    final class Session {
        final BluetoothDevice device;
        final HuaweiProtocol.Model model;
        final EnumMap<HuaweiProtocol.Gesture, HuaweiProtocol.Tick> gestures =
                new EnumMap<>(HuaweiProtocol.Gesture.class);
        final EnumMap<HuaweiProtocol.Feature, Boolean> features =
                new EnumMap<>(HuaweiProtocol.Feature.class);
        final Map<String, HuaweiProtocol.DualDevice> dualDevices = new LinkedHashMap<>();
        HuaweiProtocol.Battery battery;
        int systemBattery = HuaweiProtocol.UNKNOWN;
        HuaweiProtocol.Anc anc;
        HuaweiEqualizer.State equalizer;
        int spatialMode = HuaweiProtocol.UNKNOWN;
        int spatialScene = HuaweiProtocol.UNKNOWN;
        int nodAction = HuaweiProtocol.UNKNOWN;
        int shakeAction = HuaweiProtocol.UNKNOWN;
        String status = "";
        boolean ready;
        boolean notified;
        private Link link;
        private Predicate<HuaweiProtocol.Report> confirmation;
        private Runnable confirmationTimeout;
        private long lastPanelRead = Long.MIN_VALUE / 2;
        private long lastRefresh = Long.MIN_VALUE / 2;
        private boolean lastRefreshExtended;
        private final Runnable releaseIdle = () -> {
            if (visiblePanels > 0 || busy() || link == null) return;
            stop();
            status = "音频已连接 · 控制通道空闲";
            changed();
        };

        Session(BluetoothDevice device, HuaweiProtocol.Model model) {
            this.device = device;
            this.model = model;
        }

        void connect() {
            if (sessions.get(device.getAddress()) != this) return;
            if (!model.rfcommBattery()) {
                status = "蓝牙音频已连接";
                return;
            }
            if (isHandoffActive(EarbudsService.this)) {
                status = HANDOFF_STATUS;
                return;
            }
            if (link != null) {
                deferIdle();
                return;
            }
            status = "正在连接耳机控制通道…";
            clearSettings();
            Link next = new Link(this);
            link = next;
            next.start();
            deferIdle();
            changed();
        }

        void nativePanelRead() {
            if (isHandoffActive(EarbudsService.this)) return;
            long now = SystemClock.elapsedRealtime();
            boolean newPanel = now - lastPanelRead > PANEL_GAP_MS;
            lastPanelRead = now;
            if (newPanel) refreshSettings(false, true);
            else if (link != null) deferIdle();
        }

        private void deferIdle() {
            main.removeCallbacks(releaseIdle);
            if (link != null) main.postDelayed(releaseIdle, IDLE_MS);
        }

        void refresh() {
            refreshSettings(true, true);
        }

        void refreshNative() {
            lastPanelRead = SystemClock.elapsedRealtime();
            refreshSettings(false, true);
        }

        private void refreshSettings(boolean extended, boolean includeBattery) {
            if (link == null) {
                connect();
                return;
            }
            deferIdle();
            if (!ready || busy()) return;
            long now = SystemClock.elapsedRealtime();
            if (now - lastRefresh < 1_500 && (!extended || lastRefreshExtended)) return;
            lastRefresh = now;
            lastRefreshExtended = extended;
            if (includeBattery) link.send(HuaweiProtocol.BATTERY_QUERY);
            if (model.spatial()) link.send(HuaweiProtocol.SPATIAL_QUERY);
            if (model.noise.supportsMode(1)) link.send(HuaweiProtocol.ANC_QUERY);
            if (extended || model.clip2()) {
                for (HuaweiProtocol.Gesture gesture : HuaweiProtocol.Gesture.values()) {
                    if (gesture.supports(model)) link.send(gesture.query());
                }
            }
            if (!extended) return;
            if (HuaweiEqualizer.supportsReadback(model)) link.send(HuaweiEqualizer.QUERY);
            for (HuaweiProtocol.Feature feature : HuaweiProtocol.Feature.values()) {
                if (feature.supports(model)) link.send(feature.query());
            }
            if (model == HuaweiProtocol.Model.BUDS_7I) {
                // The accessory returns one record per saved device.
                dualDevices.clear();
                link.send(HuaweiProtocol.DUAL_DEVICE_QUERY);
                changed();
            }
        }

        private void linkReady() {
            ready = true;
            status = "控制通道已连接";
            boolean appVisible = visiblePanels > 0;
            if (appVisible || SystemClock.elapsedRealtime() - lastPanelRead <= PANEL_GAP_MS) {
                refreshSettings(appVisible, false);
            } else {
                main.removeCallbacks(releaseIdle);
                main.postDelayed(releaseIdle, 1_200);
            }
            changed();
        }

        boolean busy() {
            return confirmation != null;
        }

        void setAnc(int mode, int level) {
            byte[] packet = model.ancPacket(mode, level);
            if (packet == null || anc == null) return;
            write(packet, HuaweiProtocol.ANC_QUERY, report -> {
                HuaweiProtocol.Anc state = report.anc();
                return state != null && state.mode() == mode
                        && (mode == 0 || level == HuaweiProtocol.UNKNOWN || state.level() == level);
            });
        }

        void setGesture(HuaweiProtocol.Gesture gesture, int side, int action) {
            if (!gesture.supports(model) || !gestures.containsKey(gesture)) return;
            write(gesture.set(model, side, action), gesture.query(), report -> {
                HuaweiProtocol.Tick state = report.gesture(gesture);
                return state != null && state.action(side) == action
                        && (!gesture.shared(model) || state.action(1 - side) == action);
            });
        }

        void setSpatialMode(int mode) {
            if (!model.spatial() || spatialMode == HuaweiProtocol.UNKNOWN) return;
            write(HuaweiProtocol.setSpatialMode(mode), HuaweiProtocol.SPATIAL_QUERY,
                    report -> report.spatialMode() == mode);
        }

        void setSpatialScene(int scene) {
            if (!model.clip2() || spatialScene == HuaweiProtocol.UNKNOWN) return;
            write(HuaweiProtocol.setSpatialScene(scene), HuaweiProtocol.SPATIAL_QUERY,
                    report -> report.spatialScene() == scene);
        }

        void setFeature(HuaweiProtocol.Feature feature, boolean enabled) {
            if (!feature.supports(model) || !features.containsKey(feature)) return;
            write(feature.set(enabled), feature.query(), report -> Boolean.valueOf(enabled).equals(feature.read(report)));
        }

        void setHeadAction(int field, int action) {
            if (!model.clip2()
                    || !Boolean.TRUE.equals(features.get(HuaweiProtocol.Feature.HEAD_MOTION))) return;
            write(HuaweiProtocol.setHeadAction(field, action), HuaweiProtocol.Feature.HEAD_MOTION.query(),
                    report -> report.headAction(field) == action);
        }

        void setSoundEffect(HuaweiEqualizer.Effect effect) {
            if (equalizer == null || !equalizer.offers(effect, model)) return;
            write(effect.packet(model), HuaweiEqualizer.QUERY, report -> {
                HuaweiEqualizer.State state = HuaweiEqualizer.read(report);
                return state != null && state.selected() == effect.id(model);
            });
        }

        void setEqualizer(HuaweiEqualizer.Preset preset) {
            if (HuaweiEqualizer.customOperation(model) == HuaweiProtocol.UNKNOWN || equalizer == null || !equalizer.editable()
                    || !preset.hasValidName()) return;
            write(HuaweiEqualizer.set(model, preset), HuaweiEqualizer.QUERY, report -> {
                HuaweiEqualizer.State state = HuaweiEqualizer.read(report);
                return state != null && state.confirms(preset);
            });
        }

        private void write(byte[] packet, byte[] query, Predicate<HuaweiProtocol.Report> confirm) {
            if (!ready || busy() || link == null || isHandoffActive(EarbudsService.this)) return;
            deferIdle();
            Link active = link;
            if (!active.send(packet)) {
                status = "耳机命令队列繁忙，请稍后重试";
                changed();
                return;
            }
            confirmation = confirm;
            status = "等待耳机确认…";
            main.postDelayed(() -> { if (active == link && confirmation == confirm) active.send(query); }, 350);
            main.postDelayed(() -> { if (active == link && confirmation == confirm) active.send(query); }, 1250);
            confirmationTimeout = () -> {
                confirmation = null;
                status = "未收到设置回读，请刷新确认";
                changed();
            };
            main.postDelayed(confirmationTimeout, 2600);
            changed();
        }

        private void receive(Link source, HuaweiProtocol.Report report) {
            if (source != link) return;
            boolean update = false;
            HuaweiProtocol.Battery incoming = report.battery();
            if (incoming != null) {
                update = !incoming.equals(battery);
                battery = incoming;
                if (update) connectionNotification(this);
            }
            HuaweiProtocol.Anc incomingAnc = report.anc();
            if (incomingAnc != null && model.noise.supportsMode(incomingAnc.mode())) {
                update |= !incomingAnc.equals(anc);
                anc = incomingAnc;
            }
            int incomingSpatialMode = report.spatialMode();
            if (model.spatial() && incomingSpatialMode != HuaweiProtocol.UNKNOWN) {
                update |= spatialMode != incomingSpatialMode;
                spatialMode = incomingSpatialMode;
            }
            update |= receiveSettings(report);
            if (confirmation != null && confirmation.test(report)) {
                main.removeCallbacks(confirmationTimeout);
                confirmation = null;
                status = "耳机已确认设置";
                update = true;
            }
            if (update) changed();
        }

        private boolean receiveSettings(HuaweiProtocol.Report report) {
            boolean update = false;
            for (HuaweiProtocol.Gesture gesture : HuaweiProtocol.Gesture.values()) {
                if (!gesture.supports(model)) continue;
                HuaweiProtocol.Tick state = report.gesture(gesture);
                if (state != null) update |= !state.equals(gestures.put(gesture, state));
            }
            for (HuaweiProtocol.Feature feature : HuaweiProtocol.Feature.values()) {
                if (!feature.supports(model)) continue;
                Boolean state = feature.read(report);
                if (state != null) update |= !state.equals(features.put(feature, state));
            }
            HuaweiEqualizer.State incomingEqualizer = HuaweiEqualizer.supportsReadback(model)
                    ? HuaweiEqualizer.read(report) : null;
            if (incomingEqualizer != null) {
                update |= !incomingEqualizer.equals(equalizer);
                equalizer = incomingEqualizer;
            }
            if (model == HuaweiProtocol.Model.BUDS_7I) {
                HuaweiProtocol.DualDevice incoming = report.dualDevice();
                if (incoming != null) update |= !incoming.equals(dualDevices.put(incoming.address(), incoming));
            } else if (model.clip2()) {
                int scene = report.spatialScene();
                int nod = report.headAction(3);
                int shake = report.headAction(4);
                update |= scene != HuaweiProtocol.UNKNOWN && scene != spatialScene;
                update |= nod != HuaweiProtocol.UNKNOWN && nod != nodAction;
                update |= shake != HuaweiProtocol.UNKNOWN && shake != shakeAction;
                if (scene != HuaweiProtocol.UNKNOWN) spatialScene = scene;
                if (nod != HuaweiProtocol.UNKNOWN) nodAction = nod;
                if (shake != HuaweiProtocol.UNKNOWN) shakeAction = shake;
            }
            return update;
        }

        void stop() {
            main.removeCallbacks(releaseIdle);
            if (confirmationTimeout != null) main.removeCallbacks(confirmationTimeout);
            confirmation = null;
            if (link != null) link.cancel();
            link = null;
            ready = false;
        }

        private void clearSettings() {
            anc = null;
            spatialMode = HuaweiProtocol.UNKNOWN;
            spatialScene = HuaweiProtocol.UNKNOWN;
            nodAction = HuaweiProtocol.UNKNOWN;
            shakeAction = HuaweiProtocol.UNKNOWN;
            gestures.clear();
            features.clear();
            equalizer = null;
            dualDevices.clear();
            lastRefresh = Long.MIN_VALUE / 2;
            lastRefreshExtended = false;
        }

        private void clearReadback() {
            battery = null;
            clearSettings();
        }

        private void disconnected(Link source) {
            if (source != link) return;
            stop();
            clearReadback();
            if (notified) connectionNotification(this);
            status = "控制通道未连接，可点击刷新重试";
            changed();
        }
    }

    private final class Link extends Thread {
        private final Session session;
        private final LinkedBlockingQueue<byte[]> commands = new LinkedBlockingQueue<>(24);
        private volatile BluetoothSocket socket;
        private volatile boolean cancelled;
        private boolean verified;

        Link(Session session) {
            super("HuaweiEarbuds-RFCOMM");
            this.session = session;
        }

        boolean send(byte[] packet) {
            return commands.offer(packet);
        }

        void cancel() {
            cancelled = true;
            interrupt();
            close(socket);
        }

        @Override public void run() {
            try {
                LinkedHashSet<UUID> services = new LinkedHashSet<>();
                services.add(SPP);
                ParcelUuid[] advertised = session.device.getUuids();
                if (advertised != null) {
                    for (ParcelUuid item : advertised) {
                        UUID uuid = item.getUuid();
                        if (!uuid.toString().endsWith("-0000-1000-8000-00805f9b34fb")) services.add(uuid);
                    }
                }
                for (UUID service : services.stream().limit(4).collect(Collectors.toList())) {
                    if (cancelled) return;
                    try {
                        if (open(service)) {
                            if (exchange()) return;
                        }
                    } catch (IOException ignored) {
                        if (cancelled || verified) return;
                    } finally {
                        close(socket);
                    }
                }
            } catch (InterruptedException | SecurityException ignored) {
                // The session was cancelled or Android revoked Bluetooth permission.
            } finally {
                main.post(() -> session.disconnected(this));
            }
        }

        private boolean open(UUID service) throws IOException {
            BluetoothSocket attempt = session.device.createRfcommSocketToServiceRecord(service);
            socket = attempt;
            if (cancelled) return false;
            Runnable timeout = () -> close(attempt);
            main.postDelayed(timeout, 3000);
            try {
                attempt.connect();
                return !cancelled;
            } finally {
                main.removeCallbacks(timeout);
            }
        }

        private boolean exchange() throws IOException, InterruptedException {
            InputStream input = socket.getInputStream();
            OutputStream output = socket.getOutputStream();
            HuaweiProtocol.Decoder decoder = new HuaweiProtocol.Decoder();
            byte[] buffer = new byte[512];
            output.write(HuaweiProtocol.BATTERY_QUERY);
            long expires = SystemClock.elapsedRealtime() + 1700;
            long lastBattery = 0;
            while (!cancelled) {
                if (input.available() > 0) {
                    int count = input.read(buffer);
                    if (count < 0) return verified;
                    List<HuaweiProtocol.Report> reports = new ArrayList<>();
                    decoder.append(buffer, count, reports::add);
                    for (HuaweiProtocol.Report report : reports) {
                        boolean hasBattery = report.battery() != null;
                        if (hasBattery) lastBattery = SystemClock.elapsedRealtime();
                        if (!verified && hasBattery) {
                            verified = true;
                            expires = SystemClock.elapsedRealtime() + 30000;
                            main.post(() -> {
                                if (session.link != this) return;
                                session.linkReady();
                            });
                        }
                        if (verified) main.post(() -> session.receive(this, report));
                    }
                }
                byte[] command = commands.poll(75, TimeUnit.MILLISECONDS);
                if (verified && command != null) output.write(command);
                if (SystemClock.elapsedRealtime() < expires) continue;
                if (!verified || SystemClock.elapsedRealtime() - lastBattery > 45000) return verified;
                output.write(HuaweiProtocol.BATTERY_QUERY);
                expires = SystemClock.elapsedRealtime() + 30000;
            }
            return verified;
        }
    }

    private static void close(BluetoothSocket socket) {
        if (socket == null) return;
        try {
            socket.close();
        } catch (IOException ignored) {
            // Closing an already disconnected accessory is harmless.
        }
    }
}
