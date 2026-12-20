package dev.gideonwhite1029.horizon.util;

import com.mojang.logging.LogUtils;
import dev.gideonwhite1029.horizon.HorizonConfig;
import org.objectweb.asm.ClassReader;
import org.objectweb.asm.Opcodes;
import org.objectweb.asm.Type;
import org.objectweb.asm.tree.AbstractInsnNode;
import org.objectweb.asm.tree.ClassNode;
import org.objectweb.asm.tree.FieldInsnNode;
import org.objectweb.asm.tree.FieldNode;
import org.objectweb.asm.tree.InsnNode;
import org.objectweb.asm.tree.JumpInsnNode;
import org.objectweb.asm.tree.LdcInsnNode;
import org.objectweb.asm.tree.MethodInsnNode;
import org.objectweb.asm.tree.MethodNode;
import org.objectweb.asm.tree.TypeInsnNode;
import org.slf4j.Logger;

import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.Enumeration;
import java.util.HashSet;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.jar.JarEntry;
import java.util.jar.JarFile;
import java.util.regex.Pattern;

/**
 * Heuristic, score-based obfuscation detector for plugin JAR files.
 *
 * <p>The detector combines class/member naming statistics, bytecode analysis and
 * JAR structure checks instead of triggering on a single weak signal. This keeps
 * false positives low for normal plugins while still catching heavily name-mangled,
 * string-encrypted or anti-analysis protected plugins.</p>
 */
public final class PluginObfuscationDetector {
    private static final Logger LOGGER = LogUtils.getLogger();

    private static final Pattern SHORT_NAME = Pattern.compile("^[A-Za-z0-9_]{1,2}$");
    private static final Pattern SEQUENTIAL_CLASS_NAME = Pattern.compile("^[A-Za-z]{1,2}\\d{1,4}$");
    private static final Pattern CONFUSION_CLASS_NAME = Pattern.compile("^[Il1O0]{3,}$");
    private static final Pattern SINGLE_CHAR_PACKAGE = Pattern.compile("^[A-Za-z]$");
    private static final Pattern BASE64_LIKE = Pattern.compile("^[A-Za-z0-9+/_-]{16,}={0,2}$");
    private static final Pattern HEX_LIKE = Pattern.compile("^[0-9a-fA-F]{24,}$");

    private static final Set<String> ANTI_ANALYSIS_KEYWORDS = Set.of(
        "jdwp", "-javaagent", "javaagent", "sun.java.command",
        "recaf", "jd-gui", "jd_gui", "jd.gui", "fernflower", "vineflower",
        "org/benf/cfr", "procyon", "bytecode-viewer", "bytecode viewer",
        "x64dbg", "ghidra", "frida", "xposed", "magisk",
        "virtualbox", "vmware", "sandboxie", "wireshark", "mitmproxy"
    );

    private static final Set<String> OBFUSCATOR_MARKERS = Set.of(
        "zelix", "klassmaster", "allatori", "skidfuscator",
        "paramorphism", "branchlock", "qprotect", "dasho"
    );

    private static final int MAX_FINDINGS = 12;
    private static final int MAX_MARKER_FINDINGS = 5;
    private static final double MAX_SIGNAL_MULTIPLIER = 2.5;
    private static final double MIN_THRESHOLD = 0.01;
    private static final double FULL_SAMPLE_SCALE = 1.0;
    private static final double STRING_SAMPLE_DIVISOR = 8.0;
    private static final int MANIFEST_READ_LIMIT_BYTES = 64 * 1024;

    // Scoring weights and thresholds.
    private static final double SCORE_SUSPICIOUS_NAMES = 30.0;
    private static final double SCORE_SHORT_NAMES = 20.0;
    private static final double SCORE_ADVANCED_NAMES = 25.0;
    private static final double SCORE_SINGLE_CHAR_PACKAGES = 10.0;
    private static final double SCORE_SEQUENTIAL_NAMES = 10.0;
    private static final double SCORE_ENCODED_STRINGS = 25.0;
    private static final double SCORE_STRING_DECRYPTORS = 25.0;
    private static final double SCORE_LARGE_INITIALIZERS = 15.0;
    private static final double SCORE_ANTI_ANALYSIS = 30.0;
    private static final double SCORE_EXCESSIVE_ACCESS = 12.0;
    private static final double SCORE_ARITHMETIC_OBFUSCATION = 12.0;
    private static final double SCORE_CRYPTO_APIS = 12.0;
    private static final double SCORE_OBFUSCATED_METHODS = 25.0;
    private static final double SCORE_CONTROL_FLOW = 12.0;
    private static final double SCORE_ANTI_ANALYSIS_API = 25.0;
    private static final double SCORE_REFLECTIVE_DEFINITION = 15.0;
    private static final double SCORE_MISMATCHED_CLASS_NAME = 55.0;
    private static final double SCORE_DUPLICATE_CLASS = 40.0;
    private static final double SCORE_DUPLICATE_ENTRY = 40.0;
    private static final double SCORE_SUSPICIOUS_PATH = 30.0;
    private static final double SCORE_UNPARSEABLE_BASE = 20.0;
    private static final double SCORE_UNPARSEABLE_RATIO = 60.0;
    private static final double SCORE_OBFUSCATOR_MARKER = 45.0;
    private static final double SCORE_CORRELATION_NAME_CODE = 15.0;
    private static final double SCORE_CORRELATION_ENCODED_CRYPTO = 15.0;
    private static final double SCORE_CORRELATION_REFLECTIVE_ENCODED = 25.0;
    private static final double SCORE_MAX = 100.0;
    private static final double SCORE_ROUNDING_FACTOR = 10.0;
    private static final double RATIO_EPSILON = 0.01;

