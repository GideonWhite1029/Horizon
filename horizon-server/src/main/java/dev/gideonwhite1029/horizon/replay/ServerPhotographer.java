package dev.gideonwhite1029.horizon.replay;

import com.mojang.authlib.GameProfile;
import dev.gideonwhite1029.horizon.HorizonLogger;
import dev.gideonwhite1029.horizon.entity.CraftPhotographer;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ClientInformation;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.damagesource.DamageSource;
import net.minecraft.world.phys.Vec3;
import org.bukkit.Bukkit;
import org.bukkit.Location;
import org.bukkit.craftbukkit.CraftWorld;
import org.jetbrains.annotations.NotNull;

import java.io.File;
import java.io.IOException;
import java.util.Collections;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.regex.Pattern;

/**
 * Server-side player entity that records replay packets for a camera.
 */
public class ServerPhotographer extends ServerPlayer {

    private static final List<ServerPhotographer> PHOTOGRAPHERS = new CopyOnWriteArrayList<>();
    private static final String REPLAY_DIRECTORY = "replay";
    private static final int CHUNK_MOVE_INTERVAL_TICKS = 10;
    private static final double FOLLOW_TELEPORT_DISTANCE_SQR = 1024.0D;
    private static final Pattern PHOTOGRAPHER_ID_PATTERN = Pattern.compile("^[a-zA-Z0-9_]{4,16}$");

    public PhotographerCreateState createState;
    private ServerPlayer followPlayer;
    private Recorder recorder;
    private File saveFile;
    private Vec3 lastPos;
    private final AtomicBoolean removed = new AtomicBoolean(false);

    private ServerPhotographer(MinecraftServer server, ServerLevel world, GameProfile profile) {
        super(server, world, profile, ClientInformation.createDefault());
        this.gameMode = new ServerPhotographerGameMode(this);
        this.followPlayer = null;
        this.lastPos = this.position();
    }

    public static ServerPhotographer createPhotographer(@NotNull PhotographerCreateState state) throws IOException {
        if (!isCreateLegal(state.id)) {
            throw new IllegalArgumentException(state.id + " is a invalid photographer id");
        }

        MinecraftServer server = MinecraftServer.getServer();

        ServerLevel world = ((CraftWorld) state.loc.getWorld()).getHandle();
        GameProfile profile = new GameProfile(UUID.randomUUID(), state.id);

        ServerPhotographer photographer = new ServerPhotographer(server, world, profile);
        photographer.absSnapTo(state.loc.x(), state.loc.y(), state.loc.z(), state.loc.getYaw(), state.loc.getPitch());
        photographer.recorder = new Recorder(photographer, state.option, new File(REPLAY_DIRECTORY, state.id));
        photographer.saveFile = new File(REPLAY_DIRECTORY, state.id + ".mcpr");
        photographer.createState = state;

        photographer.recorder.start();
        server.getPlayerList().placeNewPhotographer(photographer.recorder, photographer, world);
        photographer.recorder.startPlaying();
        photographer.level().getChunkSource().move(photographer);
        photographer.setInvisible(true);
        PHOTOGRAPHERS.add(photographer);

        HorizonLogger.LOGGER.info("Photographer " + state.id + " created");

        return photographer;
    }

    @Override
    public void tick() {
        super.tick();
        super.doTick();

        if (this.server.getTickCount() % CHUNK_MOVE_INTERVAL_TICKS == 0) {
            connection.resetPosition();
            this.level().getChunkSource().move(this);
        }

        if (this.followPlayer != null) {
            if (!this.followPlayer.isAlive()) {
                this.followPlayer = null;
                this.setCamera(this);
                lastPos = this.position();
            } else if (this.getCamera() != this.followPlayer || this.getCamera().level() != this.level()) {
                this.getBukkitPlayer().teleport(this.followPlayer.getBukkitEntity().getLocation());
                this.setCamera(this.followPlayer);
            } else if (this.followPlayer.position().distanceToSqr(this.position()) > FOLLOW_TELEPORT_DISTANCE_SQR) {
                this.getBukkitPlayer().teleport(this.followPlayer.getBukkitEntity().getLocation());
            }
        }

        lastPos = this.position();
    }

    @Override
    public void die(@NotNull DamageSource damageSource) {
        super.die(damageSource);
        remove(true);
    }

    @Override
    public boolean isInvulnerableTo(@NotNull ServerLevel world, @NotNull DamageSource damageSource) {
        return true;
    }

    @Override
    public boolean hurtServer(@NotNull ServerLevel world, @NotNull DamageSource source, float amount) {
        return false;
    }

    @Override
    public void setHealth(float health) {
        // Photographer entities cannot take damage and have no health to modify.
    }

    public void remove(boolean async) {
        this.remove(async, true);
    }

    public void remove(boolean async, boolean save) {
        if (!removed.compareAndSet(false, true)) {
            return;
        }
        super.remove(RemovalReason.KILLED);
        PHOTOGRAPHERS.remove(this);
        this.recorder.stop();
        this.server.getPlayerList().removePhotographer(this);

        HorizonLogger.LOGGER.info("Photographer " + createState.id + " removed");

        if (!recorder.isSaved()) {
            CompletableFuture<Void> future = recorder.saveRecording(saveFile, save);
            if (!async) {
                future.join();
            }
        }
    }

    public void setFollowPlayer(ServerPlayer followPlayer) {
        this.setCamera(followPlayer);
        this.followPlayer = followPlayer;
    }

    public ServerPlayer getFollowPlayer() {
        return followPlayer;
    }

    public void setSaveFile(File saveFile) {
        this.saveFile = saveFile;
    }

    public void pauseRecording() {
        this.recorder.pauseRecording();
    }

    public void resumeRecording() {
        this.recorder.resumeRecording();
    }

    public static ServerPhotographer getPhotographer(String id) {
        for (ServerPhotographer photographer : PHOTOGRAPHERS) {
            if (photographer.createState.id.equals(id)) {
                return photographer;
            }
        }
        return null;
    }

    public static ServerPhotographer getPhotographer(UUID uuid) {
        for (ServerPhotographer photographer : PHOTOGRAPHERS) {
            if (photographer.getUUID().equals(uuid)) {
                return photographer;
            }
        }
        return null;
    }

    public static List<ServerPhotographer> getPhotographers() {
        return Collections.unmodifiableList(PHOTOGRAPHERS);
    }

    public Photographer getBukkitPlayer() {
        return getBukkitEntity();
    }

    @Override
    @NotNull
    public CraftPhotographer getBukkitEntity() {
        return (CraftPhotographer) super.getBukkitEntity();
    }

    public static boolean isCreateLegal(@NotNull String name) {
        if (!PHOTOGRAPHER_ID_PATTERN.matcher(name).matches()) {
            return false;
        }

        return Bukkit.getPlayerExact(name) == null && ServerPhotographer.getPhotographer(name) == null;
    }

    /**
     * Input state for creating a photographer.
     */
    public static class PhotographerCreateState {

        public RecorderOption option;
        public Location loc;
        public final String id;

        public PhotographerCreateState(Location loc, String id, RecorderOption option) {
            this.loc = loc;
            this.id = id;
            this.option = option;
        }

        public ServerPhotographer createSync() {
            try {
                return createPhotographer(this);
            } catch (IOException e) {
                HorizonLogger.LOGGER.severe("Failed to create photographer " + id, e);
            }
            return null;
        }
    }
}
