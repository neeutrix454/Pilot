package pl.tymon.pilotmibox;

import android.content.Context;
import android.hardware.ConsumerIrManager;

import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.RejectedExecutionException;

/** Samsung na podczerwien - takze starsze telewizory bez Wi-Fi. */
final class SamsungIr implements Remote {
    private final ConsumerIrManager ir;
    private final Listener listener;
    private final ExecutorService sender = Executors.newSingleThreadExecutor();

    SamsungIr(Context context, Listener listener) {
        ir = manager(context);
        this.listener = listener;
    }

    private static ConsumerIrManager manager(Context context) {
        return (ConsumerIrManager) context.getSystemService(Context.CONSUMER_IR_SERVICE);
    }

    static boolean available(Context context) {
        ConsumerIrManager m = manager(context);
        return m != null && m.hasIrEmitter();
    }

    @Override public void start() {
        listener.onState(ir != null && ir.hasIrEmitter() ? State.READY : State.OFFLINE);
    }

    @Override public void close() { sender.shutdown(); }

    @Override public void key(int code, int direction) {
        int command = SamsungKeys.infrared(code);
        if (command < 0 || direction == LONG_END || ir == null) return;
        int times = direction == LONG_START ? 8 : 1; // powtorki udaja przytrzymanie
        try {
            sender.execute(() -> {
                try {
                    for (int i = 0; i < times; i++) ir.transmit(38000, SamsungKeys.pattern(command));
                } catch (RuntimeException e) {
                    listener.onState(State.OFFLINE);
                }
            });
        } catch (RejectedExecutionException ignored) { }
    }

    @Override public void text(String value) { }
    @Override public void openApp(App app) { }
}
