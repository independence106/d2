/*
 * Decompiled with CFR 0.152.
 */
package com.dino.exec;

final class NeoPhaseController {
    static final int ALIGN_LIMIT = 40;
    static final int SETTLE_LIMIT = 10;
    static final int FLIGHT_TOTAL_LIMIT = 90;
    private Phase phase = Phase.ALIGN;
    private int phaseTicks;
    private int flightTicks;

    NeoPhaseController() {
    }

    Phase phase() {
        return this.phase;
    }

    int phaseTicks() {
        return this.phaseTicks;
    }

    int flightTicks() {
        return this.flightTicks;
    }

    boolean tickWithinBounds() {
        ++this.phaseTicks;
        switch (this.phase) {
            case ALIGN: {
                return this.phaseTicks <= 40;
            }
            case SETTLE: {
                return this.phaseTicks <= 10;
            }
            case RUN_UP: 
            case AIR_AROUND_WALL: 
            case LAND_VALIDATE: {
                ++this.flightTicks;
                return this.flightTicks <= 90;
            }
        }
        return false;
    }

    void transition(Phase next) {
        if (next == null || next.ordinal() < this.phase.ordinal()) {
            throw new IllegalArgumentException("Neo phases may only move forward");
        }
        if (next != this.phase) {
            this.phase = next;
            this.phaseTicks = 0;
        }
    }

    String timeoutReason() {
        if (this.phase == Phase.ALIGN) {
            return "Neo ALIGN exceeded 40 ticks";
        }
        if (this.phase == Phase.SETTLE) {
            return "Neo SETTLE exceeded 10 ticks";
        }
        return "Neo RUN_UP/AIR_AROUND_WALL/LAND_VALIDATE exceeded 90 ticks";
    }

    static enum Phase {
        ALIGN,
        SETTLE,
        RUN_UP,
        AIR_AROUND_WALL,
        LAND_VALIDATE;

    }
}