    // Class/method analysis thresholds.
    private static final int MIN_SUSPICIOUS_STRING_LENGTH = 16;
    private static final int LONG_BLOB_LENGTH = 128;
    private static final int LOW_CONTROL_BOUND = 0x20;
    private static final int MAX_CONTROL_CHARACTER = 0x7f;
    private static final int ENTROPY_ALPHABET_SIZE = 128;
    private static final double MIN_BLOB_ENTROPY = 3.5;
    private static final double LOG_2 = Math.log(2.0);
    private static final int MIN_EXCESSIVE_ACCESS_MEMBERS = 4;
    private static final double EXCESSIVE_ACCESS_RATIO = 0.30;
    private static final int MIN_DECRYPTOR_INSTRUCTIONS = 8;
    private static final int MIN_OBFUSCATION_INSTRUCTIONS = 30;
    private static final int MIN_XOR_OPS = 6;
    private static final int MIN_LDC_CONSTANTS = 2;
    private static final double MIN_XOR_RATIO = 0.10;
    private static final double MIN_ARITHMETIC_RATIO = 0.45;
    private static final int MIN_JUMPS = 6;
    private static final int MIN_GOTOS = 2;
    private static final double MIN_JUMP_RATIO = 0.22;
    private static final int LARGE_INITIALIZER_INSTRUCTIONS = 300;
    private static final int LARGE_INITIALIZER_ARRAY_STORES = 20;
    private static final int LARGE_INITIALIZER_STRINGS = 30;

    private PluginObfuscationDetector() {
    }

    public record DetectionResult(boolean detected, double score, List<String> findings) {
        public DetectionResult {
            findings = List.copyOf(findings);
        }

        public String describe() {
            final String base = "confidence score " + String.format(Locale.ROOT, "%.0f", this.score) + "/100";
            return this.findings.isEmpty() ? base : base + ": " + String.join("; ", this.findings);
        }
    }

    private record Signal(String detail, double points) {
    }

    private static final class ScoreBuilder {
        private final List<Signal> signals = new ArrayList<>();
        private double score;

        private void add(String detail, double points) {
            if (points <= 0.0) {
                return;
            }
            this.signals.add(new Signal(detail, points));
            this.score += points;
        }

        private void addRatio(String label, int count, int total, double threshold, double weight, double sampleScale) {
            if (count <= 0 || total <= 0) {
                return;
            }
            final double ratio = (double) count / total;
            final double effectiveThreshold = threshold <= 0.0 ? MIN_THRESHOLD : threshold;
            if (ratio < effectiveThreshold) {
                return;
            }
            final double multiplier = Math.min(MAX_SIGNAL_MULTIPLIER, ratio / effectiveThreshold);
            final double points = weight * multiplier * Math.max(0.0, Math.min(1.0, sampleScale));
            this.add(String.format(Locale.ROOT, "%s (%d/%d = %.0f%%)", label, count, total, ratio * 100.0), points);
        }

        private DetectionResult build(double detectionThreshold) {
            this.signals.sort(Comparator.comparingDouble(Signal::points).reversed());
            final List<String> findings = this.signals.stream()
                .limit(MAX_FINDINGS)
                .map(signal -> String.format(Locale.ROOT, "%s (+%.0f)", signal.detail(), signal.points()))
                .toList();
            return new DetectionResult(
                this.score >= detectionThreshold,
                Math.min(SCORE_MAX, Math.round(this.score * SCORE_ROUNDING_FACTOR) / SCORE_ROUNDING_FACTOR),
                findings
            );
        }
    }

    public static DetectionResult detect(JarFile jarFile) {
        final JarAnalysis analysis = new JarAnalysis();
        try {
            scanJar(jarFile, analysis);
        } catch (RuntimeException e) {
            LOGGER.warn("Failed to inspect plugin JAR {} for obfuscation", jarName(jarFile), e);
            return new DetectionResult(false, 0.0, List.of());
        }
        return score(analysis);
    }

    private static void scanJar(JarFile jarFile, JarAnalysis analysis) {
        final Enumeration<JarEntry> entries = jarFile.entries();
        while (entries.hasMoreElements()) {
            final JarEntry entry = entries.nextElement();
            final String entryName = entry.getName();

            if (isSuspiciousEntryPath(entryName)) {
                analysis.suspiciousEntryPaths++;
            }
            if (!entry.isDirectory() && !analysis.seenEntryNames.add(entryName)) {
                analysis.duplicateEntries++;
            }
            if (entryName.equalsIgnoreCase("META-INF/MANIFEST.MF")) {
                inspectManifest(jarFile, entry, analysis.obfuscatorMarkerHits);
                continue;
            }
            if (!isClassEntry(entryName)) {
                continue;
            }

            analysis.totalClasses++;
            analyzeClassEntry(jarFile, entry, entryName, analysis);
        }
    }

    private static boolean isClassEntry(String entryName) {
        return entryName.endsWith(".class")
            && !entryName.startsWith("META-INF/versions/")
            && !entryName.equals("module-info.class")
            && !entryName.endsWith("/package-info.class")
            && !entryName.equals("package-info.class");
    }

