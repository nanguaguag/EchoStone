package com.echovault.ipc;

interface ISystemBridge {
    oneway void onHookHeartbeat(int xposedApiVersion, long bootTimeMs);
    oneway void onSilentSosTriggered(long triggerEpochMs, int pressCount);
    boolean isGuardianActive();
    oneway void onRamFlashbackTriggered(long triggerEpochMs);
    boolean isSosShortcutEnabled();
    boolean isAntiKillProtected();
    boolean isStealthModeEnabled();
    boolean isHideNotificationEnabled();
}
