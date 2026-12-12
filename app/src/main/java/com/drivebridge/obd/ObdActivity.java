package com.drivebridge.obd;

import android.app.Activity;
import android.content.SharedPreferences;
import android.content.pm.PackageManager;
import android.os.Build;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.os.SystemClock;
import android.text.InputType;
import android.view.View;
import android.widget.Button;
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;

import java.io.IOException;
import java.net.Socket;
import java.util.EnumMap;
import java.util.Map;

/** Standalone diagnostics with one user-started foreground session. */
public final class ObdActivity extends Activity {
    private static final int LOCAL_NETWORK_REQUEST = 14;
    private static final String LOCAL_NETWORK = "android.permission.ACCESS_LOCAL_NETWORK";
    private static final long FRESH_MS = 3500;
    private static final long POLL_DELAY_MS = 1250;

    private final Handler main = new Handler(Looper.getMainLooper());
    private final Map<Elm327.Sensor, TextView> meters = new EnumMap<>(Elm327.Sensor.class);
    private final Runnable expire = () -> showMissing(R.string.obd_waiting);
    private SharedPreferences adapter;
    private EditText ip;
    private EditText port;
    private Button action;
    private TextView status;
    private Connection connection;
    private boolean visible;

    @Override protected void onCreate(Bundle state) {
        super.onCreate(state);
        adapter = getSharedPreferences("obd_adapter", MODE_PRIVATE);

        ScrollView scroll = new ScrollView(this);
        scroll.setBackground(ObdUi.workspaceBackdrop(this));
        scroll.setFitsSystemWindows(true);
        scroll.setFillViewport(true);
        LinearLayout content = new LinearLayout(this);
        content.setOrientation(LinearLayout.VERTICAL);
        int padding = ObdUi.dp(this, 20);
        content.setPadding(padding, padding, padding, padding);
        scroll.addView(content, new ScrollView.LayoutParams(-1, -2));

        content.addView(ObdUi.text(this, getString(R.string.app_name), 26, true, R.color.text));
        content.addView(ObdUi.text(this, getString(R.string.obd_intro), 14, false, R.color.text_muted));
        ip = field(content, R.string.obd_ip, adapter.getString("ip", "192.168.0.10"),
                InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_VARIATION_URI);
        port = field(content, R.string.obd_port, adapter.getString("port", "35000"),
                InputType.TYPE_CLASS_NUMBER);

        action = new Button(this);
        action.setAllCaps(false);
        action.setOnClickListener(v -> {
            if (connection == null) connect();
            else disconnect();
        });
        content.addView(action);
        status = ObdUi.text(this, "", 14, false, R.color.text_muted);
        status.setAccessibilityLiveRegion(View.ACCESSIBILITY_LIVE_REGION_POLITE);
        content.addView(status);

        LinearLayout readings = new LinearLayout(this);
        readings.setOrientation(LinearLayout.VERTICAL);
        int inset = ObdUi.dp(this, 14);
        readings.setPadding(inset, inset, inset, inset);
        readings.setBackground(ObdUi.glass(this, 18));
        LinearLayout.LayoutParams layout = new LinearLayout.LayoutParams(-1, -2);
        layout.topMargin = inset;
        content.addView(readings, layout);
        for (Elm327.Sensor sensor : Elm327.Sensor.values()) {
            TextView reading = ObdUi.text(this, "", 18, true, R.color.text);
            reading.setPadding(0, inset / 2, 0, inset / 2);
            readings.addView(reading, new LinearLayout.LayoutParams(-1, -2));
            meters.put(sensor, reading);
        }
        content.setFocusableInTouchMode(true);
        content.requestFocus();
        setContentView(scroll);
        showMissing(R.string.obd_idle);
        updateControls();
    }

    private EditText field(LinearLayout content, int label, String value, int inputType) {
        EditText input = new EditText(this);
        input.setId(View.generateViewId());
        input.setSingleLine();
        input.setInputType(inputType);
        input.setText(value);
        TextView caption = ObdUi.text(this, getString(label), 14, false, R.color.text);
        caption.setLabelFor(input.getId());
        caption.setPadding(0, ObdUi.dp(this, 12), 0, 0);
        content.addView(caption);
        content.addView(input, new LinearLayout.LayoutParams(-1, -2));
        return input;
    }

    @Override protected void onStart() {
        super.onStart();
        visible = true;
    }

    @Override protected void onStop() {
        visible = false;
        disconnect();
        super.onStop();
    }

