package dev.gideonwhite1029.horizon.protocol.rei.transfer;

import dev.gideonwhite1029.horizon.HorizonLogger;
import dev.gideonwhite1029.horizon.protocol.rei.transfer.slot.SlotAccessor;
import net.minecraft.world.inventory.AbstractContainerMenu;
import net.minecraft.world.item.ItemStack;
import org.bukkit.craftbukkit.inventory.CraftItemStack;

import java.util.List;

public class NewInputSlotCrafter<T extends AbstractContainerMenu> extends InputSlotCrafter<T> {
    protected final List<SlotAccessor> inputSlots;
    protected final List<SlotAccessor> inventorySlots;
    protected final List<List<ItemStack>> inputs;

    public NewInputSlotCrafter(final T container, final List<SlotAccessor> inputSlots, final List<SlotAccessor> inventorySlots, final List<List<ItemStack>> inputs) {
        super(container);
        this.inputSlots = inputSlots;
        this.inventorySlots = inventorySlots;
        this.inputs = inputs;
    }

    @Override
    protected Iterable<SlotAccessor> getInputSlots() {
        return this.inputSlots;
    }

    @Override
    protected Iterable<SlotAccessor> getInventorySlots() {
        return this.inventorySlots;
    }

    @Override
    protected List<List<ItemStack>> getInputs() {
        return this.inputs;
    }

    @Override
    protected void populateRecipeFinder(final ItemRecipeFinder recipeFinder) {
        for (final SlotAccessor slot : getInventorySlots()) {
            recipeFinder.addNormalItem(slot.getItemStack());
        }
    }

    @Override
    protected void markDirty() {
        player.getInventory().setChanged();
        container.sendAllDataToRemote();
    }

    @Override
    protected void cleanInputs() {
        for (final SlotAccessor slot : getInputSlots()) {
            final var bukkitStack = CraftItemStack.asBukkitCopy(slot.getItemStack());
            if (bukkitStack.getType().isAir()) {
                continue;
            }
            final var notAdded = player.getBukkitEntity().getInventory().addItem(bukkitStack);
            if (notAdded.isEmpty()) {
                slot.setItemStack(ItemStack.EMPTY);
            } else {
                final var leftovers = notAdded.values().iterator();
                final var remain = leftovers.next();
                slot.setItemStack(CraftItemStack.asNMSCopy(remain));
                while (leftovers.hasNext()) {
                    HorizonLogger.LOGGER.warning("Unable to return all REI input items to inventory; dropped " + leftovers.next());
                }
                throw new IllegalStateException("rei.rei.no.slot.in.inv");
            }
        }
    }
}
