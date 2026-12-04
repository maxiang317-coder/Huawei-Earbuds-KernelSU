package local.earbuds.ksu;

import java.util.Arrays;
import java.util.HexFormat;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.function.Consumer;

// GPL-3.0. Device commands and example frames are based on HuaweiPods 26-1.9.4.
final class HuaweiProtocol {
    static final int UNKNOWN = -1;
    static final String[] ANC_LEVELS = {"轻度", "智慧动态", "均衡", "深度"};
    static final byte[] BATTERY_QUERY = frame(0x01, 0x08, 1, 0, 2, 0, 3, 0);
    static final byte[] ANC_QUERY = frame(0x2b, 0x2a, 1, 0);
    static final byte[] SPATIAL_QUERY = frame(0x2b, 0xb4, 1, 1, 0x18, 2, 0, 3, 0);
    static final byte[] DUAL_DEVICE_QUERY = frame(0x2b, 0x31, 1, 0, 0x0d, 1, 0);
    static final String[] SPATIAL_SCENES = {"默认空间", "有声剧场", "电影院", "音乐厅"};
    static final String[] HEAD_ACTIONS = {"无动作", "接听来电", "拒接来电"};

    record NoiseOption(String label, int code) {}

    enum Noise {
        NONE(UNKNOWN, UNKNOWN),
        TWO_LEVELS(UNKNOWN, 1, light(1), balanced(0)),
        THREE_LEVELS(UNKNOWN, 3, adaptive(3), light(1), balanced(0)),
        STANDARD(255, 3, adaptive(3), light(1), balanced(0), deep(2)),
        PRO_3(255, 1, adaptive(1), light(0), balanced(2), deep(3)),
        BUDS_7(2, 3, adaptive(3), light(1), balanced(0)),
        BUDS_7I(255, 255, light(0), adaptive(1), balanced(2), deep(3)),
        VOICE(2, 3, adaptive(3), light(1), balanced(0), deep(2)),
        SE_4(255, 1, adaptive(3), light(1), balanced(0), deep(2));

        final int transparency;
        final int defaultLevel;
        final List<NoiseOption> levels;

        Noise(int transparency, int defaultLevel, NoiseOption... levels) {
            this.transparency = transparency;
            this.defaultLevel = defaultLevel;
            this.levels = List.of(levels);
        }

        private static NoiseOption light(int code) { return new NoiseOption("轻度", code); }
        private static NoiseOption balanced(int code) { return new NoiseOption("均衡", code); }
        private static NoiseOption adaptive(int code) { return new NoiseOption("智慧动态", code); }
        private static NoiseOption deep(int code) { return new NoiseOption("深度", code); }

        boolean supportsMode(int mode) {
            return this != NONE && (mode == 0 || mode == 1 || (mode == 2 && transparency >= 0));
        }
    }

    enum Model {
        BUDS_7I("FreeBuds 7i", "buds7i", Noise.BUDS_7I),
        CLIP_2("FreeClip 2", "clip2", Noise.NONE),
        CLIP_2_COLLECTOR("FreeClip 2 典藏版", "clip2collector", Noise.NONE),
        BUDS_3("FreeBuds 3", "buds3", Noise.NONE),
        BUDS_4("FreeBuds 4", "buds4", Noise.TWO_LEVELS),
        BUDS_4E("FreeBuds 4E", "buds4e", Noise.TWO_LEVELS),
        BUDS_5("FreeBuds 5", "buds5", Noise.THREE_LEVELS),
        BUDS_5I("FreeBuds 5i", "buds5i", Noise.STANDARD),
        BUDS_6("FreeBuds 6", "buds6", Noise.THREE_LEVELS),
        BUDS_6I("FreeBuds 6i", "buds6i", Noise.VOICE),
        BUDS_7("FreeBuds 7", "buds7", Noise.BUDS_7),
        BUDS_SE_4_ANC("FreeBuds SE 4 ANC", "budsse4anc", Noise.SE_4),
        PRO_2("FreeBuds Pro 2", "budspro2", Noise.VOICE),
        PRO_3("FreeBuds Pro 3", "budspro3", Noise.PRO_3),
        PRO_4("FreeBuds Pro 4", "budspro4", Noise.NONE),
        PRO_5("FreeBuds Pro 5", "budspro5", Noise.VOICE),
        CLIP("FreeClip", "clip", Noise.NONE),
        ARC("FreeArc", "freearc", Noise.NONE);