    private void connect() {
        if (!visible || connection != null) return;
        ObdEndpoint endpoint;
        try {
            endpoint = ObdEndpoint.parse(ip.getText().toString(), port.getText().toString());
        } catch (IllegalArgumentException invalid) {
            showMissing(R.string.obd_invalid_endpoint);
            return;
        }
        if (Build.VERSION.SDK_INT >= 37 && checkSelfPermission(LOCAL_NETWORK) != PackageManager.PERMISSION_GRANTED) {
            requestPermissions(new String[]{LOCAL_NETWORK}, LOCAL_NETWORK_REQUEST);
            return;
        }
        adapter.edit().putString("ip", endpoint.address().getHostAddress())
                .putString("port", Integer.toString(endpoint.port())).apply();
        var keyboard = getSystemService(android.view.inputmethod.InputMethodManager.class);
        if (keyboard != null) keyboard.hideSoftInputFromWindow(ip.getWindowToken(), 0);
        ip.clearFocus();
        port.clearFocus();
        connection = new Connection(endpoint);
        showMissing(R.string.obd_connecting);
        updateControls();
        connection.worker.start();
    }

    @Override public void onRequestPermissionsResult(int requestCode, String[] permissions, int[] grants) {
        super.onRequestPermissionsResult(requestCode, permissions, grants);
        if (requestCode != LOCAL_NETWORK_REQUEST) return;
        if (grants.length == 1 && grants[0] == PackageManager.PERMISSION_GRANTED) connect();
        else showMissing(R.string.obd_permission);
    }

    private void disconnect() {
        main.removeCallbacks(expire);
        if (connection == null || connection.cancelled) return;
        connection.cancelled = true;
        connection.close();
        connection.worker.interrupt();
        showMissing(R.string.obd_disconnected);
        updateControls();
    }

    private void updateControls() {
        boolean idle = connection == null;
        ip.setEnabled(idle);
        port.setEnabled(idle);
        action.setEnabled(idle || !connection.cancelled);
        action.setText(idle ? R.string.obd_connect : R.string.obd_disconnect);
    }

    private void showMissing(int message) {
        status.setText(message);
        showValues(Map.of());
    }

    private void showValues(Map<Elm327.Sensor, Double> values) {
        meters.forEach((sensor, view) -> {
            Double value = values.get(sensor);
            int label = switch (sensor) {
                case SPEED -> R.string.obd_speed;
                case RPM -> R.string.obd_rpm;
                case COOLANT -> R.string.obd_coolant;
                case THROTTLE -> R.string.obd_throttle;
            };
            int units = switch (sensor) {
                case SPEED -> R.string.obd_kmh;
                case RPM -> R.string.obd_rpm_value;
                case COOLANT -> R.string.obd_celsius;
                case THROTTLE -> R.string.obd_percent;
            };
            view.setText(getString(R.string.obd_reading, getString(label),
                    value == null ? getString(R.string.obd_missing) : getString(units, value)));
        });
    }

    private final class Connection {
        final Socket socket = new Socket();
        final Thread worker;
        volatile boolean cancelled;

        Connection(ObdEndpoint endpoint) {
            worker = new Thread(() -> run(endpoint), "obd-wifi");
        }

        private void run(ObdEndpoint endpoint) {
            int result = R.string.obd_connection_lost;
            try {
                ObdWifi.connect(getApplicationContext(), socket, endpoint);
                Elm327 elm = new Elm327(socket);
                elm.initialize();
                while (!cancelled) {
                    long started = SystemClock.elapsedRealtime();
                    Map<Elm327.Sensor, Double> readings = elm.sample();
                    main.post(() -> showSample(readings, started));
                    Thread.sleep(POLL_DELAY_MS);
                }
            } catch (ObdWifi.NoAdapterNetwork noNetwork) {
                result = R.string.obd_no_wifi;
            } catch (Elm327.NoEcuData unavailable) {
                result = R.string.obd_no_ecu;
            } catch (SecurityException denied) {
                result = R.string.obd_permission;
            } catch (IOException connectionLost) {
                // A new connection is initiated from the screen.
            } catch (InterruptedException stopped) {
                Thread.currentThread().interrupt();
            } finally {
                close();
                int message = result;
                main.post(() -> {
                    if (connection != this) return;
                    connection = null;
                    main.removeCallbacks(expire);
                    if (!cancelled) showMissing(message);
                    updateControls();
                });
            }
        }

        private void showSample(Map<Elm327.Sensor, Double> values, long started) {
            if (connection != this || cancelled || !visible) return;
            main.removeCallbacks(expire);
            long remaining = FRESH_MS - (SystemClock.elapsedRealtime() - started);
            if (remaining <= 0 || values.isEmpty()) {
                showMissing(R.string.obd_waiting);
                return;
            }
            status.setText(R.string.obd_live);
            showValues(values);
            main.postDelayed(expire, remaining);
        }

        void close() {
            try { socket.close(); } catch (IOException ignored) { }
        }
    }
}
