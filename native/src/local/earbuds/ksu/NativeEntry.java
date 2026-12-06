package local.earbuds.ksu;

import android.content.Context;
import android.content.pm.PackageManager;
import android.content.res.Resources;
import android.graphics.Rect;
import android.graphics.drawable.Drawable;
import android.os.Build;
import android.os.Handler;
import android.os.Looper;
import android.os.PowerManager;
import android.text.Editable;
import android.text.TextWatcher;
import android.util.Log;
import android.view.View;
import android.view.ViewGroup;
import android.view.ViewTreeObserver;
import android.view.inspector.WindowInspector;
import android.widget.ImageView;
import android.widget.TextView;

import java.util.Collections;
import java.util.IdentityHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.WeakHashMap;

public final class NativeEntry {
    static final String TAG = "HuaweiEarbudsNative";
    static final String APP = "local.earbuds.ksu";
    static final String MILINK = "com.milink.service";
    static final String PLUGIN = "miui.systemui.plugin";
    private static final String SYSTEM_UI = "com.android.systemui";
    private static final String SHADE_WINDOW = "com.android.systemui.shade.NotificationShadeWindowView";
    private static final String HEADSET_DETAIL = "com.miui.circulateplus.world.headset.HeadSetsDetail";
    private static final String BLUETOOTH_CARD = "com.miui.circulate.world.sticker.BluetoothCardView";
    private static final String CONTROL_CENTER =
            "miui.systemui.controlcenter.windowview.ControlCenterWindowViewImpl";
    private static final String ENTRY_ITEM =
            "miui.systemui.controlcenter.panel.main.devicecenter.customview.CustomRootView";
    private static final String ENTRY_LIST =
            "miui.systemui.controlcenter.panel.main.devicecenter.entry.DeviceCenterEntryRecyclerView";
    private static final String[] ENTRY_STATES = {"state_app_continuity", "state_audio_cast",
            "state_call_synergy", "state_camera_synergy", "state_cellular_synergy", "state_hid_synergy",
            "state_mirror", "state_music_playing", "state_open", "state_screen_synergy", "state_take_photo",
            "state_video_cast"};
    private static final String[] CONNECTION_SUFFIXES = {"已连接", "未连接", "可连接", "Connected", "Disconnected"};
    private static final String HOME_CARD = "com.milink.cardframelibrary.adapters.BaseCardView";
    private static final long WINDOW_POLL_MS = 1500;
    private final Handler main = new Handler(Looper.getMainLooper());
    private final Map<ImageView, IconBinding> iconBindings = new WeakHashMap<>();
    private final Map<ImageView, ThumbnailBinding> thumbnails = new WeakHashMap<>();
    private final Map<View, EntryLabel> entryLabels = new WeakHashMap<>();
    private final Map<View, WindowBinding> windows = new IdentityHashMap<>();
    private final Rect visibleArea = new Rect();
    private final boolean systemUi;
    private final Runnable update = this::updateWindows;
    private PowerManager powerManager;
    private boolean headsetIconStarted;
    private boolean loadingImages;
    private Images images;

    private NativeEntry(boolean systemUi) {
        this.systemUi = systemUi;
    }

    public static void start(String process) {
        NativeEntry entry = new NativeEntry(SYSTEM_UI.equals(process));
        entry.main.post(() -> {
            if (Build.VERSION.SDK_INT >= 36
                    && Build.VERSION.SDK_INT_FULL >= Build.VERSION_CODES_FULL.BAKLAVA_1) {
                try {
                    entry.onWindowsChanged(WindowInspector.getGlobalWindowViews());
                    WindowInspector.addGlobalWindowViewsListener(entry.main::post, entry::onWindowsChanged);
                    Log.i(TAG, "Watching native windows in " + process);
                    return;
                } catch (RuntimeException | LinkageError failure) {
                    Log.w(TAG, "Window notifications unavailable in " + process, failure);
                }
            }
            entry.pollWindows();
        });
    }

