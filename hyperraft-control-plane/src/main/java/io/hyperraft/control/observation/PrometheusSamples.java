package io.hyperraft.control.observation;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.regex.Pattern;

/**
 * Parses bounded scalar HyperRaft samples from its existing Prometheus exporter.
 *
 * <p>Histogram buckets and third-party families are not part of the Console's
 * scalar view. Identity labels are checked on every retained family. This
 * adapter does not reinterpret rates, quantiles, counter resets or health.
 */
final class PrometheusSamples {
    private static final Pattern NAME = Pattern.compile("[a-zA-Z_:][a-zA-Z0-9_:]*");
    private static final Pattern NUMBER = Pattern.compile("(?:NaN|[+-]?Inf|[+-]?(?:[0-9]+(?:\\.[0-9]*)?|\\.[0-9]+)(?:[eE][+-]?[0-9]+)?)");

    record Parsed(List<NodeTelemetry.Metric> metrics, boolean truncated) {}

    static Parsed parse(String text, String cluster, String node) {
        List<NodeTelemetry.Metric> samples = new ArrayList<>();
        boolean truncated = false;
        for (String line : text.split("\\n")) {
            if (!line.startsWith("hyperraft_")) {
                continue;
            }
            if (line.length() > 4096) {
                throw new IllegalArgumentException("sample length");
            }
            int open = line.indexOf('{');
            int close = line.lastIndexOf('}');
            if (open < 1 || close <= open) {
                throw new IllegalArgumentException("missing identity labels");
            }
            String name = line.substring(0, open);
            if (!NAME.matcher(name).matches()) {
                throw new IllegalArgumentException("metric name");
            }
            Map<String, String> labels = labels(line.substring(open + 1, close));
            if (!cluster.equals(labels.get("cluster_id")) || !node.equals(labels.get("node_id"))) {
                throw new IllegalArgumentException("metric identity");
            }
            String[] tail = line.substring(close + 1).trim().split("\\s+");
            if (tail.length > 2 || !NUMBER.matcher(tail[0]).matches()
                    || (tail.length == 2 && !tail[1].matches("-?[0-9]+"))) {
                throw new IllegalArgumentException("metric value");
            }
            if (name.endsWith("_bucket")) {
                continue;
            }
            if (samples.size() < 2048) {
                samples.add(new NodeTelemetry.Metric(name, labels, tail[0]));
            } else {
                truncated = true;
            }
        }
        if (samples.isEmpty()) {
            throw new IllegalArgumentException("missing HyperRaft samples");
        }
        return new Parsed(List.copyOf(samples), truncated);
    }

    private static Map<String, String> labels(String text) {
        Map<String, String> labels = new LinkedHashMap<>();
        int index = 0;
        while (index < text.length()) {
            int equals = text.indexOf('=', index);
            if (equals <= index || equals + 1 >= text.length() || text.charAt(equals + 1) != '"') {
                throw new IllegalArgumentException("label syntax");
            }
            String name = text.substring(index, equals);
            if (!NAME.matcher(name).matches()) {
                throw new IllegalArgumentException("label name");
            }
            StringBuilder value = new StringBuilder();
            index = equals + 2;
            boolean closed = false;
            while (index < text.length()) {
                char c = text.charAt(index++);
                if (c == '"') {
                    closed = true;
                    break;
                }
                if (c == '\\') {
                    if (index == text.length()) {
                        throw new IllegalArgumentException("label escape");
                    }
                    c = switch (text.charAt(index++)) {
                        case 'n' -> '\n';
                        case '\\' -> '\\';
                        case '"' -> '"';
                        default -> throw new IllegalArgumentException("label escape");
                    };
                }
                value.append(c);
            }
            if (!closed || value.length() > 256 || labels.size() >= 16
                    || labels.putIfAbsent(name, value.toString()) != null) {
                throw new IllegalArgumentException("label bounds");
            }
            if (index < text.length() && (text.charAt(index++) != ',' || index == text.length())) {
                throw new IllegalArgumentException("label separator");
            }
        }
        return labels;
    }
}
