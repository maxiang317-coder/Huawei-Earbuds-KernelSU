package local.earbuds.ksu;

import android.animation.ValueAnimator;
import android.app.Activity;
import android.app.AlertDialog;
import android.app.StatusBarManager;
import android.content.ComponentName;
import android.content.Intent;
import android.content.SharedPreferences;
import android.content.pm.PackageManager;
import android.content.res.ColorStateList;
import android.content.res.Configuration;
import android.graphics.Color;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.graphics.drawable.Icon;
import android.graphics.drawable.RippleDrawable;
import android.media.AudioManager;
import android.os.Bundle;
import android.os.Build;
import android.os.Handler;
import android.os.Looper;
import android.provider.Settings;
import android.text.InputType;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.MotionEvent;
import android.view.View;
import android.view.ViewGroup;
import android.view.WindowInsets;
import android.view.WindowInsetsController;
import android.widget.Button;
import android.widget.EditText;
import android.widget.FrameLayout;
import android.widget.HorizontalScrollView;
import android.widget.ImageButton;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.SeekBar;
import android.widget.Switch;
import android.widget.TextView;
import android.window.BackEvent;
import android.window.OnBackAnimationCallback;
import android.window.OnBackInvokedDispatcher;

import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.EnumMap;
import java.util.List;
import java.util.Locale;
import java.util.function.IntConsumer;
import java.util.stream.Collectors;

public class MainActivity extends Activity {
    private enum Screen { HOME, DEVICE, SOUND, GESTURES, HEAD, WEAR, LOCAL, SETTINGS }

    private static final int BLUETOOTH_PERMISSION = 1;
    private static final int NOTIFICATION_PERMISSION = 2;
    private static final String CONNECT = android.Manifest.permission.BLUETOOTH_CONNECT;
    private static final String NOTIFY = android.Manifest.permission.POST_NOTIFICATIONS;
    private static final String[] SPATIAL_MODES = {"关闭", "头部跟踪", "固定"};
    private static final List<HuaweiProtocol.Feature> WEAR_FEATURES = List.of(
            HuaweiProtocol.Feature.WEAR, HuaweiProtocol.Feature.DROP_REMINDER);
    private static final List<HuaweiProtocol.Feature> LOCAL_FEATURES = List.of(
            HuaweiProtocol.Feature.LOW_LATENCY, HuaweiProtocol.Feature.HIGH_QUALITY,
            HuaweiProtocol.Feature.ADAPTIVE_VOLUME, HuaweiProtocol.Feature.NOISY_VOLUME,
            HuaweiProtocol.Feature.DUAL_DEVICE, HuaweiProtocol.Feature.AUTO_SWITCH,
            HuaweiProtocol.Feature.CASE_SOUND, HuaweiProtocol.Feature.SINGLE_EAR_ANC,
            HuaweiProtocol.Feature.WIND_NOISE);
    private final Handler main = new Handler(Looper.getMainLooper());
    private final Runnable renderDeviceUpdates = () -> { if (this.screen != Screen.SETTINGS) render(); };
    private final Runnable redraw = () -> {
        if (this.screen != Screen.SETTINGS && !main.hasCallbacks(renderDeviceUpdates)) {
            main.postDelayed(renderDeviceUpdates, 160);
        }
    };
    private final OnBackAnimationCallback backCallback = new OnBackAnimationCallback() {
        @Override public void onBackStarted(BackEvent event) { startBackPreview(event); }
        @Override public void onBackProgressed(BackEvent event) { updateBackPreview(event.getProgress()); }
        @Override public void onBackCancelled() { completeBackPreview(false); }
        @Override public void onBackInvoked() { completeBackPreview(true); }
    };
    private record PageViews(LinearLayout frame, ScrollView scroll, LinearLayout toolbar, LinearLayout page) {}
    private record Artwork(int hero, int left, int right, int box) {}
    private final EnumMap<Screen, Integer> positions = new EnumMap<>(Screen.class);
    private final EnumMap<HuaweiProtocol.Model, Artwork> artworkByModel = new EnumMap<>(HuaweiProtocol.Model.class);
    private SharedPreferences preferences;
    private FrameLayout stage;
    private PageViews currentPage;
    private PageViews backPreview;
    private int backDirection;
    private boolean backFinishing;
    private int pageBackground;
    private ScrollView scroll;
    private LinearLayout page;
    private LinearLayout toolbar;
    private int foreground;
    private int muted;
    private int surface;
    private int raisedSurface;
    private int outline;
    private int insetSurface;
    private int accent;
    private int accentFill;
    private int onAccentFill;
    private int connectedColor;
    private int pressed;
    private Screen screen = Screen.HOME;
    private Screen settingsParent = Screen.HOME;
    private boolean mine;
    private boolean editPresets;
    private boolean chooseInitialDevice = true;
    private boolean adjustingVolume;
    private String selectedAddress;
    private HuaweiProtocol.Model selectedModel;
    private HorizontalScrollView hostStrip;
    private int hostPosition;

    boolean quickPanel() {
        return false;
    }

    @Override public void onCreate(Bundle state) {
        boolean dark = (getResources().getConfiguration().uiMode & Configuration.UI_MODE_NIGHT_MASK)
                == Configuration.UI_MODE_NIGHT_YES;
        if (!dark) setTheme(quickPanel() ? R.style.QuickPanelLightTheme : R.style.AppLightTheme);
        super.onCreate(state);
        preferences = getSharedPreferences(EarbudsService.PREFS, MODE_PRIVATE);
        foreground = dark ? 0xfff6f7f8 : 0xff191a1b;
        muted = dark ? 0xffb8b9bd : 0xff626466;
        surface = dark ? 0xff242528 : 0xffffffff;
        raisedSurface = dark ? 0xff343538 : 0xfff0f1f2;
        outline = dark ? 0xff424347 : 0xffceced0;
        insetSurface = dark ? 0xff343538 : 0xffe5e6e7;
        accent = dark ? 0xff8cb5ff : 0xff0958ef;
        accentFill = 0xff0b56f0;
        onAccentFill = Color.WHITE;
        connectedColor = accent;
        pressed = dark ? 0x28ffffff : 0x180b56f0;
        pageBackground = quickPanel() ? Color.TRANSPARENT : dark ? 0xff17181a : 0xfff0f1f2;
        stage = new FrameLayout(this) {
            @Override public boolean onInterceptTouchEvent(MotionEvent event) { return backPreview != null; }
            @Override public boolean onTouchEvent(MotionEvent event) { return backPreview != null; }
        };
        stage.setBackgroundColor(pageBackground);
        stage.setOnApplyWindowInsetsListener((view, insets) -> {
            var padding = insets.getInsets(WindowInsets.Type.systemBars() | WindowInsets.Type.displayCutout());
            view.setPadding(padding.left, padding.top, padding.right, padding.bottom);
            return WindowInsets.CONSUMED;
        });
        currentPage = createPage();
        bindPage(currentPage);
        stage.addView(currentPage.frame(), new FrameLayout.LayoutParams(-1, -1));
        setContentView(stage);
        if (!quickPanel()) {
            int lightBars = WindowInsetsController.APPEARANCE_LIGHT_STATUS_BARS
                    | WindowInsetsController.APPEARANCE_LIGHT_NAVIGATION_BARS;
            getWindow().getInsetsController().setSystemBarsAppearance(dark ? 0 : lightBars, lightBars);
            getWindow().setNavigationBarContrastEnforced(false);
        }
        if (state == null) {
            openRequestedDevice(getIntent());
        } else {
            String savedScreen = state.getString("screen", Screen.HOME.name());
            screen = "ABOUT".equals(savedScreen) ? Screen.DEVICE : Screen.valueOf(savedScreen);
            settingsParent = Screen.valueOf(state.getString("settingsParent", Screen.HOME.name()));
            selectedAddress = state.getString("address");
            selectedModel = HuaweiProtocol.Model.match(state.getString("model"));
            mine = state.getBoolean("mine");
            editPresets = state.getBoolean("editPresets");
            chooseInitialDevice = state.getBoolean("chooseInitialDevice");
            hostPosition = state.getInt("hostPosition");
            for (Screen item : Screen.values()) positions.put(item, state.getInt(item.name()));
            updateBackCallback();
        }
    }

    private PageViews createPage() {
        LinearLayout frame = column();
        frame.setBackgroundColor(pageBackground);
        LinearLayout header = horizontal();
        header.setPaddingRelative(dp(14), dp(4), dp(14), dp(4));
        if (!quickPanel()) frame.addView(header, new LinearLayout.LayoutParams(-1, -2));
        ScrollView viewport = new ScrollView(this);
        viewport.setFillViewport(true);
        viewport.setVerticalScrollBarEnabled(false);
        frame.addView(viewport, new LinearLayout.LayoutParams(-1, 0, 1));
        LinearLayout body = column();
        body.setPadding(dp(12), dp(12), dp(12), dp(28));
        if (quickPanel()) body.setGravity(Gravity.CENTER_VERTICAL);
        viewport.addView(body);
        return new PageViews(frame, viewport, header, body);
    }

