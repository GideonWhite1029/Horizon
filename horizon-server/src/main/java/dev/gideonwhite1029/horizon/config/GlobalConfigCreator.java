package dev.gideonwhite1029.horizon.config;

import dev.gideonwhite1029.horizon.HorizonConfig;
import dev.gideonwhite1029.horizon.HorizonLogger;
import dev.gideonwhite1029.horizon.commands.GlobalConfigManager;
import org.bukkit.configuration.file.YamlConfiguration;

import java.io.File;
import java.io.IOException;
import java.lang.reflect.Field;
import java.lang.reflect.Modifier;
import java.util.List;

/**
 * Developer utility that exports the default Horizon configuration to
 * {@code horizon.yml}.
 */
public class GlobalConfigCreator {

    private static final String OUTPUT_FILE = "horizon.yml";

    public static void main(String[] args) {
        YamlConfiguration config = new YamlConfiguration();
        config.options().setHeader(HorizonConfig.CONFIG_HEADER);
        config.options().parseComments(true);

        config.set("config-version", HorizonConfig.CURRENT_CONFIG_VERSION);

        Class<HorizonConfig> clazz = HorizonConfig.class;

        for (Field field : clazz.getDeclaredFields()) {
            if (Modifier.isStatic(field.getModifiers())) {
                field.setAccessible(true);

                GlobalConfig globalConfig = field.getAnnotation(GlobalConfig.class);
                if (globalConfig != null) {
                    try {
                        GlobalConfigManager.VerifiedConfig verifiedConfig = GlobalConfigManager.VerifiedConfig.build(globalConfig, field);

                        ConfigVerify<?> verify = verifiedConfig.verify();
                        boolean isEnumConfig = verify instanceof ConfigVerify.EnumConfigVerify<?>;

                        Object defValue = isEnumConfig ? field.get(null).toString() : field.get(null);
                        config.set(verifiedConfig.path(), defValue);

                        List<String> commentLines = GlobalConfigManager.buildCommentLines(globalConfig.comment());
                        if (!commentLines.isEmpty()) {
                            config.setComments(verifiedConfig.path(), commentLines);
                        }
                    } catch (Exception e) {
                        HorizonLogger.LOGGER.severe("Failed to export config field " + field.getName(), e);
                    }
                }
            }
        }
        try {
            File file = new File(OUTPUT_FILE);
            if (file.exists() && !file.delete()) {
                HorizonLogger.LOGGER.severe("Unable to delete existing " + OUTPUT_FILE);
                return;
            }
            if (!file.createNewFile()) {
                HorizonLogger.LOGGER.severe("Unable to create " + OUTPUT_FILE);
                return;
            }
            config.save(file);
        } catch (IOException e) {
            HorizonLogger.LOGGER.severe("Unable to save " + OUTPUT_FILE, e);
        }
    }
}
