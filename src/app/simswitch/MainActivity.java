package app.simswitch;

import android.Manifest;
import android.app.Activity;
import android.app.AlertDialog;
import android.content.DialogInterface;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.net.Uri;
import android.os.Bundle;
import android.view.View;
import android.widget.Button;
import android.widget.TextView;
import java.util.List;
import rikka.shizuku.Shizuku;

/** Setup, and the same controls as the widget. */
public class MainActivity extends Activity {
    private static final int[] ROW = {R.id.row_a, R.id.row_b};
    private static final String SHIZUKU = "moe.shizuku.privileged.api";
    private Bundle status;
    private String error;
    private boolean loading;

    private final Runnable redraw = new Runnable() {
        @Override public void run() { draw(); }
    };
    private final Shizuku.OnBinderReceivedListener arrived = new Shizuku.OnBinderReceivedListener() {
        @Override public void onBinderReceived() { load(); }
    };
    private final Shizuku.OnBinderDeadListener died = new Shizuku.OnBinderDeadListener() {
        @Override public void onBinderDead() { draw(); }
    };
    private final Shizuku.OnRequestPermissionResultListener answered = new Shizuku.OnRequestPermissionResultListener() {
        @Override public void onRequestPermissionResult(int code, int result) { load(); }
    };

    @Override protected void onCreate(Bundle state) {
        super.onCreate(state);
        setContentView(R.layout.main);
        for (int i = 0; i < 2; i++) {
            final int which = i;
            View row = findViewById(ROW[i]);
            ((TextView) row.findViewById(R.id.letter)).setText(i == 0 ? "SIM A" : "SIM B");
            click(row.findViewById(R.id.change), new Runnable() { @Override public void run() { pick(which); } });
            act(row.findViewById(R.id.toggle), Actions.TOGGLE, i);
            act(row.findViewById(R.id.data), Actions.DATA, i);
            act(row.findViewById(R.id.only), Actions.ONLY, i);
        }
        click(findViewById(R.id.step), new Runnable() { @Override public void run() { nextStep(); } });
        click(findViewById(R.id.reload), new Runnable() { @Override public void run() { load(); } });
        Shizuku.addBinderReceivedListener(arrived);
        Shizuku.addBinderDeadListener(died);
        Shizuku.addRequestPermissionResultListener(answered);
        if (checkSelfPermission(Manifest.permission.READ_PHONE_STATE) != PackageManager.PERMISSION_GRANTED) {
            requestPermissions(new String[] {Manifest.permission.READ_PHONE_STATE}, 1);
        }
    }

    @Override protected void onStart() {
        super.onStart();
        Actions.LISTENERS.add(redraw);
        new Store(this).refreshFromSystem();
        load();
    }

    @Override protected void onStop() {
        Actions.LISTENERS.remove(redraw);
        super.onStop();
    }

    @Override protected void onDestroy() {
        Shizuku.removeBinderReceivedListener(arrived);
        Shizuku.removeBinderDeadListener(died);
        Shizuku.removeRequestPermissionResultListener(answered);
        super.onDestroy();
    }

    private void click(View view, final Runnable run) {
        view.setOnClickListener(new View.OnClickListener() { @Override public void onClick(View v) { run.run(); } });
    }

    private void act(View view, final String action, final int which) {
        click(view, new Runnable() {
            @Override public void run() {
                Actions.perform(getApplicationContext(), action, which, new Runnable() { @Override public void run() { } });
            }
        });
    }

    private void load() {
        draw();
        if (loading || !Actions.shizukuAllowed()) return;
        loading = true;
        draw();
        Actions.status(getApplicationContext(), new Actions.Result() {
            @Override public void done(Bundle result, String failure) {
                loading = false;
                error = failure;
                if (failure == null) status = result;
                Actions.changed(getApplicationContext());
            }
        });
    }

