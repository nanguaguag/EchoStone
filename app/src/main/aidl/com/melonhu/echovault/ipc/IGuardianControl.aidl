package com.melonhu.echovault.ipc;

import android.os.Bundle;

interface IGuardianControl {
    Bundle snapshot();
    boolean setArmed(boolean enabled);
    boolean setSpeakerAntiPollution(boolean enabled);
    boolean setRamMode(boolean enabled);
    void requestRamFreeze();
    boolean shredActiveCapture();
    boolean setSosEnabled(boolean enabled);
    void beginSosRecording(IBinder owner);
    void stopSosRecording(IBinder owner);
    void clearSosReview();
    boolean setMinimalNotification(boolean enabled);
    boolean setStealthMode(boolean enabled);
    boolean setHideNotification(boolean enabled);
    long freezeRamFlashback();
    boolean stopAndWipeForDuress();
    boolean setVoipHookPackages(in String[] packages);
    String[] getVoipHookPackages();
    boolean setLiveKwsPhrase(String phrase);
    boolean acquireClassroomMic(IBinder owner);
    void releaseClassroomMic(IBinder owner);
    boolean setPreferHotword(boolean enabled);
    void notifyScenesUpdated();
}
