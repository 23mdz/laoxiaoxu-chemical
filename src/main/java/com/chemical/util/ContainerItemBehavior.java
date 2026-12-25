package com.chemical.util;

import com.chemical.apparatus.ApparatusType;
import com.chemical.api.Substance;
import com.chemical.api.SubstanceState;
import com.chemical.container.ChemicalContainerCapability;
import com.chemical.container.IChemicalContainer;
import com.chemical.container.SimpleChemicalContainer;
import com.chemical.chemistry.SubstanceManager;
import net.minecraft.ChatFormatting;
import net.minecraft.core.Direction;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.network.chat.Component;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraftforge.common.capabilities.Capability;
import net.minecraftforge.common.capabilities.ICapabilityProvider;
import net.minecraftforge.common.util.LazyOptional;

import javax.annotation.Nullable;
import java.util.List;
import java.util.Map;

/**
 * Shared container behaviour for chemical items (glassware + vessel blocks).
 */
public final class ContainerItemBehavior
{
    /** P1.4 item NBT tags: the family identity plus its legacy variant id. */
    public static final String TAG_APPARATUS = "apparatus";
    public static final String TAG_APPARATUS_VARIANT = "apparatus_variant";

    private ContainerItemBehavior()
    {
    }

    /**
     * Legacy variant id carried by an apparatus stack tag; "" means the stack
     * predates the family / variant split, so it keeps its exact legacy
     * behaviour. Pure tag read, no item bootstrap needed (unit-testable).
     */
    public static String variantOf(@Nullable CompoundTag tag)
    {
        return tag == null ? "" : tag.getString(TAG_APPARATUS_VARIANT);
    }

    /**
     * NBT-authoritative capability provider for an item stack.
     *
     * <p>Every read loads the container from the stack's NBT and every
     * mutation writes it back immediately, so the item NBT, the tooltip, the
     * share tag and the capability can never disagree (this used to lose
     * contents whenever the stack was copied or re-synced).</p>
     */
    public static ICapabilityProvider provider(ItemStack stack, int defaultCapacity, boolean defaultSealed)
    {
        return new ICapabilityProvider()
        {
            private final LazyOptional<IChemicalContainer> holder = LazyOptional.of(
                    () -> new StackBackedContainer(stack, defaultCapacity, defaultSealed));

            @Override
            public <T> LazyOptional<T> getCapability(Capability<T> cap, @Nullable Direction side)
            {
                return cap == ChemicalContainerCapability.CAPABILITY ? holder.cast() : LazyOptional.empty();
            }
        };
    }

    /**
     * Container view that always reflects (and persists into) the item NBT.
     */
    static final class StackBackedContainer implements IChemicalContainer
    {
        private final ItemStack stack;
        private final int defaultCapacity;
        private final boolean defaultSealed;

        StackBackedContainer(ItemStack stack, int defaultCapacity, boolean defaultSealed)
        {
            this.stack = stack;
            this.defaultCapacity = defaultCapacity;
            this.defaultSealed = defaultSealed;
            // materialise default NBT on first access
            load();
        }

        private SimpleChemicalContainer load()
        {
            CompoundTag c = stack.getTagElement("container");
            if (c == null || c.isEmpty())
            {
                SimpleChemicalContainer fresh = new SimpleChemicalContainer(defaultCapacity);
                fresh.setSealed(defaultSealed);
                stack.getOrCreateTag().put("container", fresh.serializeNBT());
                return fresh;
            }
            return SimpleChemicalContainer.fromNbt(c, defaultCapacity);
        }

        private void flush(SimpleChemicalContainer container)
        {
            stack.getOrCreateTag().put("container", container.serializeNBT());
        }

        @Override
        public int getCapacity()
        {
            return load().getCapacity();
        }

        @Override
        public void setCapacity(int capacity)
        {
            var c = load();
            c.setCapacity(capacity);
            flush(c);
        }

        @Override
        public Map<String, Double> getContents()
        {
            return load().getContents();
        }

        @Override
        public double insert(String substanceId, double grams)
        {
            var c = load();
            double leftover = c.insert(substanceId, grams);
            flush(c);
            return leftover;
        }

        @Override
        public double extract(String substanceId, double grams)
        {
            var c = load();
            double taken = c.extract(substanceId, grams);
            flush(c);
            return taken;
        }

        @Override
        public double getMass(String substanceId)
        {
            return load().getMass(substanceId);
        }

        @Override
        public double getVolume(String substanceId)
        {
            return load().getVolume(substanceId);
        }

        @Override
        public double getTotalVolume()
        {
            return load().getTotalVolume();
        }

        @Override
        public void clear()
        {
            var c = load();
            c.clear();
            flush(c);
        }

        @Override
        public double getTemperature()
        {
            return load().getTemperature();
        }

        @Override
        public void setTemperature(double celsius)
        {
            var c = load();
            c.setTemperature(celsius);
            flush(c);
        }

        @Override
        public boolean isSealed()
        {
            return load().isSealed();
        }

        @Override
        public void setSealed(boolean sealed)
        {
            var c = load();
            c.setSealed(sealed);
            flush(c);
        }

        @Override
        public double getPurity(String substanceId)
        {
            return load().getPurity(substanceId);
        }

        @Override
        public void setPurity(String substanceId, double purity)
        {
            var c = load();
            c.setPurity(substanceId, purity);
            flush(c);
        }

        @Override
        public boolean isDissolved(String substanceId)
        {
            return load().isDissolved(substanceId);
        }

        @Override
        public void setDissolved(String substanceId, boolean dissolved)
        {
            var c = load();
            c.setDissolved(substanceId, dissolved);
            flush(c);
        }

        @Override
        public boolean isGround(String substanceId)
        {
            return load().isGround(substanceId);
        }

