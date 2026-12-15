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
 * a UN parlante. El otro parlante sigue recibiendo el audio original del sistema.
 *
 * Requiere: Android 10+, permisos RECORD_AUDIO y FOREGROUND_SERVICE_MEDIA_PROJECTION,
 * y declarar este servicio con android:foregroundServiceType="mediaProjection".
 */
public class CaptureService extends Service {
    public static final int SAMPLE_RATE = 48000;
    public static final String EXTRA_RESULT_CODE = "resultCode";
    public static final String EXTRA_DATA = "data";
    public static final String EXTRA_DEVICE_ID = "deviceId"; // parlante que recibe la copia

    private static volatile DelayLine delayLine = new DelayLine(SAMPLE_RATE, 1000);
    private volatile boolean running = false;
    private Thread worker;

    /** Llamar desde la UI (SeekBar) para ajustar el retardo en vivo. */
    public static void setDelayMs(int ms) { delayLine.setDelayMs(ms, SAMPLE_RATE); }

    @Override
    public int onStartCommand(Intent intent, int flags, int startId) {
        startForeground(1, buildNotification(), ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PROJECTION);

        MediaProjectionManager mpm =
                (MediaProjectionManager) getSystemService(MEDIA_PROJECTION_SERVICE);
        MediaProjection projection = mpm.getMediaProjection(
                intent.getIntExtra(EXTRA_RESULT_CODE, 0), intent.getParcelableExtra(EXTRA_DATA));

        AudioDeviceInfo target = findDevice(intent.getIntExtra(EXTRA_DEVICE_ID, -1));
        if (projection == null || target == null) { stopSelf(); return START_NOT_STICKY; }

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

        // Necesita permiso RECORD_AUDIO concedido antes de llegar aquí.
        final AudioRecord record = new AudioRecord.Builder()
                .setAudioPlaybackCaptureConfig(cfg)
                .setAudioFormat(fmt)
                .setBufferSizeInBytes(16384)
                .build();
        final SpeakerOutput output = new SpeakerOutput(target, SAMPLE_RATE);

        running = true;
        worker = new Thread(() -> {
            byte[] in = new byte[4096];
            byte[] out = new byte[4096];
            record.startRecording();
            output.start();
            while (running) {
                int n = record.read(in, 0, in.length);
                if (n > 0) {
                    delayLine.process(in, out, n);
                    output.write(out, n);
                }
            }
            record.stop(); record.release(); output.stop();
        }, "audio-bridge");
        worker.start();
        return START_NOT_STICKY;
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

    @Override public void onDestroy() { running = false; super.onDestroy(); }
    @Override public IBinder onBind(Intent intent) { return null; }
}
