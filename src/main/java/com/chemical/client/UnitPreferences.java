package com.chemical.client;

import net.minecraft.client.Minecraft;
import net.minecraftforge.client.event.RegisterClientCommandsEvent;
import net.minecraftforge.common.MinecraftForge;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Locale;

/**
 * V3.2: client-side temperature and pressure unit preference.
 *
 * <p>Every readout in the mod is stored in one canonical unit - Kelvin for the
 * simulation balance snapshots, degrees Celsius on the container interface and
 * kilopascals for pressure. This class owns the one mutable client preference
 * that decides which unit gets rendered, and it is the only place that builds
 * the unit suffix of a readout:</p>
 *
 * <pre>
 * UnitPreferences.formatTemperature(273.15)  ->  "0.0 °C"  (default)
 * UnitPreferences.formatPressure(101.325)    ->  "101 kPa" (default)
 * </pre>
 *
 * <p>V10.2 adds the disclosure layer ({@link DisplayMode}): the default
 * {@link DisplayMode#HUMAN} keeps the familiar units, while
 * {@link DisplayMode#NERD} switches the readouts to the SI base values with
 * more digits. The layer is stored under the {@code display=human|nerd} key of
 * the same options file.</p>
 *
 * <p>The preference is persisted in {@code config/chemical-units.properties}
 * under the client game directory, so it survives a restart without touching
 * the vanilla options file (which has no extension point). The file is read
 * once in {@link #install()} and written after every successful switch; a
 * missing or malformed file falls back to the documented defaults
 * ({@code °C} / {@code kPa} / {@code human}) and never throws.</p>
 *
 * <p>Persistence and the {@code /chemical units ...} client command are
 * installed from {@link GaugeOverlay#install()}, which the existing client
 * setup already calls. The formatting core is pure Java and is covered by
 * JUnit without a game instance.</p>
 */
public final class UnitPreferences
{
    /** File name under the client {@code config} directory. */
    public static final String FILE_NAME = "chemical-units.properties";
    /** Placeholder for a reading that cannot be shown. */
    public static final String NONE = "--";
    /** Unit used until the player switches (the historical readout). */
    public static final TemperatureUnit DEFAULT_TEMPERATURE = TemperatureUnit.CELSIUS;
    /** Unit used until the player switches (the historical readout). */
    public static final PressureUnit DEFAULT_PRESSURE = PressureUnit.KPA;
    /** V10.2: disclosure layer used until the player switches. */
    public static final DisplayMode DEFAULT_DISPLAY = DisplayMode.HUMAN;

    private static final String TEMPERATURE_KEY = "temperature";
    private static final String PRESSURE_KEY = "pressure";
    private static final String DISPLAY_KEY = "display";
    private static final String HEADER = "# Chemical client unit preferences (V3.2, V10.2 display)";
    /** Units offered by the client command and the options file. */
    public static final List<String> TEMPERATURE_CHOICES = List.of("c", "k", "f");
    /** Units offered by the client command and the options file. */
    public static final List<String> PRESSURE_CHOICES = List.of("kpa", "bar", "atm");
    /** Disclosure layers offered by the client command and the options file. */
    public static final List<String> DISPLAY_CHOICES = List.of("human", "nerd");

    private static volatile TemperatureUnit temperature = DEFAULT_TEMPERATURE;
    private static volatile PressureUnit pressure = DEFAULT_PRESSURE;
    private static volatile DisplayMode display = DEFAULT_DISPLAY;
    private static volatile Path configFile;
    private static boolean installed;

    private UnitPreferences()
    {
    }

    /** Unit that temperature readouts are rendered in. */
    public static TemperatureUnit temperatureUnit()
    {
        return temperature;
    }

    /** Unit that pressure readouts are rendered in. */
    public static PressureUnit pressureUnit()
    {
        return pressure;
    }

    /** V10.2: disclosure layer every readout is rendered in. */
    public static DisplayMode displayMode()
    {
        return display;
    }

