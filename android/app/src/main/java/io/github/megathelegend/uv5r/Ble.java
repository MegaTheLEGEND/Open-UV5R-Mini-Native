package io.github.megathelegend.uv5r;

import android.annotation.SuppressLint;
import android.bluetooth.BluetoothAdapter;
import android.bluetooth.BluetoothDevice;
import android.bluetooth.BluetoothGatt;
import android.bluetooth.BluetoothGattCallback;
import android.bluetooth.BluetoothGattCharacteristic;
import android.bluetooth.BluetoothGattDescriptor;
import android.bluetooth.BluetoothGattService;
import android.bluetooth.BluetoothManager;
import android.bluetooth.BluetoothProfile;
import android.content.Context;
import android.os.Build;
import android.os.Handler;
import android.os.Looper;

import java.util.ArrayDeque;
import java.util.UUID;

/**
 * The one link to a radio. It belongs to the process, not to the screen. Everything runs on the main thread,
 * and Android allows one GATT operation at a time, so they queue.
 */
@SuppressLint("MissingPermission")   // MainActivity asks before anything comes here
final class Ble {
    interface Done { void done(String error); }

    interface Listener {
        void value(String device, String service, String chr, byte[] data);
        void gone(String device);
    }

    private static final UUID CCCD = UUID.fromString("00002902-0000-1000-8000-00805f9b34fb");
    private static final long TIMEOUT_MS = 15000;

    private static Ble instance;

    static Ble get(Context context) {
        if (instance == null) instance = new Ble(context.getApplicationContext());
        return instance;
    }

    private interface Op { boolean start(); }

    private static final class Job {
        final Op op;
        final Done done;
        Job(Op op, Done done) { this.op = op; this.done = done; }
    }

    private final Context context;
    private final Handler main = new Handler(Looper.getMainLooper());
    private final ArrayDeque<Job> queue = new ArrayDeque<>();
    private Job running;
    private BluetoothGatt gatt;
    private boolean ready;
    Listener listener;

    private Ble(Context context) { this.context = context; }

    private final Runnable timeout = () -> drop(Lang.t("the radio did not answer"));

    private void add(Op op, Done done) {
        queue.add(new Job(op, done));
        next();
    }

    private void next() {
        if (running != null || queue.isEmpty()) return;
        running = queue.poll();
        main.postDelayed(timeout, TIMEOUT_MS);
        if (!running.op.start()) finish("Bluetooth refused");
    }

    private void finish(String error) {
        Job job = running;
        if (job == null) return;
        running = null;
        main.removeCallbacks(timeout);
        job.done.done(error);
        next();
    }

    void connect(String address, Done done) {
        add(() -> {
            if (ready && gatt.getDevice().getAddress().equals(address)) {
                main.post(() -> finish(null));
                return true;
            }
            close();
            BluetoothAdapter adapter = context.getSystemService(BluetoothManager.class).getAdapter();
            if (adapter == null || !adapter.isEnabled()) return false;
            gatt = adapter.getRemoteDevice(address).connectGatt(context, false, callback, BluetoothDevice.TRANSPORT_LE);
            return gatt != null;
        }, done);
    }

    private BluetoothGattCharacteristic chr(String service, String uuid) {
        BluetoothGattService s = ready ? gatt.getService(UUID.fromString(service)) : null;
        return s == null || uuid == null ? null : s.getCharacteristic(UUID.fromString(uuid));
    }

    /** Is the service (and the characteristic, unless null) there? */
    boolean has(String service, String uuid) {
        if (!ready || gatt.getService(UUID.fromString(service)) == null) return false;
        return uuid == null || chr(service, uuid) != null;
    }