    private void pollWindows() {
        try {
            if (powerManager == null || powerManager.isInteractive()) {
                onWindowsChanged(WindowInspector.getGlobalWindowViews());
            }
            main.postDelayed(this::pollWindows, WINDOW_POLL_MS);
        } catch (RuntimeException | LinkageError failure) {
            Log.w(TAG, "Cannot inspect native windows", failure);
        }
    }

    private void onWindowsChanged(List<View> roots) {
        if (powerManager == null && !roots.isEmpty()) {
            powerManager = roots.get(0).getContext().getSystemService(PowerManager.class);
        }
        if (systemUi && !headsetIconStarted) {
            for (View root : roots) {
                Context context = root.getContext().getApplicationContext();
                if (context == null || !SYSTEM_UI.equals(context.getPackageName())) continue;
                headsetIconStarted = true;
                NativeHeadsetIcon.start(context, main);
                break;
            }
        }
        boolean changed = windows.entrySet().removeIf(entry -> {
            if (roots.contains(entry.getKey())) return false;
            entry.getValue().remove();
            return true;
        });
        for (View root : roots) {
            if (windows.containsKey(root)) continue;
            windows.put(root, new WindowBinding(root));
            changed = true;
        }
        if (changed) scheduleUpdate();
    }

    private void scheduleUpdate() {
        if (!main.hasCallbacks(update)) main.postDelayed(update, 160);
    }

    private void updateWindows() {
        try {
            for (WindowBinding window : windows.values()) {
                View root = window.root;
                if (!window.watching || !root.isAttachedToWindow() || root.getWindowVisibility() != View.VISIBLE
                        || !root.isShown()) {
                    window.clearDetail();
                    window.clearTitles();
                    continue;
                }
                if (systemUi) {
                    updateEntries(window);
                } else {
                    window.detailFound = false;
                    visitMiLink(root, window);
                    if (!window.detailFound) window.clearDetail();
                    window.stopWatchingHiddenTitles();
                }
            }
        } catch (RuntimeException | LinkageError failure) {
            Log.w(TAG, "Native window update failed", failure);
        }
    }

    private void visitMiLink(View view, WindowBinding window) {
        if (view.getVisibility() != View.VISIBLE) return;
        String type = view.getClass().getName();
        if (BLUETOOTH_CARD.equals(type) || HEADSET_DETAIL.equals(type)) {
            if (view.isAttachedToWindow() && view.getGlobalVisibleRect(visibleArea)) {
                boolean bluetoothCard = BLUETOOTH_CARD.equals(type);
                TextView title = NativeDetail.findTitle(view, bluetoothCard);
                window.watchTitle(title);
                HuaweiProtocol.Model model = title == null ? null : entryModel(title.getText());
                boolean controlsBound = model != null && model.nativeDetail() && !window.detailFound
                        && updateDetail(view, window, bluetoothCard);
                setIcon(NativeResources.find(view, MILINK, "device_item"), controlsBound ? null : model);
            }
            return;
        }
        if (view instanceof TextView title && view.getId() > 0) {
            int id = view.getId();
            if (id == NativeResources.id(view, MILINK, "device_item_name")) {
                updateDeviceCard(window, title, "device_item_icon", "device_item_container");
            } else if (id == NativeResources.id(view, MILINK, "circulate_item_name")) {
                updateDeviceCard(window, title, "circulate_item_icon", "circulate_device_item_container");
            } else if (id == NativeResources.id(view, MILINK, "tv_device_name")) {
                updateHomeCard(window, title);
            }
        }
        if (view instanceof ViewGroup group) {
            for (int i = group.getChildCount() - 1; i >= 0; i--) visitMiLink(group.getChildAt(i), window);
        }
    }