    /** Suffix of every temperature readout ({@code K}, {@code °C}, {@code °F}). */
    public static String temperatureLabel()
    {
        return temperature.label();
    }

    /** Suffix of every pressure readout ({@code kPa}, {@code bar}, {@code atm}). */
    public static String pressureLabel()
    {
        return pressure.label();
    }

    /** Switches the temperature unit; {@code null} is rejected. */
    public static boolean setTemperatureUnit(TemperatureUnit unit)
    {
        if (unit == null) return false;
        temperature = unit;
        persist();
        return true;
    }

    /** Switches the pressure unit; {@code null} is rejected. */
    public static boolean setPressureUnit(PressureUnit unit)
    {
        if (unit == null) return false;
        pressure = unit;
        persist();
        return true;
    }

    /** V10.2: switches the disclosure layer; {@code null} is rejected. */
    public static boolean setDisplayMode(DisplayMode mode)
    {
        if (mode == null) return false;
        display = mode;
        persist();
        return true;
    }

    /**
     * Switches the temperature unit from user input ({@code c}/{@code k}/{@code f}).
     * An unrecognised value is rejected and leaves the current unit untouched.
     */
    public static boolean setTemperature(String text)
    {
        return TemperatureUnit.parse(text).map(UnitPreferences::setTemperatureUnit).orElse(false);
    }

    /**
     * Switches the pressure unit from user input ({@code kpa}/{@code bar}/{@code atm}).
     * An unrecognised value is rejected and leaves the current unit untouched.
     */
    public static boolean setPressure(String text)
    {
        return PressureUnit.parse(text).map(UnitPreferences::setPressureUnit).orElse(false);
    }

    /**
     * V10.2: switches the disclosure layer from user input
     * ({@code human}/{@code nerd}). An unrecognised value is rejected and leaves
     * the current layer untouched.
     */
    public static boolean setDisplayMode(String text)
    {
        return DisplayMode.parse(text).map(UnitPreferences::setDisplayMode).orElse(false);
    }

    /** Restores the defaults without touching the options file (test hook). */
    public static void reset()
    {
        temperature = DEFAULT_TEMPERATURE;
        pressure = DEFAULT_PRESSURE;
        display = DEFAULT_DISPLAY;
    }

    // ------------------------------------------------------------- formatting

    /** Converts the container interface's Celsius reading to Kelvin. */
    public static double kelvinFromCelsius(double celsius)
    {
        return TemperatureUnit.CELSIUS.toKelvin(celsius);
    }

    /**
     * A temperature readout with the current unit's default precision and its
     * suffix, e.g. {@code "25.0 °C"}; a non-finite value renders
     * {@code "-- °C"} instead of {@code NaN}.
     */
    public static String formatTemperature(double kelvin)
    {
        return formatTemperature(kelvin, temperature.decimals());
    }

    /** {@link #formatTemperature(double)} with an explicit precision. */
    public static String formatTemperature(double kelvin, int decimals)
    {
        if (!Double.isFinite(kelvin)) return NONE + " " + temperature.label();
        return format(temperature.fromKelvin(kelvin), decimals) + " " + temperature.label();
    }

    /**
     * A temperature <em>difference</em> (hysteresis, offset) in the current
     * unit, e.g. {@code "2.0 °C"}; differences scale with the unit but keep no
     * offset. Non-finite input renders {@link #NONE}.
     */
    public static String formatTemperatureDelta(double celsiusDelta, int decimals)
    {
        if (!Double.isFinite(celsiusDelta)) return NONE;
        return format(temperature.deltaFromCelsius(celsiusDelta), decimals)
                + " " + temperature.label();
    }

    /**
     * A pressure readout with the current unit's default precision and its
     * suffix, e.g. {@code "101 kPa"}. Negative pressures clamp to zero (the
     * gauge contract) and a non-finite value renders {@code "-- kPa"}.
     */
    public static String formatPressure(double kpa)
    {
        return formatPressure(kpa, pressure.decimals());
    }

