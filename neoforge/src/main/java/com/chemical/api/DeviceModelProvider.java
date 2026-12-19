package com.chemical.api;

import com.chemical.core.flowsheet.FlowsheetApi.FlowDevice;

import java.util.Map;

/**
 * Service provider interface (SPI) for third-party device computation models.
 *
 * <p>A provider adapts one device model (for example "electric heater" or
 * "constant flow source") to the flowsheet engine: it declares a stable
 * {@link #modelId() model id} and creates a pure-Java
 * {@link FlowDevice} for one placed device. The engine only talks to the
 * device through {@link FlowDevice}, so a provider never needs Minecraft
 * types: blocks, block entities and GUI code stay outside this API.</p>
 *
 * <h2>Discovery</h2>
 * Providers are discovered with {@link java.util.ServiceLoader} by
 * {@link ApiExtensions#reload()} from the classpath entry
 * {@code META-INF/services/com.chemical.api.DeviceModelProvider} (one
 * fully-qualified implementation class per line). A provider may also be
 * registered manually through
 * {@link ApiExtensions#registerDeviceModel(DeviceModelProvider)}. Provider
 * classes must have a public no-argument constructor.
 *
 * <h2>Contract</h2>
 * <ul>
 *   <li>{@link #modelId()} is a lower-case id matching
 *       {@code [a-z][a-z0-9_.-]{0,63}} (dots/underscores/dashes recommended,
 *       e.g. {@code example.electric_heater}). It identifies the model, not
 *       one placed device, and must stay stable across releases.</li>
 *   <li>{@link #create(String, Map)} is called per placed device; each call
 *       returns a fresh {@link FlowDevice} whose {@code id()} equals the
 *       supplied device id and whose {@code ports()} declares the ports of
 *       this model.</li>
 *   <li>{@code parameters} is a read-only map of model parameters (SI/thermo
 *       units, see each provider's documentation). Missing entries must fall
 *       back to documented defaults; invalid values should throw
 *       {@link IllegalArgumentException}. Never store the map or mutate it.</li>
 *   <li>{@link FlowDevice#evaluate} runs on the solver thread that called
 *       {@code solve}; implementations must report device failures as
 *       {@code FlowsheetApi.DeviceException} and must not retain the supplied
 *       context or its streams after returning.</li>
 * </ul>
 *
 * <p>Instances may be shared by several flowsheets; keep them stateless or
 * synchronize per-device state. The extension registry treats a provider that
 * throws from these methods as a failed extension and isolates it (see
 * {@link ExtensionReport}).</p>
 */
public interface DeviceModelProvider
{
    /**
     * Stable model id, lower-case and matching {@code [a-z][a-z0-9_.-]{0,63}}.
     *
     * @return the model id, never {@code null}
     */
    String modelId();

    /**
     * Creates the computation model of one placed device.
     *
     * @param deviceId   unique device id inside the flowsheet, never blank
     * @param parameters read-only model parameters; never {@code null}, missing
     *                   entries mean "use the documented default"
     * @return a fresh device; never {@code null}
     * @throws IllegalArgumentException when {@code deviceId} is blank or a
     *                                  parameter value is invalid
     */
    FlowDevice create(String deviceId, Map<String, Double> parameters);

    /**
     * Convenience overload for models without parameters.
     *
     * @param deviceId unique device id inside the flowsheet, never blank
     * @return a fresh device; never {@code null}
     */
    default FlowDevice create(String deviceId)
    {
        return create(deviceId, Map.of());
    }
}
