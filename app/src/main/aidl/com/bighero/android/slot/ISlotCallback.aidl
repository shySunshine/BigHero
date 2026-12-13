package com.bighero.android.slot;

oneway interface ISlotCallback {
    void onLoadStateChanged(String accountId, int state);
    void onRipple(long id, float rx, float ry);
    void onRendererCrashed(in String[] affectedIds);
}
