package local.earbuds.ksu;

import android.bluetooth.BluetoothAdapter;
import android.bluetooth.BluetoothDevice;
import android.bluetooth.BluetoothManager;
import android.content.ActivityNotFoundException;
import android.content.Context;
import android.content.Intent;
import android.content.res.ColorStateList;
import android.graphics.Bitmap;
import android.graphics.Rect;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.graphics.drawable.RippleDrawable;
import android.graphics.drawable.StateListDrawable;
import android.net.Uri;
import android.os.Bundle;
import android.os.Handler;
import android.os.HandlerThread;
import android.os.Looper;
import android.text.TextUtils;
import android.util.Log;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.widget.Button;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.PopupMenu;
import android.widget.RelativeLayout;
import android.widget.ScrollView;
import android.widget.TextView;

import java.util.List;
import java.util.Locale;

final class NativeDetail {
    private static final Uri BRIDGE = Uri.parse("content://local.earbuds.ksu.nativepanel");
    private static final int[] SELECTED = {android.R.attr.state_selected};
    private static final int[] DISABLED = {-android.R.attr.state_enabled};
    private static final int[] DEFAULT = {};
    private static final ColorStateList MODE_TEXT = new ColorStateList(
            new int[][]{SELECTED, DISABLED, DEFAULT}, new int[]{0xff172334, 0xffc2c7cf, 0xfff7f9fd});
    private static final long REFRESH_MS = 1250;
    private static final Request READ_STATE = new Request("state", -1, -1, -1);
    private static Handler transport;
    private final Handler main = new Handler(Looper.getMainLooper());
    private final Runnable refresh = () -> request(READ_STATE);
    private final View detail;
    private final Device device;
    private final ImageView originalImage;
    private final TextView originalSettings;
    private final CharSequence settingsLabel;
    private final Button settings;
    private int originalSettingsVisibility;
    private int originalVisibility;
    private final ScrollView viewport;
    private final Rect viewportBounds = new Rect();
    private final int viewportMargin;
    private final LinearLayout pictures;
    private final LinearLayout controls;
    private final TextView leftBattery;
    private final TextView rightBattery;
    private final TextView status;
    private final Button[] anc;
    private final Button[] spatial;
    private final LinearLayout advanced;
    private final TextView caseBattery;
    private final TextView advancedStatus;
    private final Button refreshButton;
    private final Button[] ancLevels;
    private final Button[] transparencyLevels;
    private final Button[][] gestures;
    private boolean expanded;
    private boolean inFlight;
    private boolean loggedFailure;
    private boolean disposed;
    private Request queued;

    static TextView findTitle(View detail, boolean bluetoothCard) {
        return find(detail, bluetoothCard ? "device_name" : "headset_device_name") instanceof TextView title
                ? title : null;
    }

    private static View find(View detail, String name) {
        return NativeResources.find(detail, NativeEntry.MILINK, name);
    }

    static Device readDevice(View detail, boolean bluetoothCard) {
        TextView title = findTitle(detail, bluetoothCard);
        if (title == null) return null;
        HuaweiProtocol.Model model = NativeEntry.entryModel(title.getText());
        if (model == null || !model.nativeDetail()) return null;
        String address = bluetoothCard ? cardAddress(detail) : panelAddress(detail);
        return new Device(model, address);
    }

    private static String cardAddress(View detail) {
        try {
            Object info = detail.getClass().getMethod("getDeviceInfo").invoke(detail);
            return circulateAddress(info);
        } catch (ReflectiveOperationException unavailable) {
            return null;
        }
    }

    private static String panelAddress(View detail) {
        try {
            Class<?> type = detail.getClass();
            Object headset = type.getMethod("getHeadsetDeviceInfo").invoke(detail);
            if (headset != null) {
                String mac = validAddress(headset.getClass().getField("mac").get(headset));
                if (mac != null) return mac;
            }
            Object attached = type.getMethod("getAttachedDeviceInfo").invoke(detail);
            String address = circulateAddress(attached);
            if (address != null) return address;
            Object service = type.getMethod("getHeadsetInfo").invoke(detail);
            if (service != null) return validAddress(service.getClass().getField("deviceId").get(service));
        } catch (ReflectiveOperationException ignored) {
            // MiLink can render the title before its device details are available.
        }
        return null;
    }

