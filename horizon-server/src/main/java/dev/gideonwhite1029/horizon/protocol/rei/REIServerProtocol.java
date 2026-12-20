package dev.gideonwhite1029.horizon.protocol.rei;

import com.google.common.collect.ImmutableList;
import com.google.common.collect.ImmutableMap;
import dev.gideonwhite1029.horizon.HorizonConfig;
import dev.gideonwhite1029.horizon.HorizonLogger;
import dev.gideonwhite1029.horizon.protocol.core.HorizonProtocol;
import dev.gideonwhite1029.horizon.protocol.core.ProtocolHandler;
import dev.gideonwhite1029.horizon.protocol.core.ProtocolUtils;
import dev.gideonwhite1029.horizon.protocol.rei.display.*;
import dev.gideonwhite1029.horizon.protocol.rei.payload.DisplaySyncPayload;
import dev.gideonwhite1029.horizon.protocol.rei.transfer.InputSlotCrafter;
import dev.gideonwhite1029.horizon.protocol.rei.transfer.NewInputSlotCrafter;
import dev.gideonwhite1029.horizon.protocol.rei.transfer.slot.PlayerInventorySlotAccessor;
import dev.gideonwhite1029.horizon.protocol.rei.transfer.slot.SlotAccessor;
import dev.gideonwhite1029.horizon.protocol.rei.transfer.slot.VanillaSlotAccessor;
import io.netty.buffer.Unpooled;
import net.minecraft.ChatFormatting;
import net.minecraft.core.RegistryAccess;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.ListTag;
import net.minecraft.nbt.NbtOps;
import net.minecraft.nbt.Tag;
import net.minecraft.network.FriendlyByteBuf;
import net.minecraft.network.RegistryFriendlyByteBuf;
import net.minecraft.network.chat.Component;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
import net.minecraft.resources.Identifier;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.util.Util;
import net.minecraft.world.inventory.AbstractContainerMenu;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.crafting.*;
import org.bukkit.Bukkit;
import org.bukkit.permissions.Permission;
import org.bukkit.permissions.PermissionDefault;
import org.bukkit.plugin.PluginManager;
import org.jetbrains.annotations.Contract;
import org.jetbrains.annotations.NotNull;
import org.purpurmc.purpur.util.MinecraftInternalPlugin;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.function.BiConsumer;

@HorizonProtocol.Register(namespace = REIServerProtocol.PROTOCOL_ID)
public class REIServerProtocol implements HorizonProtocol {

    public static final String PROTOCOL_ID = "roughlyenoughitems";
    public static final String CHEAT_PERMISSION = "leaves.protocol.rei.cheat";
    public static final Identifier DELETE_ITEMS_PACKET = Identifier.fromNamespaceAndPath("roughlyenoughitems", "delete_item");
    public static final Identifier CREATE_ITEMS_PACKET = Identifier.fromNamespaceAndPath("roughlyenoughitems", "create_item");
    public static final Identifier CREATE_ITEMS_HOTBAR_PACKET = Identifier.fromNamespaceAndPath("roughlyenoughitems", "create_item_hotbar");
    public static final Identifier CREATE_ITEMS_GRAB_PACKET = Identifier.fromNamespaceAndPath("roughlyenoughitems", "create_item_grab");
    public static final Identifier CREATE_ITEMS_MESSAGE_PACKET = Identifier.fromNamespaceAndPath("roughlyenoughitems", "ci_msg");
    public static final Identifier MOVE_ITEMS_NEW_PACKET = Identifier.fromNamespaceAndPath("roughlyenoughitems", "move_items_new");
    public static final Identifier NOT_ENOUGH_ITEMS_PACKET = Identifier.fromNamespaceAndPath("roughlyenoughitems", "og_not_enough"); // this pack is under to-do at rei-client, so we don't handle it
    public static final Identifier SYNC_DISPLAYS_PACKET = Identifier.fromNamespaceAndPath("roughlyenoughitems", "sync_displays");