    private void updateEntries(WindowBinding window) {
        ViewGroup list = window.entryList;
        if (list == null || !list.isAttachedToWindow()) {
            View center = window.controlCenter;
            if (center == null || !center.isAttachedToWindow()) {
                center = findView(window.root, CONTROL_CENTER);
                window.controlCenter = center;
            }
            if (center != null && !center.isShown()) return;
            list = findEntryList(center != null ? center : window.root);
            window.entryList = list;
        }
        refreshEntries(list);
    }

    private void refreshEntries(ViewGroup list) {
        if (list == null || !list.isShown() || !list.getGlobalVisibleRect(visibleArea)) return;
        for (int i = 0; i < list.getChildCount(); i++) visitEntry(list.getChildAt(i));
    }

    private static ViewGroup findEntryList(View root) {
        return (ViewGroup) findView(root, ENTRY_LIST);
    }

    private static View findView(View root, String type) {
        if (!(root instanceof ViewGroup group)) return null;
        if (type.equals(root.getClass().getName())) return root;
        for (int i = 0; i < group.getChildCount(); i++) {
            View match = findView(group.getChildAt(i), type);
            if (match != null) return match;
        }
        return null;
    }

    private void visitEntry(View view) {
        if (view.getVisibility() != View.VISIBLE) return;
        // RecyclerView items wrap the icon and device description in a CustomRootView.
        if (ENTRY_ITEM.equals(view.getClass().getName())) {
            CharSequence content = view.getContentDescription();
            String description = content == null ? "" : content.toString();
            EntryLabel label = entryLabels.get(view);
            if (label == null || !label.description().equals(description)) {
                label = new EntryLabel(description, entryModel(description, view.getResources()));
                entryLabels.put(view, label);
            }
            if (NativeResources.find(view, PLUGIN, "full_icon") instanceof ImageView full) {
                updateThumbnail(full, label.model());
            }
            if (NativeResources.find(view, PLUGIN, "text_icon") instanceof ImageView text) {
                updateThumbnail(text, label.model());
            }
        } else if (view instanceof ViewGroup group) {
            for (int i = 0; i < group.getChildCount(); i++) visitEntry(group.getChildAt(i));
        }
    }

    private static HuaweiProtocol.Model entryModel(String description, Resources resources) {
        HuaweiProtocol.Model model = entryModel(description);
        if (model != null || description.isEmpty()) return model;
        for (String name : ENTRY_STATES) {
            int id = NativeResources.lookup(resources, PLUGIN, "string", name);
            if (id == 0) continue;
            try {
                String state = resources.getString(id);
                if (!state.isEmpty() && description.endsWith(state)) {
                    model = entryModel(description.substring(0, description.length() - state.length()));
                    if (model != null) return model;
                }
            } catch (Resources.NotFoundException ignored) {
                // Some plugin contexts omit optional state strings.
            }
        }
        return null;
    }

    static HuaweiProtocol.Model entryModel(CharSequence description) {
        if (description == null) return null;
        String title = description.toString().strip();
        HuaweiProtocol.Model exact = HuaweiProtocol.Model.match(title);
        if (exact != null) return exact;
        for (String suffix : CONNECTION_SUFFIXES) {
            if (!title.endsWith(suffix)) continue;
            String name = title.substring(0, title.length() - suffix.length());
            HuaweiProtocol.Model model = HuaweiProtocol.Model.match(name);
            if (model != null) return model;
        }
        return null;
    }

    private void updateDeviceCard(WindowBinding window, TextView title, String iconName, String rowName) {
        int rowId = NativeResources.id(title, MILINK, rowName);
        if (rowId == 0) return;
        HuaweiProtocol.Model model = entryModel(title.getText());
        View row = title;
        while (row.getParent() instanceof View parent) {
            if (parent.getId() == rowId) {
                window.watchTitle(title);
                setIcon(NativeResources.find(parent, MILINK, iconName), model);
                return;
            }
            row = parent;
        }
    }