        final String label;
        final String artwork;
        final Noise noise;
        private static final Map<String, Model> NAMES = names();

        Model(String label, String artwork, Noise noise) {
            this.label = label;
            this.artwork = artwork;
            this.noise = noise;
        }

        boolean clip2() {
            return this == CLIP_2 || this == CLIP_2_COLLECTOR;
        }

        boolean spatial() {
            return clip2() || this == BUDS_7I || this == BUDS_7 || this == PRO_5;
        }

        boolean nativeDetail() {
            return this == BUDS_7I || clip2();
        }

        boolean rfcommBattery() {
            return this != BUDS_3;
        }

        List<NoiseOption> transparencyOptions() {
            return switch (this) {
                case BUDS_6I, PRO_2 -> List.of(new NoiseOption("通透", 2), new NoiseOption("透传人声", 1));
                case PRO_3 -> List.of(new NoiseOption("通透", 255), new NoiseOption("透传人声", 1));
                case PRO_5 -> List.of(new NoiseOption("通透", 2), new NoiseOption("透传人声", 1),
                        new NoiseOption("智慧动态透传", 4));
                default -> List.of();
            };
        }

        byte[] ancPacket(int mode, int option) {
            if (!noise.supportsMode(mode)) return null;
            if (mode == 0) return setAnc(0, 0);
            if (option == UNKNOWN) return setAnc(mode, mode == 1 ? noise.defaultLevel : noise.transparency);
            List<NoiseOption> options = mode == 1 ? noise.levels : transparencyOptions();
            return options.stream().anyMatch(item -> item.code() == option) ? setAnc(mode, option) : null;
        }

        private static Map<String, Model> names() {
            Map<String, Model> names = new HashMap<>();
            for (Model model : values()) names.put(key(model.label), model);
            names.put("freeclip2collectorsedition", CLIP_2_COLLECTOR);
            names.put("freeclip2collectoredition", CLIP_2_COLLECTOR);
            return Map.copyOf(names);
        }

        static Model match(String name) {
            return name == null ? null : NAMES.get(key(name));
        }

        private static String key(String name) {
            String value = name.toLowerCase(Locale.ROOT).replaceAll("[\\s_\\-‐‑–’']", "");
            if (value.startsWith("huawei")) return value.substring(6);
            if (value.startsWith("华为")) return value.substring(2);
            return value;
        }
    }

    enum Gesture {
        DOUBLE_TAP("双击", 0x01, 0x1f, 0x20),
        TRIPLE_TAP("三击", 0x01, 0x25, 0x26),
        SWIPE("滑动", 0x2b, 0x1e, 0x1f),
        LONG_PRESS("长按", 0x2b, 0x16, 0x17);

        final String label;
        final int service;
        final int write;
        final int read;

        Gesture(String label, int service, int write, int read) {
            this.label = label;
            this.service = service;
            this.write = write;
            this.read = read;
        }

        byte[] query() {
            return frame(service, read, 1, 0, 2, 0);
        }

        boolean supports(Model model) {
            return codes(model).length > 0;
        }

        boolean shared(Model model) {
            return this == SWIPE && (model == Model.BUDS_7I || model == Model.BUDS_7
                    || model == Model.PRO_2 || model == Model.PRO_3);
        }

        byte[] set(Model model, int side, int action) {
            if (side < 0 || side > 1 || Arrays.stream(codes(model)).noneMatch(code -> code == action)) {
                throw new IllegalArgumentException("Invalid gesture setting");
            }
            if (shared(model)) return frame(service, write, 1, 1, action, 2, 2, action);
            return frame(service, write, side + 1, 1, action);
        }

        int[] codes(Model model) {
            return switch (this) {
                case DOUBLE_TAP -> switch (model) {
                    case BUDS_4, BUDS_4E, BUDS_5I, BUDS_7I, CLIP_2, CLIP_2_COLLECTOR, ARC
                            -> new int[]{1, 2, 7, 0, 255};
                    case BUDS_6I -> new int[]{1, 2};
                    default -> new int[0];
                };
                case TRIPLE_TAP -> switch (model) {
                    case BUDS_6I, BUDS_7, BUDS_7I, PRO_5, CLIP_2, CLIP_2_COLLECTOR, ARC -> new int[]{2, 7, 255};
                    default -> new int[0];
                };
                case SWIPE -> switch (model) {
                    case BUDS_7, BUDS_7I, PRO_2, PRO_3, CLIP_2, CLIP_2_COLLECTOR -> new int[]{0, 255};
                    case BUDS_6I -> new int[]{0, 1, 255};
                    case ARC -> new int[]{0, 1};
                    default -> new int[0];
                };
                case LONG_PRESS -> switch (model) {
                    case BUDS_4, BUDS_4E -> new int[]{3, 255};
                    case BUDS_6I, BUDS_7I, PRO_2, PRO_3 -> new int[]{0, 10, 255};
                    case ARC -> new int[]{0, 255};
                    default -> new int[0];
                };
            };
        }

