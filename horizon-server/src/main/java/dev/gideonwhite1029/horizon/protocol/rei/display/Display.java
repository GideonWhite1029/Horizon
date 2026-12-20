package dev.gideonwhite1029.horizon.protocol.rei.display;

import com.google.common.collect.ImmutableList;
import dev.gideonwhite1029.horizon.protocol.rei.ingredient.EntryIngredient;
import net.minecraft.core.Holder;
import net.minecraft.core.HolderSet;
import net.minecraft.core.Registry;
import net.minecraft.core.RegistryAccess;
import net.minecraft.core.component.DataComponents;
import net.minecraft.core.registries.Registries;
import net.minecraft.network.RegistryFriendlyByteBuf;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.resources.Identifier;
import net.minecraft.server.MinecraftServer;
import net.minecraft.util.context.ContextMap;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.item.alchemy.PotionContents;
import net.minecraft.world.item.component.Fireworks;
import net.minecraft.world.item.crafting.CraftingRecipe;
import net.minecraft.world.item.crafting.Ingredient;
import net.minecraft.world.item.crafting.RecipeHolder;
import net.minecraft.world.item.crafting.SmithingRecipe;
import net.minecraft.world.item.crafting.SmithingTransformRecipe;
import net.minecraft.world.item.crafting.SmithingTrimRecipe;
import net.minecraft.world.item.crafting.TransmuteRecipe;
import net.minecraft.world.item.crafting.display.RecipeDisplay;
import net.minecraft.world.item.crafting.display.ShapedCraftingRecipeDisplay;
import net.minecraft.world.item.crafting.display.ShapelessCraftingRecipeDisplay;
import net.minecraft.world.item.crafting.display.SlotDisplay;
import net.minecraft.world.item.crafting.display.SlotDisplayContext;
import net.minecraft.world.item.equipment.trim.TrimMaterial;
import org.jetbrains.annotations.NotNull;

import java.util.ArrayList;
import java.util.Collection;
import java.util.Collections;
import java.util.HashSet;
import java.util.List;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.stream.Stream;

/**
 * A display to be used alongside Roughly Enough Items.
 * <p>
 * see me.shedaniel.rei.api.common.display.Display
 */
public abstract class Display {

    private static final int ARROW_INGREDIENTS_PER_SIDE = 4;
    private static final int TIPPED_ARROW_COUNT = 8;
    private static final int FIREWORK_ROCKET_INPUT_SLOTS = 4;
    private static final int FIREWORK_ROCKET_VARIANTS = 3;

    private final Identifier id;
    private final List<EntryIngredient> inputs;
    private final List<EntryIngredient> outputs;

    public Display(@NotNull List<EntryIngredient> inputs,
                   @NotNull List<EntryIngredient> outputs,
                   @NotNull Identifier id) {
        this.inputs = List.copyOf(inputs);
        this.outputs = List.copyOf(outputs);
        this.id = Objects.requireNonNull(id, "id");
    }

    @SuppressWarnings("unchecked")
    public static StreamCodec<RegistryFriendlyByteBuf, Display> dispatchCodec() {
        return new StreamCodec<>() {
            @NotNull
            @Override
            public Display decode(@NotNull RegistryFriendlyByteBuf buffer) {
                throw new UnsupportedOperationException();
            }

            @Override
            public void encode(@NotNull RegistryFriendlyByteBuf buffer, @NotNull Display display) {
                buffer.writeIdentifier(display.getSerializerId());
                ((StreamCodec<RegistryFriendlyByteBuf, Display>) display.streamCodec()).encode(buffer, display);
            }
        };
    }

    /**
     * Builds displays for a transmute (crafting) recipe.
     */
    public static Collection<Display> ofTransmuteRecipe(@NotNull RecipeHolder<? extends CraftingRecipe> recipeHolder) {
        if (!(recipeHolder.value() instanceof TransmuteRecipe recipe)) {
            return List.of();
        }
        final List<RecipeDisplay> displays = recipe.display();
        final List<Display> displayList = new ArrayList<>();
        if (!displays.isEmpty()) {
            final RecipeDisplay recipeDisplay = displays.getFirst();
            if (recipeDisplay instanceof ShapelessCraftingRecipeDisplay shapelessDisplay) {
                displayList.add(new ShapelessDisplay(shapelessDisplay, recipeHolder.id().identifier()));
            } else if (recipeDisplay instanceof ShapedCraftingRecipeDisplay shapedDisplay) {
                displayList.add(new ShapedDisplay(shapedDisplay, recipeHolder.id().identifier()));
            }
        }
        return displayList;
    }

