/*
 * Decompiled with CFR 0.152.
 * 
 * Could not load the following classes:
 *  net.minecraftforge.client.event.EntityViewRenderEvent$CameraSetup
 */
package com.dino;

import net.minecraftforge.client.event.EntityViewRenderEvent;

final class CameraSmoother {
    private static final float YAW_RATE_DEGREES_PER_SECOND = 420.0f;
    private static final float PITCH_RATE_DEGREES_PER_SECOND = 300.0f;
    private static final float MAX_YAW_LAG = 160.0f;
    private static final float MAX_PITCH_LAG = 50.0f;
    private static final long SETTLE_NANOS = 250000000L;
    private boolean initialized;
    private float visualYaw;
    private float visualPitch;
    private long previousFrameNanos;
    private long settleUntilNanos;

    CameraSmoother() {
    }

    void apply(EntityViewRenderEvent.CameraSetup event, boolean navigationActive) {
        if (event == null) {
            return;
        }
        long now = System.nanoTime();
        if (navigationActive) {
            this.settleUntilNanos = now + 250000000L;
        }
        if (!(navigationActive || this.initialized && now <= this.settleUntilNanos)) {
            this.reset();
            return;
        }
        if (!this.initialized) {
            this.visualYaw = event.yaw;
            this.visualPitch = event.pitch;
            this.previousFrameNanos = now;
            this.initialized = true;
            return;
        }
        float elapsedSeconds = (float)(now - this.previousFrameNanos) / 1.0E9f;
        if (!CameraSmoother.finite(elapsedSeconds) || elapsedSeconds <= 0.0f) {
            elapsedSeconds = 0.004166667f;
        }
        elapsedSeconds = CameraSmoother.clamp(elapsedSeconds, 0.004166667f, 0.05f);
        this.previousFrameNanos = now;
        this.visualYaw = CameraSmoother.advanceAngle(this.visualYaw, event.yaw, 420.0f * elapsedSeconds, 160.0f);
        this.visualPitch = CameraSmoother.advanceLinear(this.visualPitch, event.pitch, 300.0f * elapsedSeconds, 50.0f);
        event.yaw = this.visualYaw;
        event.pitch = this.visualPitch;
    }

    void reset() {
        this.initialized = false;
        this.previousFrameNanos = 0L;
        this.settleUntilNanos = 0L;
    }

    static float advanceAngle(float current, float target, float maximumStep, float maximumLag) {
        float delta = CameraSmoother.wrapDegrees(target - current);
        if (Math.abs(delta) > maximumLag) {
            current += Math.copySign(Math.abs(delta) - maximumLag, delta);
            delta = CameraSmoother.wrapDegrees(target - current);
        }
        float step = Math.min(Math.abs(delta), Math.max(0.0f, maximumStep));
        return current + Math.copySign(step, delta);
    }

    static float advanceLinear(float current, float target, float maximumStep, float maximumLag) {
        float delta = target - current;
        if (Math.abs(delta) > maximumLag) {
            current = target - Math.copySign(maximumLag, delta);
            delta = target - current;
        }
        float step = Math.min(Math.abs(delta), Math.max(0.0f, maximumStep));
        return current + Math.copySign(step, delta);
    }

    private static float wrapDegrees(float angle) {
        if ((angle %= 360.0f) >= 180.0f) {
            angle -= 360.0f;
        }
        if (angle < -180.0f) {
            angle += 360.0f;
        }
        return angle;
    }

    private static boolean finite(float value) {
        return !Float.isNaN(value) && !Float.isInfinite(value);
    }

    private static float clamp(float value, float minimum, float maximum) {
        return Math.max(minimum, Math.min(maximum, value));
    }
}

