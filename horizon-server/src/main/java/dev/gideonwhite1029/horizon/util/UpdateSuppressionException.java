package dev.gideonwhite1029.horizon.util;

import net.minecraft.core.BlockPos;
import net.minecraft.world.level.block.Block;

public class UpdateSuppressionException extends RuntimeException {

    private static final long serialVersionUID = 1L;
    private static final String DEFAULT_MESSAGE = "Update suppression";

    private final BlockPos pos;
    private final Block source;

    public UpdateSuppressionException(BlockPos pos, Block source) {
        super(DEFAULT_MESSAGE);
        this.pos = pos;
        this.source = source;
    }

    public BlockPos getPos() {
        return pos;
    }

    public Block getSource() {
        return source;
    }

    @Override
    public String getMessage() {
        final Object sourceName = source != null ? source.getName() : "unknown";
        if (pos != null) {
            return "An update suppression processed, form [%s] to [x:%d,y:%d,z:%d]".formatted(
                    sourceName, pos.getX(), pos.getY(), pos.getZ());
        }
        return "An update suppression processed, form [%s]".formatted(sourceName);
    }
}
