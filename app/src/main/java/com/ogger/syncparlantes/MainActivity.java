package com.ogger.syncparlantes;

import android.Manifest;
import android.app.Activity;
import android.content.Intent;
import android.content.SharedPreferences;
import android.content.pm.PackageManager;
import android.media.AudioDeviceInfo;
import android.media.AudioManager;
import android.media.projection.MediaProjectionManager;
import android.os.Build;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.view.View;
import android.widget.AdapterView;
import android.widget.ArrayAdapter;
import android.widget.SeekBar;
import android.widget.Spinner;
import android.widget.TextView;

import java.util.ArrayList;
import java.util.List;

public class MainActivity extends Activity {
    private static final int REQ_PERMS = 1;
    private static final int REQ_PROJECTION = 2;

    private Spinner spinner;
    private SeekBar seek;
    private TextView txtDelay, txtStatus;
    private final List<AudioDeviceInfo> devices = new ArrayList<>();
    private SharedPreferences prefs;
    private final Handler ui = new Handler(Looper.getMainLooper());
    private final Runnable poll = new Runnable() {
        @Override public void run() {
            if (!CaptureService.state.equals("Detenido")) {
                String e = CaptureService.lastError.isEmpty() ? "" : "\nError: " + CaptureService.lastError;
                txtStatus.setText("Estado: " + CaptureService.state
                        + "\nBytes capturados: " + CaptureService.totalBytes
                        + "\nNivel pico: " + CaptureService.peak + " / 32767" + e);
            }
            ui.postDelayed(this, 500);
        }
    };

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        setContentView(R.layout.activity_main);
        prefs = getSharedPreferences("sync", MODE_PRIVATE);

        spinner = findViewById(R.id.spinnerDevices);
        seek = findViewById(R.id.seekDelay);
        txtDelay = findViewById(R.id.txtDelay);
        txtStatus = findViewById(R.id.txtStatus);

        findViewById(R.id.btnRefresh).setOnClickListener(v -> refreshDevices());
        findViewById(R.id.btnStart).setOnClickListener(v -> onStartClicked());
        findViewById(R.id.btnTest).setOnClickListener(v -> playTestTone());
        findViewById(R.id.btnStop).setOnClickListener(v -> {
            stopService(new Intent(this, CaptureService.class));
            CaptureService.state = "Detenido";
            txtStatus.setText("Detenido");
        });
        findViewById(R.id.btnMinus).setOnClickListener(v -> seek.setProgress(seek.getProgress() - 5));
        findViewById(R.id.btnPlus).setOnClickListener(v -> seek.setProgress(seek.getProgress() + 5));

        seek.setOnSeekBarChangeListener(new SeekBar.OnSeekBarChangeListener() {
            @Override
            public void onProgressChanged(SeekBar s, int progress, boolean fromUser) {
                txtDelay.setText("Retardo: " + progress + " ms");
                CaptureService.setDelayMs(progress);
                String key = currentDeviceKey();
                if (key != null) prefs.edit().putInt(key, progress).apply();
            }
            @Override public void onStartTrackingTouch(SeekBar s) { }
            @Override public void onStopTrackingTouch(SeekBar s) { }
        });

        spinner.setOnItemSelectedListener(new AdapterView.OnItemSelectedListener() {
            @Override
            public void onItemSelected(AdapterView<?> p, View v, int pos, long id) {
                String key = currentDeviceKey();
                int saved = key == null ? 0 : prefs.getInt(key, 0);
                seek.setProgress(saved);
                CaptureService.setDelayMs(saved);
            }
            @Override public void onNothingSelected(AdapterView<?> p) { }
        });

