package com.chemical.item;

import net.minecraft.ChatFormatting;
import net.minecraft.network.chat.Component;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.InteractionResultHolder;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.TooltipFlag;
import net.minecraft.world.level.Level;

import java.util.List;

/**
 * P2.8 incident report: the item an accident explosion drops at its blast
 * centre. The stack carries one {@link IncidentReport} under
 * {@link IncidentReport#NBT_KEY}; right-click prints the summary in chat and
 * shift-right-click prints the newest {@value IncidentReport#RECENT_POINT_COUNT}
 * curve points.
 *
 * <p>The item is stateless: everything readable lives in the stack tag, so a
 * report can be renamed, stored in a chest or handed to another player without
 * losing its data, and a stack without a tag is simply unreadable.</p>
 */
public class IncidentReportItem extends Item
{
    /** Unreadable-report chat line (blank report from creative / a broken tag). */
    public static final String UNREADABLE_LINE =
            "Chemical incident report: the record is unreadable or empty.";

    public IncidentReportItem(Properties properties)
    {
        super(properties);
    }

    @Override
    public InteractionResultHolder<ItemStack> use(Level level, Player player, InteractionHand hand)
    {
        ItemStack stack = player.getItemInHand(hand);
        if (!level.isClientSide)
        {
            IncidentReport report = IncidentReport.read(stack);
            List<String> lines;
            if (report == null) lines = List.of(UNREADABLE_LINE);
            else if (player.isShiftKeyDown())
                lines = report.recentLines(IncidentReport.RECENT_POINT_COUNT);
            else lines = report.summaryLines();
            for (String line : lines) player.sendSystemMessage(Component.literal(line));
        }
        // The report is a read-only document: the click is acknowledged so the
        // client swings, but the hand never changes.
        return InteractionResultHolder.success(stack);
    }

    @Override
    public void appendHoverText(ItemStack stack, Level level, List<Component> tooltip,
                                TooltipFlag flag)
    {
        IncidentReport report = IncidentReport.read(stack);
        if (report == null)
        {
            tooltip.add(Component.translatable("chemical.incident_report.tooltip.unreadable")
                    .withStyle(ChatFormatting.GRAY));
            return;
        }
        tooltip.add(Component.translatable("chemical.incident_report.tooltip.event",
                        report.cause(), report.time())
                .withStyle(ChatFormatting.GRAY));
        tooltip.add(Component.translatable("chemical.incident_report.tooltip.hint")
                .withStyle(ChatFormatting.DARK_GRAY));
    }

    /**
     * Builds the unique stack that carries {@code report}. A {@code null}
     * report yields a plain (unreadable) stack instead of throwing, so a
     * partially failed capture can never break the detonation that caused it.
     */
    public ItemStack createStack(IncidentReport report)
    {
        ItemStack stack = new ItemStack(this);
        if (report != null) report.writeTo(stack.getOrCreateTag());
        return stack;
    }

    /** True when {@code stack} is a report item carrying a readable report. */
    public static boolean isReport(ItemStack stack)
    {
        return stack != null && !stack.isEmpty() && IncidentReport.read(stack) != null;
    }
}
