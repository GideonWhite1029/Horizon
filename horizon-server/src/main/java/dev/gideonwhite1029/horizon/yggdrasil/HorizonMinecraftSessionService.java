package dev.gideonwhite1029.horizon.yggdrasil;

import com.destroystokyo.paper.profile.PaperMinecraftSessionService;
import com.destroystokyo.paper.profile.PaperServicesDiscoveryService;
import com.mojang.authlib.GameProfile;
import com.mojang.authlib.HttpDiscoveryService;
import com.mojang.authlib.exceptions.AuthenticationUnavailableException;
import com.mojang.authlib.exceptions.MinecraftClientException;
import com.mojang.authlib.minecraft.client.MinecraftClient;
import com.mojang.authlib.properties.PropertyMap;
import com.mojang.authlib.services.ProfileActionType;
import com.mojang.authlib.services.ProfileResult;
import com.mojang.authlib.services.ServicesKeySet;
import com.mojang.authlib.services.response.HasJoinedMinecraftServerResponse;
import com.mojang.authlib.services.response.ProfileAction;
import dev.gideonwhite1029.horizon.HorizonConfig;
import dev.gideonwhite1029.horizon.HorizonLogger;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.players.NameAndId;
import org.jetbrains.annotations.Nullable;

import java.net.InetAddress;
import java.net.MalformedURLException;
import java.net.Proxy;
import java.net.URI;
import java.net.URL;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.stream.Collectors;

/**
 * Session service that can authenticate players against configured extra Yggdrasil services.
 */
public class HorizonMinecraftSessionService extends PaperMinecraftSessionService {

    private static final String SESSIONSERVER_ENDPOINT = "/sessionserver/session/minecraft/hasJoined";
    private static volatile List<URL> extraYggdrasilList = List.of();

    private final MinecraftClient extraServicesClient;

    public HorizonMinecraftSessionService(ServicesKeySet keySet, Proxy proxy, PaperServicesDiscoveryService discoveryService) {
        super(keySet, proxy, discoveryService);
        this.extraServicesClient = MinecraftClient.unauthenticated(proxy, discoveryService.getClientVersion());
    }

    public static void initExtraYggdrasilList(List<String> extraYggdrasilServiceList) {
        if (extraYggdrasilServiceList == null) {
            extraYggdrasilList = List.of();
            return;
        }
        List<URL> list = new ArrayList<>(extraYggdrasilServiceList.size());
        for (String service : extraYggdrasilServiceList) {
            if (service == null || service.isBlank()) {
                HorizonLogger.LOGGER.warning("Ignoring blank extra Yggdrasil service URL");
                continue;
            }
            URL serviceUrl = buildSessionServerUrl(service.trim());
            if (serviceUrl != null) {
                list.add(serviceUrl);
            }
        }
        extraYggdrasilList = List.copyOf(list);
    }

    @Nullable
    private static URL buildSessionServerUrl(String service) {
        final String base = service.endsWith("/") ? service.substring(0, service.length() - 1) : service;
        final URI uri;
        try {
            uri = URI.create(base + SESSIONSERVER_ENDPOINT);
        } catch (IllegalArgumentException e) {
            HorizonLogger.LOGGER.warning("Ignoring invalid extra Yggdrasil service URL: " + service, e);
            return null;
        }
        final String scheme = uri.getScheme();
        if (scheme == null
                || (!scheme.equalsIgnoreCase("http") && !scheme.equalsIgnoreCase("https"))
                || uri.getHost() == null) {
            HorizonLogger.LOGGER.warning("Ignoring extra Yggdrasil service URL without a valid HTTP(S) scheme/host: " + service);
            return null;
        }
        try {
            return uri.toURL();
        } catch (MalformedURLException e) {
            HorizonLogger.LOGGER.warning("Ignoring malformed extra Yggdrasil service URL: " + service, e);
            return null;
        }
    }

    @Nullable
    @Override
    public ProfileResult hasJoinedServer(String profileName, String serverId, @Nullable InetAddress address) throws AuthenticationUnavailableException {
        ProfileResult result = super.hasJoinedServer(profileName, serverId, address); // mojang

        if (!HorizonConfig.extraYggdrasilService || result != null) {
            return result;
        }
        return queryExtraYggdrasilServices(profileName, serverId, address);
    }

    @Nullable
    private ProfileResult queryExtraYggdrasilServices(String profileName, String serverId, @Nullable InetAddress address) throws AuthenticationUnavailableException {
        final Map<String, Object> arguments = new HashMap<>();
        arguments.put("username", profileName);
        arguments.put("serverId", serverId);

        if (address != null) {
            arguments.put("ip", address.getHostAddress());
        }

        NameAndId cache = null;
        if (HorizonConfig.loginProtect) {
            cache = MinecraftServer.getServer().services().nameToIdCache().getIfCached(profileName);
            if (cache == null) {
                HorizonLogger.LOGGER.info("Login protection is enabled but no cached profile exists for "
                        + profileName + "; ignoring extra Yggdrasil authentication result");
                return null;
            }
        }

        for (URL checkUrl : extraYggdrasilList) {
            final URL url = HttpDiscoveryService.concatenateURL(checkUrl, HttpDiscoveryService.buildQuery(arguments));
            try {
                final HasJoinedMinecraftServerResponse response = this.extraServicesClient.get(url, HasJoinedMinecraftServerResponse.class);
                if (response == null || response.id() == null) {
                    continue;
                }
                if (cache != null && !response.id().equals(cache.id())) {
                    continue;
                }

                final GameProfile profile = new GameProfile(response.id(), profileName,
                        Objects.requireNonNullElse(response.properties(), PropertyMap.EMPTY));
                final Set<ProfileActionType> profileActions = response.profileActions() == null ? Set.of() : response.profileActions().stream()
                        .filter(Objects::nonNull)
                        .map(ProfileAction::type)
                        .filter(Objects::nonNull)
                        .collect(Collectors.toUnmodifiableSet());
                return new ProfileResult(profile, profileActions);
            } catch (final MinecraftClientException e) {
                if (e.toAuthenticationException() instanceof final AuthenticationUnavailableException unavailable) {
                    throw unavailable;
                }
                HorizonLogger.LOGGER.warning("Extra Yggdrasil service request failed for " + url, e);
            }
        }
        return null;
    }
}
