package local.earbuds.ksu;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.HexFormat;
import java.util.List;
import java.util.Collections;

public final class ProtocolTest {
    public static void main(String[] args) {
        assertFrame("5A0009000108010002000300FBB9", HuaweiProtocol.BATTERY_QUERY);
        assertFrame("5A0005002B2A0100427E", HuaweiProtocol.ANC_QUERY);
        assertFrame("5A0007002B04010201FFFFEC", HuaweiProtocol.setAnc(1, 255));
        assertFrame("5A0007002B04010202FFAABF", HuaweiProtocol.setAnc(2, 255));
        assertFrame("5A000A002BB4010118020003009B3F", HuaweiProtocol.SPATIAL_QUERY);
        assertFrame("5A0009002BB401011802010060ED", HuaweiProtocol.setSpatialMode(0));
        assertFrame("5A0009002BB401011802010170CC", HuaweiProtocol.setSpatialMode(1));
        assertFrame("5A0009002BB401011802010240AF", HuaweiProtocol.setSpatialMode(2));
        assertFrame("5A000700012001000200E897", HuaweiProtocol.Gesture.DOUBLE_TAP.query());
        assertFrame("5A0007000126010002002512", HuaweiProtocol.Gesture.TRIPLE_TAP.query());
        assertFrame("5A0007002B1F01000200328A", HuaweiProtocol.Gesture.SWIPE.query());

        HuaweiProtocol.Decoder decoder = new HuaweiProtocol.Decoder();
        List<HuaweiProtocol.Report> reports = new ArrayList<>();
        byte[] battery = hex("5A001B000108010164020364641D03030000000402140A0502000106010A31A3");
        decoder.append(Arrays.copyOf(battery, 5), 5, reports::add);
        check(reports.isEmpty(), "Partial frame was delivered");
        decoder.append(Arrays.copyOfRange(battery, 5, battery.length), battery.length - 5, reports::add);
        check(reports.size() == 1, "Fragmented frame did not arrive");
        HuaweiProtocol.Battery state = reports.get(0).battery();
        check(state.left().level() == 100 && state.right().level() == 100
                && state.chargingCase().level() == 29, "Incorrect 7i battery");

        byte[] combined = hex("0099" + "5A0007002B2A010203015042" + "5A0007002B2A010203015043"
                + "5A001A000120010102020107030501020700FF040100050100060200FFDC02"
                + "5A001100012601010702010203060204050607FF3C38"
                + "5A000E002B1F0101000201FF03030001FF7060"
                + "5A000C002BB401011802010103010281DC"
                + "5A000C002BB40101180201020301030A21");
        decoder.append(combined, combined.length, reports::add);
        check(reports.size() == 7, "Incorrect number of valid reports");
        check(reports.get(1).anc().equals(new HuaweiProtocol.Anc(1, 3)), "Incorrect ANC state");
        check(reports.get(2).gesture(HuaweiProtocol.Gesture.DOUBLE_TAP)
                .equals(new HuaweiProtocol.Tick(2, 7)), "Incorrect double tap");
        check(reports.get(3).gesture(HuaweiProtocol.Gesture.TRIPLE_TAP)
                .equals(new HuaweiProtocol.Tick(7, 2)), "Incorrect triple tap");
        check(reports.get(4).gesture(HuaweiProtocol.Gesture.SWIPE)
                .equals(new HuaweiProtocol.Tick(0, 255)), "Incorrect swipe");
        check(reports.get(5).spatialMode() == 1 && reports.get(6).spatialMode() == 2, "Incorrect spatial mode");
        checkModels();
        checkExtendedSettings();
        checkEqualizerPresets();
        System.out.println("Huawei RFCOMM protocol samples passed");
    }

