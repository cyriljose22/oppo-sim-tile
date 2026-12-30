package app.simswitch;

import android.Manifest;
import android.content.Context;
import android.content.SharedPreferences;
import android.content.pm.PackageManager;
import android.os.Bundle;
import android.telephony.SubscriptionInfo;
import android.telephony.SubscriptionManager;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

/** The two chosen SIMs, the last known state, and whether a switch is running. */
final class Store {
    private static final long BUSY_LIMIT_MS = 200_000;

    static final class Sim {
        final int id;
        final String name;
        final boolean esim;
        Sim(int id, String name, boolean esim) { this.id = id; this.name = name; this.esim = esim; }
        String kind() { return esim ? "eSIM" : "Physical SIM"; }
    }

    private final Context context;
    private final SharedPreferences prefs;

    Store(Context context) {
        this.context = context.getApplicationContext() == null ? context : context.getApplicationContext();
        prefs = this.context.getSharedPreferences("sims", Context.MODE_PRIVATE);
    }

    // ---- chosen SIMs: which = 0 (A) or 1 (B) ----

    Sim sim(int which) {
        int id = prefs.getInt("id" + which, -1);
        return id < 0 ? null : new Sim(id, prefs.getString("name" + which, "SIM"), prefs.getBoolean("esim" + which, false));
    }

    boolean ready() { return sim(0) != null && sim(1) != null; }

    void choose(int which, Sim sim) {
        prefs.edit().putInt("id" + which, sim.id).putString("name" + which, sim.name)
                .putBoolean("esim" + which, sim.esim).apply();
    }

    // ---- state ----

    static List<Sim> list(Bundle status) {
        List<Sim> out = new ArrayList<>();
        int[] ids = status.getIntArray("ids");
        String[] names = status.getStringArray("names");
        boolean[] esim = status.getBooleanArray("esim");
        for (int i = 0; ids != null && i < ids.length; i++) out.add(new Sim(ids[i], names[i], esim[i]));
        return out;
    }

    void saveStatus(Bundle status) {
        int[] ids = status.getIntArray("ids");
        if (ids == null) return;
        boolean[] on = status.getBooleanArray("on");
        Set<String> active = new HashSet<>();
        for (int i = 0; i < ids.length; i++) if (on[i]) active.add(String.valueOf(ids[i]));
        saveState(active, status.getInt("data", -1));
        List<Sim> sims = list(status);
        for (int which = 0; which < 2; which++) {
            Sim chosen = sim(which);
            for (Sim s : sims) if (chosen != null && s.id == chosen.id) choose(which, s); // renamed
        }
        if (sim(0) == null && sim(1) == null && sims.size() >= 2) {
            Sim first = null, second = null; // default: the physical SIM is A, the eSIM is B
            for (Sim s : sims) if (first == null && !s.esim) first = s;
            if (first == null) first = sims.get(0);
            for (Sim s : sims) if (second == null && s.esim && s.id != first.id) second = s;
            for (Sim s : sims) if (second == null && s.id != first.id) second = s;
            choose(0, first);
            choose(1, second);
        }
    }

    void saveState(Set<String> active, int data) {
        prefs.edit().putStringSet("on", active).putInt("data", data).apply();
    }

    /** Picks up changes made in Android's own Settings, where the phone permission allows it. */
    void refreshFromSystem() {
        if (context.checkSelfPermission(Manifest.permission.READ_PHONE_STATE)
                != PackageManager.PERMISSION_GRANTED) return;
        try {
            SubscriptionManager manager = context.getSystemService(SubscriptionManager.class);
            List<SubscriptionInfo> infos = manager.getActiveSubscriptionInfoList();
            if (infos == null || infos.isEmpty()) return;
            Set<String> active = new HashSet<>();
            for (SubscriptionInfo info : infos) active.add(String.valueOf(info.getSubscriptionId()));
            int data = (Integer) SubscriptionManager.class.getMethod("getDefaultDataSubscriptionId").invoke(null);
            saveState(active, data);
        } catch (Exception ignored) {
            // Keep the last state that the privileged service reported.
        }
    }

    boolean on(Sim sim) {
        return prefs.getStringSet("on", new HashSet<String>()).contains(String.valueOf(sim.id));
    }

    boolean data(Sim sim) { return on(sim) && prefs.getInt("data", -1) == sim.id; }

    /** The SIM that a swap goes to: the one that is off, or the one without data if both are on. */
    int swapTarget() {
        boolean a = on(sim(0)), b = on(sim(1));
        if (a != b) return a ? 1 : 0;
        return data(sim(0)) ? 1 : 0;
    }

    // ---- progress ----

    void busy(String message) {
        prefs.edit().putLong("busy", System.currentTimeMillis()).putString("message", message).apply();
    }

    void done(String message) { prefs.edit().remove("busy").putString("message", message).apply(); }

    boolean busy() {
        long age = System.currentTimeMillis() - prefs.getLong("busy", 0);
        return age >= 0 && age < BUSY_LIMIT_MS;
    }

    String message() {
        if (!busy() && prefs.contains("busy")) return "No answer from Shizuku. Try again.";
        return prefs.getString("message", "");
    }
}