    private void bindPage(PageViews target) {
        scroll = target.scroll();
        toolbar = target.toolbar();
        page = target.page();
    }

    @Override public void onStart() {
        super.onStart();
        EarbudsService.observers.add(redraw);
        EarbudsService.appPanelOpened();
        if (EarbudsService.canMonitor(this) && EarbudsService.current == null) startMonitor();
        renderAt(positions.getOrDefault(screen, scroll.getScrollY()));
    }

    @Override public void onStop() {
        clearBackPreview();
        EarbudsService.observers.remove(redraw);
        main.removeCallbacks(renderDeviceUpdates);
        EarbudsService.appPanelClosed();
        super.onStop();
    }

    @Override public void onSaveInstanceState(Bundle state) {
        state.putString("screen", screen.name());
        state.putString("settingsParent", settingsParent.name());
        state.putString("address", selectedAddress);
        state.putString("model", selectedModel == null ? null : selectedModel.label);
        state.putBoolean("mine", mine);
        state.putBoolean("editPresets", editPresets);
        state.putBoolean("chooseInitialDevice", chooseInitialDevice);
        state.putInt("hostPosition", hostStrip == null ? hostPosition : hostStrip.getScrollX());
        positions.put(screen, scroll.getScrollY());
        positions.forEach((item, position) -> state.putInt(item.name(), position));
        super.onSaveInstanceState(state);
    }

    @Override protected void onNewIntent(Intent intent) {
        super.onNewIntent(intent);
        setIntent(intent);
        clearBackPreview();
        if (openRequestedDevice(intent)) renderAt(0);
    }

    private boolean openRequestedDevice(Intent intent) {
        HuaweiProtocol.Model requested = HuaweiProtocol.Model.match(intent.getStringExtra("earbuds_model"));
        if (quickPanel() || requested == null) return false;
        selectedModel = requested;
        selectedAddress = intent.getStringExtra("earbuds_address");
        chooseInitialDevice = false;
        screen = Screen.DEVICE;
        mine = false;
        editPresets = false;
        hostStrip = null;
        hostPosition = 0;
        positions.clear();
        updateBackCallback();
        return true;
    }

    private void updateBackCallback() {
        getOnBackInvokedDispatcher().unregisterOnBackInvokedCallback(backCallback);
        if (screen != Screen.HOME && !quickPanel()) {
            getOnBackInvokedDispatcher().registerOnBackInvokedCallback(
                    OnBackInvokedDispatcher.PRIORITY_DEFAULT, backCallback);
        }
    }

    private void goBack() {
        Screen destination = backDestination();
        if (destination == Screen.HOME) chooseInitialDevice = false;
        if (destination == Screen.DEVICE && screen != Screen.SETTINGS) editPresets = false;
        navigate(destination, true);
    }

    private Screen backDestination() {
        return switch (screen) {
            case SETTINGS -> settingsParent;
            case DEVICE, HOME -> Screen.HOME;
            default -> Screen.DEVICE;
        };
    }