    private static void analyzeClassEntry(JarFile jarFile, JarEntry entry, String entryName, JarAnalysis analysis) {
        final String internalName = entryName.substring(0, entryName.length() - 6);
        final int lastSlash = internalName.lastIndexOf('/');
        final String simpleName = lastSlash >= 0 ? internalName.substring(lastSlash + 1) : internalName;
        final String packagePath = lastSlash >= 0 ? internalName.substring(0, lastSlash) : "";

        classifyClassName(simpleName, packagePath, analysis);

        try (InputStream input = jarFile.getInputStream(entry)) {
            final ClassReader reader = new ClassReader(input);
            final ClassNode classNode = new ClassNode();
            reader.accept(classNode, ClassReader.SKIP_FRAMES | ClassReader.SKIP_DEBUG);
            analysis.parsedClasses++;

            if (!analysis.seenClassNames.add(classNode.name)) {
                analysis.duplicateClasses++;
            }
            if (!classNode.name.equals(internalName)) {
                analysis.mismatchedClassNames++;
            }

            analysis.add(analyzeClass(classNode));
        } catch (Exception | LinkageError e) {
            analysis.unparseableClasses++;
            LOGGER.debug("Failed to parse class " + entryName + " in plugin JAR " + jarName(jarFile), e);
        }
    }

    private static void classifyClassName(String simpleName, String packagePath, JarAnalysis analysis) {
        if (isAnonymousClass(simpleName)) {
            return;
        }
        analysis.namedClasses++;

        String leafName = simpleName;
        final int dollar = leafName.lastIndexOf('$');
        if (dollar >= 0) {
            leafName = leafName.substring(dollar + 1);
        }

        final boolean shortName = SHORT_NAME.matcher(leafName).matches();
        final boolean sequentialName = !shortName && SEQUENTIAL_CLASS_NAME.matcher(leafName).matches();
        final boolean confusionName = CONFUSION_CLASS_NAME.matcher(leafName).matches();
        final boolean unicodeName = containsNonAscii(leafName) || containsNonAscii(packagePath);
        final boolean suspiciousPackage = hasSingleCharPackage(packagePath);

        if (shortName) {
            analysis.shortNameClasses++;
        } else if (sequentialName) {
            analysis.sequentialNameClasses++;
        }
        if (confusionName || unicodeName) {
            analysis.advancedNameClasses++;
        }
        if (suspiciousPackage) {
            analysis.suspiciousPackageClasses++;
        }
        if (shortName || sequentialName || confusionName || unicodeName || suspiciousPackage) {
            analysis.suspiciousNameClasses++;
        }
    }

    private static DetectionResult score(JarAnalysis analysis) {
        final ScoreContext context = new ScoreContext(analysis);
        context.addRatioSignals();
        context.addAnomalySignals();
        context.addCorrelationSignals();
        return context.scores.build(HorizonConfig.obfuscationScoreThreshold);
    }

    private static final class ScoreContext {
        private final JarAnalysis stats;
        private final ScoreBuilder scores = new ScoreBuilder();
        private final double suspiciousNameThreshold;
        private final double shortNameThreshold;
        private final double advancedThreshold;
        private final double encryptedStringThreshold;
        private final double antiAnalysisThreshold;
        private final double cryptoThreshold;
        private final double arithmeticThreshold;
        private final double controlFlowThreshold;
        private final double excessiveAccessThreshold;
        private final double memberNameThreshold;
        private final double suspiciousNameRatio;
        private final double shortNameRatio;
        private final double advancedNameRatio;
        private final double encryptedStringRatio;
        private final double stringDecryptorRatio;
        private final double antiAnalysisRatio;
        private final double cryptoRatio;
        private final double memberNameRatio;

        private ScoreContext(JarAnalysis stats) {
            this.stats = stats;
            final boolean smallPlugin = stats.namedClasses < Math.max(1, HorizonConfig.minimumClassesForLargePlugin);
            this.suspiciousNameThreshold = smallPlugin
                ? Math.max(HorizonConfig.suspiciousNameThreshold, HorizonConfig.smallPluginShortNameThreshold)
                : HorizonConfig.suspiciousNameThreshold;
            this.shortNameThreshold = smallPlugin
                ? HorizonConfig.smallPluginShortNameThreshold
                : HorizonConfig.shortNameThreshold;
            this.advancedThreshold = HorizonConfig.advancedObfuscationThreshold;
            this.encryptedStringThreshold = HorizonConfig.encryptedStringThreshold;
            this.antiAnalysisThreshold = HorizonConfig.antiDebugThreshold;
            this.cryptoThreshold = HorizonConfig.cryptoUsageThreshold;
            this.arithmeticThreshold = HorizonConfig.arithmeticObfuscationThreshold;
            this.controlFlowThreshold = HorizonConfig.controlFlowThreshold;
            this.excessiveAccessThreshold = HorizonConfig.accessObfuscationThreshold;
            this.memberNameThreshold = HorizonConfig.memberNameThreshold;

            this.suspiciousNameRatio = ratio(stats.suspiciousNameClasses, stats.namedClasses);
            this.shortNameRatio = ratio(stats.shortNameClasses, stats.namedClasses);
            this.advancedNameRatio = ratio(stats.advancedNameClasses, stats.namedClasses);
            this.encryptedStringRatio = ratio(stats.suspiciousStrings, stats.totalStrings);
            this.stringDecryptorRatio = ratio(stats.stringDecryptorClasses, stats.parsedClasses);
            this.antiAnalysisRatio = ratio(stats.antiAnalysisClasses, stats.parsedClasses);
            this.cryptoRatio = ratio(stats.cryptoClasses, stats.parsedClasses);
            this.memberNameRatio = ratio(stats.obfuscatedMethodNames, stats.totalMethodNames);
        }

