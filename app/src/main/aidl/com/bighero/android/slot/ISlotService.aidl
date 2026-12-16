package com.bighero.android.slot;

import android.os.Bundle;
import android.os.IBinder;
import com.bighero.android.slot.ISlotCallback;

interface ISlotService {
    void setCallback(ISlotCallback callback);
    void startAccount(String accountId, String name, String note, String url, boolean desktopMode);
    void stopAccount(String accountId);
    void stopAll();
    void updateThrottlePolicy(
        String activeId,
        boolean inForeground,
        boolean isScreenLocked,
        int bgFps,
        int offScreenFps,
        float renderScale,
        boolean skipGpu,
        boolean nativeSab,
        boolean fullscreenMode,
        in String[] clickingAccountIds,
        in int[] clickingMinFps
    );
    boolean dispatchClick(String accountId, float rx, float ry, int offsetPx, boolean showRipple);
    oneway void clearRipple();
    void clearAccountData(String accountId);

    // Returns a Bundle containing SurfaceControlViewHost.SurfacePackage under key "surface_pkg" (API 30+)
    Bundle attachSurface(String accountId, IBinder hostToken, int displayId, int width, int height);
    void resizeSurface(int width, int height);
    void detachSurface();

    // JSON-encoded cookie/storage bridge for login token import/export
    String exportCookiesJson(String accountId, String url);
    String exportStorageJson(String accountId);
    void importLoginStateJson(String accountId, String fallbackUrl, String cookiesJson, String storageJson);
}
