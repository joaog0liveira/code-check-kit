package dev.codecheckkit.test.queries;

import java.util.HashMap;
import java.util.Map;

/** Conta as consultas da thread atual entre {@link #start()} e {@link #stop()}. */
final class QueryRecorder {

    record Stats(int total, int maxRepeated, String mostRepeated) {}

    private static final ThreadLocal<Map<String, Integer>> CURRENT = new ThreadLocal<>();

    private QueryRecorder() {}

    static boolean active() {
        return CURRENT.get() != null;
    }

    static void start() {
        CURRENT.set(new HashMap<>());
    }

    static void record(String sql) {
        Map<String, Integer> counts = CURRENT.get();
        if (counts != null) {
            counts.merge(SqlNormalizer.normalize(sql), 1, Integer::sum);
        }
    }

    static Stats stop() {
        Map<String, Integer> counts = CURRENT.get();
        CURRENT.remove();
        if (counts == null || counts.isEmpty()) {
            return new Stats(0, 0, "");
        }
        var top = counts.entrySet().stream().max(Map.Entry.comparingByValue()).orElseThrow();
        return new Stats(counts.values().stream().mapToInt(Integer::intValue).sum(), top.getValue(), top.getKey());
    }
}