        private void addRatioSignals() {
            scores.addRatio("suspicious class names", stats.suspiciousNameClasses, stats.namedClasses,
                suspiciousNameThreshold, SCORE_SUSPICIOUS_NAMES, FULL_SAMPLE_SCALE);
            scores.addRatio("very short class names", stats.shortNameClasses, stats.namedClasses,
                shortNameThreshold, SCORE_SHORT_NAMES, FULL_SAMPLE_SCALE);
            scores.addRatio("advanced class name anomalies", stats.advancedNameClasses, stats.namedClasses,
                advancedThreshold, SCORE_ADVANCED_NAMES, FULL_SAMPLE_SCALE);
            scores.addRatio("sequential class names", stats.sequentialNameClasses, stats.namedClasses,
                advancedThreshold, SCORE_SEQUENTIAL_NAMES, FULL_SAMPLE_SCALE);
            scores.addRatio("encoded/encrypted string constants", stats.suspiciousStrings, stats.totalStrings,
                encryptedStringThreshold, SCORE_ENCODED_STRINGS, stats.totalStrings / STRING_SAMPLE_DIVISOR);
            scores.addRatio("string decryption routines", stats.stringDecryptorClasses, stats.parsedClasses,
                encryptedStringThreshold, SCORE_STRING_DECRYPTORS, FULL_SAMPLE_SCALE);
            scores.addRatio("large obfuscated static initializers", stats.largeInitializerClasses, stats.parsedClasses,
                encryptedStringThreshold, SCORE_LARGE_INITIALIZERS, FULL_SAMPLE_SCALE);
            scores.addRatio("anti-debug/anti-analysis indicators", stats.antiAnalysisClasses, stats.parsedClasses,
                antiAnalysisThreshold, SCORE_ANTI_ANALYSIS, FULL_SAMPLE_SCALE);
            scores.addRatio("excessive synthetic/access flags", stats.excessiveAccessClasses, stats.parsedClasses,
                excessiveAccessThreshold, SCORE_EXCESSIVE_ACCESS, FULL_SAMPLE_SCALE);
            scores.addRatio("constant/arithmetic obfuscation", stats.arithmeticObfuscationClasses, stats.parsedClasses,
                arithmeticThreshold, SCORE_ARITHMETIC_OBFUSCATION, FULL_SAMPLE_SCALE);
            scores.addRatio("suspicious cryptographic APIs", stats.cryptoClasses, stats.parsedClasses,
                cryptoThreshold, SCORE_CRYPTO_APIS, FULL_SAMPLE_SCALE);
            scores.addRatio("obfuscated method names", stats.obfuscatedMethodNames, stats.totalMethodNames,
                memberNameThreshold, SCORE_OBFUSCATED_METHODS, stats.totalMethodNames / STRING_SAMPLE_DIVISOR);
            scores.addRatio("control-flow obfuscation", stats.controlFlowObfuscationClasses, stats.parsedClasses,
                controlFlowThreshold, SCORE_CONTROL_FLOW, FULL_SAMPLE_SCALE);
        }

        private void addAnomalySignals() {
            if (stats.suspiciousPackageClasses > 0) {
                final double packageRatio = ratio(stats.suspiciousPackageClasses, stats.namedClasses);
                scores.add("single-letter class packages (" + stats.suspiciousPackageClasses + "/" + stats.namedClasses + ")",
                    SCORE_SINGLE_CHAR_PACKAGES * Math.min(MAX_SIGNAL_MULTIPLIER,
                        packageRatio / Math.max(RATIO_EPSILON, suspiciousNameThreshold)));
            }
            if (stats.antiAnalysisApiClasses > 0) {
                scores.add("JVM instrumentation/attach API references (" + stats.antiAnalysisApiClasses + " class(es))",
                    SCORE_ANTI_ANALYSIS_API);
            }
            if (stats.reflectiveClassDefinitionClasses > 0) {
                scores.add("runtime class definition APIs (" + stats.reflectiveClassDefinitionClasses + " class(es))",
                    SCORE_REFLECTIVE_DEFINITION);
            }
            if (stats.mismatchedClassNames > 0) {
                scores.add("class entry path does not match internal class name (" + stats.mismatchedClassNames + " class(es))",
                    SCORE_MISMATCHED_CLASS_NAME);
            }
            if (stats.duplicateClasses > 0) {
                scores.add("duplicate class definitions (" + stats.duplicateClasses + ")", SCORE_DUPLICATE_CLASS);
            }
            if (stats.duplicateEntries > 0) {
                scores.add("duplicate JAR entries (" + stats.duplicateEntries + ")", SCORE_DUPLICATE_ENTRY);
            }
            if (stats.suspiciousEntryPaths > 0) {
                scores.add("suspicious JAR entry paths (" + stats.suspiciousEntryPaths + ")", SCORE_SUSPICIOUS_PATH);
            }
            if (stats.unparseableClasses > 0) {
                final double unparseableRatio = ratio(stats.unparseableClasses, stats.totalClasses);
                scores.add("unreadable/corrupt class files (" + stats.unparseableClasses + "/" + stats.totalClasses + ")",
                    SCORE_UNPARSEABLE_BASE + SCORE_UNPARSEABLE_RATIO * unparseableRatio);
            }
            if (!stats.obfuscatorMarkerHits.isEmpty()) {
                final String markers = String.join(", ", stats.obfuscatorMarkerHits.stream()
                    .limit(MAX_MARKER_FINDINGS)
                    .toList());
                scores.add("known obfuscator marker(s): " + markers, SCORE_OBFUSCATOR_MARKER);
            }
        }

