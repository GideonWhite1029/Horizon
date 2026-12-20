package dev.gideonwhite1029.horizon.protocol.core;

import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
import net.minecraft.resources.Identifier;
import org.jetbrains.annotations.NotNull;

import java.lang.annotation.ElementType;
import java.lang.annotation.Retention;
import java.lang.annotation.RetentionPolicy;
import java.lang.annotation.Target;

/**
 * Base type for Horizon custom payloads. Implementations declare a static
 * identifier field annotated with {@link ID} and a static codec field annotated
 * with {@link Codec}.
 */
public interface HorizonCustomPayload extends CustomPacketPayload {

    /** Default payload type used until a concrete payload identifier is assigned. */
    Type<? extends CustomPacketPayload> LEAVES_TYPE = new Type<>(Identifier.fromNamespaceAndPath("horizon", "custom_payload"));

    @Override
    default @NotNull Type<? extends CustomPacketPayload> type() {
        return LEAVES_TYPE;
    }

    /** Marks the static field containing the payload's wire identifier. */
    @Target(ElementType.FIELD)
    @Retention(RetentionPolicy.RUNTIME)
    @interface ID {
    }

    /** Marks the static field containing the payload's stream codec. */
    @Target(ElementType.FIELD)
    @Retention(RetentionPolicy.RUNTIME)
    @interface Codec {
    }
}
