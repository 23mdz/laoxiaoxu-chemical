package com.chemical.apparatus.network.nodes;

import com.chemical.blockentity.VesselBlockEntity;
import com.chemical.container.IChemicalContainer;
import com.chemical.chemistry.SubstanceManager;
import net.minecraft.core.particles.ParticleTypes;
import net.minecraft.world.level.Level;

import java.util.ArrayList;
import java.util.Set;

/**
 * Network filtration: a vessel with a FILTERS piece and a receiver moves its
 * liquid into the receiver (the solid stays behind). Replaces the one-shot
 * {@code op:filter} on network setups.
 */
public final class FilterNode
{
    private FilterNode()
    {
    }

    public static boolean isNetworkFiltering(VesselBlockEntity vessel)
    {
        return NodeRole.rolesOf(vessel.getAttachments()).contains(NodeRole.FILTER)
                && DistillationNode.receiver(vessel) != null;
    }

    public static void tick(Level level, VesselBlockEntity vessel)
    {
        if (level == null || level.isClientSide) return;
        if (level.getGameTime() % DistillationNode.STEP_TICKS != 0) return;
        step(level, vessel);
    }

    /** Moves the liquid phase into the receiver; returns millilitres moved. */
    public static int step(Level level, VesselBlockEntity vessel)
    {
        if (level == null || level.isClientSide) return 0;
        if (!NodeRole.rolesOf(vessel.getAttachments()).contains(NodeRole.FILTER)) return 0;
        VesselBlockEntity receiver = DistillationNode.receiver(vessel);
        if (receiver == null) return 0;
        IChemicalContainer source = vessel.getContainer();
        double moved = 0;
        for (String id : new ArrayList<>(source.getContents().keySet()))
        {
            if (SubstanceManager.getOrFallback(id).state() != com.chemical.api.SubstanceState.LIQUID) continue;
            double got = source.extract(id, source.getMass(id));
            double leftover = receiver.getContainer().insert(id, got);
            if (leftover > 1e-6) source.insert(id, leftover);
            moved += got - leftover;
        }
        if (moved > 1e-6)
        {
            vessel.setChanged();
            receiver.setChanged();
            com.chemical.chemistry.Effects.particle(level, ParticleTypes.DRIPPING_WATER,
                    receiver.getBlockPos().getX() + 0.5, receiver.getBlockPos().getY() + 1.2,
                    receiver.getBlockPos().getZ() + 0.5, 0, -0.05, 0);
        }
        return (int) Math.round(moved);
    }

    /** Roles helper kept for the debug command. */
    public static Set<NodeRole> roles(VesselBlockEntity vessel)
    {
        return NodeRole.rolesOf(vessel.getAttachments());
    }
}
