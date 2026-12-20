package dev.gideonwhite1029.horizon.protocol.rei.display;

import dev.gideonwhite1029.horizon.protocol.rei.ingredient.EntryIngredient;
import net.minecraft.network.RegistryFriendlyByteBuf;
import net.minecraft.network.codec.ByteBufCodecs;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.resources.Identifier;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.crafting.CraftingInput;
import net.minecraft.world.item.crafting.CraftingRecipe;
import net.minecraft.world.item.crafting.RecipeHolder;
import net.minecraft.world.item.crafting.ShapedRecipe;
import net.minecraft.world.item.crafting.display.ShapedCraftingRecipeDisplay;
import org.jetbrains.annotations.NotNull;

import java.util.List;
import java.util.Optional;

/**
 * see me.shedaniel.rei.plugin.common.displays.crafting.DefaultShapedDisplay#DefaultShapedDisplay(RecipeHolder)
 */
public class ShapedDisplay extends CraftingDisplay {
    private static final StreamCodec<RegistryFriendlyByteBuf, CraftingDisplay> CODEC = StreamCodec.composite(
        EntryIngredient.CODEC.apply(ByteBufCodecs.list()),
        CraftingDisplay::getInputEntries,
        EntryIngredient.CODEC.apply(ByteBufCodecs.list()),
        CraftingDisplay::getOutputEntries,
        ByteBufCodecs.optional(Identifier.STREAM_CODEC),
        CraftingDisplay::getOptionalLocation,
        ByteBufCodecs.INT,
        CraftingDisplay::getWidth,
        ByteBufCodecs.INT,
        CraftingDisplay::getHeight,
        ShapedDisplay::of
    );
    private static final Identifier SERIALIZER_ID = Identifier.tryBuild("minecraft", "default/crafting/shaped");
    private final int width;
    private final int height;

    public ShapedDisplay(@NotNull RecipeHolder<? extends CraftingRecipe> recipeHolder) {
        this(requireShaped(recipeHolder), recipeHolder.id().identifier());
    }

    private ShapedDisplay(@NotNull ShapedRecipe recipe, @NotNull Identifier id) {
        super(
            ofIngredient(recipe),
            List.of(EntryIngredient.of(recipe.assemble(CraftingInput.EMPTY))),
            id
        );
        this.width = recipe.getWidth();
        this.height = recipe.getHeight();
    }

    public ShapedDisplay(@NotNull ShapedCraftingRecipeDisplay recipeDisplay, Identifier id) {
        super(
            Display.ofSlotDisplays(recipeDisplay.ingredients()),
            List.of(ofSlotDisplay(recipeDisplay.result())),
            id
        );
        this.width = recipeDisplay.width();
        this.height = recipeDisplay.height();
    }

    private static ShapedRecipe requireShaped(final RecipeHolder<? extends CraftingRecipe> recipeHolder) {
        if (recipeHolder.value() instanceof ShapedRecipe shapedRecipe) {
            return shapedRecipe;
        }
        throw new IllegalArgumentException("Expected shaped recipe for " + recipeHolder.id());
    }

    @SuppressWarnings("OptionalUsedAsFieldOrParameterType")
    private static CraftingDisplay of(final List<EntryIngredient> inputs, final List<EntryIngredient> outputs, final Optional<Identifier> location, final int width, final int height) {
        throw new UnsupportedOperationException();
    }

    private static List<EntryIngredient> ofIngredient(final ShapedRecipe recipe) {
        return recipe.getIngredients().stream().map(ingredient -> {
            if (ingredient.isEmpty()) {
                return EntryIngredient.empty();
            }
            final ItemStack[] itemStacks = ingredient.get().items()
                .map(itemHolder -> new ItemStack(itemHolder, 1))
                .toArray(ItemStack[]::new);
            return EntryIngredient.of(itemStacks);
        }).toList();
    }

    @Override
    public int getWidth() {
        return width;
    }

    @Override
    public int getHeight() {
        return height;
    }

    @Override
    public Identifier getSerializerId() {
        return SERIALIZER_ID;
    }

    @Override
    public StreamCodec<RegistryFriendlyByteBuf, CraftingDisplay> streamCodec() {
        return CODEC;
    }
}
