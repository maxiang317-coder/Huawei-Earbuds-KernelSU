package local.earbuds.ksu;

import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;

import static local.earbuds.ksu.HuaweiProtocol.UNKNOWN;
import static local.earbuds.ksu.HuaweiProtocol.frame;

// Device fields and preset layout follow HuaweiPods 26-1.9.4 HuaweiEqualizerCodec (GPL-3.0).
final class HuaweiEqualizer {
    static final int BANDS = 10;
    static final int MAX_GAIN = 60;
    static final int FIRST_SLOT = 0x64;
    static final int LAST_SLOT = 0x66;
    private static final int RECORD_BYTES = 36;
    static final byte[] QUERY = frame(0x2b, 0x4a, 2, 0);

    enum Effect {
        DEFAULT(1, "默认", "真实还原的均衡音效"),
        BASS(2, "低音增强", "更澎湃有力的低频音效"),
        SPORTS(10, "运动增效", "增强运动时的节奏感"),
        TREBLE(3, "高音增强", "更层次分明的高频音效"),
        VOICE(9, "清晰人声", "更明亮通透的歌手嗓音表达"),
        CLASSICAL(0xc9, "古典交响", "更华丽细腻的古典音效"),
        LIVE(0xc9, "Hi-Fi 现场", "更沉浸自然的现场感音效"),
        MOVIE(0x0d, "电影", null),
        GAME(0x0e, "游戏", null),
        PODCAST(0x0f, "播客", null),
        SPORT_SCENE(0x10, "运动", null),
        AI(0x11, "AI 音效", null);

        private static final byte[] CLASSICAL_CURVE = java.util.HexFormat.of().parseHex(
                "5A001D002B490101C902010A050101030AFB141E0A0000E7F60A000403323031C367");
        private static final byte[] PRO_2_CLASSICAL_CURVE = java.util.HexFormat.of().parseHex(
                "5A001D002B490101C802010A050101030A0F0F0AFB0F190FFB322D0403323030FFFC");
        private final int id;
        final String label;
        final String description;

        Effect(int id, String label, String description) {
            this.id = id;
            this.label = label;
            this.description = description;
        }

        boolean supports(HuaweiProtocol.Model model) {
            return switch (model) {
                case BUDS_4, BUDS_4E -> this == DEFAULT || this == BASS || this == TREBLE;
                case BUDS_5, BUDS_5I, BUDS_6I, BUDS_7I, BUDS_SE_4_ANC ->
                        this == DEFAULT || this == BASS || this == TREBLE || this == VOICE;
                case BUDS_6 -> this == DEFAULT || this == BASS || this == TREBLE || this == VOICE || this == CLASSICAL;
                case PRO_2 -> this == DEFAULT || this == BASS || this == TREBLE || this == VOICE
                        || this == CLASSICAL || this == LIVE;
                case BUDS_7, PRO_5 -> this == DEFAULT || this == BASS || this == VOICE || this == CLASSICAL
                        || this == MOVIE || this == GAME || this == PODCAST || this == SPORT_SCENE
                        || (this == AI && model == HuaweiProtocol.Model.PRO_5);
                case CLIP_2, CLIP_2_COLLECTOR -> this == DEFAULT || this == SPORTS || this == TREBLE || this == VOICE;
                case ARC -> this == DEFAULT || this == SPORTS || this == BASS || this == TREBLE || this == VOICE;
                default -> false;
            };
        }

        int id(HuaweiProtocol.Model model) {
            if (this == CLASSICAL && model == HuaweiProtocol.Model.PRO_2) return 0xc8;
            if (this != DEFAULT) return id;
            return switch (model) {
                case BUDS_6 -> 0;
                case PRO_2, PRO_5, BUDS_7 -> 5;
                default -> id;
            };
        }

        byte[] packet(HuaweiProtocol.Model model) {
            if (!supports(model)) throw new IllegalArgumentException("Unsupported sound effect");
            if (this == LIVE) return CLASSICAL_CURVE.clone();
            if (this == CLASSICAL) return (model == HuaweiProtocol.Model.PRO_2
                    ? PRO_2_CLASSICAL_CURVE : CLASSICAL_CURVE).clone();
            return frame(0x2b, 0x49, 1, 1, id(model));
        }
    }

    record Preset(int id, String name, List<Integer> gains) {
        boolean hasValidName() {
            return !name.isBlank() && name.indexOf(0) == -1
                    && name.getBytes(StandardCharsets.UTF_8).length <= 24;
        }
    }

