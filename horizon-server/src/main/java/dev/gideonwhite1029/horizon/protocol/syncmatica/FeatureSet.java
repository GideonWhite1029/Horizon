package dev.gideonwhite1029.horizon.protocol.syncmatica;

import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;

import java.util.ArrayList;
import java.util.Collection;
import java.util.List;
import java.util.Map;
import java.util.StringJoiner;
import java.util.regex.Pattern;

public class FeatureSet {

    private static final Pattern VERSION_PATTERN = Pattern.compile("^\\d+(\\.\\d+){2,4}$");
    private static final Map<String, FeatureSet> VERSION_FEATURES = Map.of(
        "0.1", new FeatureSet(List.of(Feature.CORE))
    );

    private final Collection<Feature> features;

    public FeatureSet(final Collection<Feature> features) {
        this.features = List.copyOf(features);
    }

    @Nullable
    public static FeatureSet fromVersionString(final @NotNull String version) {
        if (!VERSION_PATTERN.matcher(version).matches()) {
            return null;
        }
        final int firstDot = version.indexOf(".");
        String candidate = version;
        while (candidate.length() > firstDot) {
            if (VERSION_FEATURES.containsKey(candidate)) {
                return VERSION_FEATURES.get(candidate);
            }
            final int lastDot = candidate.lastIndexOf(".");
            candidate = candidate.substring(0, lastDot);
        }
        return null;
    }

    @NotNull
    public static FeatureSet fromString(final @NotNull String features) {
        final List<Feature> parsed = new ArrayList<>();
        for (final String feature : features.split("\n")) {
            final Feature f = Feature.fromString(feature);
            if (f != null) {
                parsed.add(f);
            }
        }
        return new FeatureSet(parsed);
    }

    @Override
    public String toString() {
        final StringJoiner output = new StringJoiner("\n");
        for (final Feature feature : features) {
            output.add(feature.name());
        }
        return output.toString();
    }

    public boolean hasFeature(final Feature f) {
        return features.contains(f);
    }
}