        String actionLabel(Model model, int action) {
            if (action == UNKNOWN) return "未读取";
            if (action == 255) return "无动作";
            if (this == SWIPE) {
                return switch (action) {
                    case 0 -> "调节音量";
                    case 1 -> "切换歌曲";
                    default -> "未知动作";
                };
            }
            return switch (action) {
                case 0 -> "语音助手";
                case 1 -> "播放 / 暂停";
                case 2 -> "下一曲";
                case 7 -> this == DOUBLE_TAP && model.clip2() ? "空间音频" : "上一曲";
                case 3, 10 -> this == LONG_PRESS ? "噪声控制" : "未知动作";
                case 14 -> this == LONG_PRESS ? "听歌识曲" : "未知动作";
                default -> "未知动作";
            };
        }
    }

    enum Feature {
        WEAR("佩戴检测", 0x10, 0x11, 1, -1, 1, 0),
        HEAD_MOTION("头动控制", 0xb4, 0xb4, 2, 0x0b, 1, -1),
        HIGH_QUALITY("高清音质", 0xa2, 0xa3, 2, -1, 1, 1),
        DROP_REMINDER("掉落提醒", 0xb4, 0xb4, 2, 0x07, 2, 0),
        ADAPTIVE_VOLUME("智感音量自适应", 0xb4, 0xb4, 2, 0x02, 2, 0),
        NOISY_VOLUME("嘈杂环境增大媒体音量", 0x87, 0x88, 1, -1, 1, 0),
        DUAL_DEVICE("双设备连接", 0x2e, 0x2f, 1, -1, 1, 0),
        AUTO_SWITCH("音频连接自动切换", 0x2e, 0x2f, 1, -1, 1, 0),
        CASE_SOUND("充电盒提示音", 0xb1, 0xb1, 2, -1, 2, 0),
        SINGLE_EAR_ANC("单耳降噪", 0xb4, 0xb4, 2, 0x05, 2, 0),
        WIND_NOISE("防风噪", 0xb4, 0xb4, 2, 0x1d, 2, 0),
        LOW_LATENCY("低时延模式", 0x6c, 0x6c, 2, -1, 2, 0);

        final String label;
        private final int write;
        private final int read;
        private final int stateField;
        private final int featureId;
        private final int queryField;
        private final int queryValue;

        Feature(String label, int write, int read, int stateField,
                int featureId, int queryField, int queryValue) {
            this.label = label;
            this.write = write;
            this.read = read;
            this.stateField = stateField;
            this.featureId = featureId;
            this.queryField = queryField;
            this.queryValue = queryValue;
        }

        boolean supports(Model model) {
            return switch (this) {
                case WEAR -> switch (model) {
                    case BUDS_4, BUDS_4E, BUDS_5, BUDS_5I, BUDS_6, BUDS_6I, BUDS_7,
                            BUDS_7I, PRO_2, PRO_5, CLIP_2, CLIP_2_COLLECTOR -> true;
                    default -> false;
                };
                case HEAD_MOTION -> model.clip2() || model == Model.BUDS_7I || model == Model.BUDS_7
                        || model == Model.PRO_5;
                case HIGH_QUALITY -> switch (model) {
                    case BUDS_5, BUDS_5I, BUDS_7, BUDS_7I, PRO_2, PRO_5 -> true;
                    default -> false;
                };
                case DROP_REMINDER -> model.clip2() || model == Model.BUDS_6 || model == Model.BUDS_7;
                case ADAPTIVE_VOLUME -> model.clip2() || model == Model.BUDS_6 || model == Model.BUDS_7
                        || model == Model.PRO_5;
                case NOISY_VOLUME -> model.clip2();
                case DUAL_DEVICE -> model.clip2() || model == Model.PRO_2 || model == Model.PRO_5;
                case AUTO_SWITCH, SINGLE_EAR_ANC -> model == Model.BUDS_7;
                case CASE_SOUND -> model.clip2() || model == Model.BUDS_6 || model == Model.BUDS_7;
                case WIND_NOISE -> model == Model.BUDS_SE_4_ANC;
                case LOW_LATENCY -> switch (model) {
                    case BUDS_5, BUDS_5I, BUDS_6, BUDS_6I, BUDS_7, BUDS_7I, BUDS_SE_4_ANC,
                            PRO_2, PRO_3, PRO_5, CLIP_2, CLIP_2_COLLECTOR -> true;
                    default -> false;
                };
            };
        }