    private static final int TICKER_INTERVAL_TICKS = 200;
    private static final int MAX_INPUT_ENTRIES = 256;
    private static final int MAX_INGREDIENT_STACKS = 1024;
    private static final int MAX_SLOT_ENTRIES = 256;

    public static final Map<Identifier, PacketTransformer> TRANSFORMERS = Util.make(() -> {
        final ImmutableMap.Builder<Identifier, PacketTransformer> builder = ImmutableMap.builder();
        builder.put(SYNC_DISPLAYS_PACKET, new PacketTransformer());
        builder.put(DELETE_ITEMS_PACKET, new PacketTransformer());
        builder.put(CREATE_ITEMS_PACKET, new PacketTransformer());
        builder.put(CREATE_ITEMS_GRAB_PACKET, new PacketTransformer());
        builder.put(CREATE_ITEMS_HOTBAR_PACKET, new PacketTransformer());
        builder.put(MOVE_ITEMS_NEW_PACKET, new PacketTransformer());
        return builder.build();
    });
    private static final Set<ServerPlayer> enabledPlayers = ConcurrentHashMap.newKeySet();
    private static volatile int minecraftRecipeVer = 0;
    private static volatile int nextReiRecipeVer = -1;
    private static volatile ImmutableList<CustomPacketPayload> cachedPayloads;

    @ProtocolHandler.ReloadDataPack
    public static void onRecipeReload() {
        minecraftRecipeVer = MinecraftServer.getServer().getTickCount();
    }

    @Contract("_ -> new")
    public static Identifier id(final String path) {
        return Identifier.tryBuild(PROTOCOL_ID, path);
    }

    public static void onConfigModify(final boolean enabled) {
        final PluginManager pluginManager = Bukkit.getServer().getPluginManager();
        if (enabled) {
            if (pluginManager.getPermission(CHEAT_PERMISSION) == null) {
                pluginManager.addPermission(new Permission(CHEAT_PERMISSION, PermissionDefault.OP));
            }
        } else {
            pluginManager.removePermission(CHEAT_PERMISSION);
            enabledPlayers.clear();
            for (final PacketTransformer transformer : TRANSFORMERS.values()) {
                transformer.clear();
            }
        }
    }

    @ProtocolHandler.PlayerLeave
    public static void onPlayerLoggedOut(final @NotNull ServerPlayer player) {
        enabledPlayers.remove(player);
        for (final PacketTransformer transformer : TRANSFORMERS.values()) {
            transformer.cleanup(player.getUUID());
        }
    }

    @ProtocolHandler.Ticker
    public static void tick() {
        if (minecraftRecipeVer != nextReiRecipeVer) {
            final int currentVersion = minecraftRecipeVer;
            nextReiRecipeVer = currentVersion;
            try {
                reloadRecipe(currentVersion);
            } catch (final Exception e) {
                HorizonLogger.LOGGER.severe("Failed to rebuild REI recipe displays", e);
            }
        }
    }

