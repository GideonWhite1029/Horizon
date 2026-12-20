package dev.gideonwhite1029.horizon.commands;

import dev.gideonwhite1029.horizon.HorizonConfig;
import dev.gideonwhite1029.horizon.HorizonLogger;
import dev.gideonwhite1029.horizon.config.ConfigConvert;
import dev.gideonwhite1029.horizon.config.ConfigVerify;
import dev.gideonwhite1029.horizon.config.GlobalConfig;
import dev.gideonwhite1029.horizon.config.RemovedConfig;

import java.lang.reflect.Constructor;
import java.lang.reflect.Field;
import java.lang.reflect.Modifier;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.logging.Level;

public class GlobalConfigManager {

    private static final String SETTINGS_PREFIX = "settings.";

    private static volatile boolean firstLoad = true;
    private static final Map<String, VerifiedConfig> verifiedConfigs = new ConcurrentHashMap<>();

    public static synchronized void init() {
        verifiedConfigs.clear();
        List<VerifiedConfig> loadedConfigs = new ArrayList<>();

        Class<HorizonConfig> clazz = HorizonConfig.class;
        for (Field field : clazz.getDeclaredFields()) {
            if (Modifier.isStatic(field.getModifiers())) {
                field.setAccessible(true);

                RemovedConfig removedConfig = field.getAnnotation(RemovedConfig.class);
                if (removedConfig != null) {
                    RemovedVerifiedConfig.build(removedConfig, field).run();
                }

                GlobalConfig globalConfig = field.getAnnotation(GlobalConfig.class);
                if (globalConfig != null) {
                    try {
                        VerifiedConfig verifiedConfig = VerifiedConfig.build(globalConfig, field);
                        String key = toConfigKey(verifiedConfig.path());

                        if (globalConfig.lock() && !firstLoad) {
                            verifiedConfigs.put(key, verifiedConfig);
                            continue;
                        }

                        ConfigVerify<?> verify = verifiedConfig.verify();
                        boolean isEnumConfig = verify instanceof ConfigVerify.EnumConfigVerify<?>;

                        Object fieldDefaultValue = field.get(null);
                        Object configDefaultValue = isEnumConfig ? fieldDefaultValue.toString() : fieldDefaultValue;
                        HorizonConfig.config.addDefault(verifiedConfig.path(), configDefaultValue);
                        if (!HorizonConfig.config.contains(verifiedConfig.path(), true)) {
                            // Bukkit's setComments() only attaches comments to paths that
                            // already exist in the config section, not to defaults.
                            HorizonConfig.config.set(verifiedConfig.path(), configDefaultValue);
                        }

                        List<String> commentLines = buildCommentLines(globalConfig.comment());
                        HorizonConfig.config.setComments(verifiedConfig.path(),
                                commentLines.isEmpty() ? null : commentLines);

                        try {
                            Object savedValue = HorizonConfig.config.get(verifiedConfig.path());
                            savedValue = normalizeValue(verifiedConfig, savedValue, isEnumConfig);
                            String checkInfo = checkValue(verify, null, savedValue);

                            if (checkInfo == null) {
                                field.set(null, savedValue);
                            } else {
                                throw new IllegalArgumentException(checkInfo);
                            }
                        } catch (IllegalArgumentException | ClassCastException e) {
                            HorizonConfig.config.set(verifiedConfig.path(), configDefaultValue);
                            try {
                                field.set(null, fieldDefaultValue);
                            } catch (IllegalAccessException resetException) {
                                HorizonLogger.LOGGER.log(Level.SEVERE,
                                        "Unable to reset config field " + field.getName(), resetException);
                            }
                            String message = e.getMessage() != null ? e.getMessage() : e.toString();
                            HorizonLogger.LOGGER.warning("Invalid value for " + verifiedConfig.path() + ": "
                                    + message + ", reset to " + configDefaultValue);
                        }

                        verifiedConfigs.put(key, verifiedConfig);
                        loadedConfigs.add(verifiedConfig);
                    } catch (Exception e) {
                        HorizonLogger.LOGGER.log(Level.SEVERE,
                                "Failure to load config for field " + field.getName(), e);
                    }
                }
            }
        }

        for (VerifiedConfig verifiedConfig : loadedConfigs) {
            try {
                invokeRunAfterLoader(verifiedConfig.verify(), verifiedConfig.get());
            } catch (RuntimeException e) {
                HorizonLogger.LOGGER.log(Level.SEVERE,
                        "Failure to initialize config " + verifiedConfig.path(), e);
            }
        }

        firstLoad = false;
        HorizonConfig.save();
    }

    public static List<String> buildCommentLines(String[] rawComments) {
        if (rawComments.length == 0) {
            return Collections.emptyList();
        }
        List<String> lines = new ArrayList<>();
        for (String raw : rawComments) {
            String[] parts = raw.split("\n", -1);
            Collections.addAll(lines, parts);
        }
        return lines;
    }

    public static VerifiedConfig getVerifiedConfig(String path) {
        return verifiedConfigs.get(path);
    }

    public static Set<String> getVerifiedConfigPaths() {
        return Set.copyOf(verifiedConfigs.keySet());
    }

    private static String toConfigKey(String path) {
        return path.substring(SETTINGS_PREFIX.length());
    }

