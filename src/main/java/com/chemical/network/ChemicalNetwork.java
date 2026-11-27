package com.chemical.network;

import com.chemical.ChemicalMod;
import net.minecraft.core.BlockPos;
import net.minecraft.network.FriendlyByteBuf;
import net.minecraft.resources.ResourceLocation;
import net.minecraftforge.network.NetworkEvent;
import net.minecraftforge.network.NetworkRegistry;
import net.minecraftforge.network.PacketDistributor;
import net.minecraftforge.network.simple.SimpleChannel;

import java.util.function.Supplier;

/**
 * Network channel + client-to-server packet carrying the formula and the
 * requested purity entered in the formula dispenser screen.
 */
public final class ChemicalNetwork
{
    public static final String PROTOCOL = "1";
    public static final SimpleChannel CHANNEL = NetworkRegistry.newSimpleChannel(
            ResourceLocation.fromNamespaceAndPath(ChemicalMod.MODID, "main"),
            () -> PROTOCOL, PROTOCOL::equals, PROTOCOL::equals);

    private ChemicalNetwork()
    {
    }

    public static void init()
    {
        CHANNEL.registerMessage(0, FormulaC2S.class, FormulaC2S::encode, FormulaC2S::decode, FormulaC2S::handle);
    }

    public static void sendFormula(BlockPos pos, String formula, double purityPercent)
    {
        CHANNEL.send(PacketDistributor.SERVER.noArg(), new FormulaC2S(pos, formula, purityPercent));
    }

    public record FormulaC2S(BlockPos pos, String formula, double purityPercent)
    {
        public static void encode(FormulaC2S msg, FriendlyByteBuf buf)
        {
            buf.writeBlockPos(msg.pos);
            buf.writeUtf(msg.formula, 128);
            buf.writeDouble(msg.purityPercent);
        }

        public static FormulaC2S decode(FriendlyByteBuf buf)
        {
            return new FormulaC2S(buf.readBlockPos(), buf.readUtf(128), buf.readDouble());
        }

        public static void handle(FormulaC2S msg, Supplier<NetworkEvent.Context> ctx)
        {
            NetworkEvent.Context context = ctx.get();
            context.enqueueWork(() -> com.chemical.block.FormulaBlock.handleFormula(
                    context.getSender(), msg.pos, msg.formula, msg.purityPercent));
            context.setPacketHandled(true);
        }
    }
}