    private static void checkModels() {
        HuaweiProtocol.Model[] models = HuaweiProtocol.Model.values();
        check(models.length == 18, "Unexpected number of earbud models");
        for (HuaweiProtocol.Model model : models) {
            check(HuaweiProtocol.Model.match("HUAWEI " + model.label) == model, "Incorrect model " + model.label);
        }
        check(HuaweiProtocol.Model.match("华为 FreeClip 2 典藏版") == HuaweiProtocol.Model.CLIP_2_COLLECTOR,
                "Chinese Collector's Edition name");
        check(HuaweiProtocol.Model.match("HUAWEI FreeClip 2 Collector’s Edition") == HuaweiProtocol.Model.CLIP_2_COLLECTOR,
                "English Collector's Edition name");
        check(HuaweiProtocol.Model.match("HUAWEI Eyewear 2") == null, "Eyewear should be excluded");
        check(!HuaweiProtocol.Model.BUDS_3.rfcommBattery(), "FreeBuds 3 should use Android battery data");
        List<HuaweiProtocol.Model> imageOnly = List.of(HuaweiProtocol.Model.BUDS_3,
                HuaweiProtocol.Model.PRO_4, HuaweiProtocol.Model.CLIP, HuaweiProtocol.Model.ARC);
        for (HuaweiProtocol.Model model : models) {
            check(model.nativeDetail() == !imageOnly.contains(model), "Incorrect native support for " + model.label);
        }
        check(!HuaweiEqualizer.supportsReadback(HuaweiProtocol.Model.CLIP), "FreeClip has no configured sound effects");
        check(HuaweiProtocol.Model.CLIP_2.spatial(), "FreeClip 2 supports spatial audio");
        check(HuaweiProtocol.Model.CLIP_2.ancPacket(1, -1) == null, "FreeClip 2 should reject ANC");
        HuaweiProtocol.Model fourE = HuaweiProtocol.Model.BUDS_4E;
        check(fourE.noise.levels.equals(List.of(new HuaweiProtocol.NoiseOption("轻度", 1),
                new HuaweiProtocol.NoiseOption("均衡", 0))), "Incorrect 4E ANC levels");
        check(fourE.ancPacket(2, -1) == null && fourE.ancPacket(1, 2) == null, "4E unsupported noise options");
        check(Arrays.equals(fourE.ancPacket(1, -1), HuaweiProtocol.setAnc(1, 1)), "Incorrect 4E default ANC");
        check(HuaweiProtocol.Model.BUDS_7I.noise.levels.equals(List.of(new HuaweiProtocol.NoiseOption("轻度", 0),
                new HuaweiProtocol.NoiseOption("智慧动态", 1), new HuaweiProtocol.NoiseOption("均衡", 2),
                new HuaweiProtocol.NoiseOption("深度", 3))), "FreeBuds 7i ANC level codes changed");
        check(Arrays.equals(HuaweiProtocol.Model.BUDS_7I.ancPacket(1, -1), HuaweiProtocol.setAnc(1, 255)),
                "FreeBuds 7i ANC default changed");
        HuaweiProtocol.Model pro5 = HuaweiProtocol.Model.PRO_5;
        check(pro5.nativeDetail() && pro5.spatial(), "FreeBuds Pro 5 should offer native spatial audio");
        // FreeBuds Pro 5 captures from HuaweiPods 26-1.9.4 HuaweiAncPacketsTest.
        assertFrame("5A0007002B0401020000D22D", pro5.ancPacket(0, -1));
        assertFrame("5A0007002B0401020103D17F", pro5.ancPacket(1, -1));
        assertFrame("5A0007002B0401020202940D", pro5.ancPacket(2, -1));
        assertFrame("5A0007002B0401020204F4CB", pro5.ancPacket(2, 4));
        check(pro5.noise.levels.equals(List.of(new HuaweiProtocol.NoiseOption("智慧动态", 3),
                new HuaweiProtocol.NoiseOption("轻度", 1), new HuaweiProtocol.NoiseOption("均衡", 0),
                new HuaweiProtocol.NoiseOption("深度", 2))), "Incorrect FreeBuds Pro 5 ANC levels");
    }

    private static void checkExtendedSettings() {
        // HuaweiPods 26-1.9.4 FreeClip2BooleanReadbackTest and HuaweiFreeBuds7iControllerTest.
        assertFrame("5A0005002B110100772A", HuaweiProtocol.Feature.WEAR.query());
        assertFrame("5A0006002BB401010B289B", HuaweiProtocol.Feature.HEAD_MOTION.query());
        assertFrame("5A0005002BA30101F794", HuaweiProtocol.Feature.HIGH_QUALITY.query());
        assertFrame("5A0008002BB40101070200DDE9", HuaweiProtocol.Feature.DROP_REMINDER.query());
        assertFrame("5A0008002BB401010202003619", HuaweiProtocol.Feature.ADAPTIVE_VOLUME.query());
        assertFrame("5A0005002B8801009182", HuaweiProtocol.Feature.NOISY_VOLUME.query());
        assertFrame("5A0005002B2F0100A98E", HuaweiProtocol.Feature.DUAL_DEVICE.query());
        assertFrame("5A0007002BB1020003007FAB", HuaweiProtocol.Feature.CASE_SOUND.query());
        assertFrame("5A0005002B6C0200B820", HuaweiProtocol.Feature.LOW_LATENCY.query());
        assertFrame("5A0006002B6C010101A411", HuaweiProtocol.Feature.LOW_LATENCY.set(true));
        assertFrame("5A0009002BB401010B0401027274", HuaweiProtocol.setHeadAction(4, 2));
        assertFrame("5A0009002BB401011803010367BE", HuaweiProtocol.setSpatialScene(3));
        assertFrame("5A0005002B4A02008C46", HuaweiEqualizer.QUERY);
        assertFrame("5A0006002B4901010A9E71", HuaweiEqualizer.Effect.SPORTS.packet(HuaweiProtocol.Model.CLIP_2));
        assertFrame("5A0007002B170100020030A7", HuaweiProtocol.Gesture.LONG_PRESS.query());
        assertFrame("5A0009002B1E0101000202009D9B",
                HuaweiProtocol.Gesture.SWIPE.set(HuaweiProtocol.Model.BUDS_7I, 0, 0));
        assertFrame("5A0028002B4901016402010A050100030A00000000000000000000"
                + "040EE68891E79A84E99FB3E695882031DB88",
                HuaweiEqualizer.set(HuaweiProtocol.Model.BUDS_7I,
                        new HuaweiEqualizer.Preset(100, "我的音效 1", Collections.nCopies(10, 0))));

        List<HuaweiProtocol.Report> captures = new ArrayList<>();
        byte[] frames = hex("5A0006002B11010101DFE2"
                + "5A0009002BB1020101030101186B"
                + "5A000F002BB401010B020101030101040102C55B"
                + "5A0006002B6C030100DA50"
                + "5A0014002B4A01010102010A0304010A0309040101080074C0"
                + "5A0029002B310201040301030406AABBCCDDEEFF050101060101070100080101090750484F4E452D410A01014729");
        new HuaweiProtocol.Decoder().append(frames, frames.length, captures::add);
        check(captures.size() == 6, "Missing extended settings reports");
        check(Boolean.TRUE.equals(HuaweiProtocol.Feature.WEAR.read(captures.get(0))), "Wear detection readback");
        check(Boolean.TRUE.equals(HuaweiProtocol.Feature.CASE_SOUND.read(captures.get(1))), "Case sound readback");
        check(captures.get(2).headAction(3) == 1 && captures.get(2).headAction(4) == 2, "Head motion actions");
        check(HuaweiProtocol.Feature.LOW_LATENCY.read(captures.get(3)) == null, "Capability used as a setting");
        check(HuaweiEqualizer.read(captures.get(4)).selected() == 10, "Sports effect readback");
        check(HuaweiEqualizer.read(captures.get(4)).builtInIds().equals(List.of(1, 10, 3, 9)),
                "Incorrect advertised built-in IDs");
        check(captures.get(5).dualDevice().equals(new HuaweiProtocol.DualDevice(
                "AA:BB:CC:DD:EE:FF", "PHONE-A", true)), "Incorrect dual-device record");
    }

