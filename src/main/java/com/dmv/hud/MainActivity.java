package com.dmv.hud;

import android.Manifest;
import android.annotation.SuppressLint;
import android.app.Activity;
import android.bluetooth.*;
import android.bluetooth.le.*;
import android.content.pm.PackageManager;
import android.location.*;
import android.os.*;
import android.view.*;
import android.widget.*;
import java.util.*;

@SuppressLint("MissingPermission")
public class MainActivity extends Activity {
    static final UUID SERVICE = UUID.fromString("6E400001-B5A3-F393-E0A9-E50E24DCCA9E");
    static final UUID RX = UUID.fromString("6E400002-B5A3-F393-E0A9-E50E24DCCA9E");

    final Handler h = new Handler(Looper.getMainLooper());
    TextView status, speedText;
    BluetoothLeScanner scanner;
    BluetoothGatt gatt;
    BluetoothGattCharacteristic rx;
    boolean wanted, scanning;
    float speed;
    long fixAt, testUntil;

    @Override
    protected void onCreate(Bundle b) {
        super.onCreate(b);
        getWindow().addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
        LinearLayout root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setGravity(Gravity.CENTER);
        root.setPadding(48, 48, 48, 48);
        status = text(root, "Chưa kết nối", 22);
        speedText = text(root, "-- km/h", 56);
        button(root, "KẾT NỐI", v -> start());
        button(root, "NGẮT", v -> stop());
        button(root, "TEST 45 km/h", v -> testUntil = SystemClock.elapsedRealtime() + 5000);
        setContentView(root);
        h.post(tick);
    }

    TextView text(LinearLayout p, String s, int size) {
        TextView t = new TextView(this);
        t.setText(s);
        t.setTextSize(size);
        t.setGravity(Gravity.CENTER);
        p.addView(t);
        return t;
    }

    void button(LinearLayout p, String s, View.OnClickListener l) {
        Button btn = new Button(this);
        btn.setText(s);
        btn.setOnClickListener(l);
        p.addView(btn);
    }

    void start() {
        List<String> need = new ArrayList<>();
        need.add(Manifest.permission.ACCESS_FINE_LOCATION);
        need.add(Manifest.permission.ACCESS_COARSE_LOCATION);
        if (Build.VERSION.SDK_INT >= 31) {
            need.add(Manifest.permission.BLUETOOTH_SCAN);
            need.add(Manifest.permission.BLUETOOTH_CONNECT);
        }
        for (String p : need) {
            if (checkSelfPermission(p) != PackageManager.PERMISSION_GRANTED) {
                status.setText("Cấp quyền (chọn vị trí chính xác) rồi bấm KẾT NỐI lại");
                requestPermissions(need.toArray(new String[0]), 1);
                return;
            }
        }
        BluetoothAdapter a = getSystemService(BluetoothManager.class).getAdapter();
        if (a == null || !a.isEnabled()) {
            status.setText("Hãy bật Bluetooth");
            return;
        }
        stop();
        wanted = true;
        scanner = a.getBluetoothLeScanner();
        LocationManager lm = getSystemService(LocationManager.class);
        if (lm.getAllProviders().contains(LocationManager.GPS_PROVIDER))
            lm.requestLocationUpdates(LocationManager.GPS_PROVIDER, 500, 0, gps);
        scan();
    }

    void scan() {
        if (!wanted || scanning || scanner == null) return;
        scanning = true;
        status.setText("Đang tìm DMV-HUD...");
        ScanFilter f = new ScanFilter.Builder().setServiceUuid(new ParcelUuid(SERVICE)).build();
        ScanSettings s = new ScanSettings.Builder().setScanMode(ScanSettings.SCAN_MODE_LOW_LATENCY).build();
        scanner.startScan(Collections.singletonList(f), s, found);
    }

    void stopScan() {
        if (scanning && scanner != null) scanner.stopScan(found);
        scanning = false;
    }

    void stop() {
        wanted = false;
        stopScan();
        if (gatt != null) gatt.close();
        gatt = null;
        rx = null;
        getSystemService(LocationManager.class).removeUpdates(gps);
        status.setText("Chưa kết nối");
    }

    final ScanCallback found = new ScanCallback() {
        @Override
        public void onScanResult(int type, ScanResult r) {
            if (!scanning) return;
            stopScan();
            status.setText("Đang kết nối...");
            gatt = r.getDevice().connectGatt(MainActivity.this, false, events, BluetoothDevice.TRANSPORT_LE);
        }
    };

    final BluetoothGattCallback events = new BluetoothGattCallback() {
        @Override
        public void onConnectionStateChange(BluetoothGatt g, int code, int state) {
            h.post(() -> {
                if (g != gatt) return;
                if (state == BluetoothProfile.STATE_CONNECTED) {
                    g.requestMtu(185);
                } else if (state == BluetoothProfile.STATE_DISCONNECTED) {
                    g.close();
                    gatt = null;
                    rx = null;
                    status.setText("Mất kết nối, thử lại...");
                    h.postDelayed(() -> scan(), 2000);
                }
            });
        }

        @Override
        public void onMtuChanged(BluetoothGatt g, int mtu, int code) {
            g.discoverServices();
        }

        @Override
        public void onServicesDiscovered(BluetoothGatt g, int code) {
            h.post(() -> {
                if (g != gatt) return;
                BluetoothGattService s = g.getService(SERVICE);
                rx = s == null ? null : s.getCharacteristic(RX);
                status.setText(rx != null ? "Đã kết nối DMV-HUD" : "Không thấy dịch vụ HUD");
            });
        }
    };

    final LocationListener gps = new LocationListener() {
        @Override
        public void onLocationChanged(Location l) {
            if (!l.hasSpeed()) return;
            speed = l.getSpeed() * 3.6f;
            if (speed < 2) speed = 0;
            fixAt = SystemClock.elapsedRealtime();
        }
        @Override public void onStatusChanged(String p, int s, Bundle e) {}
        @Override public void onProviderEnabled(String p) {}
        @Override public void onProviderDisabled(String p) {}
    };

    final Runnable tick = new Runnable() {
        @Override
        public void run() {
            long now = SystemClock.elapsedRealtime();
            boolean test = now < testUntil;
            boolean fresh = fixAt != 0 && now - fixAt < 3000;
            float v = test ? 45 : speed;
            speedText.setText(test || fresh ? Math.round(v) + " km/h" : "-- km/h");
            if (gatt != null && rx != null && (test || fresh)) {
                rx.setWriteType(BluetoothGattCharacteristic.WRITE_TYPE_NO_RESPONSE);
                rx.setValue(String.format(Locale.US, "SPD:%.1f", v).getBytes());
                gatt.writeCharacteristic(rx);
            }
            h.postDelayed(this, 1000);
        }
    };

    @Override
    protected void onDestroy() {
        stop();
        h.removeCallbacksAndMessages(null);
        super.onDestroy();
    }
}