        byte[] query() {
            if (featureId >= 0) {
                return queryValue == -1 ? frame(0x2b, read, 1, 1, featureId)
                        : frame(0x2b, read, 1, 1, featureId, queryField, 0);
            }
            if (this == CASE_SOUND) return frame(0x2b, read, 2, 0, 3, 0);
            return queryValue == 0 ? frame(0x2b, read, queryField, 0)
                    : frame(0x2b, read, queryField, queryValue);
        }

        byte[] set(boolean enabled) {
            int value = enabled ? 1 : 0;
            return featureId >= 0 ? frame(0x2b, write, 1, 1, featureId, 2, 1, value)
                    : frame(0x2b, write, 1, 1, value);
        }

        Boolean read(Report report) {
            if (report.service != 0x2b || report.command != read
                    || (featureId >= 0 && report.value(1) != featureId)) return null;
            return switch (report.value(stateField)) {
                case 0 -> false;
                case 1 -> true;
                default -> null;
            };
        }
    }

    record Pod(int level, boolean charging) {
        String label() {
            return level + "%" + (charging ? " · 充电中" : "");
        }
    }

    record Battery(Pod left, Pod right, Pod chargingCase) {
        String label() {
            return "左 " + level(left) + "   右 " + level(right) + "   盒 " + level(chargingCase);
        }

        private static String level(Pod pod) {
            return pod == null ? "—" : pod.label();
        }
    }

    record Anc(int mode, int level) {}
    record DualDevice(String address, String name, boolean connected) {}

    record Tick(int left, int right) {
        int action(int side) {
            return side == 0 ? left : right;
        }
    }

    record Report(int service, int command, byte[][] fields) {
        int value(int type) {
            return oneByte(fields[type]);
        }
        Battery battery() {
            if (service != 1 || (command != 0x08 && command != 0x27)) return null;
            byte[] levels = fields[2];
            if (levels == null || levels.length < 2) return null;
            Battery battery = new Battery(pod(levels, fields[3], 0), pod(levels, fields[3], 1),
                    pod(levels, fields[3], 2));
            return battery.left() == null && battery.right() == null && battery.chargingCase() == null
                    ? null : battery;
        }

        Anc anc() {
            byte[] value = fields[1];
            if (service != 0x2b || command != 0x2a || value == null || value.length != 2) return null;
            int mode = unsigned(value[1]);
            return mode <= 2 ? new Anc(mode, unsigned(value[0])) : null;
        }

        int spatialMode() {
            if (service != 0x2b || command != 0xb4 || oneByte(fields[1]) != 0x18
                    || oneByte(fields[3]) == UNKNOWN) return UNKNOWN;
            int mode = oneByte(fields[2]);
            return mode >= 0 && mode <= 2 ? mode : UNKNOWN;
        }

        int spatialScene() {
            int scene = value(3);
            return spatialMode() != UNKNOWN && scene >= 0 && scene < SPATIAL_SCENES.length ? scene : UNKNOWN;
        }

        int headAction(int field) {
            if (Feature.HEAD_MOTION.read(this) == null) return UNKNOWN;
            int action = value(field);
            return action >= 0 && action < HEAD_ACTIONS.length ? action : UNKNOWN;
        }

        DualDevice dualDevice() {
            if (service != 0x2b || command != 0x31 || fields[4] == null || fields[4].length != 6) return null;
            String address = HexFormat.ofDelimiter(":").withUpperCase().formatHex(fields[4]);
            String name = decodeName(fields[9]);
            return new DualDevice(address, name.isEmpty() ? address : name, value(5) == 1);
        }

        Tick gesture(Gesture gesture) {
            if (service != gesture.service || command != gesture.read) return null;
            int left = oneByte(fields[1]);
            int right = oneByte(fields[2]);
            return left == UNKNOWN || right == UNKNOWN ? null : new Tick(left, right);
        }
    }