    private static void reloadRecipe(final int reiRecipeVer) {
        final ImmutableList.Builder<Display> builder = ImmutableList.builder();
        final MinecraftServer server = MinecraftServer.getServer();
        final RecipeMap recipeMap = server.getRecipeManager().recipes;
        recipeMap.byType(RecipeType.CRAFTING).forEach(holder -> {
            switch (holder.value()) {
                case ShapedRecipe ignored -> builder.add(new ShapedDisplay(holder));
                case ShapelessRecipe ignored -> builder.add(new ShapelessDisplay(holder));
                case TransmuteRecipe ignored -> builder.addAll(Display.ofTransmuteRecipe(holder));
                case ImbueRecipe ignored -> builder.addAll(Display.ofTippedArrowRecipe(holder));
                case FireworkRocketRecipe ignored -> builder.addAll(Display.ofFireworkRocketRecipe(holder));
                // ignore ArmorDyeRecipe, BannerDuplicateRecipe, BookCloningRecipe, ShieldDecorationRecipe
                default -> {
                }
            }
        });
        recipeMap.byType(RecipeType.STONECUTTING).forEach(holder -> builder.add(new StoneCuttingDisplay(holder)));
        recipeMap.byType(RecipeType.SMELTING).forEach(holder -> builder.add(new SmeltingDisplay(holder)));
        recipeMap.byType(RecipeType.BLASTING).forEach(holder -> builder.add(new BlastingDisplay(holder)));
        recipeMap.byType(RecipeType.SMOKING).forEach(holder -> builder.add(new SmokingDisplay(holder)));
        recipeMap.byType(RecipeType.CAMPFIRE_COOKING).forEach(holder -> builder.add(new CampfireDisplay(holder)));
        recipeMap.byType(RecipeType.SMITHING).forEach(holder -> {
            switch (holder.value()) {
                case SmithingTrimRecipe ignored -> builder.addAll(Display.ofSmithingTrimRecipe(holder));
                case SmithingTransformRecipe ignored -> builder.add(Display.ofTransforming(holder));
                default -> {
                }
            }
        });

        final DisplaySyncPayload displaySyncPayload = new DisplaySyncPayload(
            DisplaySyncPayload.SyncType.SET,
            builder.build(),
            reiRecipeVer
        );

        final RegistryFriendlyByteBuf s2cBuf = ProtocolUtils.decorate(Unpooled.buffer());
        try {
            DisplaySyncPayload.STREAM_CODEC.encode(s2cBuf, displaySyncPayload);
        } catch (final RuntimeException e) {
            s2cBuf.release();
            throw e;
        }
        final ImmutableList.Builder<CustomPacketPayload> listBuilder = ImmutableList.builder();
        outboundTransform(s2cBuf, (id, splitBuf) ->
            listBuilder.add(PacketTransformer.wrapRei(id, splitBuf))
        );

        final ImmutableList<CustomPacketPayload> payloads = listBuilder.build();
        cachedPayloads = payloads;
        for (final ServerPlayer player : enabledPlayers) {
            for (final CustomPacketPayload payload : payloads) {
                ProtocolUtils.sendPayloadPacket(player, payload);
            }
        }
    }

    @ProtocolHandler.MinecraftRegister(onlyNamespace = true, stage = ProtocolHandler.Stage.GAME)
    public static void onPlayerSubscribed(final @NotNull ServerPlayer player, final Identifier location) {
        enabledPlayers.add(player);
        final String channel = location.getPath();
        if (channel.equals("sync_displays")) {
            final ImmutableList<CustomPacketPayload> payloads = cachedPayloads;
            if (payloads != null) {
                for (final CustomPacketPayload payload : payloads) {
                    ProtocolUtils.sendPayloadPacket(player, payload);
                }
            }
        }
    }

    @ProtocolHandler.BytebufReceiver(key = "delete_item")
    public static void handleDeleteItem(final ServerPlayer player, final RegistryFriendlyByteBuf buf) {
        if (!hasCheatPermission(player)) {
            return;
        }

        inboundTransform(player, DELETE_ITEMS_PACKET, buf, (id, wholeBuf) -> {
            final AbstractContainerMenu menu = player.containerMenu;
            if (!menu.getCarried().isEmpty()) {
                menu.setCarried(ItemStack.EMPTY);
                menu.broadcastChanges();
            }
        });
    }

