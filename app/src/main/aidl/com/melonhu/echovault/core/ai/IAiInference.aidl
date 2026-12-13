package com.melonhu.echovault.core.ai;

import android.os.ParcelFileDescriptor;
import android.os.Bundle;

interface IAiInference {
    String transcribe(in ParcelFileDescriptor audio, in Bundle options);
    oneway void cancelBatch();
    boolean syncCold(in ParcelFileDescriptor sealedFile, in Bundle options);
    float[] embed(in String[] texts);
    String generate(String prompt);
    String caption(in float[] samples);
    void finishCaptions();
}
