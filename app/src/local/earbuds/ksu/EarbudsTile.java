package local.earbuds.ksu;

import android.app.PendingIntent;
import android.content.Intent;
import android.service.quicksettings.Tile;
import android.service.quicksettings.TileService;

public final class EarbudsTile extends TileService {
    private final Runnable refresh = this::updateTile;

    @Override public void onStartListening() {
        EarbudsService.observers.add(refresh);
        updateTile();
    }

    @Override public void onStopListening() {
        EarbudsService.observers.remove(refresh);
    }

    private void updateTile() {
        Tile tile = getQsTile();
        if (tile == null) return;
        EarbudsService monitor = EarbudsService.current;
        boolean connected = monitor != null && !monitor.devices().isEmpty();
        tile.setState(connected ? Tile.STATE_ACTIVE : Tile.STATE_INACTIVE);
        tile.setSubtitle(connected ? monitor.devices().get(0).model.label : "打开耳机面板");
        tile.updateTile();
    }

    @Override public void onClick() {
        Intent intent = new Intent(this, QuickPanelActivity.class).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
        PendingIntent panel = PendingIntent.getActivity(this, 0, intent,
                PendingIntent.FLAG_IMMUTABLE | PendingIntent.FLAG_UPDATE_CURRENT);
        startActivityAndCollapse(panel);
    }
}
