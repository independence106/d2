package com.dino.post;

import com.dino.protocol.Protocol;
import java.util.ArrayList;
import java.util.List;

public class Optimizer {
    private final OptimizationRegistry registry;
    private List<Protocol.Move> moves;
    private int currentIndex;

    public Optimizer(OptimizationRegistry registry) { this.registry = registry; }

    public void loadPath(List<Protocol.Move> moves) {
        this.moves = new ArrayList<>(moves);
        this.currentIndex = 0;
    }

    public boolean computeStep() {
        if (moves == null || currentIndex >= moves.size()) return true;
        Protocol.Move move = moves.get(currentIndex);
        List<MovementOptimizer> optimizers = registry.get(move.kind);
        if (optimizers != null) {
            for (MovementOptimizer opt : optimizers) {
                int end = opt.identEndOpt(currentIndex, moves);
                if (end > currentIndex && end < moves.size()) {
                    Protocol.Move merged = opt.mergeMoves(currentIndex, end, moves);
                    moves.set(currentIndex, merged);
                    for (int i = end; i > currentIndex; i--) moves.remove(i);
                    break;
                }
            }
        }
        currentIndex++;
        return currentIndex >= moves.size();
    }

    public List<Protocol.Move> optimize() {
        if (moves == null) return null;
        while (!computeStep()) {}
        return moves;
    }

    public List<Protocol.Move> makeResult() { return moves; }
}