    private void setIcon(View view, HuaweiProtocol.Model model) {
        if (!(view instanceof ImageView image)) return;
        IconBinding old = iconBindings.get(image);
        Drawable current = image.getDrawable();
        if (old != null && current == old.applied()) {
            if (old.model() == model) return;
            image.setImageDrawable(old.original());
            current = old.original();
        }
        if (model == null) {
            iconBindings.remove(image);
            return;
        }
        if (!hasImages(image.getContext())) return;
        Drawable official = images.pair(model, image.getResources());
        if (official == null) return;
        image.setImageDrawable(official);
        if (old == null || old.model() != model) Log.i(TAG, "Bound native " + model.label + " card image");
        iconBindings.put(image, new IconBinding(model, current, official));
    }

    private void updateHomeCard(WindowBinding window, TextView title) {
        int containerId = NativeResources.id(title, MILINK, "constraintlayout");
        if (containerId == 0) return;
        for (View child = title; child.getParent() instanceof View parent; child = parent) {
            if (parent.getId() != containerId) continue;
            if (parent.getParent() instanceof View card && HOME_CARD.equals(card.getClass().getName())
                    && NativeResources.find(parent, MILINK, "icon") instanceof ImageView image
                    && parent.getGlobalVisibleRect(visibleArea)) {
                window.watchTitle(title);
                updateThumbnail(image, entryModel(title.getText()));
            }
            return;
        }
    }

    private void updateThumbnail(ImageView image, HuaweiProtocol.Model model) {
        ThumbnailBinding old = thumbnails.get(image);
        boolean showing = old != null && image.getForeground() == old.applied();
        if (showing && old.model() == model) {
            if (image.getImageAlpha() != 0) image.setImageAlpha(0);
            return;
        }
        if (old != null) {
            if (showing) image.setForeground(old.original());
            if (image.getImageAlpha() == 0) image.setImageAlpha(old.alpha());
            thumbnails.remove(image);
        }
        if (model == null || !hasImages(image.getContext())) return;
        Drawable official = images.pair(model, image.getResources());
        if (official == null) return;
        // Keep Xiaomi's drawing underneath so asynchronous icon loads and Fresco bindings survive.
        int alpha = image.getImageAlpha();
        official.setAlpha(alpha);
        thumbnails.put(image, new ThumbnailBinding(model, image.getForeground(), alpha, official));
        image.setForeground(official);
        image.setImageAlpha(0);
    }

    private boolean hasImages(Context context) {
        if (images != null) return true;
        if (!loadingImages) {
            loadingImages = true;
            new Thread(() -> {
                try {
                    Images loaded = new Images(context.getPackageManager().getResourcesForApplication(APP), !systemUi);
                    main.post(() -> {
                        images = loaded;
                        scheduleUpdate();
                    });
                } catch (PackageManager.NameNotFoundException | RuntimeException failure) {
                    Log.w(TAG, "Official earbud images unavailable", failure);
                }
            }, "HuaweiEarbudsImages").start();
        }
        return false;
    }

    private boolean updateDetail(View view, WindowBinding window, boolean bluetoothCard) {
        NativeDetail.Device device = NativeDetail.readDevice(view, bluetoothCard);
        if (device == null || !hasImages(view.getContext())) return false;
        if (window.detail != null && !window.detail.matches(view, device)) window.clearDetail();
        if (window.detail == null) {
            NativeDetail detail = NativeDetail.attach(view, device, images, bluetoothCard);
            if (detail == null) return false;
            window.detail = detail;
            Log.i(TAG, "Bound " + view.getClass().getSimpleName() + " for " + device.model().label);
        }
        window.detailFound = true;
        window.detail.update();
        return true;
    }

