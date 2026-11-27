package com.chemical.blockentity;

import com.chemical.block.VesselBlock;
import com.chemical.container.IChemicalContainer;
import com.chemical.container.SimpleChemicalContainer;
import com.chemical.reaction.ReactionEngine;
import com.chemical.ChemicalRegistries;
import net.minecraft.core.BlockPos;
import net.minecraft.core.particles.ParticleTypes;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.network.protocol.game.ClientboundBlockEntityDataPacket;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.minecraft.world.level.block.state.BlockState;

import net.minecraftforge.common.util.INBTSerializable;

import javax.annotation.Nullable;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;

/**
 * Vessel block entity: holds the chemical container, tracks temperature
 * (heated when a heating mantle is below, stir when a stirrer is below) and
 * runs the {@link ReactionEngine}.
 */
public class VesselBlockEntity extends BlockEntity
{
    private final SimpleChemicalContainer container = new SimpleChemicalContainer(500);
    private final ReactionEngine engine = new ReactionEngine(new Host());
    private final List<String> attachments = new ArrayList<>();
    private String apparatusId = "";
    private int tickCounter;
    private boolean lampHeated;

    public boolean isLampHeated()
    {
        return lampHeated;
    }

    public void setLampHeated(boolean lampHeated)
    {
        this.lampHeated = lampHeated;
        setChanged();
    }

    public VesselBlockEntity(BlockPos pos, BlockState state)
    {
        super(ChemicalRegistries.VESSEL_BLOCK_ENTITY.get(), pos, state);
        container.setSealed(false);
    }

    public IChemicalContainer getContainer()
    {
        return container;
    }

    public ReactionEngine getEngine()
    {
        return engine;
    }

    /** Number of necks this vessel can fit with attachments (multi-neck flask = 3). */
    public int ports()
    {
        var type = getVesselType();
        if (type == null) return 1;
        return "multi_flask".equals(type.shape()) ? 3 : 1;
    }

    public List<String> getAttachments()
    {
        return attachments;
    }

    public void addAttachment(String apparatusId)
    {
        attachments.add(apparatusId);
        if (com.chemical.apparatus.ApparatusRegistry.get(apparatusId)
                .map(t -> t.hasFlag("SEALED")).orElse(false))
            container.setSealed(true);
        setChanged();
    }

    /** Removes and returns the last attachment, or null. */
    public String detachLast()
    {
        if (attachments.isEmpty()) return null;
        String id = attachments.remove(attachments.size() - 1);
        if (com.chemical.apparatus.ApparatusRegistry.get(id)
                .map(t -> t.hasFlag("SEALED")).orElse(false))
            container.setSealed(false);
        setChanged();
        return id;
    }

    public static void tick(Level level, BlockPos pos, BlockState state, VesselBlockEntity be)
    {
        if (level.isClientSide) return;
        be.tickCounter++;

        // heating from a mantle below, or a placed alcohol lamp
        boolean heated = level.getBlockState(pos.below()).getBlock() instanceof com.chemical.block.HeatingMantleBlock
                || be.lampHeated;
        boolean stirred = level.getBlockState(pos.below()).getBlock() instanceof com.chemical.block.MagneticStirrerBlock;
        double target = heated ? 250.0 : 20.0;
        double temp = be.container.getTemperature();
        double newTemp = temp + (target - temp) * 0.05;
        be.container.setTemperature(Math.abs(newTemp - target) < 0.5 ? target : newTemp);

        if (be.tickCounter % 10 == 0)
        {
            Optional<com.chemical.reaction.Reaction> finished = be.engine.tick();
            if (finished.isPresent())
            {
                level.addParticle(ParticleTypes.HAPPY_VILLAGER,
                        pos.getX() + 0.5, pos.getY() + 1.2, pos.getZ() + 0.5, 0, 0.2, 0);
                be.setChanged();
            }
            if (heated && !be.container.isEmpty() && be.tickCounter % 30 == 0)
            {
                // gentle bubbling while heating
                level.addParticle(ParticleTypes.BUBBLE,
                        pos.getX() + 0.3 + level.random.nextDouble() * 0.4,
                        pos.getY() + 0.6,
                        pos.getZ() + 0.3 + level.random.nextDouble() * 0.4,
                        0, 0.05, 0);
            }
        }
    }

    /** The vessel's environment for the reaction engine. */
    private final class Host implements ReactionEngine.Host
    {
        @Override
        public IChemicalContainer getContainer()
        {
            return container;
        }

        @Override
        public Level getLevel()
        {
            return VesselBlockEntity.this.level;
        }

        @Override
        public BlockPos getBlockPos()
        {
            return worldPosition;
        }