    private static String circulateAddress(Object info) throws ReflectiveOperationException {
        if (info == null) return null;
        Class<?> type = info.getClass();
        Object properties = type.getField("deviceProperties").get(info);
        if (properties != null) {
            var getString = properties.getClass().getMethod("getString", String.class, String.class);
            String address = validAddress(getString.invoke(properties, "bluetooth_mac", ""));
            if (address == null) address = validAddress(getString.invoke(properties, "mac", ""));
            if (address != null) return address;
        }
        return validAddress(type.getField("id").get(info));
    }

    private static String validAddress(Object value) {
        if (!(value instanceof String text)) return null;
        String address = text.toUpperCase(Locale.ROOT);
        return BluetoothAdapter.checkBluetoothAddress(address) && !"00:00:00:00:00:00".equals(address)
                && !"02:00:00:00:00:00".equals(address) ? address : null;
    }

    private String uniqueBondedAddress() {
        BluetoothManager manager = controls.getContext().getSystemService(BluetoothManager.class);
        BluetoothAdapter adapter = manager == null ? null : manager.getAdapter();
        if (adapter == null) return null;
        try {
            String match = null;
            for (BluetoothDevice bonded : adapter.getBondedDevices()) {
                if (HuaweiProtocol.Model.match(bonded.getName()) != device.model()) continue;
                if (match != null) return null;
                match = bonded.getAddress();
            }
            return match;
        } catch (SecurityException unavailable) {
            return null;
        }
    }

    static NativeDetail attach(View view, Device device, Images images, boolean bluetoothCard) {
        View image = find(view, "device_item");
        View settingsView = find(view, bluetoothCard ? "circulate_bluetooth_card_more_setting" : "headset_more_settings");
        Images.Pods pods = images.get(device.model());
        if (!(image instanceof ImageView hero) || !(image.getParent() instanceof LinearLayout imageParent)
                || !(settingsView instanceof TextView settings)) return null;
        if (bluetoothCard) {
            if (imageParent != find(view, "device_container") || settings.getParent() != view
                    || !(settings.getLayoutParams() instanceof RelativeLayout.LayoutParams)
                    || !(hero.getLayoutParams() instanceof LinearLayout.LayoutParams params)
                    || params.height <= 0) return null;
        } else if (!(settings.getParent() instanceof LinearLayout)
                || !(settings.getLayoutParams() instanceof LinearLayout.LayoutParams)) {
            return null;
        }
        return new NativeDetail(view, device, hero, settings, pods, bluetoothCard);
    }