        @Override
        public void setGround(String substanceId, boolean ground)
        {
            var c = load();
            c.setGround(substanceId, ground);
            flush(c);
        }
    }

    /**
     * Creates a stack of the apparatus with the given capacity variant,
     * regardless of whether it is registered as glassware or as a block item.
     * P3b-1: a missing item (deleted/unknown apparatus) resolves to
     * {@link ItemStack#EMPTY} instead of throwing, so legacy NBT and command
     * paths keep working when an official definition is unavailable.
     */
    public static ItemStack makeStack(String apparatusId, int capacity)
    {
        return makeStack(apparatusId, capacity,
                com.chemical.ChemicalRegistries.apparatusItem(apparatusId));
    }

    /**
     * Package-private seam for the missing-item guard: the public method
     * resolves the Forge item first (which needs the game bootstrap), while
     * tests can call this overload directly with {@code item == null}.
     */
    static ItemStack makeStack(String apparatusId, int capacity, Item item)
    {
        if (item == null) return ItemStack.EMPTY;
        var type = com.chemical.apparatus.ApparatusRegistry.getOrFallback(apparatusId);
        ItemStack stack = new ItemStack(item);
        stack.getOrCreateTag();
        CompoundTag container = new CompoundTag();
        container.putInt("capacity", capacity);
        container.putDouble("temperature", 20.0);
        container.putBoolean("sealed", type.hasFlag("SEALED"));
        stack.getTag().put("container", container);
        // runtime apparatus items carry their id in NBT (per-id items ignore it)
        stack.getTag().putString(TAG_APPARATUS, apparatusId);
        return stack;
    }

    public static void writeShareTag(ItemStack stack, CompoundTag tag)
    {
        CompoundTag c = stack.getTagElement("container");
        if (c != null) tag.put("container", c);
    }

    public static void readShareTag(ItemStack stack, CompoundTag nbt)
    {
        if (nbt != null && nbt.contains("container"))
            stack.getOrCreateTag().put("container", nbt.getCompound("container"));
    }

    public static void appendHoverText(ItemStack stack, ApparatusType type, List<Component> tooltip)
    {
        CompoundTag tag = stack.getTagElement("container");
        int capacity = tag != null && tag.contains("capacity") ? tag.getInt("capacity") : type.defaultCapacity();
        double temperature = tag != null && tag.contains("temperature") ? tag.getDouble("temperature") : 20.0;
        boolean sealed = tag != null && tag.contains("sealed") && tag.getBoolean("sealed");

        if (capacity > 0)
            tooltip.add(Component.translatable("chemical.tooltip.capacity", capacity)
                    .withStyle(ChatFormatting.GRAY));
        tooltip.add(Component.translatable("chemical.tooltip.temperature", String.format("%.0f", temperature))
                .withStyle(ChatFormatting.GRAY));
        if (sealed)
            tooltip.add(Component.translatable("chemical.tooltip.sealed").withStyle(ChatFormatting.GOLD));

        // mounted equipment is part of the item description
        CompoundTag root = stack.getTag();
        if (root != null && root.contains("attachments"))
        {
            var attached = root.getList("attachments", net.minecraft.nbt.Tag.TAG_STRING);
            if (!attached.isEmpty())
            {
                var names = new java.util.ArrayList<Component>();
                for (int i = 0; i < attached.size(); i++)
                    names.add(Component.translatable("item.chemical." + attached.getString(i)));
                tooltip.add(Component.translatable("chemical.tooltip.attachments",
                                net.minecraft.network.chat.ComponentUtils.formatList(names, Component.literal(", ")))
                        .withStyle(ChatFormatting.DARK_AQUA));
            }
        }

        SimpleChemicalContainer cont = tag != null && tag.contains("contents")
                ? SimpleChemicalContainer.fromNbt(tag, capacity)
                : new SimpleChemicalContainer(capacity);
        if (cont.isEmpty())
        {
            tooltip.add(Component.translatable("chemical.tooltip.empty").withStyle(ChatFormatting.DARK_GRAY));
            return;
        }
        for (Map.Entry<String, Double> e : cont.getContents().entrySet())
        {
            Substance s = SubstanceManager.getOrFallback(e.getKey());
            String vol = String.format("%.1f", cont.getVolume(e.getKey()));
            ChatFormatting color = s.state() == SubstanceState.GAS ? ChatFormatting.AQUA
                    : s.state() == SubstanceState.LIQUID ? ChatFormatting.BLUE : ChatFormatting.WHITE;
            // placeholders (legacy / removed data) show their raw id instead of a missing key
            Component name = s.hasFlag("placeholder")
                    ? Component.literal(e.getKey().replace('_', ' '))
                    : Component.translatable("chemical.substance." + s.id());
            tooltip.add(Component.translatable("chemical.tooltip.content",
                            name,
                            Component.translatable("chemical.state." + s.state().name().toLowerCase()),
                            vol)
                    .withStyle(color));
            tooltip.add(Component.translatable("chemical.tooltip.concentration",
                            String.format("%.1f", cont.getConcentration(e.getKey())),
                            String.format("%.0f", cont.getPurity(e.getKey()) * 100))
                    .withStyle(ChatFormatting.DARK_GRAY));
        }
        tooltip.add(Component.translatable("chemical.tooltip.total",
                String.format("%.1f", cont.getTotalVolume())).withStyle(ChatFormatting.GRAY));
        double totalMass = cont.getContents().values().stream().mapToDouble(Double::doubleValue).sum();
        tooltip.add(Component.translatable("chemical.tooltip.mass",
                String.format("%.2f", totalMass)).withStyle(ChatFormatting.DARK_GRAY));
    }
}