        @Override
        public boolean supports(String flag)
        {
            BlockState below = getLevel() == null ? null : getLevel().getBlockState(worldPosition.below());
            if (flag.equals("HEATER") && ((below != null && below.getBlock() instanceof com.chemical.block.HeatingMantleBlock)
                    || VesselBlockEntity.this.lampHeated))
                return true;
            if (flag.equals("STIRRER") && below != null && below.getBlock() instanceof com.chemical.block.MagneticStirrerBlock)
                return true;
            var type = getVesselType();
            if (type != null && type.hasFlag(flag)) return true;
            // attachments provide their flags, e.g. condenser -> CONDENSES
            for (String att : attachments)
                if (com.chemical.apparatus.ApparatusRegistry.get(att).map(a -> a.hasFlag(flag)).orElse(false))
                    return true;
            return false;
        }

        @Override
        public boolean isHeated()
        {
            return container.getTemperature() > 60;
        }

        @Override
        public boolean isStirring()
        {
            return getLevel() != null
                    && getLevel().getBlockState(worldPosition.below()).getBlock() instanceof com.chemical.block.MagneticStirrerBlock;
        }
    }

    public com.chemical.apparatus.ApparatusType getVesselType()
    {
        String id = apparatusId;
        if (id.isEmpty())
            id = getBlockState().getBlock().getDescriptionId().replace("block.chemical.", "");
        return com.chemical.apparatus.ApparatusRegistry.get(id).orElse(null);
    }

    /** Called on placement from the item NBT (capacity etc.). */
    public void loadFromItem(ItemStack stack)
    {
        if (stack.getItem() instanceof com.chemical.item.VesselItem vi)
            apparatusId = vi.getApparatusId();
        CompoundTag c = stack.getTagElement("container");
        if (c != null)
        {
            container.deserializeNBT(c);
            if (level != null && !level.isClientSide)
            {
                int cap = container.getCapacity();
                var type = getVesselType();
                int size = 3;
                if (type != null)
                {
                    var caps = type.allCapacities();
                    int idx = caps.indexOf(cap);
                    if (idx >= 0) size = Math.min(5, idx + 1);
                }
                level.setBlock(worldPosition, getBlockState().setValue(VesselBlock.SIZE, size), 3);
            }
        }
        CompoundTag whole = stack.getTag();
        attachments.clear();
        if (whole != null && whole.contains("attachments"))
        {
            net.minecraft.nbt.ListTag list = whole.getList("attachments", net.minecraft.nbt.Tag.TAG_STRING);
            for (int i = 0; i < list.size(); i++) attachments.add(list.getString(i));
        }
    }

    public void saveToItem(ItemStack stack)
    {
        stack.getOrCreateTag().put("container", container.serializeNBT());
        net.minecraft.nbt.ListTag list = new net.minecraft.nbt.ListTag();
        for (String a : attachments) list.add(net.minecraft.nbt.StringTag.valueOf(a));
        stack.getTag().put("attachments", list);
    }

    public void spillToWorld()
    {
        // dropping the raw block returns contents via getCloneItemStack; nothing extra needed
    }

    @Override
    public void load(CompoundTag tag)
    {
        super.load(tag);
        if (tag.contains("container")) container.deserializeNBT(tag.getCompound("container"));
        if (tag.contains("apparatus")) apparatusId = tag.getString("apparatus");
        attachments.clear();
        if (tag.contains("attachments"))
        {
            net.minecraft.nbt.ListTag list = tag.getList("attachments", net.minecraft.nbt.Tag.TAG_STRING);
            for (int i = 0; i < list.size(); i++) attachments.add(list.getString(i));
        }
        if (tag.contains("lampHeated")) lampHeated = tag.getBoolean("lampHeated");
    }

    @Override
    protected void saveAdditional(CompoundTag tag)
    {
        super.saveAdditional(tag);
        tag.put("container", container.serializeNBT());
        tag.putString("apparatus", apparatusId);
        net.minecraft.nbt.ListTag list = new net.minecraft.nbt.ListTag();
        for (String a : attachments) list.add(net.minecraft.nbt.StringTag.valueOf(a));
        tag.put("attachments", list);
        tag.putBoolean("lampHeated", lampHeated);
    }

    @Override
    public CompoundTag getUpdateTag()
    {
        CompoundTag tag = super.getUpdateTag();
        tag.put("container", container.serializeNBT());
        return tag;
    }

    @Override
    @Nullable
    public ClientboundBlockEntityDataPacket getUpdatePacket()
    {
        return ClientboundBlockEntityDataPacket.create(this);
    }
}
