package com.melonhu.echovault.core.ai;

import android.os.ParcelFileDescriptor;
import android.os.Bundle;
import com.melonhu.echovault.core.ai.IAiStreamCallback;

interface IAiInference {
    String transcribe(in ParcelFileDescriptor audio, in Bundle options);
    oneway void cancelBatch();
    boolean syncCold(in ParcelFileDescriptor sealedFile, in Bundle options);
    float[] embed(in String[] texts);
    float[] embedQuery(String text);
    String generate(String prompt);
    String generateForeground(String prompt, long requestId);
    void finishGenerate();
    String caption(in float[] samples);
    void finishCaptions();
    oneway void cancelForeground(long requestId);
    float[] embedManual(in String[] texts, long requestId);
    String generateManual(String prompt, long requestId);
    float[] embedConfigured(in String[] texts, in Bundle options);
    String generateConfigured(String prompt, in Bundle options);
    void prepareCaptions();
    String generateForegroundStreaming(String prompt, long requestId, IAiStreamCallback callback);
}
