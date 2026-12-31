package io.github.megathelegend.uv5r;

import android.annotation.SuppressLint;
import android.app.Activity;
import android.app.AlertDialog;
import android.bluetooth.BluetoothAdapter;
import android.bluetooth.BluetoothDevice;
import android.bluetooth.BluetoothManager;
import android.bluetooth.le.BluetoothLeScanner;
import android.bluetooth.le.ScanCallback;
import android.bluetooth.le.ScanResult;
import android.bluetooth.le.ScanSettings;
import android.os.ParcelUuid;
import android.widget.ArrayAdapter;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.UUID;

/** The list of radios in range, as a browser shows for requestDevice(). */
@SuppressLint("MissingPermission")
final class Chooser {
    interface Picked { void picked(BluetoothDevice device, String name); }   // null: cancelled

    static void show(Activity activity, List<String> services, Picked picked) {
        BluetoothAdapter adapter = activity.getSystemService(BluetoothManager.class).getAdapter();
        BluetoothLeScanner scanner = adapter == null ? null : adapter.getBluetoothLeScanner();
        if (scanner == null) {
            new AlertDialog.Builder(activity).setMessage(Lang.t("Turn Bluetooth on, then press Connect again."))
                    .setPositiveButton(Lang.t("OK"), null).show();
            picked.picked(null, null);
            return;
        }
        LinkedHashMap<String, ScanResult> seen = new LinkedHashMap<>();
        List<ScanResult> rows = new ArrayList<>();
        ArrayAdapter<String> list = new ArrayAdapter<>(activity, android.R.layout.simple_list_item_1);
        boolean[] all = { services.isEmpty() };
        boolean[] answered = { false };
        Runnable fill = () -> {
            list.setNotifyOnChange(false);
            list.clear();
            rows.clear();
            for (ScanResult r : seen.values()) {
                if (!all[0] && !offers(r, services)) continue;
                rows.add(r);
                list.add(("(no name)".equals(name(r)) ? Lang.t("(no name)") : name(r)) + "\n" + r.getDevice().getAddress());
            }
            list.notifyDataSetChanged();
        };
        ScanCallback callback = new ScanCallback() {
            @Override public void onScanResult(int type, ScanResult result) {
                boolean fresh = seen.put(result.getDevice().getAddress(), result) == null;
                if (fresh) fill.run();
            }
        };
        AlertDialog dialog = new AlertDialog.Builder(activity)
                .setTitle(Lang.t("Looking for radios"))
                .setAdapter(list, (d, which) -> {
                    answered[0] = true;
                    ScanResult r = rows.get(which);
                    picked.picked(r.getDevice(), name(r));
                })
                .setNegativeButton(Lang.t("Cancel"), null)
                .setNeutralButton(Lang.t("Show all"), null)
                .setOnDismissListener(d -> {
                    scanner.stopScan(callback);
                    if (!answered[0]) picked.picked(null, null);
                })
                .show();
        dialog.getButton(AlertDialog.BUTTON_NEUTRAL).setOnClickListener(v -> {
            all[0] = true;
            v.setEnabled(false);
            fill.run();
        });
        scanner.startScan(null, new ScanSettings.Builder().setScanMode(ScanSettings.SCAN_MODE_LOW_LATENCY).build(), callback);
    }

    private static String name(ScanResult r) {
        String n = r.getScanRecord() == null ? null : r.getScanRecord().getDeviceName();
        if (n == null) n = r.getDevice().getName();
        return n == null ? "(no name)" : n;
    }

    private static boolean offers(ScanResult r, List<String> services) {
        if (r.getScanRecord() == null || r.getScanRecord().getServiceUuids() == null) return false;
        for (ParcelUuid u : r.getScanRecord().getServiceUuids())
            for (String s : services)
                if (u.getUuid().equals(UUID.fromString(s))) return true;
        return false;
    }
}