        private void addCorrelationSignals() {
            final boolean encodedStringSignal = encryptedStringRatio >= encryptedStringThreshold
                || stringDecryptorRatio >= encryptedStringThreshold;
            final boolean nameSignal = suspiciousNameRatio >= suspiciousNameThreshold
                || shortNameRatio >= shortNameThreshold
                || advancedNameRatio >= advancedThreshold
                || memberNameRatio >= memberNameThreshold;
            final boolean codeSignal = encodedStringSignal || antiAnalysisRatio >= antiAnalysisThreshold;
            final boolean cryptoSignal = cryptoRatio >= cryptoThreshold;

            if (nameSignal && codeSignal) {
                scores.add("correlation: name obfuscation together with string/anti-analysis indicators",
                    SCORE_CORRELATION_NAME_CODE);
            }
            if (encodedStringSignal && cryptoSignal) {
                scores.add("correlation: encrypted strings together with cryptographic APIs",
                    SCORE_CORRELATION_ENCODED_CRYPTO);
            }
            if (stats.reflectiveClassDefinitionClasses > 0 && encodedStringSignal) {
                scores.add("correlation: runtime class definition together with string decryption/encryption",
                    SCORE_CORRELATION_REFLECTIVE_ENCODED);
            }
        }
    }

    private record ClassSignals(
        int totalStrings,
        int suspiciousStrings,
        int totalMethodNames,
        int obfuscatedMethodNames,
        boolean stringDecryptor,
        boolean largeInitializer,
        boolean antiAnalysis,
        boolean antiAnalysisApi,
        boolean reflectiveClassDefinition,
        boolean crypto,
        boolean arithmeticObfuscation,
        boolean controlFlowObfuscation,
        boolean excessiveAccess,
        Set<String> obfuscatorMarkers
    ) {
        private ClassSignals {
            obfuscatorMarkers = Set.copyOf(obfuscatorMarkers);
        }
    }

    private static final class JarAnalysis {
        private int totalClasses;
        private int namedClasses;
        private int parsedClasses;
        private int unparseableClasses;
        private int suspiciousNameClasses;
        private int shortNameClasses;
        private int sequentialNameClasses;
        private int advancedNameClasses;
        private int suspiciousPackageClasses;

        private int totalStrings;
        private int suspiciousStrings;
        private int stringDecryptorClasses;
        private int largeInitializerClasses;
        private int antiAnalysisClasses;
        private int antiAnalysisApiClasses;
        private int reflectiveClassDefinitionClasses;
        private int cryptoClasses;
        private int arithmeticObfuscationClasses;
        private int controlFlowObfuscationClasses;
        private int excessiveAccessClasses;

        private int totalMethodNames;
        private int obfuscatedMethodNames;

        private int mismatchedClassNames;
        private int duplicateClasses;
        private int duplicateEntries;
        private int suspiciousEntryPaths;
        private final Set<String> seenEntryNames = new HashSet<>();
        private final Set<String> seenClassNames = new HashSet<>();
        private final Set<String> obfuscatorMarkerHits = new LinkedHashSet<>();

        private void add(ClassSignals signals) {
            totalStrings += signals.totalStrings;
            suspiciousStrings += signals.suspiciousStrings;
            totalMethodNames += signals.totalMethodNames;
            obfuscatedMethodNames += signals.obfuscatedMethodNames;
            if (signals.stringDecryptor) {
                stringDecryptorClasses++;
            }
            if (signals.largeInitializer) {
                largeInitializerClasses++;
            }
            if (signals.antiAnalysis) {
                antiAnalysisClasses++;
            }
            if (signals.antiAnalysisApi) {
                antiAnalysisApiClasses++;
            }
            if (signals.reflectiveClassDefinition) {
                reflectiveClassDefinitionClasses++;
            }
            if (signals.crypto) {
                cryptoClasses++;
            }
            if (signals.arithmeticObfuscation) {
                arithmeticObfuscationClasses++;
            }
            if (signals.controlFlowObfuscation) {
                controlFlowObfuscationClasses++;
            }
            if (signals.excessiveAccess) {
                excessiveAccessClasses++;
            }
            obfuscatorMarkerHits.addAll(signals.obfuscatorMarkers);
        }
    }

    private static final class ClassAnalysis {
        private int totalStrings;
        private int suspiciousStrings;
        private int totalMethodNames;
        private int obfuscatedMethodNames;
        private int nonCompilerMembers;
        private int syntheticMembers;
        private boolean stringDecryptor;
        private boolean largeInitializer;
        private boolean antiAnalysis;
        private boolean antiAnalysisApi;
        private boolean reflectiveClassDefinition;
        private boolean crypto;
        private boolean arithmeticObfuscation;
        private boolean controlFlowObfuscation;
        private boolean excessiveAccess;
        private final Set<String> obfuscatorMarkers = new LinkedHashSet<>();

