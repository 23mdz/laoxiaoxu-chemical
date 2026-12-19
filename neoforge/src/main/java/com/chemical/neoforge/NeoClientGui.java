package com.chemical.neoforge;

import java.util.List;
import java.util.Locale;
import java.util.stream.Stream;

/**
 * V20 P4g pure-Java client contract for the reactor and storage tank screens.
 *
 * <p>This class is the single source of truth for the two client data layouts:
 * the block entities encode with {@link #milli(double)}, {@link #centi(double)}
 * and {@link #ticks(long)}; the menus decode with
 * {@link #decodeReactor(int[])} / {@link #decodeTank(int[])}; the screens draw
 * the language-keyed label models returned by
 * {@link #reactorLabels(ReactorValues)} / {@link #tankLabels(TankValues)}. The
 * panel geometry lives here too, so JUnit can verify the layout without
 * booting Minecraft (the test runtime does not contain Minecraft classes).</p>
 */
public final class NeoClientGui
{
    // ------------------------------------------------------------------
    // Data slots (the order is the wire order of the ContainerData).
    // ------------------------------------------------------------------
    public static final int REACTOR_INPUT = 0;
    public static final int REACTOR_OUTPUT = 1;
    public static final int REACTOR_TEMPERATURE = 2;
    public static final int REACTOR_TICKS = 3;
    public static final int REACTOR_ETHANOL = 4;
    public static final int REACTOR_ACETIC_ACID = 5;
    public static final int REACTOR_ETHYL_ACETATE = 6;
    public static final int REACTOR_WATER = 7;
    public static final int REACTOR_DATA_COUNT = 8;

    public static final int TANK_WATER = 0;
    public static final int TANK_CAPACITY = 1;
    public static final int TANK_DATA_COUNT = 2;

    // ------------------------------------------------------------------
    // Panel geometry in GUI pixels.
    // ------------------------------------------------------------------
    public static final int PANEL_WIDTH = 176;
    public static final int REACTOR_PANEL_HEIGHT = 124;
    public static final int TANK_PANEL_HEIGHT = 68;
    public static final int PANEL_BORDER = 1;
    public static final int LABEL_LEFT = 8;
    public static final int TITLE_Y = 6;
    public static final int SEPARATOR_Y = 18;
    public static final int REACTOR_FIRST_LABEL_Y = 26;
    public static final int REACTOR_LABEL_SPACING = 12;
    public static final int TANK_LABEL_Y = 28;
    public static final int TANK_LABEL_SPACING = 12;
    public static final int FONT_LINE_HEIGHT = 9;

    // ------------------------------------------------------------------
    // Language keys used by the screens and the apparatus item tooltip.
    // ------------------------------------------------------------------
    public static final String KEY_REACTOR_INPUT = "gui.chemical.reactor.input";
    public static final String KEY_REACTOR_OUTPUT = "gui.chemical.reactor.output";
    public static final String KEY_REACTOR_TEMPERATURE = "gui.chemical.reactor.temperature";
    public static final String KEY_REACTOR_TICKS = "gui.chemical.reactor.ticks";
    public static final String KEY_REACTOR_ETHANOL = "gui.chemical.reactor.ethanol";
    public static final String KEY_REACTOR_ACETIC_ACID = "gui.chemical.reactor.acetic_acid";
    public static final String KEY_REACTOR_ETHYL_ACETATE = "gui.chemical.reactor.ethyl_acetate";
    public static final String KEY_REACTOR_WATER = "gui.chemical.reactor.water";
    public static final String KEY_TANK_WATER = "gui.chemical.tank.water";

    public static final String KEY_TOOLTIP_APPARATUS_ID = "tooltip.chemical.apparatus.id";
    public static final String KEY_TOOLTIP_APPARATUS_FAMILY = "tooltip.chemical.apparatus.family";
    public static final String KEY_TOOLTIP_APPARATUS_CAPACITY = "tooltip.chemical.apparatus.capacity";
    public static final String KEY_TOOLTIP_APPARATUS_FLAGS = "tooltip.chemical.apparatus.flags";

    public static final List<String> SCREEN_LANG_KEYS = List.of(
            KEY_REACTOR_INPUT, KEY_REACTOR_OUTPUT, KEY_REACTOR_TEMPERATURE, KEY_REACTOR_TICKS,
            KEY_REACTOR_ETHANOL, KEY_REACTOR_ACETIC_ACID, KEY_REACTOR_ETHYL_ACETATE, KEY_REACTOR_WATER,
            KEY_TANK_WATER);

    public static final List<String> TOOLTIP_LANG_KEYS = List.of(
            KEY_TOOLTIP_APPARATUS_ID, KEY_TOOLTIP_APPARATUS_FAMILY,
            KEY_TOOLTIP_APPARATUS_CAPACITY, KEY_TOOLTIP_APPARATUS_FLAGS);

    public static final List<String> ALL_LANG_KEYS =
            Stream.concat(SCREEN_LANG_KEYS.stream(), TOOLTIP_LANG_KEYS.stream()).toList();

    /** Menu path (as registered in {@link NeoContent}) to client screen class. */
    public record ScreenBinding(String menuPath, String screenClass)
    {
    }

    /**
     * The client screens that must be registered by {@code NeoClientScreens}.
     * Keep this in sync with the actual registrations; the JUnit suite checks
     * both this table and the registration source.
     */
    public static final List<ScreenBinding> SCREENS = List.of(
            new ScreenBinding("reactor", "NeoReactorScreen"),
            new ScreenBinding("storage_tank", "NeoStorageTankScreen"));

