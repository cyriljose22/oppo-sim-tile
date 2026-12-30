package app.simswitch;

import android.app.PendingIntent;
import android.content.Intent;
import android.os.Build;
import android.service.quicksettings.Tile;
import android.service.quicksettings.TileService;

/** Quick Settings tiles: SIM A, SIM B, Data SIM, Swap SIMs. */
public final class Tiles {
    private Tiles() { }

    abstract static class Base extends TileService {
        private final Runnable redraw = new Runnable() {
            @Override public void run() { draw(); }
        };

        abstract String action();
        abstract int which();
        abstract void fill(Tile tile, Store store);

        @Override public void onStartListening() {
            new Store(this).refreshFromSystem();
            Actions.LISTENERS.addIfAbsent(redraw);
            draw();
        }

        @Override public void onStopListening() { Actions.LISTENERS.remove(redraw); }

        @Override public void onDestroy() {
            Actions.LISTENERS.remove(redraw);
            super.onDestroy();
        }

        /** A locked phone asks for the unlock first, so a thief can't take it off the network here. */
        @Override public void onClick() {
            if (!isLocked()) {
                go();
                return;
            }
            unlockAndRun(new Runnable() {
                @Override public void run() { go(); }
            });
        }

        @SuppressWarnings("deprecation")
        private void go() {
            if (new Store(this).ready()) {
                Actions.perform(getApplicationContext(), action(), which(), new Runnable() {
                    @Override public void run() { }
                });
                return;
            }
            Intent intent = new Intent(this, MainActivity.class).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
            if (Build.VERSION.SDK_INT >= 34) {
                startActivityAndCollapse(PendingIntent.getActivity(this, 0, intent, PendingIntent.FLAG_IMMUTABLE));
            } else {
                startActivityAndCollapse(intent);
            }
        }

        private void draw() {
            Tile tile = getQsTile();
            if (tile == null) return;
            Store store = new Store(this);
            if (store.ready()) {
                fill(tile, store);
                if (store.busy()) subtitle(tile, "Switching…");
            } else {
                tile.setState(Tile.STATE_INACTIVE);
                subtitle(tile, "Tap to set up");
            }
            tile.updateTile();
        }

        static void subtitle(Tile tile, String text) {
            if (Build.VERSION.SDK_INT >= 29) tile.setSubtitle(text);
        }
    }

    abstract static class Toggle extends Base {
        @Override String action() { return Actions.TOGGLE; }
        @Override void fill(Tile tile, Store store) {
            Store.Sim sim = store.sim(which());
            boolean on = store.on(sim);
            tile.setLabel(sim.name);
            tile.setState(on ? Tile.STATE_ACTIVE : Tile.STATE_INACTIVE);
            subtitle(tile, on ? (store.data(sim) ? "On · Data" : "On") : "Off");
        }
    }

    public static class A extends Toggle { @Override int which() { return 0; } }

    public static class B extends Toggle { @Override int which() { return 1; } }

    public static class Data extends Base {
        @Override String action() { return Actions.DATA_NEXT; }
        @Override int which() { return 0; }
        @Override void fill(Tile tile, Store store) {
            Store.Sim a = store.sim(0), b = store.sim(1);
            tile.setLabel("Data SIM");
            tile.setState(store.on(a) && store.on(b) ? Tile.STATE_ACTIVE : Tile.STATE_INACTIVE);
            subtitle(tile, store.data(a) ? a.name : store.data(b) ? b.name : "Other SIM");
        }
    }

    public static class Swap extends Base {
        @Override String action() { return Actions.SWAP; }
        @Override int which() { return 0; }
        @Override void fill(Tile tile, Store store) {
            tile.setLabel("Swap SIMs");
            tile.setState(Tile.STATE_INACTIVE);
            subtitle(tile, "To " + store.sim(store.swapTarget()).name);
        }
    }
}
