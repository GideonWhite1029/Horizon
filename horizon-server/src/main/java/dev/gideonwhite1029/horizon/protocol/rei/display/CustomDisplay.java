package dev.gideonwhite1029.horizon.protocol.rei.display;

import dev.gideonwhite1029.horizon.protocol.rei.ingredient.EntryIngredient;
import net.minecraft.network.RegistryFriendlyByteBuf;
import net.minecraft.network.codec.ByteBufCodecs;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.resources.Identifier;
import org.jetbrains.annotations.NotNull;

import java.util.BitSet;
import java.util.List;
import java.util.Optional;

public class CustomDisplay extends CraftingDisplay {
    private static final StreamCodec<RegistryFriendlyByteBuf, CustomDisplay> CODEC = StreamCodec.composite(
        EntryIngredient.CODEC.apply(ByteBufCodecs.list()),
        CustomDisplay::getInputEntries,
        EntryIngredient.CODEC.apply(ByteBufCodecs.list()),
        CustomDisplay::getOutputEntries,
        ByteBufCodecs.optional(Identifier.STREAM_CODEC),
        CustomDisplay::getOptionalLocation,
        CustomDisplay::of
    );
    private static final Identifier SERIALIZER_ID = Identifier.tryBuild("minecraft", "default/crafting/custom");
    private static final int GRID_COLUMNS = 3;
    private static final int GRID_SLOTS = GRID_COLUMNS * GRID_COLUMNS;
    private final int width;
    private final int height;

    /**
     * see me.shedaniel.rei.plugin.common.displays.crafting.DefaultCustomDisplay#DefaultCustomDisplay
     */
    public CustomDisplay(@NotNull List<EntryIngredient> inputs, @NotNull List<EntryIngredient> outputs, @NotNull Identifier location) {
        super(inputs, outputs, location);
        final BitSet rows = new BitSet(GRID_COLUMNS);
        final BitSet columns = new BitSet(GRID_COLUMNS);
        for (int i = 0; i < GRID_SLOTS && i < inputs.size(); i++) {
            final EntryIngredient stacks = inputs.get(i);
            if (stacks.stream().anyMatch(stack -> !stack.isEmpty())) {
                rows.set(i / GRID_COLUMNS);
                columns.set(i % GRID_COLUMNS);
            }
        }
        this.width = columns.cardinality();
        this.height = rows.cardinality();
    }

    @SuppressWarnings("OptionalUsedAsFieldOrParameterType")
    private static CustomDisplay of(@NotNull List<EntryIngredient> inputs, @NotNull List<EntryIngredient> outputs, @NotNull Optional<Identifier> id) {
        throw new UnsupportedOperationException();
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
    public StreamCodec<RegistryFriendlyByteBuf, CustomDisplay> streamCodec() {
        return CODEC;
    }
}
