package ru.q05cloud.app;

import android.accessibilityservice.AccessibilityService;
import android.view.accessibility.AccessibilityEvent;

/**
 * Keep-alive для HMI: system-bound accessibility service.
 * Нужен, чтобы после выключения/включения зажигания и после kill процесса
 * RemoteService снова поднимался без root и без Magisk.
 */
public class KeepAliveAccessibilityService extends AccessibilityService {

    @Override
    protected void onServiceConnected() {
        super.onServiceConnected();
        try {
            RemoteService.start(this);
        } catch (Throwable ignored) { }
    }

    @Override
    public void onAccessibilityEvent(AccessibilityEvent event) {
        try {
            if (!RemoteService.isAlive()) RemoteService.start(this);
        } catch (Throwable ignored) { }
    }

    @Override
    public void onInterrupt() { }
}
