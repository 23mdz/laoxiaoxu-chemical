package com.chemical.block;

import com.chemical.TestBootstrap;
import com.chemical.blockentity.ContinuousProcessBlockEntity;
import net.minecraft.network.chat.Component;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.item.TooltipFlag;
import net.minecraft.world.level.block.Block;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import sun.misc.Unsafe;

import java.lang.reflect.Field;
import java.util.ArrayList;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Item tooltip regression for the continuous process devices.
 *
 * <p>Every {@code ContinuousProcessBlock} item advertises the right-click
 * panel, and the four P3.5 units that already had a {@code
 * chemical.process.info.*} line keep it. The distillation column override
 * must still show its three info lines without repeating the generic line
 * inherited from the parent.</p>
 *
 * <p>This is a headless JUnit JVM: once {@link TestBootstrap} has frozen the
 * vanilla registries, constructing a real Forge {@code Block} fails because
 * its constructor registers an intrusive holder. The test only exercises
 * {@code appendHoverText}, so it allocates the block instances without
 * running the constructor and patches the kind field (the only state the
 * tooltip reads).</p>
 */
class ProcessBlockTooltipTest
{
    private static final Component OPEN_HINT =
            Component.translatable("chemical.process.tooltip.open");
    private static final List<ContinuousProcessBlockEntity.Kind> INFO_KINDS = List.of(
            ContinuousProcessBlockEntity.Kind.PFR,
            ContinuousProcessBlockEntity.Kind.EXTRACTOR,
            ContinuousProcessBlockEntity.Kind.CRYSTALLIZER,
            ContinuousProcessBlockEntity.Kind.DRYER);
    private static final Unsafe UNSAFE;
    private static final long KIND_OFFSET;

    static
    {
        try
        {
            Field field = Unsafe.class.getDeclaredField("theUnsafe");
            field.setAccessible(true);
            UNSAFE = (Unsafe) field.get(null);
            Field kind = ContinuousProcessBlock.class.getDeclaredField("kind");
            kind.setAccessible(true);
            KIND_OFFSET = UNSAFE.objectFieldOffset(kind);
        }
        catch (ReflectiveOperationException e)
        {
            throw new ExceptionInInitializerError(e);
        }
    }

    @BeforeAll
    static void bootstrap() throws ReflectiveOperationException
    {
        TestBootstrap.bootstrapOnce();
    }

    private static Block create(ContinuousProcessBlockEntity.Kind kind)
    {
        Class<? extends Block> type;
        if (kind == ContinuousProcessBlockEntity.Kind.DISTILLATION)
            type = DistillationColumnBlock.class;
        else if (kind.directional())
            type = P35ProcessBlock.class;
        else
            type = ContinuousProcessBlock.class;
        try
        {
            Block block = (Block) UNSAFE.allocateInstance(type);
            UNSAFE.putObject(block, KIND_OFFSET, kind);
            return block;
        }
        catch (InstantiationException e)
        {
            throw new AssertionError("cannot allocate " + type.getName(), e);
        }
    }

    private static List<Component> tooltip(ContinuousProcessBlockEntity.Kind kind)
    {
        List<Component> lines = new ArrayList<>();
        create(kind).appendHoverText(new ItemStack(Items.STONE), null, lines, TooltipFlag.NORMAL);
        return lines;
    }

    private static Component info(String suffix)
    {
        return Component.translatable("chemical.process.info." + suffix);
    }

    @Test
    void infoDevicesAppendTheirInfoLineAfterTheOpenHint()
    {
        for (ContinuousProcessBlockEntity.Kind kind : INFO_KINDS)
        {
            assertEquals(List.of(OPEN_HINT, info(kind.label())), tooltip(kind),
                    kind + " tooltip");
        }
    }

    @Test
    void devicesWithoutInfoKeysStillShowTheOpenHint()
    {
        List<ContinuousProcessBlockEntity.Kind> checked = new ArrayList<>();
        for (ContinuousProcessBlockEntity.Kind kind : ContinuousProcessBlockEntity.Kind.values())
        {
            if (kind == ContinuousProcessBlockEntity.Kind.DISTILLATION || INFO_KINDS.contains(kind))
                continue;
            checked.add(kind);
            assertEquals(List.of(OPEN_HINT), tooltip(kind), kind + " tooltip");
        }
        assertTrue(checked.size() >= 2, "expected at least two devices without an info line");
    }

    @Test
    void distillationColumnKeepsItsInfoLinesAndAddsTheOpenHintOnce()
    {
        List<Component> lines = tooltip(ContinuousProcessBlockEntity.Kind.DISTILLATION);
        assertEquals(List.of(
                OPEN_HINT,
                info("distillation"),
                info("distillation_ports"),
                info("distillation_modes")), lines);
        assertEquals(1, lines.stream().filter(OPEN_HINT::equals).count(),
                "generic open hint must appear exactly once");
    }
}