    record State(int selected, boolean editable, String name, List<Integer> gains,
                 List<Preset> presets, List<Integer> builtInIds, boolean slotsKnown) {
        Preset preset(int id) {
            return presets.stream().filter(preset -> preset.id == id).findFirst().orElse(null);
        }

        boolean confirms(Preset expected) {
            Preset stored = preset(expected.id);
            return selected == expected.id && (expected.equals(stored)
                    || (stored == null && expected.name.equals(name) && expected.gains.equals(gains)));
        }

        boolean offers(Effect effect, HuaweiProtocol.Model model) {
            return effect.supports(model) && (effect == Effect.CLASSICAL || effect == Effect.LIVE
                    || builtInIds.isEmpty() || builtInIds.contains(effect.id(model)));
        }

        int freeSlot() {
            if (!slotsKnown) return UNKNOWN;
            for (int id = FIRST_SLOT; id <= LAST_SLOT; id++) {
                if (id != selected && preset(id) == null) return id;
            }
            return UNKNOWN;
        }

        List<Preset> savedPresets() {
            if (preset(selected) != null || selected < FIRST_SLOT || selected > LAST_SLOT
                    || name.isBlank() || gains.size() != BANDS) return presets;
            List<Preset> saved = new ArrayList<>(presets);
            saved.add(new Preset(selected, name, gains));
            return List.copyOf(saved);
        }
    }

    static State read(HuaweiProtocol.Report report) {
        if (report.service() != 0x2b || report.command() != 0x4a || report.value(2) == UNKNOWN) return null;
        byte[][] fields = report.fields();
        int selected = report.value(2);
        List<Integer> gains = curve(fields[6], 0);
        String name = HuaweiProtocol.decodeName(fields[7]);
        List<Integer> builtInIds = new ArrayList<>();
        if (fields[3] != null) {
            for (byte id : fields[3]) builtInIds.add(id & 255);
        }
        List<Preset> presets = new ArrayList<>();
        byte[] records = fields[8];
        boolean valid = records == null || records.length % RECORD_BYTES == 0;
        if (records != null && valid) {
            for (int offset = 0; offset < records.length; offset += RECORD_BYTES) {
                int id = records[offset] & 255;
                List<Integer> values = curve(records, offset + 2);
                if (id < FIRST_SLOT || id > LAST_SLOT || records[offset + 1] != BANDS || values.isEmpty()
                        || presets.stream().anyMatch(preset -> preset.id == id)) {
                    valid = false;
                    break;
                }
                String title = HuaweiProtocol.decodeName(Arrays.copyOfRange(
                        records, offset + 2 + BANDS, offset + RECORD_BYTES));
                presets.add(new Preset(id, title, values));
            }
        }
        if (!valid) presets.clear();
        boolean editable = valid && report.value(1) == 1
                && (report.value(5) == BANDS || report.value(5) == UNKNOWN);
        return new State(selected, editable, name, gains, List.copyOf(presets),
                List.copyOf(builtInIds), valid && records != null);
    }

    private static List<Integer> curve(byte[] bytes, int offset) {
        if (bytes == null || bytes.length - offset < BANDS) return List.of();
        List<Integer> result = new ArrayList<>(BANDS);
        for (int index = offset; index < offset + BANDS; index++) {
            int gain = bytes[index];
            if (gain < -MAX_GAIN || gain > MAX_GAIN) return List.of();
            result.add(gain);
        }
        return List.copyOf(result);
    }

    static boolean supportsReadback(HuaweiProtocol.Model model) {
        return Effect.DEFAULT.supports(model);
    }

    static int customOperation(HuaweiProtocol.Model model) {
        return switch (model) {
            case BUDS_7I -> 0;
            case BUDS_SE_4_ANC, BUDS_6I, BUDS_7, PRO_2, PRO_5, ARC -> 1;
            default -> UNKNOWN;
        };
    }

    static int maximumGain(HuaweiProtocol.Model model) {
        return model == HuaweiProtocol.Model.BUDS_7 ? 30 : MAX_GAIN;
    }

    static byte[] set(HuaweiProtocol.Model model, Preset preset) {
        byte[] name = preset.name.getBytes(StandardCharsets.UTF_8);
        int operation = customOperation(model);
        int maximumGain = maximumGain(model);
        if (operation == UNKNOWN || preset.id < FIRST_SLOT || preset.id > LAST_SLOT || !preset.hasValidName()
                || preset.gains.size() != BANDS
                || preset.gains.stream().anyMatch(gain -> gain < -maximumGain || gain > maximumGain)) {
            throw new IllegalArgumentException("Invalid equalizer preset for " + model.label);
        }
        int[] fields = Arrays.copyOf(new int[]{1, 1, preset.id, 2, 1, BANDS, 5, 1, operation, 3, BANDS},
                13 + BANDS + name.length);
        int offset = 11;
        for (int gain : preset.gains) fields[offset++] = gain;
        fields[offset++] = 4;
        fields[offset++] = name.length;
        for (byte letter : name) fields[offset++] = letter;
        return frame(0x2b, 0x49, fields);
    }

    private HuaweiEqualizer() {}
}