    private NativeDetail(View detail, Device device, ImageView hero, TextView originalSettings, Images.Pods pods,
                         boolean bluetoothCard) {
        this.detail = detail;
        this.device = device;
        this.originalSettings = originalSettings;
        originalSettingsVisibility = originalSettings.getVisibility();
        settingsLabel = originalSettings.length() == 0 ? "更多设置" : originalSettings.getText();
        originalImage = hero;
        originalVisibility = hero.getVisibility();
        Context context = hero.getContext();
        LinearLayout imageParent = (LinearLayout) hero.getParent();
        pictures = new LinearLayout(context);
        pictures.setGravity(Gravity.CENTER);
        int height = hero.getLayoutParams().height;
        int imageHeight = bluetoothCard ? dp(context, 40)
                : height > 0 ? Math.min(height, dp(context, 124)) : dp(context, 116);
        leftBattery = addPod(pods == null ? null : pods.left(), "左耳", imageHeight);
        rightBattery = addPod(pods == null ? null : pods.right(), "右耳", imageHeight);

        controls = new LinearLayout(context);
        controls.setOrientation(LinearLayout.VERTICAL);
        int padding = dp(context, bluetoothCard ? 0 : 12);
        controls.setPadding(padding, dp(context, 4), padding, dp(context, 2));
        HuaweiProtocol.Model model = device.model();
        anc = addModes(controls, bluetoothCard, "降噪控制", "anc", noiseModes(model.noise));
        spatial = addModes(controls, bluetoothCard, "空间音频", "spatial",
                model.spatial() ? List.of(
                        new HuaweiProtocol.NoiseOption("关闭", 0),
                        new HuaweiProtocol.NoiseOption("头部跟踪", 1),
                        new HuaweiProtocol.NoiseOption("固定", 2)) : List.of());
        status = addStatus(controls);

        advanced = new LinearLayout(context);
        advanced.setOrientation(LinearLayout.VERTICAL);
        advanced.setPadding(padding, dp(context, 4), padding, dp(context, 4));
        advanced.setVisibility(View.GONE);
        caseBattery = label(context, 13, true);
        setText(caseBattery, "充电盒电量  未读取");
        advanced.addView(caseBattery);
        refreshButton = controlButton(context, bluetoothCard, "刷新耳机状态");
        refreshButton.setEnabled(true);
        refreshButton.setOnClickListener(view -> request(new Request("refresh", -1, -1, -1)));
        LinearLayout.LayoutParams refreshParams = new LinearLayout.LayoutParams(-1, -2);
        refreshParams.topMargin = dp(context, 6);
        advanced.addView(refreshButton, refreshParams);
        Button openApp = controlButton(context, bluetoothCard, "打开耳机应用");
        openApp.setEnabled(true);
        openApp.setOnClickListener(view -> {
            try {
                context.startActivity(new Intent().setClassName("local.earbuds.ksu", "local.earbuds.ksu.MainActivity")
                        .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_SINGLE_TOP)
                        .putExtra("earbuds_model", device.model().label)
                        .putExtra("earbuds_address", device.address()));
            } catch (ActivityNotFoundException | SecurityException unavailable) {
                Log.w("HuaweiEarbuds", "Earbud companion is unavailable", unavailable);
            }
        });
        LinearLayout.LayoutParams openParams = new LinearLayout.LayoutParams(-1, -2);
        openParams.topMargin = dp(context, 8);
        openParams.bottomMargin = dp(context, 5);
        advanced.addView(openApp, openParams);
        ancLevels = addModes(advanced, bluetoothCard, "降噪强度（降噪模式下可选）",
                "anc_level", model.noise.levels);
        transparencyLevels = addModes(advanced, bluetoothCard, "透传模式（通透模式下可选）",
                "transparency_level", model.transparencyOptions());
        gestures = model.clip2() ? addGestures(bluetoothCard) : new Button[0][];
        advancedStatus = addStatus(advanced);

        // Leave the original listener intact so a reused MiLink card can restore it.
        settings = copySettingsButton(originalSettings);
        ViewGroup settingsParent = (ViewGroup) originalSettings.getParent();
        ViewGroup.LayoutParams settingsParams = bluetoothCard
                ? new RelativeLayout.LayoutParams((RelativeLayout.LayoutParams) originalSettings.getLayoutParams())
                : new LinearLayout.LayoutParams((LinearLayout.LayoutParams) originalSettings.getLayoutParams());
        settingsParent.addView(settings, settingsParent.indexOfChild(originalSettings) + 1, settingsParams);
        originalSettings.setVisibility(View.GONE);

