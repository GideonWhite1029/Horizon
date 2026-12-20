package dev.gideonwhite1029.horizon.protocol.rei.display;

import dev.gideonwhite1029.horizon.protocol.rei.ingredient.EntryIngredient;
import net.minecraft.network.RegistryFriendlyByteBuf;
import net.minecraft.network.codec.ByteBufCodecs;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.resources.Identifier;
import net.minecraft.world.item.crafting.CraftingInput;
import net.minecraft.world.item.crafting.CraftingRecipe;
import net.minecraft.world.item.crafting.RecipeHolder;
import net.minecraft.world.item.crafting.ShapelessRecipe;
import net.minecraft.world.item.crafting.display.ShapelessCraftingRecipeDisplay;
import org.jetbrains.annotations.NotNull;

import java.util.List;
import java.util.Optional;

public class ShapelessDisplay extends CraftingDisplay {
    private static final int SMALL_GRID_LIMIT = 4;
    private static final int SMALL_GRID_SIZE = 2;
    private static final int LARGE_GRID_SIZE = 3;
    private static final StreamCodec<RegistryFriendlyByteBuf, CraftingDisplay> CODEC = StreamCodec.composite(
        EntryIngredient.CODEC.apply(ByteBufCodecs.list()),
        CraftingDisplay::getInputEntries,
        EntryIngredient.CODEC.apply(ByteBufCodecs.list()),
        CraftingDisplay::getOutputEntries,
        ByteBufCodecs.optional(Identifier.STREAM_CODEC),
        CraftingDisplay::getOptionalLocation,
        ShapelessDisplay::of
    );

    private static final Identifier SERIALIZER_ID = Identifier.tryBuild("minecraft", "default/crafting/shapeless");

    public ShapelessDisplay(@NotNull List<EntryIngredient> inputs,
                            @NotNull List<EntryIngredient> outputs,
                            @NotNull Identifier location) {
        super(inputs, outputs, location);
    }

    public ShapelessDisplay(@NotNull RecipeHolder<? extends CraftingRecipe> recipeHolder) {
        this(
            requireShapeless(recipeHolder),
            recipeHolder.id().identifier()
        );
    }

    private ShapelessDisplay(@NotNull ShapelessRecipe recipe, @NotNull Identifier id) {
        this(
            recipe.placementInfo().ingredients().stream().map(EntryIngredient::ofIngredient).toList(),
            List.of(EntryIngredient.of(recipe.assemble(CraftingInput.EMPTY))),
            id
        );
    }

    public ShapelessDisplay(@NotNull ShapelessCraftingRecipeDisplay recipeDisplay, Identifier id) {
        this(
            ofSlotDisplays(recipeDisplay.ingredients()),
            List.of(ofSlotDisplay(recipeDisplay.result())),
            id
        );
    }

    private static ShapelessRecipe requireShapeless(final RecipeHolder<? extends CraftingRecipe> recipeHolder) {
        if (recipeHolder.value() instanceof ShapelessRecipe shapelessRecipe) {
            return shapelessRecipe;
        }
        throw new IllegalArgumentException("Expected shapeless recipe for " + recipeHolder.id());
    }

    @SuppressWarnings("OptionalUsedAsFieldOrParameterType")
    private static CraftingDisplay of(final List<EntryIngredient> inputs, final List<EntryIngredient> outputs, final Optional<Identifier> location) {
        throw new UnsupportedOperationException();
    }

    private int gridSize() {
        return getInputEntries().size() > SMALL_GRID_LIMIT ? LARGE_GRID_SIZE : SMALL_GRID_SIZE;
    }

    @Override
    public int getWidth() {
        return gridSize();
    }

    @Override
    public int getHeight() {
        return gridSize();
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
