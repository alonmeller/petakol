package com.alonmeller.petakol.whisper;

/** Thin wrapper over whisper.cpp. Everything runs on the device. */
public final class WhisperLib {
    static {
        System.loadLibrary("petakol_whisper");
    }

    private WhisperLib() {}

    public static native long nativeInit(String modelPath);

    public static native void nativeFree(long handle);

    /** Set to true to stop a running transcription as soon as possible. */
    public static native void nativeAbort(boolean abort);

    /** 16 kHz mono float samples in [-1, 1]. Returns null on failure or abort. */
    public static native String nativeTranscribe(long handle, float[] samples, String language, int threads);
}
