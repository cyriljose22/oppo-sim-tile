package app.simswitch;

import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import java.util.HashSet;
import java.util.Set;

/** Gets the result from SwitchService. The manifest lets only the shell user and the system send it. */
public class DoneReceiver extends BroadcastReceiver {
    @Override public void onReceive(Context context, Intent intent) {
        Store store = new Store(context);
        String on = intent.getStringExtra("on"), error = intent.getStringExtra("error");
        if (on != null && on.startsWith("ids:")) {
            Set<String> ids = new HashSet<>();
            for (String id : on.substring(4).split(",")) if (!id.isEmpty()) ids.add(id);
            store.saveState(ids, intent.getIntExtra("data", -1));
        }
        boolean failed = error != null && !"none".equals(error);
        store.done(failed ? error : "");
        Actions.toast(context, failed ? error : "Done");
        Actions.changed(context);
    }
}