        private ClassSignals build() {
            return new ClassSignals(
                totalStrings,
                suspiciousStrings,
                totalMethodNames,
                obfuscatedMethodNames,
                stringDecryptor,
                largeInitializer,
                antiAnalysis,
                antiAnalysisApi,
                reflectiveClassDefinition,
                crypto,
                arithmeticObfuscation,
                controlFlowObfuscation,
                excessiveAccess,
                obfuscatorMarkers
            );
        }
    }

    private static final class MethodAnalysis {
        private final boolean initializer;
        private int instructions;
        private int arithmeticOps;
        private int xorShiftOps;
        private int ldcConstants;
        private int jumps;
        private int gotos;
        private int arrayStores;
        private int constantStringsInMethod;
        private boolean hasXor;
        private boolean hasStringConstructor;
        private boolean hasDecode;

        private MethodAnalysis(boolean initializer) {
            this.initializer = initializer;
        }
    }

    private static ClassSignals analyzeClass(ClassNode classNode) {
        final ClassAnalysis accumulator = new ClassAnalysis();

        if (classNode.methods != null) {
            for (MethodNode method : classNode.methods) {
                inspectMethodMember(method, accumulator);
                analyzeMethodInstructions(method, accumulator);
            }
        }
        if (classNode.fields != null) {
            for (FieldNode field : classNode.fields) {
                inspectFieldMember(field, accumulator);
            }
        }
        accumulator.excessiveAccess = accumulator.nonCompilerMembers >= MIN_EXCESSIVE_ACCESS_MEMBERS
            && (double) accumulator.syntheticMembers / accumulator.nonCompilerMembers > EXCESSIVE_ACCESS_RATIO;

        return accumulator.build();
    }

    private static void inspectMethodMember(MethodNode method, ClassAnalysis accumulator) {
        if (method.name.startsWith("<") || isCompilerGeneratedName(method.name)) {
            return;
        }
        accumulator.totalMethodNames++;
        if (SHORT_NAME.matcher(method.name).matches()) {
            accumulator.obfuscatedMethodNames++;
        }
        accumulator.nonCompilerMembers++;
        if ((method.access & (Opcodes.ACC_SYNTHETIC | Opcodes.ACC_BRIDGE)) != 0) {
            accumulator.syntheticMembers++;
        }
    }

    private static void inspectFieldMember(FieldNode field, ClassAnalysis accumulator) {
        if (isCompilerGeneratedName(field.name)) {
            return;
        }
        accumulator.nonCompilerMembers++;
        if ((field.access & Opcodes.ACC_SYNTHETIC) != 0) {
            accumulator.syntheticMembers++;
        }
    }

    private static void analyzeMethodInstructions(MethodNode method, ClassAnalysis accumulator) {
        if (method.instructions == null) {
            return;
        }
        final MethodAnalysis methodStats = new MethodAnalysis(method.name.equals("<clinit>"));
        for (AbstractInsnNode insn = method.instructions.getFirst(); insn != null; insn = insn.getNext()) {
            methodStats.instructions++;
            inspectInstruction(insn, methodStats, accumulator);
        }
        applyMethodHeuristics(method, methodStats, accumulator);
    }

    private static void inspectInstruction(AbstractInsnNode insn, MethodAnalysis methodStats, ClassAnalysis accumulator) {
        if (insn instanceof LdcInsnNode ldcInsn) {
            inspectLdc(ldcInsn, methodStats, accumulator);
        } else if (insn instanceof InsnNode insnNode) {
            inspectOpcode(insnNode.getOpcode(), methodStats);
        } else if (insn instanceof JumpInsnNode jumpInsn) {
            methodStats.jumps++;
            if (jumpInsn.getOpcode() == Opcodes.GOTO) {
                methodStats.gotos++;
            }
        } else if (insn instanceof MethodInsnNode methodInsn) {
            inspectMethodCall(methodInsn, methodStats, accumulator);
        } else if (insn instanceof FieldInsnNode fieldInsn) {
            if (referencesAntiAnalysisApi(fieldInsn.owner)) {
                accumulator.antiAnalysis = true;
                accumulator.antiAnalysisApi = true;
            }
        } else if (insn instanceof TypeInsnNode typeInsn) {
            if (referencesAntiAnalysisApi(typeInsn.desc)) {
                accumulator.antiAnalysis = true;
                accumulator.antiAnalysisApi = true;
            }
        }
    }

    private static void inspectLdc(LdcInsnNode ldcInsn, MethodAnalysis methodStats, ClassAnalysis accumulator) {
        if (ldcInsn.cst instanceof String value) {
            accumulator.totalStrings++;
            methodStats.constantStringsInMethod++;
            if (isSuspiciousString(value)) {
                accumulator.suspiciousStrings++;
            }
            final String lower = value.toLowerCase(Locale.ROOT);
            if (containsAntiAnalysisKeyword(lower)) {
                accumulator.antiAnalysis = true;
            }
            for (String marker : OBFUSCATOR_MARKERS) {
                if (lower.contains(marker)) {
                    accumulator.obfuscatorMarkers.add(marker);
                }
            }
        } else if (ldcInsn.cst instanceof Number) {
            methodStats.ldcConstants++;
        } else if (ldcInsn.cst instanceof Type type && referencesAntiAnalysisApi(type.getInternalName())) {
            accumulator.antiAnalysis = true;
            accumulator.antiAnalysisApi = true;
        }
    }

