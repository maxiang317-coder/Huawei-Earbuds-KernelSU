package local.earbuds.ksu;

import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;

public final class BootReceiver extends BroadcastReceiver {
    @Override public void onReceive(Context context, Intent intent) {
        if (Intent.ACTION_BOOT_COMPLETED.equals(intent.getAction()) && EarbudsService.canMonitor(context)) {
            context.startForegroundService(new Intent(context, EarbudsService.class));
        }
    }
}
