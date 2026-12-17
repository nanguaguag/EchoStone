package com.melonhu.echovault.core.ai;

oneway interface IAiStreamCallback {
    void onToken(String chunk);
}
