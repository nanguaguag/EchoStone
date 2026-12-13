package com.echovault.ipc;

import android.os.IBinder;
import android.os.ParcelFileDescriptor;

interface IVoipStreamSink {
    boolean isPackageEnabled(String pkg);
    void onVoipCallStateChanged(String pkg, boolean active, int sampleRateHz, int channels, IBinder sessionToken);
    ParcelFileDescriptor acquireAudioPipe(String pkg, int sampleRateHz, int channels, IBinder sessionToken);
}
