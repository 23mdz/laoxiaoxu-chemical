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

    // V20 P4h2: the unified read-only device menu (pump, heating mantle and the
    // minimal process heater) uses the same nine-slot wire layout. Devices that
    // do not model a field leave it at zero and say so with a "(NV)" label.
    public static final int DEVICE_ACTIVE = 0;
    public static final int DEVICE_TICKS = 1;
    public static final int DEVICE_MOVED_MOLES = 2;
    public static final int DEVICE_DUTY_W = 3;
    public static final int DEVICE_TEMPERATURE = 4;
    public static final int DEVICE_TARGET_TEMPERATURE = 5;
    public static final int DEVICE_ADJ_TANKS = 6;
    public static final int DEVICE_ADJ_REACTORS = 7;
    public static final int DEVICE_FLOW_CODE = 8;
    public static final int DEVICE_DATA_COUNT = 9;

    // Flow codes carried by DEVICE_FLOW_CODE (derived from the pump flow text).
    public static final int FLOW_IDLE = 0;
    public static final int FLOW_RUNNING = 1;
    public static final int FLOW_ERROR = 2;
    public static final int FLOW_INIT_FAILED = 3;
    public static final int FLOW_UNKNOWN = 4;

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
    public static final int DEVICE_PANEL_HEIGHT = 124;
    public static final int DEVICE_FIRST_LABEL_Y = 26;
    public static final int DEVICE_LABEL_SPACING = 12;
    public static final int DEVICE_MAX_LABELS = 8;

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

    public static final String KEY_DEVICE_TITLE_PUMP = "gui.chemical.device.title.pump";
    public static final String KEY_DEVICE_TITLE_HEATING_MANTLE = "gui.chemical.device.title.heating_mantle";
    public static final String KEY_DEVICE_TITLE_PROCESS_HEATER = "gui.chemical.device.title.process_heater";
    public static final String KEY_DEVICE_STATUS_ON = "gui.chemical.device.status.on";
    public static final String KEY_DEVICE_STATUS_OFF = "gui.chemical.device.status.off";
    public static final String KEY_DEVICE_FLOW_IDLE = "gui.chemical.device.flow.idle";
    public static final String KEY_DEVICE_FLOW_RUNNING = "gui.chemical.device.flow.running";
    public static final String KEY_DEVICE_FLOW_ERROR = "gui.chemical.device.flow.error";
    public static final String KEY_DEVICE_FLOW_INIT_FAILED = "gui.chemical.device.flow.init_failed";
    public static final String KEY_DEVICE_FLOW_UNKNOWN = "gui.chemical.device.flow.unknown";
    public static final String KEY_DEVICE_MOVED = "gui.chemical.device.moved";
    public static final String KEY_DEVICE_DUTY = "gui.chemical.device.duty";
    public static final String KEY_DEVICE_ENERGY_NV = "gui.chemical.device.energy.nv";
    public static final String KEY_DEVICE_TEMPERATURE = "gui.chemical.device.temperature";
    public static final String KEY_DEVICE_TEMPERATURE_NV = "gui.chemical.device.temperature.nv";
    public static final String KEY_DEVICE_TARGET = "gui.chemical.device.target";
    public static final String KEY_DEVICE_TICKS = "gui.chemical.device.ticks";
    public static final String KEY_DEVICE_NETWORK = "gui.chemical.device.network";
    public static final String KEY_DEVICE_HEATED = "gui.chemical.device.heated";
    public static final String KEY_DEVICE_FLUID_NV = "gui.chemical.device.fluid.nv";

    public static final String KEY_TOOLTIP_APPARATUS_ID = "tooltip.chemical.apparatus.id";
    public static final String KEY_TOOLTIP_APPARATUS_FAMILY = "tooltip.chemical.apparatus.family";
    public static final String KEY_TOOLTIP_APPARATUS_CAPACITY = "tooltip.chemical.apparatus.capacity";
    public static final String KEY_TOOLTIP_APPARATUS_FLAGS = "tooltip.chemical.apparatus.flags";
    public static final String KEY_TOOLTIP_DEVICE_PUMP_TOGGLE = "tooltip.chemical.device.pump.toggle";
    public static final String KEY_TOOLTIP_DEVICE_HEATING_MANTLE_TOGGLE =
            "tooltip.chemical.device.heating_mantle.toggle";
    public static final String KEY_TOOLTIP_DEVICE_PROCESS_HEATER_TOGGLE =
            "tooltip.chemical.device.process_heater.toggle";
    public static final String KEY_TOOLTIP_DEVICE_SCREEN = "tooltip.chemical.device.screen";

    public static final List<String> SCREEN_LANG_KEYS = List.of(
            KEY_REACTOR_INPUT, KEY_REACTOR_OUTPUT, KEY_REACTOR_TEMPERATURE, KEY_REACTOR_TICKS,
            KEY_REACTOR_ETHANOL, KEY_REACTOR_ACETIC_ACID, KEY_REACTOR_ETHYL_ACETATE, KEY_REACTOR_WATER,
            KEY_TANK_WATER);

    /** V20 P4h2 GUI keys of the unified read-only device screen. */
    public static final List<String> DEVICE_LANG_KEYS = List.of(
            KEY_DEVICE_TITLE_PUMP, KEY_DEVICE_TITLE_HEATING_MANTLE, KEY_DEVICE_TITLE_PROCESS_HEATER,
            KEY_DEVICE_STATUS_ON, KEY_DEVICE_STATUS_OFF,
            KEY_DEVICE_FLOW_IDLE, KEY_DEVICE_FLOW_RUNNING, KEY_DEVICE_FLOW_ERROR,
            KEY_DEVICE_FLOW_INIT_FAILED, KEY_DEVICE_FLOW_UNKNOWN,
            KEY_DEVICE_MOVED, KEY_DEVICE_DUTY, KEY_DEVICE_ENERGY_NV,
            KEY_DEVICE_TEMPERATURE, KEY_DEVICE_TEMPERATURE_NV, KEY_DEVICE_TARGET,
            KEY_DEVICE_TICKS, KEY_DEVICE_NETWORK, KEY_DEVICE_HEATED, KEY_DEVICE_FLUID_NV);

    public static final List<String> TOOLTIP_LANG_KEYS = List.of(
            KEY_TOOLTIP_APPARATUS_ID, KEY_TOOLTIP_APPARATUS_FAMILY,
            KEY_TOOLTIP_APPARATUS_CAPACITY, KEY_TOOLTIP_APPARATUS_FLAGS,
            KEY_TOOLTIP_DEVICE_PUMP_TOGGLE, KEY_TOOLTIP_DEVICE_HEATING_MANTLE_TOGGLE,
            KEY_TOOLTIP_DEVICE_PROCESS_HEATER_TOGGLE, KEY_TOOLTIP_DEVICE_SCREEN);

    public static final List<String> ALL_LANG_KEYS =
            Stream.concat(Stream.concat(SCREEN_LANG_KEYS.stream(), DEVICE_LANG_KEYS.stream()),
                    TOOLTIP_LANG_KEYS.stream()).toList();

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
            new ScreenBinding("storage_tank", "NeoStorageTankScreen"),
            new ScreenBinding("pump", "NeoDeviceScreen"),
            new ScreenBinding("heating_mantle", "NeoDeviceScreen"),
            new ScreenBinding("process_heater", "NeoDeviceScreen"));

    /** Kind of the unified read-only device screen (menu path + title key). */
    public enum DeviceKind
    {
        PUMP("pump", KEY_DEVICE_TITLE_PUMP),
        HEATING_MANTLE("heating_mantle", KEY_DEVICE_TITLE_HEATING_MANTLE),
        PROCESS_HEATER("process_heater", KEY_DEVICE_TITLE_PROCESS_HEATER);

        private final String menuPath;
        private final String titleKey;

        DeviceKind(String menuPath, String titleKey)
        {
            this.menuPath = menuPath;
            this.titleKey = titleKey;
        }

        public String menuPath()
        {
            return menuPath;
        }

        public String titleKey()
        {
            return titleKey;
        }
    }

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

    /**
     * Decoded device data slots. Fields a device does not model stay at zero;
     * {@link #deviceLabels} replaces them with an explicit "(NV)" line.
     */
    public record DeviceValues(boolean active, int ticks, double movedMoles, double dutyW,
                               double temperatureK, double targetK, int adjacentTanks,
                               int adjacentReactors, int flowCode)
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

    /** Watts -> data slot (integer watts). */
    public static int watts(double watts)
    {
        return scaled(watts, 1.0);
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

    public static double watts(int dataSlot)
    {
        return dataSlot;
    }

    /** Derives the device flow code from the pump's textual {@code flow=...} status. */
    public static int flowCode(String flowStatus)
    {
        if (flowStatus == null) return FLOW_UNKNOWN;
        if (flowStatus.startsWith("flow=idle")) return FLOW_IDLE;
        if (flowStatus.startsWith("flow=init-failed")) return FLOW_INIT_FAILED;
        if (flowStatus.startsWith("flow=error")) return FLOW_ERROR;
        if (flowStatus.startsWith("flow=")) return FLOW_RUNNING;
        return FLOW_UNKNOWN;
    }

    /**
     * Tank liquid fill fraction for the BER gauge. Non-finite or negative
     * amounts and a non-positive capacity all clamp to an empty tank.
     */
    public static double tankFillFraction(double waterMoles, double capacityMoles)
    {
        if (!Double.isFinite(waterMoles) || !Double.isFinite(capacityMoles)) return 0.0;
        if (waterMoles <= 0.0 || capacityMoles <= 0.0) return 0.0;
        return Math.min(1.0, waterMoles / capacityMoles);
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

    public static DeviceValues decodeDevice(DeviceKind kind, int[] data)
    {
        if (kind == null)
            throw new IllegalArgumentException("device kind must not be null");
        if (data == null || data.length < DEVICE_DATA_COUNT)
        {
            throw new IllegalArgumentException(kind.menuPath() + " data needs " + DEVICE_DATA_COUNT
                    + " slots, got " + (data == null ? "null" : data.length));
        }
        return new DeviceValues(
                data[DEVICE_ACTIVE] != 0,
                data[DEVICE_TICKS],
                moles(data[DEVICE_MOVED_MOLES]),
                watts(data[DEVICE_DUTY_W]),
                kelvin(data[DEVICE_TEMPERATURE]),
                kelvin(data[DEVICE_TARGET_TEMPERATURE]),
                data[DEVICE_ADJ_TANKS],
                data[DEVICE_ADJ_REACTORS],
                data[DEVICE_FLOW_CODE]);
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

    private static Label statusLabel(boolean active)
    {
        return new Label(active ? KEY_DEVICE_STATUS_ON : KEY_DEVICE_STATUS_OFF, List.of());
    }

    private static Label flowLabel(int flowCode)
    {
        String key = switch (flowCode)
        {
            case FLOW_IDLE -> KEY_DEVICE_FLOW_IDLE;
            case FLOW_RUNNING -> KEY_DEVICE_FLOW_RUNNING;
            case FLOW_ERROR -> KEY_DEVICE_FLOW_ERROR;
            case FLOW_INIT_FAILED -> KEY_DEVICE_FLOW_INIT_FAILED;
            default -> KEY_DEVICE_FLOW_UNKNOWN;
        };
        return new Label(key, List.of());
    }

    private static Label networkLabel(DeviceValues values)
    {
        return new Label(KEY_DEVICE_NETWORK, List.of(
                Integer.toString(values.adjacentTanks()), Integer.toString(values.adjacentReactors())));
    }

    /**
     * Label model of the unified read-only device screen. Every row is
     * localized through its key; devices without a modelled field show the
     * explicit "(NV)" row instead of silently omitting it or printing a zero.
     */
    public static List<Label> deviceLabels(DeviceKind kind, DeviceValues values)
    {
        if (kind == null) throw new IllegalArgumentException("device kind must not be null");
        return switch (kind)
        {
            case PUMP -> List.of(
                    statusLabel(values.active()),
                    flowLabel(values.flowCode()),
                    new Label(KEY_DEVICE_MOVED, List.of(fmt3(values.movedMoles()))),
                    new Label(KEY_DEVICE_DUTY, List.of(fmt1(values.dutyW()))),
                    networkLabel(values),
                    new Label(KEY_DEVICE_TICKS, List.of(Integer.toString(values.ticks()))),
                    new Label(KEY_DEVICE_TEMPERATURE_NV, List.of()),
                    new Label(KEY_DEVICE_FLUID_NV, List.of()));
            case HEATING_MANTLE -> List.of(
                    statusLabel(values.active()),
                    new Label(KEY_DEVICE_TARGET, List.of(fmt1(values.targetK()))),
                    new Label(KEY_DEVICE_HEATED, List.of(Integer.toString(values.adjacentReactors()))),
                    new Label(KEY_DEVICE_TICKS, List.of(Integer.toString(values.ticks()))),
                    new Label(KEY_DEVICE_ENERGY_NV, List.of()),
                    new Label(KEY_DEVICE_FLUID_NV, List.of()));
            case PROCESS_HEATER -> List.of(
                    statusLabel(values.active()),
                    new Label(KEY_DEVICE_TEMPERATURE, List.of(fmt1(values.temperatureK()))),
                    new Label(KEY_DEVICE_TARGET, List.of(fmt1(values.targetK()))),
                    new Label(KEY_DEVICE_DUTY, List.of(fmt1(values.dutyW()))),
                    networkLabel(values),
                    new Label(KEY_DEVICE_TICKS, List.of(Integer.toString(values.ticks()))),
                    new Label(KEY_DEVICE_FLUID_NV, List.of()));
        };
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

    public static int deviceLabelY(int lineIndex)
    {
        if (lineIndex < 0 || lineIndex >= DEVICE_MAX_LABELS)
            throw new IndexOutOfBoundsException("device label index " + lineIndex);
        return DEVICE_FIRST_LABEL_Y + lineIndex * DEVICE_LABEL_SPACING;
    }

    /**
     * Localized control-hint tooltip keys for a device block item. The keys are
     * appended by {@code NeoApparatusItem}/{@code NeoDeviceItem}; devices
     * without a screen return an empty list.
     */
    public static List<String> controlTooltipKeys(String deviceId)
    {
        if (deviceId == null) return List.of();
        return switch (deviceId)
        {
            case "pump" -> List.of(KEY_TOOLTIP_DEVICE_PUMP_TOGGLE, KEY_TOOLTIP_DEVICE_SCREEN);
            case "heating_mantle" -> List.of(KEY_TOOLTIP_DEVICE_HEATING_MANTLE_TOGGLE, KEY_TOOLTIP_DEVICE_SCREEN);
            case "process_heater" -> List.of(KEY_TOOLTIP_DEVICE_PROCESS_HEATER_TOGGLE, KEY_TOOLTIP_DEVICE_SCREEN);
            default -> List.of();
        };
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