        if (bluetoothCard) {
            // Keep MiLink's existing image slot and the settings and disconnect buttons in place.
            viewport = new ScrollView(context);
            viewport.setFillViewport(true);
            LinearLayout content = new LinearLayout(context);
            content.setOrientation(LinearLayout.VERTICAL);
            content.setGravity(Gravity.CENTER_VERTICAL);
            content.setPadding(dp(context, 22), 0, dp(context, 22), 0);
            content.addView(pictures, ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
            content.addView(controls, ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
            content.addView(advanced, ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
            viewport.addView(content, ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
            LinearLayout.LayoutParams slot = new LinearLayout.LayoutParams(
                    (LinearLayout.LayoutParams) hero.getLayoutParams());
            viewportMargin = slot.bottomMargin;
            slot.width = ViewGroup.LayoutParams.MATCH_PARENT;
            imageParent.addView(viewport, imageParent.indexOfChild(hero), slot);
        } else {
            viewport = null;
            viewportMargin = 0;
            LinearLayout controlParent = (LinearLayout) settingsParent;
            imageParent.addView(pictures, imageParent.indexOfChild(hero),
                    new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
            insertControls(controlParent, settings);
            controlParent.addView(advanced, controlParent.indexOfChild(settings),
                    new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
        }
        settings.setOnClickListener(view -> toggleSettings());
        hero.setVisibility(View.GONE);
    }

    private Button copySettingsButton(TextView original) {
        Button button = new Button(original.getContext());
        button.setAllCaps(false);
        button.setText(settingsLabel);
        button.setGravity(original.getGravity());
        button.setTypeface(original.getTypeface());
        button.setTextSize(TypedValue.COMPLEX_UNIT_PX, original.getTextSize());
        button.setTextColor(original.getTextColors());
        button.setIncludeFontPadding(original.getIncludeFontPadding());
        var background = original.getBackground();
        var style = background == null ? null : background.getConstantState();
        button.setBackground(style == null ? modeBackground(original.getContext())
                : style.newDrawable(original.getResources(), original.getContext().getTheme()).mutate());
        button.setBackgroundTintList(original.getBackgroundTintList());
        button.setPaddingRelative(original.getPaddingStart(), original.getPaddingTop(),
                original.getPaddingEnd(), original.getPaddingBottom());
        button.setMinWidth(original.getMinWidth());
        button.setMinHeight(original.getMinHeight());
        return button;
    }

    private void toggleSettings() {
        if (disposed || !device.equals(readDevice(detail, viewport != null))) return;
        expanded = !expanded;
        setText(settings, expanded ? "收起设置" : settingsLabel.toString());
        pictures.setVisibility(expanded && viewport != null ? View.GONE : View.VISIBLE);
        controls.setVisibility(expanded ? View.GONE : View.VISIBLE);
        advanced.setVisibility(expanded ? View.VISIBLE : View.GONE);
        if (viewport != null) {
            viewport.scrollTo(0, 0);
        } else if (expanded) {
            advanced.post(() -> {
                if (disposed || !expanded) return;
                int height = Math.min(advanced.getHeight(), dp(advanced.getContext(), 56));
                advanced.requestRectangleOnScreen(new Rect(0, 0, advanced.getWidth(), height), true);
            });
        }
        update();
    }

    private void insertControls(LinearLayout parent, View settings) {
        LinearLayout.LayoutParams controlParams =
                new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        controlParams.topMargin = dp(parent.getContext(), 8);
        parent.addView(controls, parent.indexOfChild(settings), controlParams);
    }

    private TextView addPod(Bitmap bitmap, String side, int height) {
        Context context = pictures.getContext();
        LinearLayout column = new LinearLayout(context);
        column.setOrientation(LinearLayout.VERTICAL);
        column.setGravity(Gravity.CENTER);
        int maximumWidth = dp(context, 104);
        pictures.addView(column, new LinearLayout.LayoutParams(maximumWidth, ViewGroup.LayoutParams.WRAP_CONTENT));
        if (bitmap != null) {
            ImageView image = new ImageView(context);
            image.setScaleType(ImageView.ScaleType.FIT_CENTER);
            image.setImageBitmap(bitmap);
            image.setContentDescription(side);
            int padding = dp(context, 2);
            image.setPadding(padding, padding, padding, padding);
            column.addView(image, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, height));
        }
        TextView battery = label(context, 12, false);
        battery.setGravity(Gravity.CENTER);
        battery.setIncludeFontPadding(false);
        battery.setText(side);
        column.addView(battery);
        return battery;
    }

    private TextView addStatus(LinearLayout parent) {
        Context context = parent.getContext();
        TextView status = label(context, 12, false);
        status.setMaxLines(2);
        status.setEllipsize(TextUtils.TruncateAt.END);
        LinearLayout.LayoutParams params = new LinearLayout.LayoutParams(-1, -2);
        params.topMargin = dp(context, 5);
        parent.addView(status, params);
        setText(status, "正在读取耳机状态…");
        return status;
    }

    private LinearLayout addOptions(LinearLayout parent, boolean compact, String title) {
        Context context = parent.getContext();
        TextView heading = label(context, compact ? 12 : 14, true);
        heading.setIncludeFontPadding(false);
        heading.setAccessibilityHeading(true);
        heading.setText(title);
        LinearLayout.LayoutParams headingParams = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        if (parent.getChildCount() > 0) headingParams.topMargin = dp(context, 5);
        headingParams.bottomMargin = dp(context, 2);
        parent.addView(heading, headingParams);
        LinearLayout row = new LinearLayout(context);
        row.setBaselineAligned(false);
        parent.addView(row, ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        return row;
    }

    private static List<HuaweiProtocol.NoiseOption> noiseModes(HuaweiProtocol.Noise noise) {
        if (!noise.supportsMode(1)) return List.of();
        HuaweiProtocol.NoiseOption normal = new HuaweiProtocol.NoiseOption("普通", 0);
        HuaweiProtocol.NoiseOption cancellation = new HuaweiProtocol.NoiseOption("降噪", 1);
        return noise.supportsMode(2)
                ? List.of(normal, cancellation, new HuaweiProtocol.NoiseOption("通透", 2))
                : List.of(normal, cancellation);
    }

    private Button[] addModes(LinearLayout parent, boolean compact, String title, String operation,
                              List<HuaweiProtocol.NoiseOption> options) {
        if (options.isEmpty()) return new Button[0];
        LinearLayout row = addOptions(parent, compact, title);
        Button[] buttons = new Button[options.size()];
        for (int i = 0; i < options.size(); i++) {
            HuaweiProtocol.NoiseOption option = options.get(i);
            Button button = addOption(row, compact, option.label());
            button.setTag(option.code());
            Request command = new Request(operation, option.code(), -1, -1);
            button.setOnClickListener(view -> request(command));
            buttons[i] = button;
        }
        return buttons;
    }

    private Button[][] addGestures(boolean compact) {
        HuaweiProtocol.Gesture[] options = HuaweiProtocol.Gesture.values();
        Button[][] buttons = new Button[options.length][2];
        for (HuaweiProtocol.Gesture gesture : options) {
            if (!gesture.supports(device.model())) continue;
            LinearLayout row = addOptions(advanced, compact, gesture.label);
            for (int side = 0; side < 2; side++) {
                Button button = addOption(row, compact, sideLabel(side) + "  未读取");
                int target = side;
                button.setOnClickListener(view -> showGestureOptions(button, gesture, target));
                buttons[gesture.ordinal()][side] = button;
            }
        }
        return buttons;
    }

    private void showGestureOptions(Button button, HuaweiProtocol.Gesture gesture, int side) {
        PopupMenu menu = new PopupMenu(button.getContext(), button);
        for (int action : gesture.codes(device.model())) {
            menu.getMenu().add(0, action, 0, gesture.actionLabel(device.model(), action));
        }
        menu.setOnMenuItemClickListener(item -> {
            if (expanded && button.isEnabled()) request(new Request("gesture", gesture.ordinal(), side, item.getItemId()));
            return true;
        });
        menu.show();
    }

    private static String sideLabel(int side) {
        return side == 0 ? "左耳" : "右耳";
    }

    private static Button addOption(LinearLayout row, boolean compact, String label) {
        Context context = row.getContext();
        Button button = controlButton(context, compact, label);
        LinearLayout.LayoutParams params = new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.MATCH_PARENT, 1);
        if (row.getChildCount() > 0) params.setMarginStart(dp(context, 4));
        row.addView(button, params);
        return button;
    }

    private static Button controlButton(Context context, boolean compact, String label) {
        Button button = new Button(context);
        button.setAllCaps(false);
        button.setText(label);
        button.setTextSize(13);
        button.setMaxLines(2);
        button.setIncludeFontPadding(false);
        button.setTextColor(MODE_TEXT);
        button.setBackgroundTintList(null);
        button.setBackground(modeBackground(context));
        button.setMinWidth(0);
        button.setMinimumWidth(0);
        button.setMinimumHeight(0);
        button.setMinHeight(dp(context, compact ? 36 : 44));
        button.setPadding(dp(context, 4), dp(context, 3), dp(context, 4), dp(context, 3));
        button.setEnabled(false);
        return button;
    }

    private static RippleDrawable modeBackground(Context context) {
        int radius = dp(context, 12);
        StateListDrawable fill = new StateListDrawable();
        fill.addState(SELECTED, roundedFill(0xffe2edfc, radius));
        fill.addState(DISABLED, roundedFill(0xb3242830, radius));
        fill.addState(DEFAULT, roundedFill(0xd92a3342, radius));
        return new RippleDrawable(ColorStateList.valueOf(0x3087a4cd), fill, null);
    }

    private static GradientDrawable roundedFill(int color, int radius) {
        GradientDrawable fill = new GradientDrawable();
        fill.setColor(color);
        fill.setCornerRadius(radius);
        return fill;
    }

    boolean matches(View view, Device target) {
        return detail == view && device.equals(target) && originalImage.getParent() != null
                && settings.getParent() != null && settings.getParent() == originalSettings.getParent()
                && (viewport == null ? pictures.getParent() != null && controls.getParent() != null
                        : viewport.getParent() == originalImage.getParent());
    }

    void update() {
        if (originalSettings.getVisibility() != View.GONE) {
            originalSettingsVisibility = originalSettings.getVisibility();
            originalSettings.setVisibility(View.GONE);
        }
        if (originalImage.getVisibility() != View.GONE) {
            originalVisibility = originalImage.getVisibility();
            originalImage.setVisibility(View.GONE);
        }
        if (viewport != null) sizeViewport();
        if (!inFlight && !main.hasCallbacks(refresh)) main.post(refresh);
    }

    private void sizeViewport() {
        if (!viewport.isLaidOut() || !settings.isLaidOut()) return;
        LinearLayout.LayoutParams slot = (LinearLayout.LayoutParams) viewport.getLayoutParams();
        int originalHeight = originalImage.getLayoutParams().height;
        int margin = viewportMargin;
        int height = originalHeight;
        if (settings.isShown() && settings.getLayoutParams() instanceof ViewGroup.MarginLayoutParams button) {
            int spacing = dp(detail.getContext(), 4);
            if (detail.getLayoutParams() != null && detail.getLayoutParams().height == ViewGroup.LayoutParams.WRAP_CONTENT) {
                margin += settings.getHeight() + button.bottomMargin + spacing;
            }
            if (margin == slot.bottomMargin) {
                viewportBounds.setEmpty();
                ((ViewGroup) detail).offsetDescendantRectToMyCoords(viewport, viewportBounds);
                int available = settings.getTop() - viewportBounds.top - spacing;
                if (available > 0) height = Math.min(originalHeight, available);
            }
        }
        if (slot.height != height || slot.bottomMargin != margin) {
            slot.height = height;
            slot.bottomMargin = margin;
            viewport.setLayoutParams(slot);
        }
    }

    void remove() {
        disposed = true;
        main.removeCallbacks(refresh);
        if (viewport != null) {
            if (viewport.getParent() instanceof ViewGroup parent) parent.removeView(viewport);
        } else {
            if (pictures.getParent() instanceof ViewGroup parent) parent.removeView(pictures);
            if (controls.getParent() instanceof ViewGroup parent) parent.removeView(controls);
            if (advanced.getParent() instanceof ViewGroup parent) parent.removeView(advanced);
        }
        if (settings.getParent() instanceof ViewGroup parent) parent.removeView(settings);
        if (originalSettings.getVisibility() == View.GONE) originalSettings.setVisibility(originalSettingsVisibility);
        if (originalImage.getVisibility() == View.GONE) originalImage.setVisibility(originalVisibility);
    }

    private void request(Request command) {
        if (disposed || !detail.isAttachedToWindow() || !detail.isShown()
                || detail.getWindowVisibility() != View.VISIBLE) return;
        if (command != READ_STATE) {
            if (!device.equals(readDevice(detail, viewport != null))) return;
            setEnabled(anc, false);
            setEnabled(spatial, false);
            setEnabled(ancLevels, false);
            setEnabled(transparencyLevels, false);
            for (Button[] pair : gestures) setEnabled(pair, false);
            refreshButton.setEnabled(false);
            if (inFlight) queued = command;
        }
        if (inFlight) return;
        main.removeCallbacks(refresh);
        inFlight = true;
        Bundle args = new Bundle();
        args.putInt("mode", command.mode());
        if (command.side() >= 0) {
            args.putInt("side", command.side());
            args.putInt("action", command.action());
        }
        Context context = detail.getContext();
        if (transport == null) {
            HandlerThread thread = new HandlerThread("HuaweiEarbudsControls");
            thread.start();
            transport = new Handler(thread.getLooper());
        }
        transport.post(() -> {
            Bundle state = null;
            try {
                String address = device.address() == null ? uniqueBondedAddress() : device.address();
                state = address == null ? new Bundle()
                        : context.getContentResolver().call(BRIDGE, command.method(), address, args);
                if (address == null) state.putString("status", "请连接这副耳机后重试");
            } catch (RuntimeException failure) {
                if (!loggedFailure) Log.w(NativeEntry.TAG, "Companion connection is unavailable", failure);
                loggedFailure = true;
            }
            Bundle result = state;
            main.post(() -> {
                inFlight = false;
                if (disposed) return;
                if (queued == null) {
                    show(result);
                    main.postDelayed(refresh, REFRESH_MS);
                } else {
                    Request next = queued;
                    queued = null;
                    request(next);
                }
            });
        });
    }

    private void show(Bundle state) {
        if (state == null) state = Bundle.EMPTY;
        boolean available = state.getBoolean("ready");
        boolean enabled = available && !state.getBoolean("busy");
        int ancMode = state.getInt("anc", HuaweiProtocol.UNKNOWN);
        int ancLevel = state.getInt("anc_level", HuaweiProtocol.UNKNOWN);
        int spatialMode = state.getInt("spatial", HuaweiProtocol.UNKNOWN);
        showModes(anc, ancMode, enabled && ancMode != HuaweiProtocol.UNKNOWN);
        showModes(spatial, spatialMode, enabled && spatialMode != HuaweiProtocol.UNKNOWN);
        showModes(ancLevels, ancMode == 1 ? ancLevel : HuaweiProtocol.UNKNOWN, enabled && ancMode == 1);
        showModes(transparencyLevels, ancMode == 2 ? ancLevel : HuaweiProtocol.UNKNOWN, enabled && ancMode == 2);
        if (gestures.length > 0) {
            for (HuaweiProtocol.Gesture gesture : HuaweiProtocol.Gesture.values()) {
                if (!gesture.supports(device.model())) continue;
                int[] actions = state.getIntArray(gesture.name());
                Button[] pair = gestures[gesture.ordinal()];
                for (int side = 0; side < pair.length; side++) {
                    int action = actions == null || actions.length <= side ? HuaweiProtocol.UNKNOWN : actions[side];
                    setText(pair[side], sideLabel(side) + "  " + gesture.actionLabel(device.model(), action));
                }
                setEnabled(pair, enabled);
            }
        }
        refreshButton.setEnabled(!state.getBoolean("busy") && !state.getBoolean("paused"));
        showBattery(leftBattery, "左耳", state.getString("left"));
        showBattery(rightBattery, "右耳", state.getString("right"));
        setText(caseBattery, "充电盒电量  " + state.getString("case", "未读取"));
        String message = state.getString("status", "请在「华为耳机联动」开启连接时自动检测");
        boolean missingMode = (anc.length > 0 && ancMode == HuaweiProtocol.UNKNOWN)
                || (spatial.length > 0 && spatialMode == HuaweiProtocol.UNKNOWN);
        boolean showStatus = !enabled || missingMode || message.startsWith("未收到");
        if (enabled && missingMode && !message.startsWith("未收到")) message = "等待耳机回报模式，可在更多设置中刷新";
        status.setVisibility(showStatus ? View.VISIBLE : View.GONE);
        advancedStatus.setVisibility(status.getVisibility());
        if (showStatus) {
            setText(status, message);
            setText(advancedStatus, message);
        }
    }

    private static void setEnabled(Button[] buttons, boolean enabled) {
        for (Button button : buttons) button.setEnabled(enabled);
    }

    private static void showModes(Button[] buttons, int selected, boolean enabled) {
        for (Button button : buttons) {
            button.setSelected((int) button.getTag() == selected);
            button.setEnabled(enabled);
        }
    }

    private static void showBattery(TextView view, String side, String level) {
        setText(view, level == null ? side : side + " " + level);
    }

    private static void setText(TextView view, String text) {
        if (!text.contentEquals(view.getText())) view.setText(text);
    }

    private TextView label(Context context, int size, boolean bold) {
        TextView label = new TextView(context);
        label.setTextColor(originalSettings.getCurrentTextColor());
        label.setTextSize(size);
        if (bold) label.setTypeface(Typeface.DEFAULT, Typeface.BOLD);
        return label;
    }

    private static int dp(Context context, int value) {
        return Math.round(value * context.getResources().getDisplayMetrics().density);
    }

    record Device(HuaweiProtocol.Model model, String address) {}
    private record Request(String method, int mode, int side, int action) {}
}