    private static String buildPath(String[] category, String name) {
        StringBuilder path = new StringBuilder(SETTINGS_PREFIX);
        for (String part : category) {
            path.append(part).append('.');
        }
        path.append(name);
        return path.toString();
    }

    private static boolean isCompatible(Class<?> fieldType, Object value) {
        if (fieldType.isPrimitive()) {
            return boxedType(fieldType).isInstance(value);
        }
        return fieldType.isInstance(value);
    }

    private static Class<?> boxedType(Class<?> primitive) {
        if (primitive == boolean.class) {
            return Boolean.class;
        }
        if (primitive == byte.class) {
            return Byte.class;
        }
        if (primitive == char.class) {
            return Character.class;
        }
        if (primitive == short.class) {
            return Short.class;
        }
        if (primitive == int.class) {
            return Integer.class;
        }
        if (primitive == long.class) {
            return Long.class;
        }
        if (primitive == float.class) {
            return Float.class;
        }
        if (primitive == double.class) {
            return Double.class;
        }
        return primitive;
    }

    private static Object normalizeValue(VerifiedConfig verifiedConfig, Object savedValue, boolean isEnumConfig) {
        if (savedValue == null) {
            throw new IllegalArgumentException("Missing value");
        }
        if (isEnumConfig) {
            return convertValue(verifiedConfig.verify(), savedValue.toString());
        }
        if (isCompatible(verifiedConfig.field().getType(), savedValue)) {
            return savedValue;
        }
        return convertValue(verifiedConfig.verify(), String.valueOf(savedValue));
    }

    @SuppressWarnings("unchecked")
    private static <E> Object convertValue(ConfigVerify<E> verify, String value) {
        return verify.convert(value);
    }

    @SuppressWarnings("unchecked")
    private static <E> String checkValue(ConfigVerify<E> verify, Object oldValue, Object newValue) {
        return verify.check((E) oldValue, (E) newValue);
    }

    @SuppressWarnings("unchecked")
    private static <E> void invokeRunAfterLoader(ConfigVerify<E> verify, Object value) {
        verify.runAfterLoader((E) value);
    }

    @SuppressWarnings("unchecked")
    private static <E> Object convertWith(ConfigConvert<E> convert, String value) {
        return convert.convert(value);
    }

    public record RemovedVerifiedConfig(RemovedConfig config, ConfigConvert<?> convert, Field field,
                                        String path) {

        public void run() {
            if (config.transform() && HorizonConfig.config.contains(path)) {
                Object rawValue = HorizonConfig.config.get(path);
                if (rawValue != null) {
                    try {
                        Object converted = convertWith(convert, rawValue.toString());
                        field.set(null, converted);
                    } catch (IllegalAccessException | RuntimeException e) {
                        HorizonLogger.LOGGER.warning("Failed to transform removed config " + path, e);
                    }
                }
            }
            HorizonConfig.config.set(path, null);
        }

        public static RemovedVerifiedConfig build(RemovedConfig config, Field field) {
            String path = buildPath(config.category(), config.name());

            ConfigConvert<?> configConvert;
            try {
                Constructor<? extends ConfigConvert<?>> constructor = config.convert().getDeclaredConstructor();
                constructor.setAccessible(true);
                configConvert = constructor.newInstance();
            } catch (ReflectiveOperationException e) {
                throw new IllegalStateException(
                        "Unable to create config converter " + config.convert().getName(), e);
            }

            return new RemovedVerifiedConfig(config, configConvert, field, path);
        }
    }

    public record VerifiedConfig(GlobalConfig config, ConfigVerify<?> verify, Field field, String path) {

        public void set(String realValue) throws IllegalArgumentException {
            if (config.lock()) {
                throw new IllegalArgumentException("locked");
            }

            Object value;
            try {
                value = convertValue(verify, realValue);
            } catch (RuntimeException e) {
                throw new IllegalArgumentException("value parse error: " + e.getMessage(), e);
            }

            String checkInfo = checkValue(verify, this.get(), value);
            if (checkInfo != null) {
                throw new IllegalArgumentException(checkInfo);
            }

            try {
                field.set(null, value);
                boolean isEnumConfig = verify instanceof ConfigVerify.EnumConfigVerify<?>;
                HorizonConfig.config.set(path, isEnumConfig
                        ? realValue.trim().toUpperCase(Locale.ROOT)
                        : value);
                HorizonConfig.save();
            } catch (IllegalAccessException e) {
                throw new IllegalArgumentException("Unable to set config '" + path + "'", e);
            }
            invokeRunAfterLoader(verify, value);
        }

        public String getString() {
            return String.valueOf(this.get());
        }

        public Object get() {
            try {
                return field.get(null);
            } catch (IllegalAccessException e) {
                HorizonLogger.LOGGER.log(Level.SEVERE, "Failure to get " + path + " value", e);
                return "<VALUE ERROR>";
            }
        }

        public static VerifiedConfig build(GlobalConfig config, Field field) {
            ConfigVerify<?> configVerify;
            try {
                Constructor<? extends ConfigVerify<?>> constructor = config.verify().getDeclaredConstructor();
                constructor.setAccessible(true);
                configVerify = constructor.newInstance();
            } catch (ReflectiveOperationException e) {
                throw new IllegalStateException(
                        "Unable to create config verifier " + config.verify().getName(), e);
            }

            return new VerifiedConfig(config, configVerify, field, buildPath(config.category(), config.name()));
        }
    }
}