    /**
     * see me.shedaniel.rei.plugin.client.categories.crafting.filler.TippedArrowRecipeFiller#apply
     */
    @NotNull
    public static Collection<Display> ofTippedArrowRecipe(@NotNull RecipeHolder<? extends CraftingRecipe> recipeHolder) {
        final EntryIngredient arrowIngredient = EntryIngredient.of(Items.ARROW);
        final Set<Identifier> registeredPotions = new HashSet<>();
        final List<Display> displays = new ArrayList<>();
        MinecraftServer.getServer().registryAccess().lookup(Registries.POTION).stream()
            .flatMap(Registry::listElements)
            .map(reference -> PotionContents.createItemStack(Items.LINGERING_POTION, reference))
            .forEach(itemStack -> {
                final PotionContents potion = itemStack.get(DataComponents.POTION_CONTENTS);
                if (potion == null || potion.potion().isEmpty()) {
                    return;
                }
                final var potionHolder = potion.potion().orElse(null);
                if (potionHolder == null) {
                    return;
                }
                final var potionKey = potionHolder.unwrapKey();
                if (potionKey.isEmpty() || !registeredPotions.add(potionKey.get().identifier())) {
                    return;
                }
                final List<EntryIngredient> input = new ArrayList<>();
                input.addAll(Collections.nCopies(ARROW_INGREDIENTS_PER_SIDE, arrowIngredient));
                input.add(EntryIngredient.of(itemStack));
                input.addAll(Collections.nCopies(ARROW_INGREDIENTS_PER_SIDE, arrowIngredient));
                final ItemStack outputStack = new ItemStack(Items.TIPPED_ARROW, TIPPED_ARROW_COUNT);
                outputStack.set(DataComponents.POTION_CONTENTS, potion);
                displays.add(new CustomDisplay(input, List.of(EntryIngredient.of(outputStack)), recipeHolder.id().identifier()));
            });
        return displays;
    }

    /**
     * see me.shedaniel.rei.plugin.client.categories.crafting.filler.TippedArrowRecipeFiller#apply
     */
    @NotNull
    public static Collection<Display> ofFireworkRocketRecipe(@NotNull RecipeHolder<? extends CraftingRecipe> recipeHolder) {
        final EntryIngredient[] inputs = new EntryIngredient[FIREWORK_ROCKET_INPUT_SLOTS];
        inputs[0] = EntryIngredient.of(Items.GUNPOWDER);
        inputs[1] = EntryIngredient.of(Items.PAPER);
        inputs[2] = EntryIngredient.of(new ItemStack(Items.AIR), new ItemStack(Items.GUNPOWDER), new ItemStack(Items.GUNPOWDER));
        inputs[3] = EntryIngredient.of(new ItemStack(Items.AIR), new ItemStack(Items.AIR), new ItemStack(Items.GUNPOWDER));
        final ItemStack[] outputs = new ItemStack[FIREWORK_ROCKET_VARIANTS];
        for (int i = 0; i < FIREWORK_ROCKET_VARIANTS; i++) {
            outputs[i] = new ItemStack(Items.FIREWORK_ROCKET, FIREWORK_ROCKET_VARIANTS);
            outputs[i].set(DataComponents.FIREWORKS, new Fireworks(i + 1, List.of()));
        }
        return Collections.singleton(new ShapelessDisplay(List.of(inputs), List.of(EntryIngredient.of(outputs)), recipeHolder.id().identifier()));
    }

    /**
     * see me.shedaniel.rei.plugin.client.categories.crafting.filler.MapCloningRecipeFiller#apply
     */
    @NotNull
    public static Collection<Display> ofMapCloningRecipe(@NotNull RecipeHolder<?> recipeHolder) {
        return Collections.singleton(
            new ShapelessDisplay(
                List.of(EntryIngredient.of(Items.FILLED_MAP), EntryIngredient.of(Items.MAP)),
                List.of(EntryIngredient.of(new ItemStack(Items.FILLED_MAP, 2))),
                recipeHolder.id().identifier())
        );
    }

    /**
     * see me.shedaniel.rei.plugin.common.displays.DefaultSmithingDisplay#ofTransforming
     */
    @NotNull
    public static SmithingDisplay ofTransforming(@NotNull RecipeHolder<? extends SmithingRecipe> recipeHolder) {
        if (!(recipeHolder.value() instanceof SmithingTransformRecipe recipe)) {
            throw new IllegalArgumentException("Expected smithing transform recipe for " + recipeHolder.id());
        }
        return new SmithingDisplay(
            List.of(
                recipe.templateIngredient().map(EntryIngredient::ofIngredient).orElse(EntryIngredient.empty()),
                EntryIngredient.ofIngredient(recipe.baseIngredient()),
                recipe.additionIngredient().map(EntryIngredient::ofIngredient).orElse(EntryIngredient.empty())
            ),
            List.of(ofSlotDisplay(recipe.getResult())),
            SmithingDisplay.SmithingRecipeType.TRANSFORM,
            recipeHolder.id().identifier()
        );
    }

