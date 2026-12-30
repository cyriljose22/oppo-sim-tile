package app.simswitch;

import android.app.PendingIntent;
import android.content.Context;
import android.content.Intent;
import android.os.Bundle;
import android.os.Handler;
import android.os.IBinder;
import android.os.Looper;
import android.os.Process;
import android.system.Os;
import android.util.Log;
import java.io.InputStream;
import java.util.List;

/** Started by Shizuku with shell privileges. Does the switching, reports back, exits when idle. */
public class SwitchService extends ISwitch.Stub {
    static final int OP_ON = 1, OP_OFF = 2, OP_DATA = 3, OP_ONLY = 4;
    private static final String TAG = "SimSwitch";
    private static final long IDLE_EXIT_MS = 30_000;

    private final Context context;
    private final SimEngine engine;
    private final Handler main = new Handler(Looper.getMainLooper());
    private int jobs;
    private final Runnable exit = new Runnable() {
        @Override public void run() { System.exit(0); }
    };

    public SwitchService(Context context) {
        this.context = context;
        // With a rooted Shizuku this starts as root. Android's package checks expect the shell user.
        if (Process.myUid() == 0) {
            try {
                Os.setgid(2000);
                Os.setuid(2000);
            } catch (Exception e) {
                Log.w(TAG, "still root", e);
            }
        }
        engine = new SimEngine(new Services());
        idle();
    }

    @Override public void destroy() { System.exit(0); }

    @Override public Bundle status() {
        begin();
        Bundle out = new Bundle();
        try {
            synchronized (engine) { fill(out); }
        } catch (Throwable t) {
            Log.w(TAG, "status", t);
            out.putString("error", message(t));
        } finally {
            end();
        }
        return out;
    }

    private void fill(Bundle out) throws Exception {
        List<SimEngine.Sim> sims = engine.sims();
        int n = sims.size();
        int[] ids = new int[n];
        String[] names = new String[n];
        boolean[] esim = new boolean[n], on = new boolean[n];
        for (int i = 0; i < n; i++) {
            SimEngine.Sim s = sims.get(i);
            ids[i] = s.id;
            names[i] = s.name;
            esim[i] = s.embedded;
            on[i] = s.active;
        }
        out.putIntArray("ids", ids);
        out.putStringArray("names", names);
        out.putBooleanArray("esim", esim);
        out.putBooleanArray("on", on);
        out.putInt("data", engine.dataSub());
    }

    @Override public void run(final int op, final int a, final int b) {
        begin();
        new Thread(new Runnable() {
            @Override public void run() {
                Bundle state = new Bundle();
                String error = null;
                synchronized (engine) {
                    try {
                        if (op == OP_ON) engine.enable(a);
                        else if (op == OP_OFF) engine.disable(a);
                        else if (op == OP_DATA) engine.data(a);
                        else if (op == OP_ONLY) engine.only(a, b);
                    } catch (Throwable t) {
                        Log.w(TAG, "op " + op, t);
                        error = message(t);
                    }
                    try { fill(state); } catch (Throwable t) { Log.w(TAG, "state after op", t); }
                }
                report(error, state);
                end();
            }
        }).start();
    }

    /** A swap can outlive the app's process, so the result goes back as a broadcast that wakes it. */
    private void report(String error, Bundle state) {
        StringBuilder on = new StringBuilder();
        int[] ids = state.getIntArray("ids");
        boolean[] active = state.getBooleanArray("on");
        for (int i = 0; ids != null && i < ids.length; i++) {
            if (active[i]) on.append(on.length() == 0 ? "" : ",").append(ids[i]);
        }
        try {
            java.lang.Process p = new ProcessBuilder("am", "broadcast", "--user", "current", "-f", "0x10000000",
                    "-n", "app.simswitch/app.simswitch.DoneReceiver",
                    "--es", "error", error == null ? "none" : error,
                    "--es", "on", ids == null ? "unknown" : "ids:" + on,
                    "--ei", "data", String.valueOf(state.getInt("data", -1)))
                    .redirectErrorStream(true).start();
            p.getOutputStream().close();
            InputStream in = p.getInputStream();
            byte[] buffer = new byte[1024];
            while (in.read(buffer) >= 0) { /* drain */ }
            p.waitFor();
        } catch (Exception e) {
            Log.w(TAG, "report", e);
        }
    }

    private static String message(Throwable t) {
        if (t instanceof SimEngine.SwitchException) return t.getMessage();
        String detail = t.getMessage() == null ? "" : ": " + t.getMessage();
        String all = t.getClass().getSimpleName() + detail;
        return all.length() > 160 ? all.substring(0, 160) : all;
    }

    private synchronized void begin() {
        jobs++;
        main.removeCallbacks(exit);
    }

    private synchronized void end() {
        if (--jobs == 0) idle();
    }

    private void idle() {
        main.removeCallbacks(exit);
        main.postDelayed(exit, IDLE_EXIT_MS);
    }

    private final class Services implements SimEngine.Services {
        @Override public Object isub() throws Exception {
            return service("isub", "com.android.internal.telephony.ISub");
        }
        @Override public Object phone() throws Exception {
            return service("phone", "com.android.internal.telephony.ITelephony");
        }
        @Override public Object euicc() throws Exception {
            return service("econtroller", "com.android.internal.telephony.euicc.IEuiccController");
        }
        @Override public Object callback() throws Exception {
            return PendingIntent.getBroadcast(context.createPackageContext(SimEngine.SHELL, 0), 0,
                    new Intent("app.simswitch.ESIM_RESULT").setPackage(SimEngine.SHELL),
                    PendingIntent.FLAG_IMMUTABLE);
        }
        @Override public void sleep(long ms) throws InterruptedException { Thread.sleep(ms); }

        private Object service(String name, String type) throws Exception {
            IBinder binder = (IBinder) Class.forName("android.os.ServiceManager")
                    .getMethod("getService", String.class).invoke(null, name);
            if (binder == null) throw new SimEngine.SwitchException("This phone has no " + name + " service.");
            return Class.forName(type + "$Stub").getMethod("asInterface", IBinder.class).invoke(null, binder);
        }
    }
}
