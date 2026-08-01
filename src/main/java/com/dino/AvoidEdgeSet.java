/*
 * Decompiled with CFR 0.152.
 */
package com.dino;

import com.dino.protocol.Protocol;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;

final class AvoidEdgeSet {
    static final int MAX_EDGES = 64;
    private final LinkedHashMap<String, Protocol.AvoidEdge> edges = new LinkedHashMap();

    AvoidEdgeSet() {
    }

    void add(Protocol.AvoidEdge edge) {
        if (edge == null) {
            return;
        }
        String key = AvoidEdgeSet.key(edge);
        if (this.edges.containsKey(key)) {
            return;
        }
        if (this.edges.size() >= 64) {
            String oldest = this.edges.keySet().iterator().next();
            this.edges.remove(oldest);
        }
        this.edges.put(key, edge);
    }

    List<Protocol.AvoidEdge> snapshot() {
        return new ArrayList<Protocol.AvoidEdge>(this.edges.values());
    }

    int size() {
        return this.edges.size();
    }

    void clear() {
        this.edges.clear();
    }

    private static String key(Protocol.AvoidEdge edge) {
        return edge.kind.name() + "|" + AvoidEdgeSet.vector(edge.entry) + "|" + AvoidEdgeSet.vector(edge.exit) + "|" + (edge.side == null ? "null" : edge.side.toString());
    }

    private static String vector(Protocol.Vec value) {
        return Double.toString(value.x) + "," + Double.toString(value.y) + "," + Double.toString(value.z);
    }
}

