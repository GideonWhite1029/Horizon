package dev.gideonwhite1029.horizon.protocol.syncmatica;

import dev.gideonwhite1029.horizon.HorizonLogger;
import org.jetbrains.annotations.Contract;
import org.jetbrains.annotations.NotNull;

import java.io.File;
import java.io.FileInputStream;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.file.Files;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;

public class FileStorage {

    private final Map<ServerPlacement, Long> buffer = new ConcurrentHashMap<>();

    public LocalLitematicState getLocalState(final ServerPlacement placement) {
        final File localFile = getSchematicPath(placement);
        if (localFile.isFile()) {
            if (isDownloading(placement)) {
                return LocalLitematicState.DOWNLOADING_LITEMATIC;
            }
            final Long cachedModified = buffer.get(placement);
            if ((cachedModified != null && cachedModified == localFile.lastModified()) || hashCompare(localFile, placement)) {
                return LocalLitematicState.LOCAL_LITEMATIC_PRESENT;
            }
            return LocalLitematicState.LOCAL_LITEMATIC_DESYNC;
        }
        return LocalLitematicState.NO_LOCAL_LITEMATIC;
    }

    private boolean isDownloading(final ServerPlacement placement) {
        return CommunicationManager.getDownloadState(placement);
    }

    public File getLocalLitematic(final ServerPlacement placement) {
        if (getLocalState(placement).isLocalFileReady()) {
            return getSchematicPath(placement);
        }
        return null;
    }

    public File createLocalLitematic(final ServerPlacement placement) {
        if (getLocalState(placement).isLocalFileReady()) {
            throw new IllegalArgumentException("Local litematic is already available for placement " + placement.getId());
        }
        final File file = getSchematicPath(placement);
        try {
            Files.deleteIfExists(file.toPath());
            Files.createFile(file.toPath());
        } catch (final IOException e) {
            HorizonLogger.LOGGER.severe("Failed to create local litematic file " + file, e);
            throw new UncheckedIOException("Failed to create local litematic file " + file, e);
        }
        return file;
    }

    private boolean hashCompare(final File localFile, final ServerPlacement placement) {
        UUID hash = null;
        try (final FileInputStream input = new FileInputStream(localFile)) {
            hash = SyncmaticaProtocol.createChecksum(input);
        } catch (final Exception e) {
            HorizonLogger.LOGGER.warning("Failed to hash local litematic " + localFile, e);
        }

        if (hash == null) {
            return false;
        }
        if (hash.equals(placement.getHash())) {
            buffer.put(placement, localFile.lastModified());
            return true;
        }
        return false;
    }

    @Contract("_ -> new")
    private @NotNull File getSchematicPath(final @NotNull ServerPlacement placement) {
        return new File(SyncmaticaProtocol.getLitematicFolder(), placement.getHash().toString() + ".litematic");
    }
}