    @ProtocolHandler.BytebufReceiver(key = "create_item")
    public static void handleCreateItem(final ServerPlayer player, final RegistryFriendlyByteBuf buf) {
        if (!hasCheatPermission(player)) {
            return;
        }
        inboundTransform(player, CREATE_ITEMS_PACKET, buf, (ignored, c2sWholeBuf) -> {
            final FriendlyByteBuf tmpBuf = readReiBuffer(c2sWholeBuf);
            try {
                final ItemStack itemStack = tmpBuf.readLenientJsonWithCodec(ItemStack.OPTIONAL_CODEC);
                if (player.getInventory().add(itemStack.copy())) {
                    // Due to the bug in REI, no packets are actually sent back on success.
                } else {
                    player.sendSystemMessage(Component.translatable("text.rei.failed_cheat_items"), false);
                }
            } catch (final RuntimeException e) {
                HorizonLogger.LOGGER.warning("Failed to handle REI create_item packet for " + player.getScoreboardName(), e);
            } finally {
                tmpBuf.release();
            }
        });
    }

    @ProtocolHandler.BytebufReceiver(key = "create_item_grab")
    public static void handleCreateItemGrab(final ServerPlayer player, final RegistryFriendlyByteBuf buf) {
        if (!hasCheatPermission(player)) {
            return;
        }
        inboundTransform(player, CREATE_ITEMS_GRAB_PACKET, buf, (ignored, c2sWholeBuf) -> {
            final FriendlyByteBuf tmpBuf = readReiBuffer(c2sWholeBuf);
            try {
                final ItemStack itemStack = tmpBuf.readLenientJsonWithCodec(ItemStack.OPTIONAL_CODEC);
                final ItemStack stack = itemStack.copy();
                final AbstractContainerMenu menu = player.containerMenu;
                if (!menu.getCarried().isEmpty() && ItemStack.isSameItemSameComponents(menu.getCarried(), stack)) {
                    stack.setCount(Math.clamp(stack.getCount() + menu.getCarried().getCount(), 1, stack.getMaxStackSize()));
                } else if (!menu.getCarried().isEmpty()) {
                    return;
                }
                menu.setCarried(stack.copy());
                menu.broadcastChanges();
            } catch (final RuntimeException e) {
                HorizonLogger.LOGGER.warning("Failed to handle REI create_item_grab packet for " + player.getScoreboardName(), e);
            } finally {
                tmpBuf.release();
            }
        });
    }

    @ProtocolHandler.BytebufReceiver(key = "create_item_hotbar")
    public static void handleCreateItemHotbar(final ServerPlayer player, final RegistryFriendlyByteBuf buf) {
        if (!hasCheatPermission(player)) {
            return;
        }
        inboundTransform(player, CREATE_ITEMS_HOTBAR_PACKET, buf, (ignored, c2sWholeBuf) -> {
            final FriendlyByteBuf tmpBuf = readReiBuffer(c2sWholeBuf);
            try {
                final ItemStack stack = tmpBuf.readLenientJsonWithCodec(ItemStack.OPTIONAL_CODEC);
                final int hotbarSlotId = tmpBuf.readVarInt();
                if (hotbarSlotId >= 0 && hotbarSlotId < 9) {
                    final AbstractContainerMenu menu = player.containerMenu;
                    player.getInventory().getNonEquipmentItems().set(hotbarSlotId, stack.copy());
                    menu.broadcastChanges();
                } else {
                    player.sendSystemMessage(Component.translatable("text.rei.failed_cheat_items"), false);
                }
            } catch (final RuntimeException e) {
                HorizonLogger.LOGGER.warning("Failed to handle REI create_item_hotbar packet for " + player.getScoreboardName(), e);
            } finally {
                tmpBuf.release();
            }
        });
    }

