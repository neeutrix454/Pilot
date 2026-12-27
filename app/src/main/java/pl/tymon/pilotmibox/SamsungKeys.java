package pl.tymon.pilotmibox;

/** Klawisze Androida przelozone na nazwy Samsunga (Wi-Fi) i kody podczerwieni. */
final class SamsungKeys {
    private static final Object[][] KEYS = {
            {26, "KEY_POWER", 0x02}, {24, "KEY_VOLUP", 0x07}, {25, "KEY_VOLDOWN", 0x0B}, {164, "KEY_MUTE", 0x0F},
            {166, "KEY_CHUP", 0x12}, {167, "KEY_CHDOWN", 0x10}, {178, "KEY_SOURCE", 0x01},
            {19, "KEY_UP", 0x60}, {20, "KEY_DOWN", 0x61}, {21, "KEY_LEFT", 0x65}, {22, "KEY_RIGHT", 0x62},
            {23, "KEY_ENTER", 0x68}, {4, "KEY_RETURN", 0x58}, {3, "KEY_HOME", 0x79}, {82, "KEY_MENU", 0x1A},
            {172, "KEY_GUIDE", 0x4F}, {165, "KEY_INFO", 0x1F},
            {89, "KEY_REWIND", 0x45}, {126, "KEY_PLAY", 0x47}, {127, "KEY_PAUSE", 0x4A}, {90, "KEY_FF", 0x48},
            {7, "KEY_0", 0x11}, {8, "KEY_1", 0x04}, {9, "KEY_2", 0x05}, {10, "KEY_3", 0x06}, {11, "KEY_4", 0x08},
            {12, "KEY_5", 0x09}, {13, "KEY_6", 0x0A}, {14, "KEY_7", 0x0C}, {15, "KEY_8", 0x0D}, {16, "KEY_9", 0x0E},
            {183, "KEY_RED", 0x6C}, {184, "KEY_GREEN", 0x14}, {185, "KEY_YELLOW", 0x15}, {186, "KEY_CYAN", 0x16}};

    private SamsungKeys() { }

    static String name(int code) {
        for (Object[] k : KEYS) if ((Integer) k[0] == code) return (String) k[1];
        return null;
    }

    static int infrared(int code) {
        for (Object[] k : KEYS) if ((Integer) k[0] == code) return (Integer) k[2];
        return -1;
    }

    /** Ramka podczerwieni Samsung: adres 07 07, polecenie i jego negacja, od najmlodszego bitu. */
    static int[] pattern(int command) {
        int[] p = new int[68];
        int n = 0;
        p[n++] = 4500;
        p[n++] = 4500;
        for (int b : new int[]{0x07, 0x07, command, ~command}) {
            for (int i = 0; i < 8; i++) {
                p[n++] = 560;
                p[n++] = (b >> i & 1) == 1 ? 1690 : 560;
            }
        }
        p[n++] = 560;
        p[n] = 45000;
        return p;
    }
}
