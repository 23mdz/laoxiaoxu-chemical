package com.chemical.testindustry.world;

import com.chemical.testindustry.TestIndustryRegistries;
import com.chemical.world.api.WorldDeviceBlock;
import com.chemical.world.api.WorldDeviceMenus;
import net.minecraft.core.BlockPos;
import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.InteractionResult;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.inventory.ContainerData;
import net.minecraft.world.inventory.SimpleContainerData;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.phys.BlockHitResult;

import javax.annotation.Nullable;

/**
 * Block of the minimal world-device example.
 *
 * <p>The addon registers this block (and its block item) with its own
 * {@code DeferredRegister}; the platform never does. Extending
 * {@link WorldDeviceBlock} inherits the server ticker, placement/removal
 * forwarding and the default model render shape. A right click on the server
 * opens the addon's own {@link WorldDeviceExampleMenu} through
 * {@link WorldDeviceMenus#openMenu}, which validates online state, server side,
 * interaction distance, {@code mayInteract} and device availability before
 * creating the menu. The block position is written into the open-screen buffer
 * so the addon's network menu factory can rebuild the menu on the client.</p>
 */
public class WorldDeviceExampleBlock extends WorldDeviceBlock
{
    public WorldDeviceExampleBlock(Properties properties)
    {
        super(properties);
    }

    @Nullable
    @Override
    public BlockEntity newBlockEntity(BlockPos pos, BlockState state)
    {
        return new WorldDeviceExampleBlockEntity(pos, state);
    }

    @Override
    public InteractionResult use(BlockState state, Level level, BlockPos pos, Player player,
                                 InteractionHand hand, BlockHitResult hit)
    {
        if (!level.isClientSide && player instanceof ServerPlayer serverPlayer)
        {
            WorldDeviceMenus.openMenu(serverPlayer, pos,
                    Component.translatable("container.chemical_test_industry.example_device"),
                    (containerId, inventory, menuPlayer) ->
                    {
                        BlockEntity blockEntity = level.getBlockEntity(pos);
                        ContainerData data = blockEntity instanceof WorldDeviceExampleBlockEntity device
                                ? device.createContainerData()
                                : new SimpleContainerData(WorldDeviceExampleMenu.DATA_COUNT);
                        return new WorldDeviceExampleMenu(
                                TestIndustryRegistries.EXAMPLE_DEVICE_MENU.get(),
                                containerId, inventory, pos, data);
                    },
                    buffer -> buffer.writeBlockPos(pos));
        }
        return InteractionResult.sidedSuccess(level.isClientSide);
    }
}
