package com.chemical.client;

import com.mojang.brigadier.CommandDispatcher;
import com.mojang.brigadier.arguments.StringArgumentType;
import net.minecraft.commands.CommandSourceStack;
import net.minecraft.commands.Commands;
import net.minecraft.network.chat.Component;

/**
 * V3.2: the client-local {@code /chemical units ...} command.
 *
 * <pre>
 * /chemical units                              show the current units
 * /chemical units temperature &lt;c|k|f&gt;          switch the temperature scale
 * /chemical units pressure &lt;kpa|bar|atm&gt;       switch the pressure unit
 * /chemical units human                        plain-language readouts (V10.2)
 * /chemical units nerd                         SI numeric readouts (V10.2)
 * </pre>
 *
 * <p>The preference is purely visual and per client, so the command is a
 * Forge client command (registered through {@code RegisterClientCommandsEvent}
 * from {@link UnitPreferences#install()}) rather than a server command: the
 * server has no display to switch and no packet is needed. Forge only falls
 * back to the server command tree when the client dispatcher does not know a
 * command, so the existing server-side {@code /chemical} tree keeps working.</p>
 *
 * <p>An unknown unit is rejected with a failure message and never changes the
 * current preference.</p>
 */
public final class UnitPreferencesCommand
{
    private static final String UNIT_ARGUMENT = "unit";

    private UnitPreferencesCommand()
    {
    }

    /** Registers the command tree on the client command dispatcher. */
    public static void register(CommandDispatcher<CommandSourceStack> dispatcher)
    {
        if (dispatcher == null) return;
        dispatcher.register(Commands.literal("chemical")
                .then(Commands.literal("units")
                        .executes(context -> current(context.getSource()))
                        .then(Commands.literal("temperature")
                                .executes(context -> current(context.getSource()))
                                .then(Commands.argument(UNIT_ARGUMENT, StringArgumentType.word())
                                        .executes(context -> setTemperature(context.getSource(),
                                                StringArgumentType.getString(context, UNIT_ARGUMENT)))))
                        .then(Commands.literal("pressure")
                                .executes(context -> current(context.getSource()))
                                .then(Commands.argument(UNIT_ARGUMENT, StringArgumentType.word())
                                        .executes(context -> setPressure(context.getSource(),
                                                StringArgumentType.getString(context, UNIT_ARGUMENT)))))
                        .then(Commands.literal("human")
                                .executes(context -> setDisplay(context.getSource(), DisplayMode.HUMAN)))
                        .then(Commands.literal("nerd")
                                .executes(context -> setDisplay(context.getSource(), DisplayMode.NERD)))));
    }

    private static int current(CommandSourceStack source)
    {
        source.sendSuccess(() -> Component.translatable("chemical.units.current",
                UnitPreferences.temperatureLabel(), UnitPreferences.pressureLabel()), false);
        source.sendSuccess(() -> Component.translatable("chemical.units.display",
                Component.translatable(UnitPreferences.displayMode().labelKey())), false);
        return 1;
    }

    private static int setTemperature(CommandSourceStack source, String value)
    {
        if (!UnitPreferences.setTemperature(value))
        {
            source.sendFailure(Component.translatable("chemical.units.invalid", value,
                    String.join("/", UnitPreferences.TEMPERATURE_CHOICES)));
            return 0;
        }
        source.sendSuccess(() -> Component.translatable("chemical.units.temperature",
                UnitPreferences.temperatureLabel()), false);
        return 1;
    }

    private static int setPressure(CommandSourceStack source, String value)
    {
        if (!UnitPreferences.setPressure(value))
        {
            source.sendFailure(Component.translatable("chemical.units.invalid", value,
                    String.join("/", UnitPreferences.PRESSURE_CHOICES)));
            return 0;
        }
        source.sendSuccess(() -> Component.translatable("chemical.units.pressure",
                UnitPreferences.pressureLabel()), false);
        return 1;
    }

    /** V10.2: switches the disclosure layer of every readout. */
    private static int setDisplay(CommandSourceStack source, DisplayMode mode)
    {
        UnitPreferences.setDisplayMode(mode);
        source.sendSuccess(() -> Component.translatable("chemical.units.display",
                Component.translatable(mode.labelKey())), false);
        return 1;
    }
}