    /** {@link #formatPressure(double)} with an explicit precision. */
    public static String formatPressure(double kpa, int decimals)
    {
        if (!Double.isFinite(kpa)) return NONE + " " + pressure.label();
        return format(pressure.fromKpa(Math.max(0.0, kpa)), decimals) + " " + pressure.label();
    }

    private static String format(double value, int decimals)
    {
        int clamped = Math.max(0, Math.min(4, decimals));
        return String.format(Locale.ROOT, "%." + clamped + "f", value);
    }

    // ------------------------------------------------------------- lifecycle

    /**
     * Reads the persisted preference and registers the client command once.
     * Called from {@link GaugeOverlay#install()}, which the existing client
     * setup already runs; safe to call repeatedly.
     */
    public static void install()
    {
        if (installed) return;
        installed = true;
        Path path = defaultConfigFile();
        if (path != null)
        {
            // read first, then bind the path: loading must not rewrite the file
            load(path);
            configFile = path;
        }
        MinecraftForge.EVENT_BUS.addListener(UnitPreferences::onRegisterClientCommands);
    }

    /** The client config path used by {@link #install()}. */
    private static Path defaultConfigFile()
    {
        try
        {
            Minecraft minecraft = Minecraft.getInstance();
            if (minecraft == null || minecraft.gameDirectory == null) return null;
            return minecraft.gameDirectory.toPath().resolve("config").resolve(FILE_NAME);
        }
        catch (RuntimeException e)
        {
            return null;
        }
    }

    private static void onRegisterClientCommands(RegisterClientCommandsEvent event)
    {
        UnitPreferencesCommand.register(event.getDispatcher());
    }

    // ----------------------------------------------------------- persistence

    /**
     * Applies the temperature/pressure/display settings found in the options
     * file. Missing files, blank/comment lines, unknown keys and unparsable
     * values are ignored; returns how many settings were applied.
     */
    public static int load(Path path)
    {
        if (path == null || !Files.isRegularFile(path)) return 0;
        int applied = 0;
        try
        {
            for (String line : Files.readAllLines(path, StandardCharsets.UTF_8))
            {
                String trimmed = line.trim();
                if (trimmed.isEmpty() || trimmed.startsWith("#")) continue;
                int equals = trimmed.indexOf('=');
                if (equals <= 0) continue;
                String key = trimmed.substring(0, equals).trim().toLowerCase(Locale.ROOT);
                String value = trimmed.substring(equals + 1).trim();
                switch (key)
                {
                    case TEMPERATURE_KEY -> applied += setTemperature(value) ? 1 : 0;
                    case PRESSURE_KEY -> applied += setPressure(value) ? 1 : 0;
                    case DISPLAY_KEY -> applied += setDisplayMode(value) ? 1 : 0;
                    default -> { }
                }
            }
        }
        catch (IOException | RuntimeException e)
        {
            // a broken options file must never break the client; keep defaults
            return applied;
        }
        return applied;
    }

    /** Writes both units and the display layer; returns false on I/O failure. */
    public static boolean save(Path path)
    {
        if (path == null) return false;
        try
        {
            Path parent = path.getParent();
            if (parent != null) Files.createDirectories(parent);
            String text = HEADER + "\n"
                    + TEMPERATURE_KEY + "=" + temperature.id() + "\n"
                    + PRESSURE_KEY + "=" + pressure.id() + "\n"
                    + DISPLAY_KEY + "=" + display.id() + "\n";
            Files.writeString(path, text, StandardCharsets.UTF_8);
            return true;
        }
        catch (IOException | RuntimeException e)
        {
            return false;
        }
    }

    /** Persists the current choice when {@link #install()} bound a config file. */
    private static void persist()
    {
        Path path = configFile;
        if (path != null) save(path);
    }
}