    @ProtocolHandler.BytebufReceiver(key = "move_items_new")
    public static void handleMoveItem(final ServerPlayer player, final RegistryFriendlyByteBuf buf) {
        if (!hasCheatPermission(player)) {
            return;
        }
        inboundTransform(player, MOVE_ITEMS_NEW_PACKET, buf, (ignored, c2sWholeBuf) -> {
            final FriendlyByteBuf tmpBuf = readReiBuffer(c2sWholeBuf);
            try {
                tmpBuf.readIdentifier();
                final boolean shift = tmpBuf.readBoolean();
                final CompoundTag nbt = tmpBuf.readNbt();
                if (nbt == null) {
                    throw new IllegalStateException("NBT data is null");
                }
                final int version = nbt.getInt("Version").orElse(-1);
                if (version != 1) {
                    throw new IllegalStateException("Server and client REI protocol version mismatch! Server: 1, Client: " + version);
                }

                final AbstractContainerMenu container = player.containerMenu;
                final List<List<ItemStack>> recipes = readInputs(player.registryAccess(), nbt.getListOrEmpty("Inputs"));
                final List<SlotAccessor> input = readSlots(container, player, nbt.getListOrEmpty("InputSlots"));
                final List<SlotAccessor> inventory = readSlots(container, player, nbt.getListOrEmpty("InventorySlots"));
                final NewInputSlotCrafter<AbstractContainerMenu> crafter = new NewInputSlotCrafter<>(container, input, inventory, recipes);
                Bukkit.getScheduler().runTask(MinecraftInternalPlugin.INSTANCE, () -> runMoveItems(player, crafter, shift));
            } catch (final IllegalStateException e) {
                player.sendSystemMessage(Component.translatable(e.getMessage()).withStyle(ChatFormatting.RED));
            } catch (final Exception e) {
                sendReiError(player, e);
            } finally {
                tmpBuf.release();
            }
        });
    }

    private static void runMoveItems(final ServerPlayer player, final NewInputSlotCrafter<AbstractContainerMenu> crafter, final boolean shift) {
        try {
            crafter.fillInputSlots(player, shift);
        } catch (final InputSlotCrafter.NotEnoughMaterialsException e) {
            HorizonLogger.LOGGER.fine("REI move_items_new: not enough materials for " + player.getScoreboardName());
            player.sendSystemMessage(Component.translatable("error.rei.not_enough_materials").withStyle(ChatFormatting.RED));
        } catch (final IllegalStateException e) {
            player.sendSystemMessage(Component.translatable(e.getMessage()).withStyle(ChatFormatting.RED));
        } catch (final Exception e) {
            sendReiError(player, e);
        }
    }

    private static void sendReiError(final ServerPlayer player, final Exception e) {
        player.sendSystemMessage(Component.translatable("error.rei.internal.error", e.getMessage()).withStyle(ChatFormatting.RED));
        HorizonLogger.LOGGER.severe("Failed to move items for player " + player.getScoreboardName(), e);
    }

    private static FriendlyByteBuf readReiBuffer(final RegistryFriendlyByteBuf sourceBuf) {
        return new FriendlyByteBuf(Unpooled.wrappedBuffer(sourceBuf.readByteArray()));
    }

    private static void inboundTransform(final ServerPlayer player, final Identifier id, final RegistryFriendlyByteBuf buf, final BiConsumer<Identifier, RegistryFriendlyByteBuf> consumer) {
        final PacketTransformer transformer = TRANSFORMERS.get(id);
        if (transformer != null) {
            transformer.inbound(id, buf, player, consumer);
        } else {
            consumer.accept(id, buf);
        }
    }

    private static void outboundTransform(final RegistryFriendlyByteBuf buf, final BiConsumer<Identifier, RegistryFriendlyByteBuf> consumer) {
        final PacketTransformer transformer = TRANSFORMERS.get(SYNC_DISPLAYS_PACKET);
        if (transformer != null) {
            transformer.outbound(SYNC_DISPLAYS_PACKET, buf, consumer);
        } else {
            try {
                consumer.accept(SYNC_DISPLAYS_PACKET, buf);
            } finally {
                buf.release();
            }
        }
    }

    private static boolean hasCheatPermission(final ServerPlayer player) {
        if (player.getBukkitEntity().hasPermission(CHEAT_PERMISSION)) {
            return true;
        }
        player.sendSystemMessage(Component.translatable("text.rei.no_permission_cheat").withStyle(ChatFormatting.RED), false);
        return false;
    }