    private boolean shizukuInstalled() {
        try {
            getPackageManager().getPackageInfo(SHIZUKU, 0);
            return true;
        } catch (PackageManager.NameNotFoundException e) {
            return false;
        }
    }

    private void nextStep() {
        if (Actions.shizukuRunning()) {
            try {
                if (!Shizuku.shouldShowRequestPermissionRationale()) {
                    Shizuku.requestPermission(1);
                    return;
                }
            } catch (RuntimeException ignored) {
                // Fall through to the Shizuku app.
            }
        }
        Intent open = getPackageManager().getLaunchIntentForPackage(SHIZUKU);
        if (open == null) open = new Intent(Intent.ACTION_VIEW, Uri.parse("https://shizuku.rikka.app/download/"));
        try {
            startActivity(open);
        } catch (RuntimeException e) {
            Actions.toast(this, "Open the Shizuku app yourself.");
        }
    }

    private void pick(final int which) {
        if (status == null) {
            Actions.toast(this, "Finish the Shizuku step first.");
            return;
        }
        final List<Store.Sim> sims = Store.list(status);
        String[] labels = new String[sims.size()];
        for (int i = 0; i < labels.length; i++) labels[i] = sims.get(i).name + " (" + sims.get(i).kind() + ")";
        new AlertDialog.Builder(this).setTitle(which == 0 ? "SIM A" : "SIM B")
                .setItems(labels, new DialogInterface.OnClickListener() {
                    @Override public void onClick(DialogInterface dialog, int index) {
                        Store store = new Store(MainActivity.this);
                        Store.Sim now = sims.get(index), other = store.sim(1 - which), old = store.sim(which);
                        if (other != null && other.id == now.id && old != null) store.choose(1 - which, old);
                        store.choose(which, now);
                        Actions.changed(getApplicationContext());
                    }
                }).show();
    }

    private void draw() {
        Store store = new Store(this);
        boolean allowed = Actions.shizukuAllowed(), running = Actions.shizukuRunning();
        boolean busy = store.busy();
        findViewById(R.id.step_card).setVisibility(allowed ? View.GONE : View.VISIBLE);
        TextView hint = (TextView) findViewById(R.id.step_text);
        Button step = (Button) findViewById(R.id.step);
        if (running) {
            hint.setText("Allow SIM Switch to use Shizuku.");
            step.setText("Allow");
        } else if (shizukuInstalled()) {
            hint.setText("Shizuku is not running. Start it with Wireless debugging. It stops at every reboot.");
            step.setText("Open Shizuku");
        } else {
            hint.setText("Android only lets apps switch SIMs through Shizuku, a free app.");
            step.setText("Get Shizuku");
        }
        String message = busy ? store.message() : error != null ? error : store.message();
        if (loading && !busy) message = "Reading SIMs…";
        else if (message.isEmpty() && allowed && !store.ready() && status != null) message = "Fewer than two SIMs found.";
        TextView line = (TextView) findViewById(R.id.message);
        line.setText(message);
        for (int i = 0; i < 2; i++) {
            View row = findViewById(ROW[i]);
            Store.Sim sim = store.sim(i);
            ((TextView) row.findViewById(R.id.name)).setText(sim == null ? "Not chosen" : sim.name);
            boolean on = sim != null && store.on(sim), data = sim != null && store.data(sim);
            ((TextView) row.findViewById(R.id.kind)).setText(sim == null ? "" : sim.kind() + (on ? " · On" : " · Off")
                    + (data ? " · Data" : ""));
            boolean usable = store.ready() && allowed && !busy;
            button(row, R.id.toggle, on ? "Turn off" : "Turn on", usable);
            button(row, R.id.data, "Use for data", usable && on && !data);
            button(row, R.id.only, "Use only this", usable);
        }
    }

    private void button(View row, int id, String text, boolean enabled) {
        Button b = (Button) row.findViewById(id);
        b.setText(text);
        b.setEnabled(enabled);
        b.setAlpha(enabled ? 1f : 0.4f);
    }
}
