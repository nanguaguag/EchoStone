package com.melonhu.echovault.core.ai;

import android.os.ParcelFileDescriptor;

interface IAiInference {
    String transcribe(in ParcelFileDescriptor audio);
    oneway void cancelBatch();
}