        requestNeededPermissions();
        refreshDevices();
    }

    @Override protected void onResume() { super.onResume(); ui.post(poll); }
    @Override protected void onPause() { super.onPause(); ui.removeCallbacks(poll); }

    /** Reproduce un tono de 1 s solo en el parlante elegido, sin captura (prueba de ruteo). */
    private void playTestTone() {
        int pos = spinner.getSelectedItemPosition();
        if (pos < 0 || pos >= devices.size()) {
            txtStatus.setText("Elige un parlante primero");
            return;
        }
        final AudioDeviceInfo target = devices.get(pos);
        txtStatus.setText("Tono de prueba hacia " + target.getProductName());
        new Thread(() -> {
            try {
                int rate = CaptureService.SAMPLE_RATE;
                byte[] buf = new byte[rate * 4]; // 1 s estéreo 16 bits
                for (int i = 0; i < rate; i++) {
                    short v = (short) (Math.sin(2 * Math.PI * 440 * i / rate) * 12000);
                    buf[i * 4] = (byte) (v & 0xff);
                    buf[i * 4 + 1] = (byte) ((v >> 8) & 0xff);
                    buf[i * 4 + 2] = buf[i * 4];
                    buf[i * 4 + 3] = buf[i * 4 + 1];
                }
                SpeakerOutput out = new SpeakerOutput(target, rate);
                out.start();
                out.write(buf, buf.length);
                Thread.sleep(1500);
                out.stop();
            } catch (Throwable t) {
                runOnUiThread(() -> txtStatus.setText("Error en tono: " + t));
            }
        }).start();
    }

    private String currentDeviceKey() {
        int pos = spinner.getSelectedItemPosition();
        if (pos < 0 || pos >= devices.size()) return null;
        return "delay_" + devices.get(pos).getProductName();
    }

    private void refreshDevices() {
        AudioManager am = (AudioManager) getSystemService(AUDIO_SERVICE);
        devices.clear();
        List<String> names = new ArrayList<>();
        for (AudioDeviceInfo d : am.getDevices(AudioManager.GET_DEVICES_OUTPUTS)) {
            if (d.getType() == AudioDeviceInfo.TYPE_BLUETOOTH_A2DP) {
                devices.add(d);
                names.add(d.getProductName() + " (id " + d.getId() + ")");
            }
        }
        spinner.setAdapter(new ArrayAdapter<>(this,
                android.R.layout.simple_spinner_dropdown_item, names));
        txtStatus.setText(devices.isEmpty()
                ? "No hay parlantes Bluetooth conectados"
                : devices.size() + " parlante(s) Bluetooth detectado(s)");
    }

    private void requestNeededPermissions() {
        List<String> needed = new ArrayList<>();
        needed.add(Manifest.permission.RECORD_AUDIO);
        if (Build.VERSION.SDK_INT >= 31) needed.add(Manifest.permission.BLUETOOTH_CONNECT);
        if (Build.VERSION.SDK_INT >= 33) needed.add(Manifest.permission.POST_NOTIFICATIONS);
        List<String> missing = new ArrayList<>();
        for (String p : needed) {
            if (checkSelfPermission(p) != PackageManager.PERMISSION_GRANTED) missing.add(p);
        }
        if (!missing.isEmpty()) requestPermissions(missing.toArray(new String[0]), REQ_PERMS);
    }

    private void onStartClicked() {
        if (devices.isEmpty() || spinner.getSelectedItemPosition() < 0) {
            txtStatus.setText("Conecta los parlantes y toca Actualizar lista");
            return;
        }
        if (checkSelfPermission(Manifest.permission.RECORD_AUDIO) != PackageManager.PERMISSION_GRANTED) {
            requestNeededPermissions();
            return;
        }
        MediaProjectionManager mpm = (MediaProjectionManager) getSystemService(MEDIA_PROJECTION_SERVICE);
        startActivityForResult(mpm.createScreenCaptureIntent(), REQ_PROJECTION);
    }

    @Override
    protected void onActivityResult(int requestCode, int resultCode, Intent data) {
        super.onActivityResult(requestCode, resultCode, data);
        if (requestCode == REQ_PROJECTION) {
            if (resultCode == RESULT_OK && data != null) {
                AudioDeviceInfo target = devices.get(spinner.getSelectedItemPosition());
                Intent svc = new Intent(this, CaptureService.class);
                svc.putExtra(CaptureService.EXTRA_RESULT_CODE, resultCode);
                svc.putExtra(CaptureService.EXTRA_DATA, data);
                svc.putExtra(CaptureService.EXTRA_DEVICE_ID, target.getId());
                startForegroundService(svc);
                txtStatus.setText("Activo: copia con retardo hacia " + target.getProductName());
            } else {
                txtStatus.setText("Permiso de captura denegado");
            }
        }
    }
}
