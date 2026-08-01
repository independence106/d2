package com.dino.post;

import com.dino.protocol.Protocol;
import java.util.ArrayList;
import java.util.List;

public abstract class MovementOptimizer {
    public abstract int identEndOpt(int startIndex, List<Protocol.Move> path);

    public Protocol.Move mergeMoves(int startIndex, int endIndex, List<Protocol.Move> path) {
        Protocol.Move first = path.get(startIndex);
        Protocol.Move last = path.get(endIndex);
        double summedCost = 0;
        List<Protocol.BlockAction> allActions = new ArrayList<>();
        for (int i = startIndex + 1; i <= endIndex; i++) {
            Protocol.Move m = path.get(i);
            summedCost += m.cost;
            if (m.actions != null) allActions.addAll(m.actions);
        }
        if (first.actions != null) allActions.addAll(first.actions);
        if (allActions.isEmpty()) allActions = null;
        return Protocol.Move.create(first.kind,
            new Protocol.Vec(first.entry.x, first.entry.y, first.entry.z),
            new Protocol.Vec(last.exit.x, last.exit.y, last.exit.z),
            summedCost, allActions, first.side);
    }
}