    private static void checkEqualizerPresets() {
        byte[][] fields = new byte[256][];
        fields[1] = new byte[]{1};
        fields[2] = new byte[]{100};
        fields[3] = new byte[]{1, 2, 3, 9};
        fields[5] = new byte[]{10};
        fields[8] = new byte[36];
        fields[8][0] = 100;
        fields[8][1] = 10;
        fields[8][12] = 'A';
        HuaweiEqualizer.State state = HuaweiEqualizer.read(new HuaweiProtocol.Report(0x2b, 0x4a, fields));
        HuaweiEqualizer.Preset saved = new HuaweiEqualizer.Preset(100, "A", Collections.nCopies(10, 0));
        check(state.editable() && state.savedPresets().equals(List.of(saved)), "Missing saved sound effect");
        check(state.confirms(saved) && state.freeSlot() == 101, "Incorrect selected sound effect or free slot");
        check(state.offers(HuaweiEqualizer.Effect.VOICE, HuaweiProtocol.Model.BUDS_7I)
                        && !state.offers(HuaweiEqualizer.Effect.SPORTS, HuaweiProtocol.Model.BUDS_7I),
                "Audio effect capabilities were ignored");
        check(HuaweiEqualizer.Effect.DEFAULT.id(HuaweiProtocol.Model.BUDS_6) == 0
                        && HuaweiEqualizer.Effect.DEFAULT.id(HuaweiProtocol.Model.BUDS_6I) == 1,
                "FreeBuds 6 and 6i must use their respective default preset IDs");
        byte[] custom7i = HuaweiEqualizer.set(HuaweiProtocol.Model.BUDS_7I, saved);
        byte[] custom6i = HuaweiEqualizer.set(HuaweiProtocol.Model.BUDS_6I, saved);
        check(custom7i[14] == 0 && custom6i[14] == 1, "Incorrect custom EQ operation field");
        check(HuaweiEqualizer.customOperation(HuaweiProtocol.Model.CLIP_2) == HuaweiProtocol.UNKNOWN,
                "FreeClip 2 custom EQ editor should stay unavailable");
        fields[8] = null;
        state = HuaweiEqualizer.read(new HuaweiProtocol.Report(0x2b, 0x4a, fields));
        check(state.freeSlot() == HuaweiProtocol.UNKNOWN, "A partial read must not allocate a custom slot");
        fields[8] = new byte[1];
        state = HuaweiEqualizer.read(new HuaweiProtocol.Report(0x2b, 0x4a, fields));
        check(!state.editable() && state.savedPresets().isEmpty(), "Malformed custom preset was accepted");
    }

    private static byte[] hex(String value) {
        return HexFormat.of().parseHex(value);
    }

    private static void assertFrame(String expected, byte[] actual) {
        check(Arrays.equals(hex(expected), actual), "Frame mismatch " + expected);
    }

    private static void check(boolean valid, String message) {
        if (!valid) throw new AssertionError(message);
    }
}