    private void startBackPreview(BackEvent event) {
        if (screen == Screen.HOME || backFinishing || !ValueAnimator.areAnimatorsEnabled()
                || currentPage.frame().getWidth() == 0) return;
        clearBackPreview();
        Screen destination = backDestination();
        PageViews preview = createPage();
        HorizontalScrollView previousHosts = hostStrip;
        backDirection = event.getSwipeEdge() == BackEvent.EDGE_RIGHT ? -1 : 1;
        bindPage(preview);
        try {
            renderPage(destination, connectedDevices());
        } finally {
            bindPage(currentPage);
            hostStrip = previousHosts;
        }
        preview.frame().setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO_HIDE_DESCENDANTS);
        stage.addView(preview.frame(), 0, new FrameLayout.LayoutParams(-1, -1));
        backPreview = preview;
        int position = positions.getOrDefault(destination, 0);
        if (position > 0) preview.scroll().post(() -> preview.scroll().scrollTo(0, position));
        currentPage.frame().setBackground(shape(pageBackground, 24));
        currentPage.frame().setClipToOutline(true);
        updateBackPreview(event.getProgress());
    }

    private void updateBackPreview(float progress) {
        if (backPreview == null || backFinishing) return;
        View front = currentPage.frame();
        float scale = 1f - 0.065f * progress;
        front.setScaleX(scale);
        front.setScaleY(scale);
        front.setTranslationX(backDirection * front.getWidth() * 0.14f * progress);
        backPreview.frame().setTranslationX(-backDirection * dp(26) * (1f - progress));
    }

    private void completeBackPreview(boolean commit) {
        if (backPreview == null) {
            if (commit && screen != Screen.HOME) goBack();
            return;
        }
        if (backFinishing) return;
        backFinishing = true;
        PageViews preview = backPreview;
        View front = currentPage.frame();
        if (commit) preview.frame().animate().translationX(0).setDuration(170).start();
        front.animate().translationX(commit ? backDirection * front.getWidth() : 0)
                .scaleX(commit ? front.getScaleX() : 1f).scaleY(commit ? front.getScaleY() : 1f)
                .setDuration(commit ? 170 : 140).withEndAction(() -> {
                    if (backPreview != preview) return;
                    clearBackPreview();
                    if (commit) goBack();
                    else render();
                }).start();
    }

    private void clearBackPreview() {
        if (backPreview == null) return;
        PageViews preview = backPreview;
        backPreview = null;
        backFinishing = false;
        preview.frame().animate().cancel();
        stage.removeView(preview.frame());
        View front = currentPage.frame();
        front.animate().cancel();
        front.setTranslationX(0);
        front.setScaleX(1);
        front.setScaleY(1);
        front.setClipToOutline(false);
        front.setBackgroundColor(pageBackground);
    }

    private void navigate(Screen destination, boolean restorePosition) {
        clearBackPreview();
        positions.put(screen, scroll.getScrollY());
        screen = destination;
        updateBackCallback();
        renderAt(restorePosition ? positions.getOrDefault(destination, 0) : 0);
    }

    private void selectDevice(EarbudsService.Session session) {
        selectedModel = session.model;
        selectedAddress = session.device.getAddress();
        chooseInitialDevice = false;
        mine = false;
        editPresets = false;
        hostPosition = 0;
        navigate(Screen.DEVICE, false);
    }

    private void render() {
        renderAt(scroll.getScrollY());
    }

    private void renderAt(int position) {
        if (adjustingVolume || backPreview != null) return;
        if (hostStrip != null) {
            hostPosition = hostStrip.getScrollX();
            hostStrip = null;
        }
        page.removeAllViews();
        List<EarbudsService.Session> devices = connectedDevices();
        if (quickPanel()) {
            renderQuickPanel(devices);
        } else {
            if (screen == Screen.HOME && chooseInitialDevice && devices.size() == 1) {
                selectDevice(devices.get(0));
                return;
            }
            renderPage(screen, devices);
        }
        if (position == 0) scroll.scrollTo(0, 0);
        else scroll.post(() -> scroll.scrollTo(0, position));
    }

    private List<EarbudsService.Session> connectedDevices() {
        EarbudsService active = EarbudsService.current;
        return active == null ? List.of() : active.devices();
    }

    private void renderPage(Screen target, List<EarbudsService.Session> devices) {
        EarbudsService.Session session = selectedDevice(devices);
        addHeader(target);
        switch (target) {
            case HOME -> renderHome(devices);
            case DEVICE -> renderDevice(session);
            case SOUND -> renderSound(session);
            case GESTURES, HEAD, WEAR, LOCAL -> renderFeaturePage(target, session);
            case SETTINGS -> addSettings();
        }
    }

    private EarbudsService.Session selectedDevice(List<EarbudsService.Session> devices) {
        for (EarbudsService.Session session : devices) {
            if (session.model != selectedModel) continue;
            if (selectedAddress == null || selectedAddress.equals(session.device.getAddress())) return session;
        }
        return null;
    }

    private void renderQuickPanel(List<EarbudsService.Session> devices) {
        if (EarbudsService.isHandoffActive(this)) {
            addHandoff();
            gap(page, 12);
        }
        if (devices.isEmpty()) addEmptyState();
        for (EarbudsService.Session session : devices) addDevice(session);
        if (!devices.isEmpty()) {
            LinearLayout settings = card();
            settings.addView(button("打开耳机应用", this::openSettings));
            page.addView(settings);
        }
    }

    private void addHeader(Screen target) {
        toolbar.removeAllViews();
        if (target != Screen.HOME) {
            toolbar.addView(iconButton(DeviceGlyph.Icon.BACK, "返回", this::goBack),
                    new LinearLayout.LayoutParams(dp(48), dp(52)));
        }
        String caption = switch (target) {
            case HOME -> "耳机";
            case DEVICE -> selectedModel.label;
            case SOUND -> "音效";
            case GESTURES -> "手势控制";
            case HEAD -> "头部控制";
            case WEAR -> "佩戴检测";
            case LOCAL -> "本机设置";
            case SETTINGS -> "连接设置";
        };
        TextView title = text(caption, 23, foreground, true);
        title.setPaddingRelative(dp(3), dp(12), 0, dp(12));
        title.setTypeface(Typeface.create("sans-serif", Typeface.BOLD));
        title.setAccessibilityHeading(true);
        toolbar.addView(title, new LinearLayout.LayoutParams(0, -2, 1));
        if (target == Screen.HOME || target == Screen.DEVICE) {
            ImageButton settings = new ImageButton(this);
            settings.setImageResource(R.drawable.ic_more);
            settings.setImageTintList(ColorStateList.valueOf(foreground));
            settings.setScaleType(ImageView.ScaleType.CENTER);
            settings.setContentDescription("连接设置");
            settings.setTooltipText("连接设置");
            settings.setBackground(ripple(Color.TRANSPARENT, 24));
            settings.setOnClickListener(view -> {
                settingsParent = target;
                navigate(Screen.SETTINGS, false);
            });
            LinearLayout.LayoutParams params = new LinearLayout.LayoutParams(dp(48), dp(48));
            params.setMarginStart(dp(12));
            toolbar.addView(settings, params);
        }
    }

    private void renderHome(List<EarbudsService.Session> devices) {
        if (EarbudsService.isHandoffActive(this)) {
            addHandoff();
            gap(page, 12);
        }
        if (devices.isEmpty()) {
            addEmptyState();
            return;
        }
        sectionTitle(page, "已连接设备", null);
        LinearLayout list = listCard();
        for (EarbudsService.Session session : devices) {
            if (list.getChildCount() > 0) divider(list);
            String battery = session.battery != null ? session.battery.label()
                    : session.systemBattery >= 0 ? "电量 " + session.systemBattery + "%" : "蓝牙已连接";
            LinearLayout row = horizontal();
            row.addView(productPhoto(artwork(session.model).hero()), new LinearLayout.LayoutParams(dp(60), dp(60)));
            LinearLayout copy = column();
            addListRow(copy, session.model.label, battery, "›", false, true, () -> selectDevice(session));
            row.addView(copy, new LinearLayout.LayoutParams(0, -2, 1));
            row.setOnClickListener(view -> selectDevice(session));
            list.addView(row, new LinearLayout.LayoutParams(-1, -2));
        }
        appendCard(list);
    }

    private void renderDevice(EarbudsService.Session session) {
        addTabs();
        if (mine) {
            addPersonalSettings(session);
            return;
        }

        int artwork = artwork(selectedModel).hero();
        ImageView hero = productPhoto(artwork);
        hero.setPadding(0, dp(5), 0, dp(5));
        page.addView(hero, new LinearLayout.LayoutParams(-1, dp(artwork == 0 ? 124 : 276)));
        gap(page, 9);
        addConnectionCard(session);
        if (session != null && (selectedModel == HuaweiProtocol.Model.BUDS_7I || selectedModel.clip2())) addHosts(session);
        if (EarbudsService.isHandoffActive(this)) {
            addHandoff();
            gap(page, 12);
        }

        boolean equalizer = HuaweiEqualizer.supportsReadback(selectedModel);
        boolean noiseSupported = selectedModel.noise.supportsMode(1);
        boolean spatialSupported = selectedModel.spatial();
        if (equalizer || noiseSupported || spatialSupported) {
            gap(page, 6);
            sectionTitle(page, "声音", null);
        }
        if (noiseSupported) {
            LinearLayout noise = card();
            addHeading(noise, "噪声控制", 17);
            HuaweiProtocol.Anc anc = session == null ? null : session.anc;
            boolean transparency = selectedModel.noise.supportsMode(2);
            String[] labels = transparency ? new String[]{"关闭", "透传", "降噪"} : new String[]{"关闭", "降噪"};
            DeviceGlyph.Icon[] icons = transparency
                    ? new DeviceGlyph.Icon[]{DeviceGlyph.Icon.OFF, DeviceGlyph.Icon.HEAR, DeviceGlyph.Icon.ANC}
                    : new DeviceGlyph.Icon[]{DeviceGlyph.Icon.OFF, DeviceGlyph.Icon.ANC};
            addModeButtons(noise, labels, icons, transparency ? new int[]{0, 2, 1} : new int[]{0, 1},
                    anc == null ? -1 : anc.mode(), canControl(session) && anc != null,
                    mode -> session.setAnc(mode, HuaweiProtocol.UNKNOWN));
            if (anc != null && anc.mode() == 1) {
                addNoiseOptions(noise, session, "降噪强度", selectedModel.noise.levels);
            } else if (anc != null && anc.mode() == 2 && !selectedModel.transparencyOptions().isEmpty()) {
                addNoiseOptions(noise, session, "透传方式", selectedModel.transparencyOptions());
            }
            appendCard(noise);
        }
        if (spatialSupported) addSpatialCard(session);
        if (equalizer) {
            LinearLayout effects = listCard();
            addListRow(effects, "音效", null, currentEffect(session), false, true,
                    () -> navigate(Screen.SOUND, false));
            appendCard(effects);
        }
        addWriteStatus(session);

        LinearLayout interaction = tileRow();
        if (java.util.Arrays.stream(HuaweiProtocol.Gesture.values()).anyMatch(gesture -> gesture.supports(selectedModel))) {
            addTile(interaction, "手势控制", DeviceGlyph.Icon.HAND, 0xff42b5a6,
                    () -> navigate(Screen.GESTURES, false));
        }
        if (HuaweiProtocol.Feature.HEAD_MOTION.supports(selectedModel)) {
            addTile(interaction, "头部控制", DeviceGlyph.Icon.HEAD, 0xff42b5a6,
                    () -> navigate(Screen.HEAD, false));
        }
        if (interaction.getChildCount() != 0) {
            sectionTitle(page, "交互", null);
            appendCard(interaction);
        }

        LinearLayout deviceSettings = tileRow();
        if (WEAR_FEATURES.stream().anyMatch(feature -> feature.supports(selectedModel))) {
            addTile(deviceSettings, "佩戴检测", DeviceGlyph.Icon.WEAR, 0xff39ae9e,
                    () -> navigate(Screen.WEAR, false));
        }
        if (LOCAL_FEATURES.stream().anyMatch(feature -> feature.supports(selectedModel))) {
            addTile(deviceSettings, "本机设置", DeviceGlyph.Icon.SETTINGS, 0xff349cc3,
                    () -> navigate(Screen.LOCAL, false));
        }
        if (deviceSettings.getChildCount() != 0) {
            sectionTitle(page, "设备设置", null);
            appendCard(deviceSettings);
        }
    }

    private void addNoiseOptions(LinearLayout card, EarbudsService.Session session, String title,
                                 List<HuaweiProtocol.NoiseOption> options) {
        if (options.isEmpty()) return;
        divider(card);
        String[] labels = new String[options.size()];
        int selected = -1;
        for (int index = 0; index < options.size(); index++) {
            HuaweiProtocol.NoiseOption option = options.get(index);
            labels[index] = option.label();
            if (option.code() == session.anc.level()) selected = index;
        }
        int mode = session.anc.mode();
        addChoice(card, title, labels, selected, canControl(session),
                index -> session.setAnc(mode, options.get(index).code()));
    }

    private void addSpatialCard(EarbudsService.Session session) {
        LinearLayout spatial = card();
        LinearLayout heading = horizontal();
        TextView title = text("空间音频", 17, foreground, true);
        title.setAccessibilityHeading(true);
        heading.addView(title, new LinearLayout.LayoutParams(0, -2, 1));
        int scene = session == null ? -1 : session.spatialScene;
        if (selectedModel.clip2() && scene >= 0 && scene < HuaweiProtocol.SPATIAL_SCENES.length) {
            Button sceneButton = button(HuaweiProtocol.SPATIAL_SCENES[scene] + " ›", () ->
                    new AlertDialog.Builder(this).setTitle("空间音频场景")
                            .setSingleChoiceItems(HuaweiProtocol.SPATIAL_SCENES, scene, (dialog, index) -> {
                                dialog.dismiss();
                                if (index != scene) session.setSpatialScene(index);
                            }).setNegativeButton("取消", null).show());
            sceneButton.setTextColor(muted);
            sceneButton.setEnabled(canControl(session) && session.spatialMode > 0);
            heading.addView(sceneButton, new LinearLayout.LayoutParams(-2, -2));
        }
        spatial.addView(heading);
        int spatialMode = session == null ? -1 : session.spatialMode;
        addModeButtons(spatial, new String[]{"关闭", "固定", "头部跟踪"},
                new DeviceGlyph.Icon[]{DeviceGlyph.Icon.SPACE_OFF, DeviceGlyph.Icon.SPACE_FIXED,
                        DeviceGlyph.Icon.SPACE_HEAD},
                new int[]{0, 2, 1}, spatialMode, canControl(session) && spatialMode >= 0, session == null
                        ? null : session::setSpatialMode);
        appendCard(spatial);
    }

    private void addTabs() {
        LinearLayout tabs = horizontal();
        tabs.setBackground(shape(insetSurface, 24));
        tabs.setPadding(dp(2), dp(2), dp(2), dp(2));
        for (boolean personal : new boolean[]{false, true}) {
            boolean selected = personal == mine;
            Button tab = button(personal ? "我的" : "设备", () -> {
                if (mine == personal) return;
                mine = personal;
                renderAt(0);
            });
            tab.setMinHeight(dp(36));
            tab.setMinimumHeight(dp(36));
            tab.setTextSize(15);
            tab.setTextColor(selected ? foreground : muted);
            tab.setBackground(ripple(selected ? surface : Color.TRANSPARENT, 22));
            tab.setSelected(selected);
            tabs.addView(tab, new LinearLayout.LayoutParams(0, -1, 1));
        }
        page.addView(tabs, new LinearLayout.LayoutParams(-1, -2));
    }

    private void addPersonalSettings(EarbudsService.Session session) {
        gap(page, 16);
        if (session != null && (session.battery != null || session.systemBattery >= 0)) {
            LinearLayout batteries = card();
            addHeading(batteries, "耳机电量", 17);
            addBatteries(batteries, session);
            appendCard(batteries);
        }
        LinearLayout actions = listCard();
        if (selectedModel.rfcommBattery()) {
            addListRow(actions, "刷新耳机状态", null, null, false,
                    session != null && !session.busy() && !EarbudsService.isHandoffActive(this),
                    session == null ? null : session::refresh);
            divider(actions);
        }
        addListRow(actions, "连接设置", null, "›", false, true, () -> {
            settingsParent = Screen.DEVICE;
            navigate(Screen.SETTINGS, false);
        });
        appendCard(actions);
        addHandoff();
    }

    private void addConnectionCard(EarbudsService.Session session) {
        var config = getResources().getConfiguration();
        boolean stacked = config.fontScale >= 1.65f || (config.screenWidthDp < 350 && config.fontScale >= 1.3f);
        LinearLayout connection = stacked ? column() : horizontal();
        connection.setPaddingRelative(dp(14), dp(15), dp(14), dp(15));
        connection.setBackground(shape(surface, 18));
        String status = session == null ? "未连接" : "已连接";
        TextView connectionState = text(status, 19, foreground, true);
        LinearLayout levels = connection;
        if (stacked) {
            connection.addView(connectionState);
            gap(connection, 8);
            levels = horizontal();
            connection.addView(levels, new LinearLayout.LayoutParams(-1, -2));
        } else {
            connection.addView(connectionState, new LinearLayout.LayoutParams(0, -2, 1));
        }
        HuaweiProtocol.Battery battery = session == null ? null : session.battery;
        if (battery == null && (session != null && session.systemBattery >= 0 || !selectedModel.rfcommBattery())) {
            addBatteryLevel(levels, "设备电量", systemPod(session));
            appendCard(connection);
            return;
        }
        HuaweiProtocol.Pod left = battery == null ? null : battery.left();
        HuaweiProtocol.Pod right = battery == null ? null : battery.right();
        if (left != null && right != null && left.equals(right)) {
            addBatteryLevel(levels, "L/R", left);
        } else {
            addBatteryLevel(levels, "左耳", left);
            addBatteryLevel(levels, "右耳", right);
        }
        View separator = new View(this);
        separator.setBackgroundColor(outline);
        LinearLayout.LayoutParams line = new LinearLayout.LayoutParams(dp(1), dp(24));
        line.setMarginStart(dp(8));
        line.setMarginEnd(dp(8));
        levels.addView(separator, line);
        addBatteryLevel(levels, "充电盒", battery == null ? null : battery.chargingCase());
        appendCard(connection);
    }

    private void addBatteryLevel(LinearLayout connection, String title, HuaweiProtocol.Pod pod) {
        LinearLayout value = column();
        value.setGravity(Gravity.CENTER);
        value.setPaddingRelative(dp(4), 0, dp(4), 0);
        value.addView(text(pod == null ? "—" : pod.level() + "%", 17, foreground, true),
                new LinearLayout.LayoutParams(-2, -2));
        if ("充电盒".equals(title)) {
            value.addView(new DeviceGlyph(this, DeviceGlyph.Icon.CASE, muted),
                    new LinearLayout.LayoutParams(dp(18), dp(18)));
        } else {
            value.addView(text(title, 11, muted, true), new LinearLayout.LayoutParams(-2, -2));
        }
        value.setContentDescription(title + " " + (pod == null ? "未读取"
                : pod.level() + "%" + (pod.charging() ? " 充电中" : "")));
        connection.addView(value, new LinearLayout.LayoutParams(-2, -2));
    }

    private void addHosts(EarbudsService.Session session) {
        HorizontalScrollView strip = new HorizontalScrollView(this);
        strip.setHorizontalScrollBarEnabled(false);
        LinearLayout hosts = horizontal();
        hosts.setBaselineAligned(false);
        if (session.dualDevices.isEmpty()) {
            String phone = Settings.Global.getString(getContentResolver(), "device_name");
            addHost(hosts, phone == null || phone.isBlank() ? Build.MODEL : phone, true, "本机");
        } else {
            for (HuaweiProtocol.DualDevice device : session.dualDevices.values()) {
                addHost(hosts, device.name(), device.connected(), device.connected() ? "已连接" : "已记住");
            }
        }
        strip.addView(hosts);
        page.addView(strip, new LinearLayout.LayoutParams(-1, -2));
        hostStrip = strip;
        int position = hostPosition;
        if (position > 0) strip.post(() -> strip.scrollTo(position, 0));
        gap(page, 12);
    }

    private void addHost(LinearLayout hosts, String name, boolean connected, String summary) {
        LinearLayout host = card();
        host.setMinimumHeight(dp(109));
        host.addView(text(name, 14, connected ? accent : muted, true));
        host.addView(text(summary, 11, muted, false));
        gap(host, 5);
        View phone = circularGlyph(DeviceGlyph.Icon.PHONE, connected, 40, 24);
        LinearLayout.LayoutParams glyph = new LinearLayout.LayoutParams(dp(40), dp(40));
        glyph.gravity = Gravity.END;
        host.addView(phone, glyph);
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(dp(130), -1);
        lp.setMarginEnd(dp(12));
        hosts.addView(host, lp);
    }

    private void addModeButtons(LinearLayout card, String[] labels, DeviceGlyph.Icon[] icons,
                                int[] modes, int selected, boolean enabled, IntConsumer change) {
        LinearLayout row = horizontal();
        row.setGravity(Gravity.TOP);
        row.setBaselineAligned(false);
        gap(card, 12);
        for (int index = 0; index < labels.length; index++) {
            int mode = modes[index];
            boolean active = mode == selected;
            LinearLayout item = column();
            item.setGravity(Gravity.CENTER_HORIZONTAL);
            item.setMinimumHeight(dp(65));
            item.setBackground(ripple(Color.TRANSPARENT, 16));
            item.addView(circularGlyph(icons[index], active, 40, 26),
                    new LinearLayout.LayoutParams(dp(40), dp(40)));
            TextView caption = text(labels[index], 13, active ? accent : muted, true);
            caption.setGravity(Gravity.CENTER);
            caption.setSelected(active);
            caption.setPadding(dp(2), dp(5), dp(2), 0);
            caption.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO);
            item.addView(caption, new LinearLayout.LayoutParams(-1, -2));
            item.setContentDescription(labels[index]);
            item.setOnClickListener(view -> {
                if (!active && change != null) change.accept(mode);
            });
            item.setEnabled(enabled);
            item.setSelected(active);
            row.addView(item, new LinearLayout.LayoutParams(0, -2, 1));
        }
        card.addView(row, new LinearLayout.LayoutParams(-1, -2));
    }

    private boolean canControl(EarbudsService.Session session) {
        return session != null && session.ready && !session.busy() && !EarbudsService.isHandoffActive(this);
    }

    private void renderFeaturePage(Screen target, EarbudsService.Session session) {
        LinearLayout controls = card();
        if (session == null || !session.ready) {
            addHeading(controls, "等待耳机连接", 17);
            controls.addView(button("刷新耳机状态", session == null ? this::openBluetoothSettings : session::refresh));
        } else {
            switch (target) {
                case GESTURES -> addGestures(controls, session);
                case HEAD -> {
                    addFeature(controls, session, HuaweiProtocol.Feature.HEAD_MOTION);
                    if (session.model.clip2() &&
                            Boolean.TRUE.equals(session.features.get(HuaweiProtocol.Feature.HEAD_MOTION))) {
                        addChoice(controls, "点头", HuaweiProtocol.HEAD_ACTIONS, session.nodAction,
                                canControl(session) && session.nodAction >= 0,
                                index -> session.setHeadAction(3, index));
                        addChoice(controls, "摇头", HuaweiProtocol.HEAD_ACTIONS, session.shakeAction,
                                canControl(session) && session.shakeAction >= 0,
                                index -> session.setHeadAction(4, index));
                    }
                }
                case WEAR -> addFeatures(controls, session, WEAR_FEATURES);
                case LOCAL -> addFeatures(controls, session, LOCAL_FEATURES);
                default -> throw new IllegalStateException(target.name());
            }
        }
        appendCard(controls);
        addWriteStatus(session);
        if (EarbudsService.isHandoffActive(this)) addHandoff();
    }

    private void addFeatures(LinearLayout card, EarbudsService.Session session, List<HuaweiProtocol.Feature> features) {
        for (HuaweiProtocol.Feature feature : features) {
            if (feature.supports(session.model)) addFeature(card, session, feature);
        }
    }

    private void renderSound(EarbudsService.Session session) {
        gap(page, 8);
        LinearLayout official = listCard();
        HuaweiEqualizer.State state = session == null ? null : session.equalizer;
        boolean controlsAvailable = canControl(session);
        for (HuaweiEqualizer.Effect effect : HuaweiEqualizer.Effect.values()) {
            if (!effect.supports(selectedModel)) continue;
            boolean selected = state != null && state.selected() == effect.id(selectedModel);
            boolean offered = state != null && state.offers(effect, selectedModel);
            if (state != null && !offered && !selected) continue;
            if (official.getChildCount() > 0) divider(official);
            boolean enabled = controlsAvailable && offered;
            addListRow(official, effect.label, effect.description, null, selected, enabled,
                    () -> { if (!selected) session.setSoundEffect(effect); });
        }
        if (official.getChildCount() > 0) {
            sectionTitle(page, "官方预置音效", null);
            appendCard(official);
        }
        if (state == null && !EarbudsService.isHandoffActive(this)) {
            String status = session == null ? "连接耳机后可设置音效" : "正在读取耳机音效";
            if (session != null && !session.ready) status = "等待耳机控制通道";
            addNote(status);
        }
        addWriteStatus(session);

        boolean canEdit = state != null && state.editable()
                && HuaweiEqualizer.customOperation(selectedModel) != HuaweiProtocol.UNKNOWN;
        List<HuaweiEqualizer.Preset> saved = state == null ? List.of() : state.savedPresets();
        if (!saved.isEmpty()) {
            boolean editing = canEdit && editPresets;
            gap(page, 2);
            sectionTitle(page, "已添加音效", !canEdit ? null
                    : button(editing ? "完成" : "编辑", () -> {
                        editPresets = !editing;
                        render();
                    }));
            LinearLayout added = listCard();
            for (HuaweiEqualizer.Preset preset : saved) {
                if (added.getChildCount() > 0) divider(added);
                boolean selected = preset.id() == state.selected();
                boolean enabled = controlsAvailable && (editing || preset.hasValidName());
                addListRow(added, presetLabel(preset.id(), preset.name()), null, editing ? "›" : null,
                        !editing && selected, enabled, canEdit ? () -> {
                            if (editing) editEqualizer(session, state, preset.id());
                            else if (!selected) session.setEqualizer(preset);
                        } : null);
            }
            appendCard(added);
        }

        if (canEdit) {
            int slot = state.freeSlot();
            if (slot >= 0) {
                LinearLayout actions = listCard();
                Button add = settingsAction("添加自定义音效", () -> editEqualizer(session, state, slot));
                add.setTextSize(17);
                add.setMinimumHeight(dp(54));
                add.setEnabled(controlsAvailable);
                actions.addView(add, new LinearLayout.LayoutParams(-1, -2));
                appendCard(actions);
            } else {
                addNote(state.slotsKnown() ? "自定义音效槽位已满，可编辑已添加的音效。"
                        : "尚未读取到完整的音效列表，可从「我的」刷新耳机状态。");
            }
        }
        if (EarbudsService.isHandoffActive(this)) addHandoff();
    }

    private String currentEffect(EarbudsService.Session session) {
        HuaweiEqualizer.State state = session == null ? null : session.equalizer;
        if (state == null) return "未读取";
        for (HuaweiEqualizer.Effect effect : HuaweiEqualizer.Effect.values()) {
            if (effect.supports(session.model) && effect.id(session.model) == state.selected()) return effect.label;
        }
        for (HuaweiEqualizer.Preset preset : state.savedPresets()) {
            if (preset.id() == state.selected()) return presetLabel(preset.id(), preset.name());
        }
        return state.name().isBlank() ? "其他音效" : state.name();
    }

    private void addWriteStatus(EarbudsService.Session session) {
        if (session == null) return;
        if (session.busy() || session.status.startsWith("未收到") || session.status.contains("队列繁忙")) {
            addNote(session.status);
        }
    }

    private void addNote(String message) {
        TextView note = text(message, 13, muted, false);
        note.setPaddingRelative(dp(14), dp(1), dp(14), dp(10));
        note.setAccessibilityLiveRegion(View.ACCESSIBILITY_LIVE_REGION_POLITE);
        page.addView(note, new LinearLayout.LayoutParams(-1, -2));
    }

    private void sectionTitle(LinearLayout parent, String label, Button action) {
        LinearLayout row = horizontal();
        row.setPaddingRelative(dp(14), dp(4), dp(4), dp(8));
        row.setMinimumHeight(dp(38));
        TextView title = text(label, 15, muted, true);
        title.setAccessibilityHeading(true);
        row.addView(title, new LinearLayout.LayoutParams(0, -2, 1));
        if (action != null) {
            action.setMinimumHeight(dp(40));
            row.addView(action, new LinearLayout.LayoutParams(-2, -2));
        }
        parent.addView(row, new LinearLayout.LayoutParams(-1, -2));
    }

    private void addListRow(LinearLayout group, String label, String description, String trailing,
                            boolean selected, boolean enabled, Runnable action) {
        LinearLayout row = horizontal();
        row.setMinimumHeight(dp(description == null ? 54 : 64));
        row.setPadding(0, dp(8), 0, dp(8));
        LinearLayout copy = column();
        copy.addView(text(label, 17, foreground, true));
        if (description != null) {
            gap(copy, 2);
            copy.addView(text(description, 14, muted, true));
        }
        row.addView(copy, new LinearLayout.LayoutParams(0, -2, 1));
        if (selected) {
            row.addView(new DeviceGlyph(this, DeviceGlyph.Icon.RADIO, accentFill),
                    new LinearLayout.LayoutParams(dp(24), dp(24)));
        } else if (trailing != null) {
            TextView suffix = text(trailing, description == null ? 14 : 12, muted, true);
            suffix.setPaddingRelative(dp(8), 0, 0, 0);
            suffix.setMaxWidth(dp(115));
            row.addView(suffix, new LinearLayout.LayoutParams(-2, -2));
        }
        row.setSelected(selected);
        if (action != null) {
            row.setBackground(ripple(Color.TRANSPARENT, 12));
            row.setOnClickListener(view -> action.run());
            row.setEnabled(enabled);
        }
        group.addView(row, new LinearLayout.LayoutParams(-1, -2));
    }

    private LinearLayout listCard() {
        LinearLayout card = column();
        card.setPaddingRelative(dp(13), 0, dp(13), 0);
        card.setBackground(shape(surface, 18));
        return card;
    }

    private LinearLayout horizontal() {
        LinearLayout layout = new LinearLayout(this);
        layout.setGravity(Gravity.CENTER_VERTICAL);
        return layout;
    }

    private LinearLayout tileRow() {
        LinearLayout row = horizontal();
        row.setBaselineAligned(false);
        return row;
    }

    private void addTile(LinearLayout row, String label, DeviceGlyph.Icon icon, int color, Runnable action) {
        LinearLayout tile = horizontal();
        tile.setMinimumHeight(dp(64));
        tile.setPaddingRelative(dp(13), dp(10), dp(13), dp(10));
        tile.setBackground(ripple(surface, 18));
        tile.addView(text(label, 17, foreground, true), new LinearLayout.LayoutParams(0, -2, 1));
        tile.addView(new DeviceGlyph(this, icon, color), new LinearLayout.LayoutParams(dp(25), dp(25)));
        tile.setOnClickListener(view -> action.run());
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(0, -1, 1);
        if (row.getChildCount() > 0) lp.setMarginStart(dp(12));
        row.addView(tile, lp);
    }

    private View circularGlyph(DeviceGlyph.Icon icon, boolean selected, int size, int artwork) {
        DeviceGlyph glyph = new DeviceGlyph(this, icon, selected ? onAccentFill : muted);
        android.widget.FrameLayout container = new android.widget.FrameLayout(this);
        container.setBackground(shape(selected ? accentFill : raisedSurface, size / 2));
        container.addView(glyph, new android.widget.FrameLayout.LayoutParams(dp(artwork), dp(artwork), Gravity.CENTER));
        return container;
    }

    private View iconButton(DeviceGlyph.Icon icon, String label, Runnable action) {
        android.widget.FrameLayout container = new android.widget.FrameLayout(this);
        container.setBackground(ripple(Color.TRANSPARENT, 24));
        container.addView(new DeviceGlyph(this, icon, foreground),
                new android.widget.FrameLayout.LayoutParams(dp(28), dp(28), Gravity.CENTER));
        container.setContentDescription(label);
        container.setOnClickListener(view -> action.run());
        return container;
    }

    private RippleDrawable ripple(int fill, int radius) {
        return new RippleDrawable(ColorStateList.valueOf(pressed),
                fill == Color.TRANSPARENT ? null : shape(fill, radius), shape(Color.WHITE, radius));
    }

    private void addEmptyState() {
        LinearLayout empty = card();
        boolean monitoring = EarbudsService.canMonitor(this);
        String title = monitoring ? "等待耳机连接" : "开启耳机联动";
        if (!quickPanel()) {
            ImageView icon = new ImageView(this);
            icon.setImageResource(R.drawable.ic_launcher_foreground);
            icon.setImageTintList(ColorStateList.valueOf(accent));
            icon.setBackground(shape(raisedSurface, 18));
            icon.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO);
            empty.addView(icon, new LinearLayout.LayoutParams(dp(56), dp(56)));
            gap(empty, 12);
        }
        addHeading(empty, title, 22);
        gap(empty, 6);
        String message = monitoring ? "在蓝牙设置中配对或连接耳机。"
                : "开启后可在耳机连上手机时读取电量和设置。";
        empty.addView(text(message, 14, muted, false));
        gap(empty, 16);
        if (quickPanel()) {
            empty.addView(primaryButton("打开耳机应用", this::openSettings));
        } else if (monitoring) {
            empty.addView(primaryButton("打开蓝牙设置", this::openBluetoothSettings));
        } else {
            empty.addView(primaryButton("开启自动检测", () -> changeMonitor(true)));
        }
        page.addView(empty, new LinearLayout.LayoutParams(-1, -2));
        if (!quickPanel()) {
            gap(page, 10);
            LinearLayout models = listCard();
            addListRow(models, "查看支持的型号", null, "›", false, true, this::showModels);
            appendCard(models);
        }
    }

    private void showModels() {
        String models = java.util.Arrays.stream(HuaweiProtocol.Model.values())
                .map(model -> model.label).collect(Collectors.joining("\n"));
        new AlertDialog.Builder(this).setTitle("支持的型号").setMessage(models)
                .setPositiveButton("完成", null).show();
    }

    private void addSettings() {
        LinearLayout settings = card();
        Switch monitor = addSwitch(settings, "连接时自动检测", "识别已配对的华为耳机并读取设置。",
                EarbudsService.canMonitor(this));
        monitor.setOnCheckedChangeListener((button, enabled) -> changeMonitor(enabled));
        divider(settings);
        Switch alerts = addSwitch(settings, "连接提醒", "耳机连接后显示电量通知。",
                preferences.getBoolean(EarbudsService.ALERTS, true)
                        && checkSelfPermission(NOTIFY) == PackageManager.PERMISSION_GRANTED);
        alerts.setOnCheckedChangeListener((button, enabled) -> {
            if (enabled && checkSelfPermission(NOTIFY) != PackageManager.PERMISSION_GRANTED) {
                requestPermissions(new String[]{NOTIFY}, NOTIFICATION_PERMISSION);
                render();
                return;
            }
            preferences.edit().putBoolean(EarbudsService.ALERTS, enabled).apply();
            if (!enabled && EarbudsService.current != null) EarbudsService.current.clearConnectionNotifications();
        });
        page.addView(settings);
        gap(page, 12);
        addHandoff();
        gap(page, 12);
        LinearLayout shortcuts = card();
        shortcuts.addView(settingsAction("打开蓝牙设置", this::openBluetoothSettings));
        divider(shortcuts);
        shortcuts.addView(settingsAction("添加备用快捷开关", this::requestTile));
        page.addView(shortcuts);
    }

    private void addHandoff() {
        LinearLayout handoff = card();
        boolean paused = EarbudsService.isHandoffActive(this);
        addHeading(handoff, "华为应用兼容", 17);
        gap(handoff, 4);
        handoff.addView(text(paused
                ? "耳机设置已让出。用完华为应用后，在这里恢复联动。"
                : "使用智慧生活或智慧音频前，可先让出耳机设置通道。蓝牙音频继续播放。",
                14, muted, false));
        handoff.addView(settingsAction(paused ? "恢复耳机联动" : "让出耳机连接",
                () -> {
                    EarbudsService.setHandoff(this, !paused);
                    if (paused && EarbudsService.canMonitor(this) && EarbudsService.current == null) startMonitor();
                    render();
                }));
        page.addView(handoff, new LinearLayout.LayoutParams(-1, -2));
    }

    private Button settingsAction(String label, Runnable action) {
        Button control = button(label, action);
        control.setGravity(Gravity.START | Gravity.CENTER_VERTICAL);
        control.setPaddingRelative(0, dp(8), 0, dp(8));
        return control;
    }

    private Switch addSwitch(LinearLayout card, String label, String explanation, boolean checked) {
        LinearLayout row = new LinearLayout(this);
        row.setGravity(Gravity.CENTER_VERTICAL);
        row.setPadding(0, dp(8), 0, dp(8));
        LinearLayout copy = column();
        copy.addView(text(label, 16, foreground, true));
        gap(copy, 3);
        copy.addView(text(explanation, 13, muted, false));
        row.addView(copy, new LinearLayout.LayoutParams(0, -2, 1));
        Switch toggle = new Switch(this);
        toggle.setMinHeight(dp(48));
        toggle.setContentDescription(label);
        toggle.setChecked(checked);
        LinearLayout.LayoutParams params = new LinearLayout.LayoutParams(-2, -2);
        params.setMarginStart(dp(16));
        row.addView(toggle, params);
        copy.setOnClickListener(view -> toggle.performClick());
        copy.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO);
        card.addView(row, new LinearLayout.LayoutParams(-1, -2));
        return toggle;
    }

    private void openBluetoothSettings() {
        startActivity(new Intent(Settings.ACTION_BLUETOOTH_SETTINGS));
    }

    private void openSettings() {
        startActivity(new Intent(this, MainActivity.class).addFlags(Intent.FLAG_ACTIVITY_CLEAR_TOP));
        finish();
    }

    private void requestTile() {
        StatusBarManager statusBar = getSystemService(StatusBarManager.class);
        statusBar.requestAddTileService(new ComponentName(this, EarbudsTile.class), getString(R.string.app_name),
                Icon.createWithResource(this, R.drawable.ic_earbuds), getMainExecutor(), result -> {
                    if (result == StatusBarManager.TILE_ADD_REQUEST_RESULT_TILE_ADDED
                            || result == StatusBarManager.TILE_ADD_REQUEST_RESULT_TILE_ALREADY_ADDED) return;
                    if (result != StatusBarManager.TILE_ADD_REQUEST_RESULT_TILE_NOT_ADDED) {
                        new AlertDialog.Builder(this).setMessage("在控制中心的编辑页添加「华为耳机联动」。")
                                .setPositiveButton("知道了", null).show();
                    }
                });
    }

    private void addDevice(EarbudsService.Session session) {
        LinearLayout device = card();
        addHeading(device, session.model.label, 25);
        gap(device, 6);
        String status = session.ready && "控制通道已连接".equals(session.status)
                ? "已连接" : session.status;
        boolean connected = "已连接".equals(status);
        TextView connection = text(status, 13, connected ? connectedColor : muted, true);
        connection.setPaddingRelative(dp(10), dp(4), dp(10), dp(4));
        connection.setBackground(shape(raisedSurface, 14));
        device.addView(connection, new LinearLayout.LayoutParams(-2, -2));
        addBatteries(device, session);
        if (session.model.rfcommBattery()) {
            gap(device, 8);
            Button refresh = settingsAction("刷新状态", session::refresh);
            refresh.setEnabled(!session.busy() && !EarbudsService.isHandoffActive(this));
            device.addView(refresh);
        }
        page.addView(device, new LinearLayout.LayoutParams(-1, -2));
        gap(page, 12);
        LinearLayout audio = card();
        addVolume(audio);
        if (session.ready && (session.anc != null || session.spatialMode >= 0)) {
            gap(audio, 8);
            divider(audio);
            gap(audio, 12);
            if (session.anc != null) {
                addAnc(audio, session);
                if (session.spatialMode >= 0) {
                    gap(audio, 12);
                    divider(audio);
                    gap(audio, 12);
                }
            }
            if (session.spatialMode >= 0) addSpatial(audio, session);
        }
        appendCard(audio);
    }

    private void addBatteries(LinearLayout card, EarbudsService.Session session) {
        HuaweiProtocol.Battery battery = session.battery;
        LinearLayout row = new LinearLayout(this);
        row.setBaselineAligned(false);
        Artwork art = artwork(session.model);
        if (battery == null && (session.systemBattery >= 0 || !session.model.rfcommBattery())) {
            addBattery(row, "设备电量", systemPod(session), 0);
        } else {
            addBattery(row, "左耳", battery == null ? null : battery.left(), art.left());
            addBattery(row, "右耳", battery == null ? null : battery.right(), art.right());
            addBattery(row, "充电盒", battery == null ? null : battery.chargingCase(), art.box());
        }
        gap(card, 14);
        card.addView(row, new LinearLayout.LayoutParams(-1, -2));
    }

    private static HuaweiProtocol.Pod systemPod(EarbudsService.Session session) {
        return session == null || session.systemBattery < 0 ? null : new HuaweiProtocol.Pod(session.systemBattery, false);
    }

    private void addBattery(LinearLayout row, String label, HuaweiProtocol.Pod pod, int artwork) {
        LinearLayout item = column();
        item.setGravity(Gravity.CENTER_HORIZONTAL);
        item.setPadding(dp(5), dp(8), dp(5), dp(10));
        item.setBackground(shape(raisedSurface, 17));
        if (artwork != 0) {
            item.addView(productPhoto(artwork), new LinearLayout.LayoutParams(-1, dp(68)));
            gap(item, 4);
        }
        TextView caption = text(label, 13, muted, false);
        caption.setGravity(Gravity.CENTER);
        item.addView(caption);
        TextView level = text(pod == null ? "—" : pod.level() + "%", 20, foreground, true);
        level.setGravity(Gravity.CENTER);
        item.addView(level, new LinearLayout.LayoutParams(-1, -2));
        if (pod != null && pod.charging()) {
            TextView charging = text("充电中", 12, connectedColor, false);
            charging.setGravity(Gravity.CENTER);
            item.addView(charging);
        }
        LinearLayout.LayoutParams params = new LinearLayout.LayoutParams(0, -1, 1);
        if (row.getChildCount() > 0) params.setMarginStart(dp(6));
        row.addView(item, params);
    }

    private ImageView productPhoto(int artwork) {
        ImageView image = new ImageView(this);
        image.setScaleType(artwork == 0 ? ImageView.ScaleType.CENTER_INSIDE : ImageView.ScaleType.FIT_CENTER);
        image.setImageResource(artwork == 0 ? R.drawable.ic_earbuds : artwork);
        if (artwork == 0) image.setImageTintList(ColorStateList.valueOf(muted));
        image.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO);
        return image;
    }

    private Artwork artwork(HuaweiProtocol.Model model) {
        return artworkByModel.computeIfAbsent(model, item -> {
            if (item == HuaweiProtocol.Model.BUDS_7I) {
                int chargingCase = drawableId("buds7i_case");
                return new Artwork(chargingCase, drawableId("buds7i_left"),
                        drawableId("buds7i_right"), chargingCase);
            }
            if (item.artwork.isEmpty()) return new Artwork(0, 0, 0, 0);
            return new Artwork(drawableId(item.artwork + "_hero"), drawableId(item.artwork + "_left"),
                    drawableId(item.artwork + "_right"), drawableId(item.artwork + "_case"));
        });
    }

    private int drawableId(String name) {
        return getResources().getIdentifier(name, "drawable", getPackageName());
    }

    private void addAnc(LinearLayout card, EarbudsService.Session session) {
        addHeading(card, "噪声控制", 17);
        gap(card, 8);
        String[] modes = session.model.noise.supportsMode(2)
                ? new String[]{"普通", "降噪", "通透"} : new String[]{"普通", "降噪"};
        addModeRow(card, modes, session.anc.mode(), session.busy(),
                mode -> session.setAnc(mode, HuaweiProtocol.UNKNOWN));
    }

    private void addSpatial(LinearLayout card, EarbudsService.Session session) {
        addHeading(card, "空间音频", 17);
        gap(card, 8);
        addModeRow(card, SPATIAL_MODES, session.spatialMode, session.busy(), session::setSpatialMode);
    }

    private void addModeRow(LinearLayout card, String[] labels, int selected, boolean busy,
                            java.util.function.IntConsumer change) {
        LinearLayout row = new LinearLayout(this);
        row.setBaselineAligned(false);
        row.setPadding(dp(4), dp(4), dp(4), dp(4));
        row.setBackground(shape(insetSurface, 16));
        for (int i = 0; i < labels.length; i++) {
            int mode = i;
            Button control = button(labels[i], () -> change.accept(mode));
            control.setSelected(i == selected);
            control.setTextSize(14);
            control.setPaddingRelative(dp(3), dp(6), dp(3), dp(6));
            if (i == selected) {
                control.setTypeface(Typeface.DEFAULT, Typeface.BOLD);
                control.setTextColor(onAccentFill);
                control.setBackground(new RippleDrawable(ColorStateList.valueOf(pressed),
                        shape(accentFill, 12), null));
            } else {
                control.setTextColor(foreground);
            }
            control.setEnabled(!busy);
            LinearLayout.LayoutParams params = new LinearLayout.LayoutParams(0, -1, 1);
            if (i > 0) params.setMarginStart(dp(4));
            row.addView(control, params);
        }
        card.addView(row, new LinearLayout.LayoutParams(-1, -2));
    }

    private void addVolume(LinearLayout card) {
        AudioManager audio = getSystemService(AudioManager.class);
        TextView label = text("媒体音量", 16, foreground, true);
        card.addView(label);
        SeekBar slider = new SeekBar(this);
        slider.setContentDescription("媒体音量");
        slider.setMax(audio.getStreamMaxVolume(AudioManager.STREAM_MUSIC));
        slider.setProgress(audio.getStreamVolume(AudioManager.STREAM_MUSIC));
        slider.setEnabled(!audio.isVolumeFixed());
        slider.setOnSeekBarChangeListener(new SeekBar.OnSeekBarChangeListener() {
            @Override public void onProgressChanged(SeekBar bar, int value, boolean user) {
                if (user) audio.setStreamVolume(AudioManager.STREAM_MUSIC, value, 0);
            }
            @Override public void onStartTrackingTouch(SeekBar bar) { adjustingVolume = true; }
            @Override public void onStopTrackingTouch(SeekBar bar) {
                adjustingVolume = false;
                render();
            }
        });
        card.addView(slider);
    }

    private void addGestures(LinearLayout card, EarbudsService.Session session) {
        addHeading(card, "耳机手势", 17);
        for (HuaweiProtocol.Gesture gesture : HuaweiProtocol.Gesture.values()) {
            if (!gesture.supports(session.model)) continue;
            HuaweiProtocol.Tick value = session.gestures.get(gesture);
            if (gesture.shared(session.model)) {
                String[] actions = {"调节音量", "无动作"};
                int selected = value == null || value.left() != value.right() ? -1
                        : value.left() == 0 ? 0 : 1;
                addChoice(card, "双耳滑动", actions, selected, !session.busy() && value != null,
                        index -> session.setGesture(gesture, 0, index == 0 ? 0 : 255));
                continue;
            }
            gap(card, 12);
            card.addView(text(gesture.label, 14, muted, true));
            gap(card, 6);
            LinearLayout row = new LinearLayout(this);
            row.setBaselineAligned(false);
            for (int i = 0; i < 2; i++) {
                final int side = i;
                String ear = i == 0 ? "左耳" : "右耳";
                int action = value == null ? HuaweiProtocol.UNKNOWN : value.action(side);
                Button control = button(ear + " · " + gesture.actionLabel(session.model, action), () ->
                        chooseGesture(session, gesture, side, ear));
                control.setBackground(new RippleDrawable(ColorStateList.valueOf(pressed),
                        shape(raisedSurface, 12), null));
                control.setEnabled(!session.busy() && value != null);
                LinearLayout.LayoutParams params = new LinearLayout.LayoutParams(0, -1, 1);
                if (i > 0) params.setMarginStart(dp(8));
                row.addView(control, params);
            }
            card.addView(row);
        }
    }

    private void chooseGesture(EarbudsService.Session session, HuaweiProtocol.Gesture gesture, int side, String ear) {
        int[] codes = gesture.codes(session.model);
        String[] labels = new String[codes.length];
        for (int i = 0; i < codes.length; i++) labels[i] = gesture.actionLabel(session.model, codes[i]);
        new AlertDialog.Builder(this).setTitle(ear + gesture.label)
                .setItems(labels, (dialog, choice) -> session.setGesture(gesture, side, codes[choice]))
                .setNegativeButton("取消", null).show();
    }

    private void editEqualizer(EarbudsService.Session session, HuaweiEqualizer.State state, int id) {
        HuaweiEqualizer.Preset preset = state.savedPresets().stream()
                .filter(item -> item.id() == id).findFirst().orElse(null);
        String name = preset == null ? "" : preset.name();
        List<Integer> gains = preset == null ? (id == state.selected() ? state.gains() : List.of()) : preset.gains();
        LinearLayout form = column();
        form.setPadding(dp(24), 0, dp(24), dp(8));
        EditText title = new EditText(this);
        title.setInputType(InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_FLAG_CAP_SENTENCES);
        title.setSingleLine(true);
        title.setHint("音效名称");
        title.setText(presetLabel(id, name));
        form.addView(title);
        gap(form, 12);
        List<SeekBar> bands = new ArrayList<>();
        int maximumGain = HuaweiEqualizer.maximumGain(session.model);
        for (int index = 0; index < HuaweiEqualizer.BANDS; index++) {
            String band = "频段 " + (index + 1);
            TextView caption = text(band, 14, foreground, false);
            form.addView(caption);
            SeekBar slider = new SeekBar(this);
            slider.setContentDescription(band);
            slider.setMax(2 * maximumGain);
            slider.setProgress(maximumGain + (gains.size() == HuaweiEqualizer.BANDS ? gains.get(index) : 0));
            caption.setText(gainLabel(band, slider.getProgress(), maximumGain));
            slider.setOnSeekBarChangeListener(new SeekBar.OnSeekBarChangeListener() {
                @Override public void onProgressChanged(SeekBar bar, int value, boolean fromUser) {
                    caption.setText(gainLabel(band, value, maximumGain));
                }
                @Override public void onStartTrackingTouch(SeekBar bar) {}
                @Override public void onStopTrackingTouch(SeekBar bar) {}
            });
            bands.add(slider);
            form.addView(slider);
        }
        ScrollView editor = new ScrollView(this);
        editor.addView(form);
        AlertDialog dialog = new AlertDialog.Builder(this).setTitle(preset == null ? "添加自定义音效" : "编辑音效")
                .setView(editor).setPositiveButton("保存并应用", null).setNegativeButton("取消", null).create();
        dialog.show();
        dialog.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener(view -> {
            String label = title.getText().toString().strip();
            if (label.isEmpty() || label.indexOf(0) >= 0 || label.getBytes(StandardCharsets.UTF_8).length > 24) {
                title.setError("请输入 1 至 24 字节的名称");
                return;
            }
            if (!canControl(session) || session.equalizer == null || !session.equalizer.editable()) {
                title.setError("耳机暂不可用，请刷新后重试");
                return;
            }
            boolean slotChanged = preset == null ? session.equalizer.freeSlot() != id
                    : !session.equalizer.savedPresets().contains(preset);
            if (slotChanged) {
                title.setError("耳机中的音效已变化，请重新打开编辑器");
                return;
            }
            List<Integer> values = bands.stream().map(band -> band.getProgress() - maximumGain)
                    .collect(Collectors.toList());
            session.setEqualizer(new HuaweiEqualizer.Preset(id, label, values));
            dialog.dismiss();
        });
    }

    private String gainLabel(String band, int progress, int maximumGain) {
        return String.format(Locale.ROOT, "%s  ·  %+.1f dB", band,
                (progress - maximumGain) * 6.0 / maximumGain);
    }

    private String presetLabel(int id, String name) {
        return name.isEmpty() ? "我的音效 " + (id - HuaweiEqualizer.FIRST_SLOT + 1) : name;
    }

    private void addFeature(LinearLayout card, EarbudsService.Session session, HuaweiProtocol.Feature feature) {
        Boolean value = session.features.get(feature);
        if (value == null) {
            Button unknown = settingsAction(feature.label + "  ·  未读取", () -> {});
            unknown.setEnabled(false);
            card.addView(unknown);
            return;
        }
        Switch toggle = addSwitch(card, feature.label, value ? "已开启" : "已关闭", value);
        toggle.setEnabled(!session.busy());
        toggle.setOnCheckedChangeListener((button, checked) -> session.setFeature(feature, checked));
    }

    private void addChoice(LinearLayout card, String title, String[] labels, int selected, boolean enabled,
                           IntConsumer write) {
        String caption = selected >= 0 && selected < labels.length ? title + "  ·  " + labels[selected] : title;
        Button choice = settingsAction(caption, () -> {
            AlertDialog dialog = new AlertDialog.Builder(this).setTitle(title)
                    .setSingleChoiceItems(labels, selected, (source, index) -> {
                        source.dismiss();
                        if (index != selected) write.accept(index);
                    })
                    .setNegativeButton("取消", null).create();
            dialog.show();
        });
        choice.setEnabled(enabled);
        card.addView(choice);
    }

    private void appendCard(LinearLayout card) {
        page.addView(card, new LinearLayout.LayoutParams(-1, -2));
        gap(page, 12);
    }

    private void setMonitor(boolean enabled) {
        preferences.edit().putBoolean(EarbudsService.ENABLED, enabled).apply();
        if (enabled) {
            startMonitor();
        } else {
            stopService(new Intent(this, EarbudsService.class));
        }
        render();
    }

    private void changeMonitor(boolean enabled) {
        if (enabled && !EarbudsService.hasBluetoothPermission(this)) {
            requestPermissions(new String[]{CONNECT}, BLUETOOTH_PERMISSION);
            render();
            return;
        }
        setMonitor(enabled);
    }

    private void startMonitor() {
        startForegroundService(new Intent(this, EarbudsService.class));
    }

    @Override public void onRequestPermissionsResult(int request, String[] permissions, int[] results) {
        super.onRequestPermissionsResult(request, permissions, results);
        boolean granted = results.length > 0 && results[0] == PackageManager.PERMISSION_GRANTED;
        if (request == BLUETOOTH_PERMISSION && granted) {
            setMonitor(true);
            return;
        }
        if (request == NOTIFICATION_PERMISSION && granted) {
            preferences.edit().putBoolean(EarbudsService.ALERTS, true).apply();
        }
        render();
    }

    private LinearLayout card() {
        LinearLayout layout = column();
        layout.setPadding(dp(16), dp(16), dp(16), dp(16));
        layout.setBackground(shape(surface, 24));
        return layout;
    }

    private LinearLayout column() {
        LinearLayout layout = new LinearLayout(this);
        layout.setOrientation(LinearLayout.VERTICAL);
        return layout;
    }

    private TextView text(String value, int size, int color, boolean bold) {
        TextView label = new TextView(this);
        label.setText(value);
        label.setTextSize(TypedValue.COMPLEX_UNIT_SP, size);
        label.setTextColor(color);
        label.setTypeface(Typeface.DEFAULT, bold ? Typeface.BOLD : Typeface.NORMAL);
        return label;
    }

    private void addHeading(LinearLayout parent, String value, int size) {
        TextView heading = text(value, size, foreground, true);
        heading.setAccessibilityHeading(true);
        parent.addView(heading);
    }

    private Button button(String label, Runnable action) {
        Button button = new Button(this, null, android.R.attr.borderlessButtonStyle);
        button.setText(label);
        button.setTextColor(new ColorStateList(new int[][]{{-android.R.attr.state_enabled}, {}},
                new int[]{muted, accent}));
        button.setAllCaps(false);
        button.setTextSize(15);
        button.setLetterSpacing(0);
        button.setMinWidth(0);
        button.setMinimumWidth(0);
        button.setMinimumHeight(dp(48));
        button.setMinHeight(dp(48));
        button.setPaddingRelative(dp(12), dp(6), dp(12), dp(6));
        button.setBackground(new RippleDrawable(ColorStateList.valueOf(pressed), null, shape(Color.WHITE, 12)));
        button.setOnClickListener(view -> action.run());
        return button;
    }

    private Button primaryButton(String label, Runnable action) {
        Button button = button(label, action);
        button.setTextColor(onAccentFill);
        button.setBackground(new RippleDrawable(ColorStateList.valueOf(pressed), shape(accentFill, 16), null));
        button.setLayoutParams(new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT));
        return button;
    }

    private GradientDrawable shape(int color, int radius) {
        GradientDrawable shape = new GradientDrawable();
        shape.setColor(color);
        shape.setCornerRadius(dp(radius));
        return shape;
    }

    private void divider(LinearLayout parent) {
        View line = new View(this);
        line.setBackgroundColor(outline);
        parent.addView(line, new LinearLayout.LayoutParams(-1, dp(1)));
    }

    private void gap(LinearLayout parent, int height) {
        parent.addView(new View(this), new LinearLayout.LayoutParams(1, dp(height)));
    }

    private int dp(int value) {
        return Math.round(value * getResources().getDisplayMetrics().density);
    }
}
