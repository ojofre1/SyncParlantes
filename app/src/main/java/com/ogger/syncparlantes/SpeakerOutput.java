package com.ogger.syncparlantes;

import android.media.AudioAttributes;
import android.media.AudioDeviceInfo;
import android.media.AudioFormat;
import android.media.AudioTrack;

/** Salida de audio dirigida a un parlante Bluetooth específico. */
public class SpeakerOutput {
    private final AudioTrack track;

    public SpeakerOutput(AudioDeviceInfo device, int sampleRate) {
        int minBuf = AudioTrack.getMinBufferSize(sampleRate,
                AudioFormat.CHANNEL_OUT_STEREO, AudioFormat.ENCODING_PCM_16BIT);
        track = new AudioTrack.Builder()
                .setAudioAttributes(new AudioAttributes.Builder()
                        .setUsage(AudioAttributes.USAGE_MEDIA)
                        .setContentType(AudioAttributes.CONTENT_TYPE_MUSIC).build())
                .setAudioFormat(new AudioFormat.Builder()
                        .setEncoding(AudioFormat.ENCODING_PCM_16BIT)
                        .setSampleRate(sampleRate)
                        .setChannelMask(AudioFormat.CHANNEL_OUT_STEREO).build())
                .setBufferSizeInBytes(minBuf * 2)
                .build();
        track.setPreferredDevice(device);
    }

    public void start() { track.play(); }
    public void write(byte[] data, int len) { track.write(data, 0, len); }
    public void stop() { track.stop(); track.release(); }
}