    private static void inspectOpcode(int opcode, MethodAnalysis methodStats) {
        if (opcode == Opcodes.IXOR || opcode == Opcodes.LXOR) {
            methodStats.xorShiftOps++;
            methodStats.arithmeticOps++;
            methodStats.hasXor = true;
        } else if (opcode == Opcodes.ISHL || opcode == Opcodes.ISHR || opcode == Opcodes.IUSHR
            || opcode == Opcodes.LSHL || opcode == Opcodes.LSHR || opcode == Opcodes.LUSHR) {
            methodStats.xorShiftOps++;
            methodStats.arithmeticOps++;
        } else if (opcode == Opcodes.IAND || opcode == Opcodes.LAND
            || opcode == Opcodes.IOR || opcode == Opcodes.LOR
            || opcode == Opcodes.IADD || opcode == Opcodes.LADD
            || opcode == Opcodes.ISUB || opcode == Opcodes.LSUB
            || opcode == Opcodes.IMUL || opcode == Opcodes.LMUL
            || opcode == Opcodes.IDIV || opcode == Opcodes.LDIV
            || opcode == Opcodes.IREM || opcode == Opcodes.LREM) {
            methodStats.arithmeticOps++;
        } else if (opcode >= Opcodes.IASTORE && opcode <= Opcodes.SASTORE) {
            methodStats.arrayStores++;
        }
    }

    private static void inspectMethodCall(MethodInsnNode methodInsn, MethodAnalysis methodStats, ClassAnalysis accumulator) {
        final String owner = methodInsn.owner;
        final String name = methodInsn.name;

        if (referencesAntiAnalysisApi(owner)) {
            accumulator.antiAnalysis = true;
            accumulator.antiAnalysisApi = true;
        }
        if (isRuntimeClassDefinition(methodInsn)) {
            accumulator.reflectiveClassDefinition = true;
        }
        if (owner.startsWith("javax/crypto/")
            || owner.equals("java/security/KeyPairGenerator")
            || owner.equals("java/security/KeyGenerator")) {
            accumulator.crypto = true;
        }
        if (owner.equals("java/lang/String") && name.equals("<init>")
            && (methodInsn.desc.startsWith("([C") || methodInsn.desc.startsWith("([B"))) {
            methodStats.hasStringConstructor = true;
        }
        if ((owner.startsWith("java/util/Base64") && name.toLowerCase(Locale.ROOT).contains("decode"))
            || (owner.startsWith("javax/crypto/Cipher") && (name.equals("doFinal") || name.equals("update")))) {
            methodStats.hasDecode = true;
        }
    }

    private static void applyMethodHeuristics(MethodNode method, MethodAnalysis methodStats, ClassAnalysis accumulator) {
        final int instructions = methodStats.instructions;
        if (instructions >= MIN_OBFUSCATION_INSTRUCTIONS
            && methodStats.xorShiftOps >= MIN_XOR_OPS
            && methodStats.ldcConstants >= MIN_LDC_CONSTANTS
            && ((double) methodStats.xorShiftOps / instructions > MIN_XOR_RATIO
                || (double) methodStats.arithmeticOps / instructions > MIN_ARITHMETIC_RATIO)) {
            accumulator.arithmeticObfuscation = true;
        }
        if (instructions >= MIN_OBFUSCATION_INSTRUCTIONS
            && methodStats.jumps >= MIN_JUMPS
            && methodStats.gotos >= MIN_GOTOS
            && (double) methodStats.jumps / instructions > MIN_JUMP_RATIO) {
            accumulator.controlFlowObfuscation = true;
        }
        if (methodStats.initializer
            && instructions > LARGE_INITIALIZER_INSTRUCTIONS
            && (methodStats.arrayStores > LARGE_INITIALIZER_ARRAY_STORES
                || methodStats.constantStringsInMethod > LARGE_INITIALIZER_STRINGS)) {
            accumulator.largeInitializer = true;
        }

        final Type returnType = Type.getReturnType(method.desc);
        final boolean returnsString = returnType.getSort() == Type.OBJECT
            && returnType.getInternalName().equals("java/lang/String");
        final String lowerName = method.name.toLowerCase(Locale.ROOT);
        final boolean suspiciousMethodName = lowerName.contains("decrypt") || lowerName.contains("deobf");
        if (methodStats.hasStringConstructor
            && (methodStats.hasXor || methodStats.hasDecode)
            && (returnsString || suspiciousMethodName)
            && instructions >= MIN_DECRYPTOR_INSTRUCTIONS) {
            accumulator.stringDecryptor = true;
        }
    }

    private static void inspectManifest(JarFile jarFile, JarEntry entry, Set<String> markerHits) {
        try (InputStream input = jarFile.getInputStream(entry)) {
            final byte[] bytes = input.readNBytes(MANIFEST_READ_LIMIT_BYTES);
            final String manifest = new String(bytes, StandardCharsets.UTF_8).toLowerCase(Locale.ROOT);
            for (String marker : OBFUSCATOR_MARKERS) {
                if (manifest.contains(marker)) {
                    markerHits.add(marker);
                }
            }
            if (manifest.contains("obfuscated-by:")) {
                markerHits.add("manifest obfuscated-by");
            }
        } catch (IOException e) {
            LOGGER.debug("Failed to read manifest from plugin JAR " + jarName(jarFile), e);
        }
    }

