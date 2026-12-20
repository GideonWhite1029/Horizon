package dev.gideonwhite1029.horizon.protocol.core;

import net.minecraft.server.level.ServerPlayer;

import java.lang.annotation.ElementType;
import java.lang.annotation.Retention;
import java.lang.annotation.RetentionPolicy;
import java.lang.annotation.Target;

/**
 * Annotation namespace for Horizon protocol lifecycle and packet handlers.
 * Handler methods are discovered by {@link HorizonProtocolManager}.
 */
public final class ProtocolHandler {

    private ProtocolHandler() {
    }

    /** Marks a method invoked when the protocol is initialized. */
    @Target(ElementType.METHOD)
    @Retention(RetentionPolicy.RUNTIME)
    public @interface Init {
    }

    /** Marks a method that receives a decoded custom payload. */
    @Target(ElementType.METHOD)
    @Retention(RetentionPolicy.RUNTIME)
    public @interface PayloadReceiver {
        Class<? extends HorizonCustomPayload> payload();

        Stage stage() default Stage.GAME;
    }

    /** Marks a method that receives a raw byte buffer for a registered channel. */
    @Target(ElementType.METHOD)
    @Retention(RetentionPolicy.RUNTIME)
    public @interface BytebufReceiver {
        String key() default "";

        boolean onlyNamespace() default false;

        Stage stage() default Stage.GAME;
    }

    /** Marks a method invoked on the protocol ticker schedule. */
    @Target(ElementType.METHOD)
    @Retention(RetentionPolicy.RUNTIME)
    public @interface Ticker {
        String tickerId() default "";
    }

    /** Marks a method invoked when a player joins the server. */
    @Target(ElementType.METHOD)
    @Retention(RetentionPolicy.RUNTIME)
    public @interface PlayerJoin {
    }

    /** Marks a method invoked when a player leaves the server. */
    @Target(ElementType.METHOD)
    @Retention(RetentionPolicy.RUNTIME)
    public @interface PlayerLeave {
    }

    /** Marks a method invoked when the server reloads. */
    @Target(ElementType.METHOD)
    @Retention(RetentionPolicy.RUNTIME)
    public @interface ReloadServer {
    }

    /** Marks a method that handles a client Minecraft channel registration. */
    @Target(ElementType.METHOD)
    @Retention(RetentionPolicy.RUNTIME)
    public @interface MinecraftRegister {
        String key() default "";

        boolean onlyNamespace() default false;

        Stage stage() default Stage.CONFIGURATION;
    }

    /** Marks a method invoked when datapacks are reloaded. */
    @Target(ElementType.METHOD)
    @Retention(RetentionPolicy.RUNTIME)
    public @interface ReloadDataPack {
    }

    /** Connection stage at which a handler is invoked. */
    public enum Stage {
        CONFIGURATION(Context.class),
        GAME(ServerPlayer.class);

        private final Class<?> identifier;

        Stage(Class<?> identifier) {
            this.identifier = identifier;
        }

        /** Returns the argument type passed to handlers for this stage. */
        public Class<?> identifier() {
            return identifier;
        }
    }
}