    static byte[] setAnc(int mode, int level) {
        return frame(0x2b, 0x04, 1, 2, mode, mode == 0 ? 0 : level);
    }

    static byte[] setSpatialMode(int mode) {
        if (mode < 0 || mode > 2) throw new IllegalArgumentException("Unknown spatial audio mode");
        return frame(0x2b, 0xb4, 1, 1, 0x18, 2, 1, mode);
    }

    static byte[] setSpatialScene(int scene) {
        return frame(0x2b, 0xb4, 1, 1, 0x18, 3, 1, scene);
    }

    static byte[] setHeadAction(int field, int action) {
        return frame(0x2b, 0xb4, 1, 1, 0x0b, field, 1, action);
    }

    static String decodeName(byte[] value) {
        if (value == null) return "";
        int length = 0;
        while (length < value.length && value[length] != 0) length++;
        return new String(value, 0, length, java.nio.charset.StandardCharsets.UTF_8).strip();
    }

    static byte[] frame(int service, int command, int... fields) {
        int length = 3 + fields.length;
        byte[] bytes = new byte[length + 5];
        bytes[0] = 0x5a;
        bytes[2] = (byte) length;
        bytes[3] = (byte) (length >> 8);
        bytes[4] = (byte) service;
        bytes[5] = (byte) command;
        for (int i = 0; i < fields.length; i++) bytes[i + 6] = (byte) fields[i];
        int checksum = crc(bytes, 0, bytes.length - 2);
        bytes[bytes.length - 2] = (byte) (checksum >> 8);
        bytes[bytes.length - 1] = (byte) checksum;
        return bytes;
    }

    private static Pod pod(byte[] levels, byte[] charging, int index) {
        if (index >= levels.length) return null;
        int level = unsigned(levels[index]);
        if (level > 100) return null;
        return new Pod(level, charging != null && index < charging.length && charging[index] != 0);
    }

    private static int oneByte(byte[] value) {
        return value != null && value.length == 1 ? unsigned(value[0]) : UNKNOWN;
    }

    private static int unsigned(byte value) {
        return value & 0xff;
    }

    private static int crc(byte[] bytes, int offset, int end) {
        int crc = 0;
        for (int i = offset; i < end; i++) {
            crc ^= unsigned(bytes[i]) << 8;
            for (int bit = 0; bit < 8; bit++) {
                crc = ((crc << 1) ^ ((crc & 0x8000) == 0 ? 0 : 0x1021)) & 0xffff;
            }
        }
        return crc;
    }

    static final class Decoder {
        private static final int MAX_FRAME = 1024;
        private final byte[] buffered = new byte[MAX_FRAME];
        private int size;

        void append(byte[] bytes, int length, Consumer<Report> consumer) {
            for (int i = 0; i < length; i++) {
                buffered[size++] = bytes[i];
                drain(consumer);
            }
        }

        private void drain(Consumer<Report> consumer) {
            while (size > 0) {
                if (buffered[0] != 0x5a || (size >= 2 && buffered[1] != 0)) {
                    discard(1);
                    continue;
                }
                if (size < 4) return;
                int frameSize = 5 + unsigned(buffered[2]) + (unsigned(buffered[3]) << 8);
                if (frameSize < 8 || frameSize > MAX_FRAME || buffered[3] != 0) {
                    discard(1);
                    continue;
                }
                if (size < frameSize) return;
                int checksum = (unsigned(buffered[frameSize - 2]) << 8) | unsigned(buffered[frameSize - 1]);
                if (checksum != crc(buffered, 0, frameSize - 2)) {
                    discard(1);
                    continue;
                }
                Report report = decode(frameSize);
                discard(frameSize);
                if (report != null) consumer.accept(report);
            }
        }

        private Report decode(int frameSize) {
            byte[][] fields = new byte[256][];
            int offset = 6;
            int end = frameSize - 2;
            while (offset < end) {
                if (offset + 2 > end) return null;
                int type = unsigned(buffered[offset++]);
                int length = unsigned(buffered[offset++]);
                if (offset + length > end || fields[type] != null) return null;
                fields[type] = Arrays.copyOfRange(buffered, offset, offset + length);
                offset += length;
            }
            return new Report(unsigned(buffered[4]), unsigned(buffered[5]), fields);
        }

        private void discard(int length) {
            size -= length;
            System.arraycopy(buffered, length, buffered, 0, size);
        }
    }
}
