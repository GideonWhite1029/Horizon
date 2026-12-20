package dev.gideonwhite1029.horizon.protocol.core;

import com.mojang.authlib.GameProfile;
import net.minecraft.network.Connection;
import org.jetbrains.annotations.NotNull;

/**
 * Connection context available during the configuration stage.
 */
public record Context(@NotNull GameProfile profile, Connection connection) {

}
