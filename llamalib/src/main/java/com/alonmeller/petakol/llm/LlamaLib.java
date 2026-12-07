package com.alonmeller.petakol.llm;

/** Thin wrapper over llama.cpp. Everything runs on the device. */
public final class LlamaLib {
    static {
        System.loadLibrary("petakol_llama");
    }

    private LlamaLib() {}

    public static native long nativeLoad(String modelPath, int contextSize, int threads);

    public static native void nativeFree(long handle);

    public static native void nativeAbort(boolean abort);

    public static native int nativeContextSize(long handle);

    public static native int nativeCountTokens(long handle, String text);

    /** One user message in, the model's reply out. Null on failure or abort. */
    public static native String nativeGenerate(long handle, String prompt, int maxTokens, float temperature);
}