    /** Decoded reactor data slots (moles, kelvin, ticks). */
    public record ReactorValues(double inputMoles, double outputMoles, double temperatureK, int ticks,
                                double ethanolMoles, double aceticAcidMoles,
                                double ethylAcetateMoles, double waterMoles)
    {
    }

    /** Decoded storage tank data slots (moles). */
    public record TankValues(double waterMoles, double capacityMoles)
    {
    }

    /** One screen text line: a language key plus its already formatted arguments. */
    public record Label(String key, List<String> args)
    {
        public Label
        {
            args = List.copyOf(args);
        }
    }

    private NeoClientGui()
    {
    }

    // ------------------------------------------------------------------
    // Encode (server side) / decode (client side).
    // ------------------------------------------------------------------

    /** Moles -> data slot (milli-moles). */
    public static int milli(double moles)
    {
        return scaled(moles, 1000.0);
    }

    /** Kelvin -> data slot (centi-kelvin). */
    public static int centi(double kelvin)
    {
        return scaled(kelvin, 100.0);
    }

    /** Ticks -> data slot, clamped to the non-negative int range. */
    public static int ticks(long ticks)
    {
        return (int) Math.min(Integer.MAX_VALUE, Math.max(0L, ticks));
    }

    private static int scaled(double value, double factor)
    {
        if (!Double.isFinite(value) || value <= 0.0) return 0;
        double scaled = value * factor;
        if (scaled >= Integer.MAX_VALUE) return Integer.MAX_VALUE;
        return (int) Math.round(scaled);
    }

    public static double moles(int dataSlot)
    {
        return dataSlot / 1000.0;
    }

    public static double kelvin(int dataSlot)
    {
        return dataSlot / 100.0;
    }

    public static ReactorValues decodeReactor(int[] data)
    {
        if (data == null || data.length < REACTOR_DATA_COUNT)
        {
            throw new IllegalArgumentException("reactor data needs " + REACTOR_DATA_COUNT
                    + " slots, got " + (data == null ? "null" : data.length));
        }
        return new ReactorValues(
                moles(data[REACTOR_INPUT]),
                moles(data[REACTOR_OUTPUT]),
                kelvin(data[REACTOR_TEMPERATURE]),
                data[REACTOR_TICKS],
                moles(data[REACTOR_ETHANOL]),
                moles(data[REACTOR_ACETIC_ACID]),
                moles(data[REACTOR_ETHYL_ACETATE]),
                moles(data[REACTOR_WATER]));
    }

    public static TankValues decodeTank(int[] data)
    {
        if (data == null || data.length < TANK_DATA_COUNT)
        {
            throw new IllegalArgumentException("tank data needs " + TANK_DATA_COUNT
                    + " slots, got " + (data == null ? "null" : data.length));
        }
        return new TankValues(moles(data[TANK_WATER]), moles(data[TANK_CAPACITY]));
    }

    // ------------------------------------------------------------------
    // Screen label models (all numbers use Locale.ROOT so the client
    // language never changes the decimal separator).
    // ------------------------------------------------------------------

    public static List<Label> reactorLabels(ReactorValues values)
    {
        return List.of(
                new Label(KEY_REACTOR_INPUT, List.of(fmt3(values.inputMoles()))),
                new Label(KEY_REACTOR_OUTPUT, List.of(fmt3(values.outputMoles()))),
                new Label(KEY_REACTOR_TEMPERATURE, List.of(fmt2(values.temperatureK()))),
                new Label(KEY_REACTOR_TICKS, List.of(Integer.toString(values.ticks()))),
                new Label(KEY_REACTOR_ETHANOL, List.of(fmt3(values.ethanolMoles()))),
                new Label(KEY_REACTOR_ACETIC_ACID, List.of(fmt3(values.aceticAcidMoles()))),
                new Label(KEY_REACTOR_ETHYL_ACETATE, List.of(fmt3(values.ethylAcetateMoles()))),
                new Label(KEY_REACTOR_WATER, List.of(fmt3(values.waterMoles()))));
    }

    public static List<Label> tankLabels(TankValues values)
    {
        return List.of(new Label(KEY_TANK_WATER,
                List.of(fmt3(values.waterMoles()), fmt1(values.capacityMoles()))));
    }

    public static int reactorLabelY(int lineIndex)
    {
        if (lineIndex < 0 || lineIndex >= REACTOR_DATA_COUNT)
            throw new IndexOutOfBoundsException("reactor label index " + lineIndex);
        return REACTOR_FIRST_LABEL_Y + lineIndex * REACTOR_LABEL_SPACING;
    }

    public static int tankLabelY(int lineIndex)
    {
        if (lineIndex < 0 || lineIndex >= TANK_DATA_COUNT)
            throw new IndexOutOfBoundsException("tank label index " + lineIndex);
        return TANK_LABEL_Y + lineIndex * TANK_LABEL_SPACING;
    }

    /** True when {@code lineCount} lines starting at {@code firstY} fit inside a panel. */
    public static boolean labelsFit(int lineCount, int firstY, int spacing, int panelHeight)
    {
        if (lineCount <= 0) return true;
        if (firstY < 0 || spacing < 0 || panelHeight <= 0) return false;
        long bottom = (long) firstY + (long) (lineCount - 1) * spacing + FONT_LINE_HEIGHT;
        return bottom <= panelHeight;
    }

    public static String fmt1(double value)
    {
        return String.format(Locale.ROOT, "%.1f", value);
    }

    public static String fmt2(double value)
    {
        return String.format(Locale.ROOT, "%.2f", value);
    }

    public static String fmt3(double value)
    {
        return String.format(Locale.ROOT, "%.3f", value);
    }
}