    /**
     * see me.shedaniel.rei.plugin.common.displays.DefaultSmithingDisplay#fromTrimming
     */
    @SuppressWarnings("deprecation")
    @NotNull
    public static Collection<Display> ofSmithingTrimRecipe(@NotNull RecipeHolder<? extends SmithingRecipe> recipeHolder) {
        if (!(recipeHolder.value() instanceof SmithingTrimRecipe recipe)) {
            return List.of();
        }
        final List<Display> displays = new ArrayList<>();
        final Iterable<Holder<Item>> additionItems = recipe.additionIngredient()
            .map(Ingredient::items)
            .orElse(Stream.empty())::iterator;
        for (final Holder<Item> additionStack : additionItems) {
            final Holder<TrimMaterial> trimMaterial = getMaterialFromIngredient(additionStack).orElse(null);
            if (trimMaterial == null) {
                continue;
            }

            final EntryIngredient baseIngredient = EntryIngredient.ofIngredient(recipe.baseIngredient());
            displays.add(new SmithingDisplay.Trimming(List.of(
                recipe.templateIngredient().map(EntryIngredient::ofIngredient).orElse(EntryIngredient.empty()),
                baseIngredient,
                EntryIngredient.ofItemHolder(additionStack)
            ), List.of(baseIngredient), SmithingDisplay.SmithingRecipeType.TRIM, recipeHolder.id().identifier(), recipe.pattern()));
        }
        return displays;
    }

    private static Optional<Holder<TrimMaterial>> getMaterialFromIngredient(final Holder<Item> item) {
        final Holder<TrimMaterial> trimMaterial = new ItemStack(item).get(DataComponents.PROVIDES_TRIM_MATERIAL);
        return Optional.ofNullable(trimMaterial);
    }

    public static EntryIngredient ofSlotDisplay(final SlotDisplay slot) {
        return switch (slot) {
            case SlotDisplay.Empty ignored -> EntryIngredient.empty();
            case SlotDisplay.ItemSlotDisplay s -> EntryIngredient.of(s.item().value());
            case SlotDisplay.ItemStackSlotDisplay s -> EntryIngredient.of(new ItemStack(s.stack().item(), s.stack().count(), s.stack().components()));
            case SlotDisplay.TagSlotDisplay s -> ofItemTag(s.tag());
            case SlotDisplay.Composite s -> {
                final ArrayList<ItemStack> list = new ArrayList<>();
                for (final SlotDisplay slotDisplay : s.contents()) {
                    list.addAll(ofSlotDisplay(slotDisplay).stream().toList());
                }
                yield EntryIngredient.of(list.toArray(new ItemStack[0]));
            }
            // REI Bad idea
            case SlotDisplay.AnyFuel ignored -> EntryIngredient.empty();
            default -> {
                final RegistryAccess access = MinecraftServer.getServer().registryAccess();
                try {
                    final List<ItemStack> stacks = slot.resolveForStacks(ContextMap.builder()
                        .set(SlotDisplayContext.REGISTRIES, access)
                        .buildAndValidate(SlotDisplayContext.CONTEXT));
                    yield EntryIngredient.of(stacks.toArray(new ItemStack[0]));
                } catch (final Exception e) {
                    MinecraftServer.LOGGER.warn("Failed to resolve slot display: {}", slot, e);
                    yield EntryIngredient.empty();
                }
            }
        };
    }

    public static List<EntryIngredient> ofSlotDisplays(final Collection<SlotDisplay> slots) {
        if (slots.isEmpty()) {
            return Collections.emptyList();
        }
        final ImmutableList.Builder<EntryIngredient> ingredients = ImmutableList.builder();
        for (final SlotDisplay slot : slots) {
            ingredients.add(ofSlotDisplay(slot));
        }
        return ingredients.build();
    }

    private static EntryIngredient ofItemTag(final HolderSet<Item> holders) {
        return EntryIngredient.of(holders.stream().map(ItemStack::new).filter(stack -> !stack.isEmpty()).toArray(ItemStack[]::new));
    }

    public List<EntryIngredient> getInputEntries() {
        return inputs;
    }

    public List<EntryIngredient> getOutputEntries() {
        return outputs;
    }

    public Identifier getDisplayId() {
        return id;
    }

    /**
     * @deprecated use {@link #getDisplayId()} for correctly cased naming.
     */
    @Deprecated
    public Identifier getDisplayidentifier() {
        return getDisplayId();
    }

    public Optional<Identifier> getOptionalLocation() {
        return Optional.of(id);
    }

    public abstract Identifier getSerializerId();

    public abstract StreamCodec<RegistryFriendlyByteBuf, ? extends Display> streamCodec();
}
