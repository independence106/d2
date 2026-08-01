package com.dino.post;

import com.dino.protocol.Protocol;
import java.util.*;

public class OptimizationRegistry {
    private final Map<Protocol.MovementKind, List<Entry>> map = new LinkedHashMap<>();

    public void add(Protocol.MovementKind kind, MovementOptimizer optimizer, int priority) {
        List<Entry> list = map.computeIfAbsent(kind, k -> new ArrayList<>());
        list.add(new Entry(optimizer, priority));
        list.sort((a, b) -> Integer.compare(b.priority, a.priority));
    }

    public List<MovementOptimizer> get(Protocol.MovementKind kind) {
        List<Entry> list = map.get(kind);
        if (list == null || list.isEmpty()) return null;
        List<MovementOptimizer> result = new ArrayList<>(list.size());
        for (Entry e : list) result.add(e.optimizer);
        return result;
    }

    public boolean hasOptimizer(Protocol.MovementKind kind) {
        List<Entry> list = map.get(kind);
        return list != null && !list.isEmpty();
    }

    private static class Entry {
        final MovementOptimizer optimizer; final int priority;
        Entry(MovementOptimizer o, int p) { optimizer = o; priority = p; }
    }
}
