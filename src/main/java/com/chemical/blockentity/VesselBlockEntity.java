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

import javax.annotation.Nullable;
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
    private String apparatusId = "";
    private int tickCounter;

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

    public static void tick(Level level, BlockPos pos, BlockState state, VesselBlockEntity be)
    {
        if (level.isClientSide) return;
        be.tickCounter++;

        // heating from a mantle below
        boolean heated = level.getBlockState(pos.below()).getBlock() instanceof com.chemical.block.HeatingMantleBlock;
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
            if (flag.equals("HEATER") && below != null && below.getBlock() instanceof com.chemical.block.HeatingMantleBlock)
                return true;
            if (flag.equals("STIRRER") && below != null && below.getBlock() instanceof com.chemical.block.MagneticStirrerBlock)
                return true;
            return getVesselType() != null && getVesselType().hasFlag(flag);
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

    private com.chemical.apparatus.ApparatusType getVesselType()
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
    }

    public void saveToItem(ItemStack stack)
    {
        stack.getOrCreateTag().put("container", container.serializeNBT());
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
    }

    @Override
    protected void saveAdditional(CompoundTag tag)
    {
        super.saveAdditional(tag);
        tag.put("container", container.serializeNBT());
        tag.putString("apparatus", apparatusId);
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
