package com.ogger.syncparlantes;

import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.Service;
import android.content.Intent;
import android.content.pm.ServiceInfo;
import android.media.AudioAttributes;
import android.media.AudioDeviceInfo;
import android.media.AudioFormat;
import android.media.AudioManager;
import android.media.AudioPlaybackCaptureConfiguration;
import android.media.AudioRecord;
import android.media.projection.MediaProjection;
import android.media.projection.MediaProjectionManager;
import android.os.IBinder;

/**
 * Captura el audio multimedia del sistema y lo reenvía, con retardo ajustable,
 * a UN parlante. Versión con diagnóstico: expone estado, bytes capturados y nivel pico.
 */
public class CaptureService extends Service {
    public static final int SAMPLE_RATE = 48000;
    public static final String EXTRA_RESULT_CODE = "resultCode";
    public static final String EXTRA_DATA = "data";
    public static final String EXTRA_DEVICE_ID = "deviceId";

    // Diagnóstico (lo lee la pantalla principal)
    public static volatile String state = "Detenido";
    public static volatile long totalBytes = 0;
    public static volatile int peak = 0;
    public static volatile String lastError = "";

    private static volatile DelayLine delayLine = new DelayLine(SAMPLE_RATE, 1000);
    private volatile boolean running = false;
    private Thread worker;

    public static void setDelayMs(int ms) { delayLine.setDelayMs(ms, SAMPLE_RATE); }

    @Override
    public int onStartCommand(Intent intent, int flags, int startId) {
        totalBytes = 0; peak = 0; lastError = "";
        state = "Iniciando";
        try {
            startForeground(1, buildNotification(),
                    ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PROJECTION);

            MediaProjectionManager mpm =
                    (MediaProjectionManager) getSystemService(MEDIA_PROJECTION_SERVICE);
            MediaProjection projection = mpm.getMediaProjection(
                    intent.getIntExtra(EXTRA_RESULT_CODE, 0), intent.getParcelableExtra(EXTRA_DATA));
            if (projection == null) { fail("MediaProjection nulo"); return START_NOT_STICKY; }

            // Android 14+ exige registrar un callback antes de usar la proyección
            projection.registerCallback(new MediaProjection.Callback() {
                @Override public void onStop() { state = "Proyección detenida por el sistema"; }
            }, null);

            AudioDeviceInfo target = findDevice(intent.getIntExtra(EXTRA_DEVICE_ID, -1));
            if (target == null) { fail("No se encontró el parlante destino"); return START_NOT_STICKY; }

            AudioPlaybackCaptureConfiguration cfg =
                    new AudioPlaybackCaptureConfiguration.Builder(projection)
                            .addMatchingUsage(AudioAttributes.USAGE_MEDIA)
                            .addMatchingUsage(AudioAttributes.USAGE_GAME)
                            .addMatchingUsage(AudioAttributes.USAGE_UNKNOWN)
                            .build();

            AudioFormat fmt = new AudioFormat.Builder()
                    .setEncoding(AudioFormat.ENCODING_PCM_16BIT)
                    .setSampleRate(SAMPLE_RATE)
                    .setChannelMask(AudioFormat.CHANNEL_IN_STEREO).build();

            final AudioRecord record = new AudioRecord.Builder()
                    .setAudioPlaybackCaptureConfig(cfg)
                    .setAudioFormat(fmt)
                    .setBufferSizeInBytes(16384)
                    .build();
            if (record.getState() != AudioRecord.STATE_INITIALIZED) {
                fail("AudioRecord no se inicializó"); return START_NOT_STICKY;
            }
            final SpeakerOutput output = new SpeakerOutput(target, SAMPLE_RATE);

            running = true;
            state = "Capturando (esperando audio)";
            worker = new Thread(() -> {
                byte[] in = new byte[4096];
                byte[] out = new byte[4096];
                try {
                    record.startRecording();
                    output.start();
                    while (running) {
                        int n = record.read(in, 0, in.length);
                        if (n > 0) {
                            totalBytes += n;
                            int p = 0;
                            for (int i = 0; i + 1 < n; i += 2) {
                                int s = (short) ((in[i + 1] << 8) | (in[i] & 0xff));
                                if (s < 0) s = -s;
                                if (s > p) p = s;
                            }
                            peak = p;
                            state = p > 0 ? "Capturando audio" : "Capturando (silencio)";
                            delayLine.process(in, out, n);
                            output.write(out, n);
                        } else if (n < 0) {
                            lastError = "read() devolvió " + n;
                            state = "Error de lectura";
                            break;
                        }
                    }
                } catch (Throwable t) {
                    lastError = t.toString();
                    state = "Error en el hilo de audio";
                } finally {
                    try { record.stop(); } catch (Throwable ignored) { }
                    record.release();
                    try { output.stop(); } catch (Throwable ignored) { }
                }
            }, "audio-bridge");
            worker.start();
        } catch (Throwable t) {
            fail(t.toString());
        }
        return START_NOT_STICKY;
    }

    private void fail(String msg) {
        lastError = msg;
        state = "Error";
        stopSelf();
    }

    private AudioDeviceInfo findDevice(int id) {
        AudioManager am = (AudioManager) getSystemService(AUDIO_SERVICE);
        for (AudioDeviceInfo d : am.getDevices(AudioManager.GET_DEVICES_OUTPUTS)) {
            if (d.getId() == id) return d;
        }
        return null;
    }

    private Notification buildNotification() {
        NotificationChannel ch = new NotificationChannel(
                "sync", "Sincronizador de parlantes", NotificationManager.IMPORTANCE_LOW);
        getSystemService(NotificationManager.class).createNotificationChannel(ch);
        return new Notification.Builder(this, "sync")
                .setContentTitle("Sincronizando parlantes")
                .setSmallIcon(android.R.drawable.ic_media_play).build();
    }

    @Override
    public void onDestroy() {
        running = false;
        if (!state.startsWith("Error")) state = "Detenido";
        super.onDestroy();
    }

    @Override public IBinder onBind(Intent intent) { return null; }
}