    @Override
    public boolean isActive() {
        return HorizonConfig.reiEnable;
    }

    @Override
    public int tickerInterval(final String tickerID) {
        return TICKER_INTERVAL_TICKS;
    }

    private static List<List<ItemStack>> readInputs(final RegistryAccess registryAccess, final ListTag tag) {
        if (tag.size() > MAX_INPUT_ENTRIES) {
            throw new IllegalArgumentException("Too many REI input entries: " + tag.size());
        }
        final List<List<ItemStack>> items = new ArrayList<>();
        for (final Tag t : tag) {
            if (!(t instanceof CompoundTag compoundTag)) {
                throw new IllegalArgumentException("Invalid REI input entry, expected compound tag");
            }
            final int index = compoundTag.getInt("Index").orElseThrow(() -> new IllegalArgumentException("Missing REI input index"));
            if (index < 0 || index > MAX_INPUT_ENTRIES) {
                throw new IllegalArgumentException("Invalid REI input index: " + index);
            }
            final ListTag ingredientList = compoundTag.getListOrEmpty("Ingredient");
            if (ingredientList.size() > MAX_INGREDIENT_STACKS) {
                throw new IllegalArgumentException("Too many REI ingredient entries: " + ingredientList.size());
            }
            final List<ItemStack> slotItems = new ArrayList<>();
            for (final Tag ingredient : ingredientList) {
                if (!(ingredient instanceof CompoundTag ingredientTag)) {
                    throw new IllegalArgumentException("Invalid REI ingredient entry, expected compound tag");
                }
                if (!ingredientTag.contains("value")) {
                    throw new IllegalArgumentException("Missing REI ingredient value");
                }
                final ItemStack stack = ItemStack.OPTIONAL_CODEC.parse(
                    registryAccess.createSerializationContext(NbtOps.INSTANCE),
                    ingredientTag.get("value")
                ).getOrThrow();
                slotItems.add(stack);
            }
            items.add(slotItems);
        }
        return items;
    }

    private static List<SlotAccessor> readSlots(final AbstractContainerMenu menu, final ServerPlayer player, final ListTag tag) {
        if (tag.size() > MAX_SLOT_ENTRIES) {
            throw new IllegalArgumentException("Too many REI slot entries: " + tag.size());
        }
        final List<SlotAccessor> slots = new ArrayList<>();
        for (final Tag t : tag) {
            if (!(t instanceof CompoundTag compoundTag)) {
                throw new IllegalArgumentException("Invalid REI slot entry, expected compound tag");
            }
            String id = compoundTag.getString("id").orElseThrow(() -> new IllegalArgumentException("Missing REI slot id"));
            if (!id.startsWith(PROTOCOL_ID + ":")) {
                throw new IllegalStateException("Invalid slot id: " + id + ", expected to start with '" + PROTOCOL_ID + ":'");
            }
            id = id.substring((PROTOCOL_ID + ":").length());
            final int slot = compoundTag.getInt("Slot").orElseThrow(() -> new IllegalArgumentException("Missing REI slot index"));
            final SlotAccessor accessor = switch (id) {
                case "vanilla" -> {
                    if (slot < 0 || slot >= menu.slots.size()) {
                        throw new IllegalArgumentException("REI vanilla slot index out of bounds: " + slot);
                    }
                    yield new VanillaSlotAccessor(menu.slots.get(slot));
                }
                case "player" -> {
                    if (slot < 0 || slot >= player.getInventory().getContainerSize()) {
                        throw new IllegalArgumentException("REI player slot index out of bounds: " + slot);
                    }
                    yield new PlayerInventorySlotAccessor(player, slot);
                }
                default -> throw new IllegalStateException("Unknown container id: " + id);
            };
            slots.add(accessor);
        }
        return slots;
    }
}