    private static String jarName(JarFile jarFile) {
        if (jarFile == null) {
            return "unknown";
        }
        final String name = jarFile.getName();
        return name != null ? name : "unknown";
    }

    private static boolean containsAntiAnalysisKeyword(String lowerValue) {
        for (String keyword : ANTI_ANALYSIS_KEYWORDS) {
            if (lowerValue.contains(keyword)) {
                return true;
            }
        }
        return false;
    }

    private static boolean referencesAntiAnalysisApi(String owner) {
        return owner != null && (owner.contains("com/sun/tools/attach/") || owner.contains("java/lang/instrument/"));
    }

    private static boolean isRuntimeClassDefinition(MethodInsnNode insn) {
        final String owner = insn.owner;
        final String name = insn.name;
        if (owner.equals("java/lang/ClassLoader")) {
            return name.equals("defineClass") || name.equals("defineAnonymousClass");
        }
        if (owner.equals("java/lang/invoke/MethodHandles$Lookup")) {
            return name.equals("defineClass") || name.equals("defineHiddenClass") || name.equals("defineHiddenClassWithClassData");
        }
        if (owner.equals("sun/misc/Unsafe") || owner.equals("jdk/internal/misc/Unsafe")) {
            return name.equals("defineClass") || name.equals("defineAnonymousClass");
        }
        return false;
    }

    private static boolean isSuspiciousString(String value) {
        final int length = value.length();
        if (length < MIN_SUSPICIOUS_STRING_LENGTH) {
            return false;
        }
        for (int i = 0; i < length; i++) {
            final char c = value.charAt(i);
            if ((c < LOW_CONTROL_BOUND && c != '\n' && c != '\r' && c != '\t') || c == MAX_CONTROL_CHARACTER) {
                return true;
            }
        }
        if (BASE64_LIKE.matcher(value).matches() && looksLikeEncodedBlob(value)) {
            return true;
        }
        if (HEX_LIKE.matcher(value).matches() && hasHexMixedCharacters(value)) {
            return true;
        }
        return length >= LONG_BLOB_LENGTH && !value.contains(" ") && looksLikeEncodedBlob(value);
    }

    private static boolean looksLikeEncodedBlob(String value) {
        boolean hasUpper = false;
        boolean hasLower = false;
        boolean hasDigit = false;
        for (int i = 0; i < value.length(); i++) {
            final char c = value.charAt(i);
            if (c >= 'A' && c <= 'Z') {
                hasUpper = true;
            } else if (c >= 'a' && c <= 'z') {
                hasLower = true;
            } else if (c >= '0' && c <= '9') {
                hasDigit = true;
            }
        }
        return hasDigit && hasUpper && hasLower && shannonEntropy(value) >= MIN_BLOB_ENTROPY;
    }

    private static boolean hasHexMixedCharacters(String value) {
        boolean hasDigit = false;
        boolean hasLetter = false;
        for (int i = 0; i < value.length(); i++) {
            final char c = value.charAt(i);
            if (c >= '0' && c <= '9') {
                hasDigit = true;
            } else if ((c >= 'a' && c <= 'f') || (c >= 'A' && c <= 'F')) {
                hasLetter = true;
            }
        }
        return hasDigit && hasLetter;
    }

    private static double shannonEntropy(String value) {
        final int[] counts = new int[ENTROPY_ALPHABET_SIZE];
        for (int i = 0; i < value.length(); i++) {
            final char c = value.charAt(i);
            if (c < counts.length) {
                counts[c]++;
            }
        }
        double entropy = 0.0;
        for (int count : counts) {
            if (count == 0) {
                continue;
            }
            final double probability = (double) count / value.length();
            entropy -= probability * (Math.log(probability) / LOG_2);
        }
        return entropy;
    }

    private static boolean isAnonymousClass(String simpleName) {
        final int dollar = simpleName.lastIndexOf('$');
        if (dollar < 0 || dollar == simpleName.length() - 1) {
            return false;
        }
        return Character.isDigit(simpleName.charAt(dollar + 1));
    }

    private static boolean hasSingleCharPackage(String packagePath) {
        if (packagePath.isEmpty()) {
            return false;
        }
        for (String segment : packagePath.split("/")) {
            if (SINGLE_CHAR_PACKAGE.matcher(segment).matches()) {
                return true;
            }
        }
        return false;
    }

    private static boolean containsNonAscii(String value) {
        for (int i = 0; i < value.length(); i++) {
            if (value.charAt(i) > MAX_CONTROL_CHARACTER) {
                return true;
            }
        }
        return false;
    }

    private static boolean isCompilerGeneratedName(String name) {
        return name.startsWith("lambda$")
            || name.startsWith("access$")
            || name.endsWith("$default")
            || name.endsWith("$annotations")
            || name.endsWith("$delegate")
            || name.contains("$");
    }

    private static boolean isSuspiciousEntryPath(String entryName) {
        return entryName.startsWith("/")
            || entryName.contains("\\")
            || entryName.contains("\0")
            || entryName.contains("../")
            || entryName.equals("..")
            || entryName.contains("/../");
    }

    private static double ratio(int count, int total) {
        return total <= 0 ? 0.0 : (double) count / total;
    }
}