    @SuppressWarnings("deprecation")
    void notify(String service, String uuid, Done done) {
        add(() -> {
            BluetoothGattCharacteristic c = chr(service, uuid);
            if (c == null || !gatt.setCharacteristicNotification(c, true)) return false;
            BluetoothGattDescriptor d = c.getDescriptor(CCCD);
            if (d == null) return false;
            if (Build.VERSION.SDK_INT >= 33)
                return gatt.writeDescriptor(d, BluetoothGattDescriptor.ENABLE_NOTIFICATION_VALUE) == 0;
            d.setValue(BluetoothGattDescriptor.ENABLE_NOTIFICATION_VALUE);
            return gatt.writeDescriptor(d);
        }, done);
    }

    @SuppressWarnings("deprecation")
    void write(String service, String uuid, byte[] data, boolean response, Done done) {
        add(() -> {
            BluetoothGattCharacteristic c = chr(service, uuid);
            if (c == null) return false;
            int type = response ? BluetoothGattCharacteristic.WRITE_TYPE_DEFAULT
                    : BluetoothGattCharacteristic.WRITE_TYPE_NO_RESPONSE;
            if (Build.VERSION.SDK_INT >= 33) return gatt.writeCharacteristic(c, data, type) == 0;
            c.setWriteType(type);
            c.setValue(data);
            return gatt.writeCharacteristic(c);
        }, done);
    }

    /** Closes the link and fails what was waiting. The listener is not told: the caller asked for this. */
    void close() {
        ready = false;
        if (gatt != null) {
            gatt.disconnect();
            gatt.close();
            gatt = null;
        }
    }

    void disconnect() {
        close();
        fail("disconnected");
    }

    private void fail(String error) {
        main.removeCallbacks(timeout);
        Job job = running;
        running = null;
        if (job != null) job.done.done(error);
        while (!queue.isEmpty()) queue.poll().done.done(error);
    }

    private void drop(String error) {
        String address = ready ? gatt.getDevice().getAddress() : null;
        close();
        fail(error);
        if (address != null && listener != null) listener.gone(address);
    }

    private final BluetoothGattCallback callback = new BluetoothGattCallback() {
        // the callbacks come on a Bluetooth thread; one from a link already closed is ignored
        private void on(BluetoothGatt g, Runnable r) {
            main.post(() -> { if (g == gatt) r.run(); });
        }

        @Override public void onConnectionStateChange(BluetoothGatt g, int status, int state) {
            on(g, () -> {
                if (state == BluetoothProfile.STATE_CONNECTED && status == BluetoothGatt.GATT_SUCCESS) {
                    if (!g.discoverServices()) drop("no services");
                } else if (state == BluetoothProfile.STATE_DISCONNECTED) {
                    drop("the link closed (" + status + ")");
                }
            });
        }

        @Override public void onServicesDiscovered(BluetoothGatt g, int status) {
            on(g, () -> {
                ready = status == BluetoothGatt.GATT_SUCCESS;
                if (ready) finish(null); else drop("no services (" + status + ")");
            });
        }

        @Override public void onDescriptorWrite(BluetoothGatt g, BluetoothGattDescriptor d, int status) {
            on(g, () -> finish(status == BluetoothGatt.GATT_SUCCESS ? null : "notify failed (" + status + ")"));
        }

        @Override public void onCharacteristicWrite(BluetoothGatt g, BluetoothGattCharacteristic c, int status) {
            on(g, () -> finish(status == BluetoothGatt.GATT_SUCCESS ? null : "write failed (" + status + ")"));
        }

        @Override @SuppressWarnings("deprecation")
        public void onCharacteristicChanged(BluetoothGatt g, BluetoothGattCharacteristic c) {
            if (Build.VERSION.SDK_INT >= 33) return;   // the other one is called
            changed(g, c, c.getValue().clone());
        }

        @Override public void onCharacteristicChanged(BluetoothGatt g, BluetoothGattCharacteristic c, byte[] value) {
            changed(g, c, value.clone());
        }

        private void changed(BluetoothGatt g, BluetoothGattCharacteristic c, byte[] value) {
            on(g, () -> {
                if (listener != null) listener.value(g.getDevice().getAddress(),
                        c.getService().getUuid().toString(), c.getUuid().toString(), value);
            });
        }
    };
}
