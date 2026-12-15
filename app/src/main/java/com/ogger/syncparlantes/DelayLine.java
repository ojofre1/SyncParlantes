package com.ogger.syncparlantes;

/** Línea de retardo circular para audio PCM 16 bits estéreo (4 bytes por frame). */
public class DelayLine {
    private static final int BYTES_PER_FRAME = 4;
    private final byte[] buf;
    private int writePos = 0;
    private volatile int delayBytes = 0;

    public DelayLine(int sampleRate, int maxDelayMs) {
        int maxBytes = sampleRate * BYTES_PER_FRAME * maxDelayMs / 1000;
        this.buf = new byte[maxBytes + 65536]; // margen para el tamaño del chunk
    }

    public void setDelayMs(int ms, int sampleRate) {
        int frames = sampleRate * ms / 1000;
        int bytes = frames * BYTES_PER_FRAME; // alineado a frames
        delayBytes = Math.min(bytes, buf.length - 65536);
    }

    /** Escribe el chunk de entrada y devuelve el mismo chunk retrasado en 'out'. */
    public void process(byte[] in, byte[] out, int len) {
        int d = delayBytes;
        for (int i = 0; i < len; i++) {
            buf[writePos] = in[i];
            int readPos = writePos - d;
            if (readPos < 0) readPos += buf.length;
            out[i] = buf[readPos];
            writePos = (writePos + 1) % buf.length;
        }
    }
}
