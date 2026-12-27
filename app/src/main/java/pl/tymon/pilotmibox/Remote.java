package pl.tymon.pilotmibox;

/** Wspolny interfejs pilotow: Mi Box, Samsung przez Wi-Fi i Samsung na podczerwien. */
interface Remote {
    enum State { CONNECTING, WAITING, READY, OFFLINE, NEEDS_PAIRING }

    enum App {
        YOUTUBE("YouTube", "https://www.youtube.com", "111299001912"),
        NETFLIX("Netflix", "https://www.netflix.com/title", "3201907018807", "11101200001"),
        PRIME("Prime Video", "https://app.primevideo.com", "3201910019365", "3201512006785"),
        DISNEY("Disney+", "https://www.disneyplus.com", "3201901017640", "3202009021709", "3202204027038");

        final String label, link;
        /** Samsung uzywa roznych numerow zaleznie od rocznika telewizora. */
        final String[] samsungIds;

        App(String label, String link, String... samsungIds) {
            this.label = label;
            this.link = link;
            this.samsungIds = samsungIds;
        }
    }

    /** Metody sa wolane z watku w tle. */
    interface Listener {
        void onState(State state);
        /** Odcisk certyfikatu (Mi Box) lub token (Samsung) do zapamietania; null usuwa zapisany. */
        void onSecret(String secret);
    }

    int LONG_START = 1, LONG_END = 2, SHORT = 3;

    void start();
    void close();
    void key(int code, int direction);
    void text(String value);
    void openApp(App app);
}
