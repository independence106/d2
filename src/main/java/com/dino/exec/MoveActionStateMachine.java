/*
 * Decompiled with CFR 0.152.
 */
package com.dino.exec;

import com.dino.protocol.Protocol;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

final class MoveActionStateMachine {
    private final List<Protocol.BlockAction> before;
    private final List<Protocol.BlockAction> during;
    private int beforeIndex;
    private int duringIndex;
    private Stage stage;
    private int placementSneakFrames;
    private boolean controllerBegun;

    MoveActionStateMachine(List<Protocol.BlockAction> actions) {
        ArrayList<Protocol.BlockAction> beforeActions = new ArrayList<Protocol.BlockAction>();
        ArrayList<Protocol.BlockAction> duringActions = new ArrayList<Protocol.BlockAction>();
        if (actions != null) {
            for (Protocol.BlockAction action : actions) {
                if (action == null) {
                    throw new IllegalArgumentException("move action cannot be null");
                }
                if (action.phase == Protocol.ActionPhase.BEFORE) {
                    beforeActions.add(action);
                    continue;
                }
                if (action.phase == Protocol.ActionPhase.DURING) {
                    duringActions.add(action);
                    continue;
                }
                throw new IllegalArgumentException("unknown action phase");
            }
        }
        this.before = Collections.unmodifiableList(beforeActions);
        this.during = Collections.unmodifiableList(duringActions);
        this.stage = this.before.isEmpty() ? Stage.MOVEMENT : Stage.BEFORE;
    }

    Stage stage() {
        return this.stage;
    }

    Protocol.BlockAction currentAction() {
        if (this.stage == Stage.BEFORE) {
            return this.before.get(this.beforeIndex);
        }
        if (this.stage == Stage.DURING) {
            return this.during.get(this.duringIndex);
        }
        return null;
    }

    boolean movementAllowed() {
        return this.stage == Stage.MOVEMENT;
    }

    boolean hasPendingDuring() {
        return this.duringIndex < this.during.size();
    }

    Protocol.BlockAction pendingDuringAction() {
        return this.hasPendingDuring() ? this.during.get(this.duringIndex) : null;
    }

    boolean allActionsComplete() {
        return this.beforeIndex == this.before.size() && this.duringIndex == this.during.size();
    }

    void beginDuring() {
        if (this.stage != Stage.MOVEMENT || !this.hasPendingDuring()) {
            throw new IllegalStateException("no DURING action is ready");
        }
        this.stage = Stage.DURING;
        this.resetControllerGate();
    }

    void controllerBegun() {
        if (this.currentAction() == null) {
            throw new IllegalStateException("no current action");
        }
        this.controllerBegun = true;
        this.placementSneakFrames = 0;
    }

    boolean controllerMayTick() {
        Protocol.BlockAction action = this.currentAction();
        return this.controllerBegun && action != null && (action.kind != Protocol.ActionKind.PLACE || this.placementSneakFrames >= 1);
    }

    void noteInteractionFrameHeld() {
        Protocol.BlockAction action = this.currentAction();
        if (this.controllerBegun && action != null && action.kind == Protocol.ActionKind.PLACE && this.placementSneakFrames < Integer.MAX_VALUE) {
            ++this.placementSneakFrames;
        }
    }

    void actionSucceeded() {
        if (this.stage == Stage.BEFORE) {
            ++this.beforeIndex;
            this.resetControllerGate();
            if (this.beforeIndex == this.before.size()) {
                this.stage = Stage.MOVEMENT;
            }
            return;
        }
        if (this.stage == Stage.DURING) {
            ++this.duringIndex;
            this.resetControllerGate();
            this.stage = Stage.MOVEMENT;
            return;
        }
        throw new IllegalStateException("no action is running");
    }

    void movementCompleted() {
        if (this.stage != Stage.MOVEMENT || !this.allActionsComplete()) {
            throw new IllegalStateException("movement cannot complete before all actions");
        }
        this.stage = Stage.COMPLETE;
    }

    private void resetControllerGate() {
        this.controllerBegun = false;
        this.placementSneakFrames = 0;
    }

    static enum Stage {
        BEFORE,
        MOVEMENT,
        DURING,
        COMPLETE;

    }
}

