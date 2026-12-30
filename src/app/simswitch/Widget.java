package app.simswitch;

import android.app.PendingIntent;
import android.appwidget.AppWidgetManager;
import android.appwidget.AppWidgetProvider;
import android.content.ComponentName;
import android.content.Context;
import android.content.Intent;
import android.net.Uri;
import android.view.View;
import android.widget.RemoteViews;

/** Home screen widget: on/off, data and preset for each of the two SIMs. */
public class Widget extends AppWidgetProvider {
    static final String TAP = "app.simswitch.TAP";
    private static final int[] NAME = {R.id.name_a, R.id.name_b}, STATE = {R.id.state_a, R.id.state_b},
            TOGGLE = {R.id.toggle_a, R.id.toggle_b}, DATA = {R.id.data_a, R.id.data_b},
            ONLY = {R.id.only_a, R.id.only_b},
            TOGGLE_ON = {R.id.toggle_a_on, R.id.toggle_b_on}, DATA_ON = {R.id.data_a_on, R.id.data_b_on},
            ONLY_ON = {R.id.only_a_on, R.id.only_b_on};

    @Override public void onUpdate(Context context, AppWidgetManager manager, int[] ids) {
        new Store(context).refreshFromSystem();
        update(context);
    }

    @Override public void onReceive(Context context, Intent intent) {
        if (!TAP.equals(intent.getAction())) {
            super.onReceive(context, intent);
            return;
        }
        final PendingResult pending = goAsync();
        Actions.perform(context, intent.getStringExtra("do"), intent.getIntExtra("sim", 0), new Runnable() {
            private boolean finished;
            @Override public void run() {
                if (!finished) pending.finish();
                finished = true;
            }
        });
    }

    static void update(Context context) {
        AppWidgetManager manager = AppWidgetManager.getInstance(context);
        ComponentName me = new ComponentName(context, Widget.class);
        if (manager == null || manager.getAppWidgetIds(me).length == 0) return;
        manager.updateAppWidget(me, views(context));
    }

    static RemoteViews views(Context context) {
        Store store = new Store(context);
        RemoteViews v = new RemoteViews(context.getPackageName(), R.layout.widget);
        boolean ready = store.ready();
        PendingIntent open = PendingIntent.getActivity(context, 0, new Intent(context, MainActivity.class),
                PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE);
        v.setViewVisibility(R.id.rows, ready ? View.VISIBLE : View.GONE);
        v.setViewVisibility(R.id.setup, ready ? View.GONE : View.VISIBLE);
        v.setOnClickPendingIntent(R.id.setup, open);
        v.setOnClickPendingIntent(R.id.title, open);
        v.setOnClickPendingIntent(R.id.refresh, tap(context, Actions.REFRESH, 0));
        String message = store.message();
        v.setTextViewText(R.id.title, message.isEmpty() ? "SIM Switch" : message);
        if (!ready) return v;
        for (int i = 0; i < 2; i++) {
            Store.Sim sim = store.sim(i);
            boolean on = store.on(sim), data = store.data(sim), alone = on && data && !store.on(store.sim(1 - i));
            v.setTextViewText(NAME[i], sim.name);
            v.setTextViewText(STATE[i], sim.kind() + (data ? " · Data" : ""));
            button(v, TOGGLE[i], TOGGLE_ON[i], on, tap(context, Actions.TOGGLE, i),
                    sim.name + (on ? " is on. Turn off." : " is off. Turn on."));
            button(v, DATA[i], DATA_ON[i], data, tap(context, Actions.DATA, i),
                    data ? sim.name + " has data" : "Use " + sim.name + " for data");
            button(v, ONLY[i], ONLY_ON[i], alone, tap(context, Actions.ONLY, i), "Use only " + sim.name);
        }
        return v;
    }

    /** Each button exists twice, lit and unlit, so its colors follow dark mode without a redraw. */
    private static void button(RemoteViews v, int off, int on, boolean lit, PendingIntent tap, String description) {
        v.setViewVisibility(off, lit ? View.GONE : View.VISIBLE);
        v.setViewVisibility(on, lit ? View.VISIBLE : View.GONE);
        int shown = lit ? on : off;
        v.setContentDescription(shown, description);
        v.setOnClickPendingIntent(shown, tap);
    }

    private static PendingIntent tap(Context context, String action, int sim) {
        Intent intent = new Intent(context, Widget.class).setAction(TAP).addFlags(Intent.FLAG_RECEIVER_FOREGROUND)
                .setData(Uri.parse("simswitch:" + action + "/" + sim)).putExtra("do", action).putExtra("sim", sim);
        return PendingIntent.getBroadcast(context, 0, intent,
                PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE);
    }
}
