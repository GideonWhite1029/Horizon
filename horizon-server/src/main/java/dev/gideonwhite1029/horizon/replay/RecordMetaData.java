package dev.gideonwhite1029.horizon.replay;

import java.util.Collections;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;

/**
 * DTO serialized into metaData.json for a replay recording.
 */
public class RecordMetaData {

    public static final int CURRENT_FILE_FORMAT_VERSION = 14;

    public boolean singleplayer = false;
    public String serverName = "Horizon";
    public int duration = 0;
    public long date;
    public String mcversion;
    public String fileFormat = "MCPR";
    public int fileFormatVersion;
    public int protocol;
    public String generator;
    public int selfId = -1;
    public Set<UUID> players = Collections.newSetFromMap(new ConcurrentHashMap<>());
}
