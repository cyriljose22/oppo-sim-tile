package app.simswitch;

import android.content.ComponentName;
import android.content.Context;
import android.content.ServiceConnection;
import android.content.pm.PackageManager;
import android.os.Bundle;
import android.os.Handler;
import android.os.IBinder;
import android.os.Looper;
import android.widget.Toast;
import java.util.concurrent.CopyOnWriteArrayList;
import rikka.shizuku.Shizuku;

/** Everything the app, the tiles and the widget can do. Call on the main thread. */
final class Actions {
    static final int VERSION = 1;
    static final String TOGGLE = "toggle", DATA = "data", DATA_NEXT = "data_next", ONLY = "only",
            SWAP = "swap", REFRESH = "refresh";
    private static final long SHIZUKU_WAIT_MS = 3_000, CONNECT_WAIT_MS = 5_500;
    private static final Handler MAIN = new Handler(Looper.getMainLooper());

    interface Result { void done(Bundle status, String error); }

    /** Open screens and visible tiles that redraw on each change. */
    static final CopyOnWriteArrayList<Runnable> LISTENERS = new CopyOnWriteArrayList<>();

    private Actions() { }

    static void changed(Context context) {
        for (Runnable r : LISTENERS) r.run();
        Widget.update(context);
    }

    /** @param sent runs once the job is handed over or has failed, not when the switch is finished */
    static void perform(final Context context, String action, int which, final Runnable sent) {
        final Store store = new Store(context);
        if (store.busy()) {
            toast(context, "Still switching…");
            sent.run();
            return;
        }
        if (REFRESH.equals(action)) {
            status(context, new Result() {
                @Override public void done(Bundle status, String error) {
                    store.done(error == null ? "" : error);
                    changed(context);
                    sent.run();
                }
            });
            return;
        }
        if (!store.ready()) {
            fail(context, store, "Open SIM Switch and pick your SIMs.", sent);
            return;
        }
        store.refreshFromSystem();
        final int op, a, b;
        final String message;
        if (SWAP.equals(action)) which = store.swapTarget();
        if (DATA_NEXT.equals(action)) which = store.data(store.sim(0)) ? 1 : 0;
        Store.Sim sim = store.sim(which), other = store.sim(1 - which);
        if (TOGGLE.equals(action)) {
            boolean turnOn = !store.on(sim);
            op = turnOn ? SwitchService.OP_ON : SwitchService.OP_OFF;
            a = sim.id;
            b = -1;
            message = (turnOn ? "Turning on " : "Turning off ") + sim.name + "…";
        } else if (DATA.equals(action) || DATA_NEXT.equals(action)) {
            op = SwitchService.OP_DATA;
            a = sim.id;
            b = -1;
            message = "Moving data to " + sim.name + "…";
        } else {
            op = SwitchService.OP_ONLY;
            a = sim.id;
            b = other.id;
            message = "Switching to " + sim.name + "…";
        }
        store.busy(message);
        toast(context, message);
        changed(context);
        connect(context, new Connected() {
            @Override public void run(ISwitch service) throws Exception {
                service.run(op, a, b);
                sent.run();
            }
            @Override public void failed(String error) { fail(context, store, error, sent); }
        });
    }

    private static void fail(Context context, Store store, String error, Runnable sent) {
        store.done(error);
        toast(context, error);
        changed(context);
        sent.run();
    }

    static void status(final Context context, final Result result) {
        connect(context, new Connected() {
            @Override public void run(final ISwitch service) {
                new Thread(new Runnable() {
                    @Override public void run() {
                        Bundle status = null;
                        String error;
                        try {
                            status = service.status();
                            error = status.getString("error");
                        } catch (Exception e) {
                            error = "Shizuku stopped answering. Try again.";
                        }
                        final Bundle s = status;
                        final String failure = error;
                        MAIN.post(new Runnable() {
                            @Override public void run() {
                                if (failure == null) new Store(context).saveStatus(s);
                                result.done(s, failure);
                            }
                        });
                    }
                }).start();
            }
            @Override public void failed(String error) { result.done(null, error); }
        });
    }

    // ---- Shizuku ----

    private interface Connected {
        void run(ISwitch service) throws Exception;
        void failed(String error);
    }

    static boolean shizukuRunning() { return Shizuku.pingBinder(); }

    static boolean shizukuAllowed() {
        try {
            return Shizuku.pingBinder() && Shizuku.checkSelfPermission() == PackageManager.PERMISSION_GRANTED;
        } catch (RuntimeException e) {
            return false;
        }
    }

    /** Shizuku hands its binder over shortly after a process starts, so a cold start has to wait. */
    private static void connect(final Context context, final Connected call) {
        final long limit = System.currentTimeMillis() + SHIZUKU_WAIT_MS;
        new Runnable() {
            @Override public void run() {
                if (shizukuAllowed()) bind(context, call);
                else if (System.currentTimeMillis() < limit) MAIN.postDelayed(this, 150);
                else call.failed(shizukuRunning() ? "Open SIM Switch and allow Shizuku."
                            : "Shizuku is not running. Start it, then try again.");
            }
        }.run();
    }

    private static void bind(Context context, final Connected call) {
        final Shizuku.UserServiceArgs args = new Shizuku.UserServiceArgs(
                new ComponentName(context.getPackageName(), SwitchService.class.getName()))
                .daemon(true).processNameSuffix("switch").debuggable(false).version(VERSION);
        final boolean[] settled = {false};
        final ServiceConnection connection = new ServiceConnection() {
            @Override public void onServiceConnected(ComponentName name, IBinder binder) {
                if (settled[0]) return;
                settled[0] = true;
                try {
                    call.run(ISwitch.Stub.asInterface(binder));
                } catch (Exception e) {
                    call.failed("Shizuku stopped answering. Try again.");
                }
                final ServiceConnection self = this;
                MAIN.post(new Runnable() { // Shizuku is still looping over its connections here.
                    @Override public void run() { unbind(args, self); }
                });
            }
            @Override public void onServiceDisconnected(ComponentName name) { }
        };
        MAIN.postDelayed(new Runnable() {
            @Override public void run() {
                if (settled[0]) return;
                settled[0] = true;
                unbind(args, connection);
                call.failed("Shizuku took too long. Try again.");
            }
        }, CONNECT_WAIT_MS);
        try {
            Shizuku.bindUserService(args, connection);
        } catch (RuntimeException e) {
            settled[0] = true;
            call.failed("Shizuku refused: " + e.getMessage());
        }
    }

    private static void unbind(Shizuku.UserServiceArgs args, ServiceConnection connection) {
        try {
            Shizuku.unbindUserService(args, connection, false);
        } catch (RuntimeException ignored) {
            // Shizuku has gone away, and the connection with it.
        }
    }

    static void toast(Context context, String text) {
        Toast.makeText(context.getApplicationContext(), text, Toast.LENGTH_SHORT).show();
    }
}
