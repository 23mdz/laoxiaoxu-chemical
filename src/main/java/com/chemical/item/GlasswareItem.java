package com.chemical.item;

import com.chemical.apparatus.ApparatusRegistry;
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
import net.minecraft.world.item.TooltipFlag;
import net.minecraft.world.level.Level;
import net.minecraftforge.common.capabilities.Capability;
import net.minecraftforge.common.capabilities.ICapabilityProvider;
import net.minecraftforge.common.util.LazyOptional;

import javax.annotation.Nullable;
import java.util.List;
import java.util.Map;

/**
 * Generic glassware item. Every piece of apparatus defined in
 * {@link ApparatusRegistry} becomes one of these; capacity, contents and
 * temperature live in the item NBT and are exposed through
 * {@link ChemicalContainerCapability}.
 */
public class GlasswareItem extends Item
{
    private final String apparatusId;

    public GlasswareItem(String apparatusId)
    {
        super(new Item.Properties().stacksTo(1));
        this.apparatusId = apparatusId;
    }

    public ApparatusType getType()
    {
        return ApparatusRegistry.getOrThrow(apparatusId);
    }

    public String getApparatusId()
    {
        return apparatusId;
    }

    /** Creates a stack of the given apparatus with a specific capacity variant. */
    public static ItemStack createStack(String apparatusId, int capacity)
    {
        var ro = com.chemical.ChemicalRegistries.GLASSWARE.get(apparatusId);
        if (ro == null || !ro.isPresent())
            throw new IllegalStateException("glassware not registered: " + apparatusId);
        ItemStack stack = new ItemStack(ro.get());
        stack.getOrCreateTag();
        CompoundTag container = new CompoundTag();
        container.putInt("capacity", capacity);
        container.putDouble("temperature", 20.0);
        container.putBoolean("sealed", ApparatusRegistry.getOrThrow(apparatusId).hasFlag("SEALED"));
        stack.getTag().put("container", container);
        return stack;
    }

    @Override
    public ICapabilityProvider initCapabilities(ItemStack stack, @Nullable CompoundTag nbt)
    {
        return new ICapabilityProvider()
        {
            private final LazyOptional<SimpleChemicalContainer> holder = LazyOptional.of(() ->
            {
                CompoundTag tag = stack.getOrCreateTag();
                CompoundTag c = tag.getCompound("container");
                int def = getType().defaultCapacity();
                if (c.isEmpty())
                {
                    SimpleChemicalContainer fresh = new SimpleChemicalContainer(def);
                    tag.put("container", fresh.serializeNBT());
                    return fresh;
                }
                return SimpleChemicalContainer.fromNbt(c, def);
            });

            @Override
            public <T> LazyOptional<T> getCapability(Capability<T> cap, @Nullable Direction side)
            {
                return cap == ChemicalContainerCapability.CAPABILITY ? holder.cast() : LazyOptional.empty();
            }
        };
    }

    @Override
    @Nullable
    public CompoundTag getShareTag(ItemStack stack)
    {
        CompoundTag tag = super.getShareTag(stack);
        if (tag == null) tag = new CompoundTag();
        CompoundTag c = stack.getTagElement("container");
        if (c != null) tag.put("container", c);
        return tag;
    }

    @Override
    public void readShareTag(ItemStack stack, @Nullable CompoundTag nbt)
    {
        super.readShareTag(stack, nbt);
        if (nbt != null && nbt.contains("container"))
            stack.getOrCreateTag().put("container", nbt.getCompound("container"));
    }

    @Override
    public void appendHoverText(ItemStack stack, @Nullable Level level, List<Component> tooltip, TooltipFlag flag)
    {
        CompoundTag tag = stack.getTagElement("container");
        int capacity = tag != null && tag.contains("capacity") ? tag.getInt("capacity") : getType().defaultCapacity();
        double temperature = tag != null && tag.contains("temperature") ? tag.getDouble("temperature") : 20.0;
        boolean sealed = tag != null && tag.contains("sealed") && tag.getBoolean("sealed");

        if (capacity > 0)
            tooltip.add(Component.translatable("chemical.tooltip.capacity", capacity)
                    .withStyle(ChatFormatting.GRAY));
        tooltip.add(Component.translatable("chemical.tooltip.temperature", String.format("%.0f", temperature))
                .withStyle(ChatFormatting.GRAY));
        if (sealed)
            tooltip.add(Component.translatable("chemical.tooltip.sealed").withStyle(ChatFormatting.GOLD));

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
            Substance s = SubstanceManager.getOrThrow(e.getKey());
            String vol = String.format("%.1f", cont.getVolume(e.getKey()));
            ChatFormatting color = s.state() == SubstanceState.GAS ? ChatFormatting.AQUA
                    : s.state() == SubstanceState.LIQUID ? ChatFormatting.BLUE : ChatFormatting.WHITE;
            tooltip.add(Component.translatable("chemical.tooltip.content",
                            Component.translatable("chemical.substance." + s.id()),
                            Component.translatable("chemical.state." + s.state().name().toLowerCase()),
                            vol)
                    .withStyle(color));
        }
        tooltip.add(Component.translatable("chemical.tooltip.total",
                String.format("%.1f", cont.getTotalVolume())).withStyle(ChatFormatting.GRAY));
    }
}
