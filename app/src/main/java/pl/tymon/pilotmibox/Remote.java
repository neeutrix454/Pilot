package pl.tymon.pilotmibox;

/** Polecenia i stany pilota. */
interface Remote {
    enum State { CONNECTING, READY, OFFLINE, NEEDS_PAIRING }

    enum App {
        YOUTUBE("YouTube", "https://www.youtube.com"),
        NETFLIX("Netflix", "https://www.netflix.com/title"),
        PRIME("Prime Video", "https://app.primevideo.com"),
        DISNEY("Disney+", "https://www.disneyplus.com");

        final String label, link;

        App(String label, String link) {
            this.label = label;
            this.link = link;
        }
    }

    /** Metody sa wolane z watku w tle. */
    interface Listener {
        void onState(State state);
        /** Odcisk certyfikatu Mi Boxa do zapamietania. */
        void onSecret(String secret);
    }

    int LONG_START = 1, LONG_END = 2, SHORT = 3;

    void start();
    void close();
    void key(int code, int direction);
    void text(String value);
    void openApp(App app);
}
