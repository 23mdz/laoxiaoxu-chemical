package com.chemical.apparatus;

import net.minecraft.core.BlockPos;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.InteractionResult;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.level.Level;

/**
 * Implemented by block entities that expose a configuration screen when used
 * with the config wand (stage P0). Empty-hand interaction stays untouched.
 */
public interface IApparatusConfigurable
{
    /** Opens the configuration UI (server side) / reports success (client side). */
    InteractionResult configure(Level level, BlockPos pos, Player player, InteractionHand hand);
}
