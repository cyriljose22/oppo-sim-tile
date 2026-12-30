package android.service.quicksettings;
/** Compile-time only: signatures of public API 24-34 that the API 23 android.jar lacks. */
public class TileService extends android.app.Service {
    public android.os.IBinder onBind(android.content.Intent i) { return null; }
    public void onStartListening() { } public void onStopListening() { } public void onClick() { }
    public final boolean isLocked() { return false; }
    public final void unlockAndRun(Runnable r) { }
    public final Tile getQsTile() { return null; }
    public final void startActivityAndCollapse(android.content.Intent i) { }
    public final void startActivityAndCollapse(android.app.PendingIntent i) { }
}
