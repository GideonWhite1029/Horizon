package dev.gideonwhite1029.horizon.protocol.syncmatica;

import dev.gideonwhite1029.horizon.HorizonConfig;
import dev.gideonwhite1029.horizon.HorizonLogger;
import org.apache.commons.io.FilenameUtils;
import org.jetbrains.annotations.NotNull;

import java.io.File;
import java.io.IOException;
import java.io.InputStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.Arrays;
import java.util.UUID;
import java.util.regex.Pattern;

public class SyncmaticaProtocol {

    public static final String PROTOCOL_ID = "syncmatica";
    public static final String PROTOCOL_VERSION = "leaves-syncmatica-1.1.0";
    private static final int BACKUP_RETRIES = 2;
    private static final int REPLACE_RETRIES = 4;
    private static final int ROLLBACK_RETRIES = 8;
    private static final int MAX_FILENAME_LENGTH = 255;

    private static final File litematicFolder = new File("." + File.separator + "syncmatics");
    private static final PlayerIdentifierProvider playerIdentifierProvider = new PlayerIdentifierProvider();
    private static final CommunicationManager communicationManager = new CommunicationManager();
    private static final FeatureSet featureSet = new FeatureSet(Arrays.asList(Feature.values()));
    private static final SyncmaticManager syncmaticManager = new SyncmaticManager();
    private static final FileStorage fileStorage = new FileStorage();
    private static final int[] ILLEGAL_CHARS = {0, 1, 2, 3, 4, 5, 6, 7, 8, 9, 10, 11, 12, 13, 14, 15, 16, 17, 18, 19, 20, 21, 22, 23, 24, 25, 26, 27, 28, 29, 30, 31, 32, 34, 42, 47, 58, 60, 62, 63, 92, 124};
    private static final Pattern ILLEGAL_PATTERNS = Pattern.compile("(^(con|prn|aux|nul|com[0-9]|lpt[0-9])(\\..*)?$)|(^\\.\\.*$)");
    private static volatile boolean loaded = false;

    public static File getLitematicFolder() {
        return litematicFolder;
    }

    public static PlayerIdentifierProvider getPlayerIdentifierProvider() {
        return playerIdentifierProvider;
    }

    public static CommunicationManager getCommunicationManager() {
        return communicationManager;
    }

    public static FeatureSet getFeatureSet() {
        return featureSet;
    }

    public static SyncmaticManager getSyncmaticManager() {
        return syncmaticManager;
    }

    public static FileStorage getFileStorage() {
        return fileStorage;
    }

    public static synchronized void init(final boolean status) {
        if (status && !loaded) {
            if (!litematicFolder.exists() && !litematicFolder.mkdirs()) {
                HorizonLogger.LOGGER.warning("Failed to create syncmatica folder " + litematicFolder);
            }
            syncmaticManager.startup();
            loaded = true;
        } else if (!status && loaded) {
            syncmaticManager.updateServerPlacement();
            loaded = false;
        }
    }

    @NotNull
    public static UUID createChecksum(final @NotNull InputStream fis) throws NoSuchAlgorithmException, IOException {
        final byte[] buffer = new byte[4096];
        final MessageDigest messageDigest = MessageDigest.getInstance("MD5");
        int numRead;

        do {
            numRead = fis.read(buffer);
            if (numRead > 0) {
                messageDigest.update(buffer, 0, numRead);
            }
        } while (numRead != -1);

        return UUID.nameUUIDFromBytes(messageDigest.digest());
    }

    @NotNull
    public static String sanitizeFileName(final @NotNull String badFileName) {
        String input = badFileName;
        try {
            input = FilenameUtils.getName(input);
        } catch (final Exception e) {
            HorizonLogger.LOGGER.warning("Failed to extract file name from " + badFileName, e);
        }
        final StringBuilder sanitized = new StringBuilder();

        for (int i = 0; i < input.length(); ) {
            final int codePoint = input.codePointAt(i);
            final int charCount = Character.charCount(codePoint);
            i += charCount;
            if (Arrays.binarySearch(ILLEGAL_CHARS, codePoint) < 0) {
                if (sanitized.length() + charCount > MAX_FILENAME_LENGTH) {
                    break;
                }
                sanitized.appendCodePoint(codePoint);
            }
        }

        return ILLEGAL_PATTERNS.matcher(sanitized).replaceAll("_");
    }

    public static boolean isOverQuota(final long sent) {
        return HorizonConfig.syncmaticaQuota && sent > HorizonConfig.syncmaticaQuotaLimit;
    }

    public static void backupAndReplace(final Path backup, final Path current, final Path incoming) {
        if (!Files.exists(incoming)) {
            return;
        }
        if (moveWithRetries(backup, current, BACKUP_RETRIES) && !moveWithRetries(current, incoming, REPLACE_RETRIES)) {
            moveWithRetries(current, backup, ROLLBACK_RETRIES);
        }
    }

    private static boolean moveWithRetries(final Path destination, final Path source, final int tries) {
        if (!Files.exists(source)) {
            return true;
        }
        try {
            Files.deleteIfExists(destination);
            Files.move(source, destination);
        } catch (final IOException exception) {
            if (tries <= 0) {
                HorizonLogger.LOGGER.warning("Failed to move " + source + " to " + destination, exception);
                return false;
            }
            return moveWithRetries(destination, source, tries - 1);
        }
        return true;
    }
}