    private final class WindowBinding implements View.OnAttachStateChangeListener {
        private final View root;
        private ViewTreeObserver observer;
        private final ViewTreeObserver.OnGlobalLayoutListener layout = () -> {
            if (!systemUi || this.entryList == null || !this.entryList.isAttachedToWindow()) scheduleUpdate();
        };
        private final ViewTreeObserver.OnWindowVisibilityChangeListener visibility = ignored -> scheduleUpdate();
        private final Runnable refreshIcons = () -> {
            try {
                refreshEntries(this.entryList);
            } catch (RuntimeException | LinkageError failure) {
                Log.w(TAG, "Cannot update native device entry icons", failure);
            }
        };
        private final ViewTreeObserver.OnPreDrawListener preDraw = () -> {
            // Coalesce recycled item updates outside the frame's drawing pass.
            ViewGroup list = this.entryList;
            if (list != null && list.isShown() && !main.hasCallbacks(refreshIcons)) {
                main.postDelayed(refreshIcons, 64);
            }
            return true;
        };
        private final Set<TextView> watchedTitles = Collections.newSetFromMap(new IdentityHashMap<>());
        private final Set<TextView> visibleTitles = Collections.newSetFromMap(new IdentityHashMap<>());
        private final TextWatcher titleWatcher = new TextWatcher() {
            @Override public void beforeTextChanged(CharSequence text, int start, int count, int after) {}
            @Override public void onTextChanged(CharSequence text, int start, int before, int count) {
                scheduleUpdate();
            }
            @Override public void afterTextChanged(Editable text) {}
        };
        private boolean watching;
        private View controlCenter;
        private ViewGroup entryList;
        private boolean detailFound;
        private NativeDetail detail;

        WindowBinding(View root) {
            this.root = root;
            root.addOnAttachStateChangeListener(this);
            if (root.isAttachedToWindow()) onViewAttachedToWindow(root);
        }

        void remove() {
            root.removeOnAttachStateChangeListener(this);
            onViewDetachedFromWindow(root);
        }

        @Override public void onViewAttachedToWindow(View view) {
            if (systemUi) {
                controlCenter = findView(view, CONTROL_CENTER);
                if (controlCenter == null && !SHADE_WINDOW.equals(view.getClass().getName())) {
                    entryList = findEntryList(view);
                    if (entryList == null) return;
                }
            }
            watching = true;
            observer = view.getViewTreeObserver();
            observer.addOnGlobalLayoutListener(layout);
            observer.addOnWindowVisibilityChangeListener(visibility);
            if (systemUi) observer.addOnPreDrawListener(preDraw);
            scheduleUpdate();
        }

        @Override public void onViewDetachedFromWindow(View view) {
            watching = false;
            main.removeCallbacks(refreshIcons);
            controlCenter = null;
            entryList = null;
            if (observer != null && observer.isAlive()) {
                observer.removeOnGlobalLayoutListener(layout);
                observer.removeOnWindowVisibilityChangeListener(visibility);
                if (systemUi) observer.removeOnPreDrawListener(preDraw);
            }
            observer = null;
            clearDetail();
            clearTitles();
        }

        void watchTitle(TextView title) {
            if (title == null) return;
            visibleTitles.add(title);
            if (watchedTitles.add(title)) title.addTextChangedListener(titleWatcher);
        }

        void stopWatchingHiddenTitles() {
            watchedTitles.removeIf(title -> {
                if (visibleTitles.contains(title)) return false;
                title.removeTextChangedListener(titleWatcher);
                return true;
            });
            visibleTitles.clear();
        }

        void clearTitles() {
            visibleTitles.clear();
            stopWatchingHiddenTitles();
        }

        void clearDetail() {
            if (detail != null) {
                detail.remove();
                detail = null;
            }
        }
    }

    private record IconBinding(HuaweiProtocol.Model model, Drawable original, Drawable applied) {}
    private record ThumbnailBinding(HuaweiProtocol.Model model, Drawable original, int alpha, Drawable applied) {}
    private record EntryLabel(String description, HuaweiProtocol.Model model) {}
}
