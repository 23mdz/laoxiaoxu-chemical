package com.chemical.api;

import com.chemical.core.flowsheet.FlowsheetApi.PortSpec;

import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;
import java.util.regex.Pattern;

/**
 * Shared lexical validation of the V17 API. Package-private: callers use the
 * public types ({@link NamespacedId}, {@link SubstanceOwnership},
 * {@link DeviceSpi}, {@link SolverSpi}) which route every check through here
 * so all failures have the same shape and wording.
 */
final class ApiChecks
{
    /** Forge mod id shape; also the namespace of an owned id. */
    private static final Pattern OWNER = Pattern.compile("[a-z][a-z0-9_]{1,63}");
    /** Lower-case content path after the namespace. */
    private static final Pattern PATH = Pattern.compile("[a-z0-9][a-z0-9_./-]{0,127}");
    /** Lower-case capability label; a mod namespace prefix with {@code :} is allowed. */
    private static final Pattern CAPABILITY = Pattern.compile("[a-z][a-z0-9_.:-]{0,95}");
    /** Attribute key used by base definitions and explicit extensions. */
    private static final Pattern ATTRIBUTE = Pattern.compile("[a-z][a-z0-9_.-]{0,63}");
    /** Device-model id; same grammar as {@code ApiExtensions#requireModelId}. */
    private static final Pattern DEVICE_MODEL_ID = Pattern.compile("[a-z][a-z0-9_.-]{0,63}");

    private ApiChecks()
    {
    }

    static String requireOwner(String owner, String field)
    {
        if (owner == null || !OWNER.matcher(owner).matches())
            throw new ApiContractException(ApiContractException.Code.INVALID_OWNER,
                    owner, field,
                    "owner must match [a-z][a-z0-9_]{1,63} (a Forge mod id)",
                    "use the id of the mod that owns the content, e.g. 'examplepack'");
        return owner;
    }

    static boolean isOwner(String owner)
    {
        return owner != null && OWNER.matcher(owner).matches();
    }

    /**
     * Validates a device type's optional {@link DeviceSpi#modelId()}.
     *
     * <p>The id must match the {@code DeviceModelProvider} grammar and live in
     * the device owner's namespace ({@code <owner>.<model>}) or in the
     * reserved built-in {@code chemical} namespace, so one add-on cannot claim
     * another add-on's model. A {@code null} model id means "no associated
     * model" and is allowed.</p>
     *
     * @return the normalized id, or {@code null} when the device declares none
     */
    static String requireDeviceModelId(String modelId, String deviceId, String owner)
    {
        if (modelId == null) return null;
        String normalized = modelId.trim().toLowerCase(java.util.Locale.ROOT);
        if (!DEVICE_MODEL_ID.matcher(normalized).matches())
            throw new ApiContractException(ApiContractException.Code.INVALID_DEFINITION,
                    deviceId, "device.modelId",
                    "modelId '" + modelId + "' must match [a-z][a-z0-9_.-]{0,63}",
                    "use a lower-case id such as '" + owner + ".my_model'");
        if (!normalized.startsWith(owner + ".")
                && !normalized.startsWith(ChemicalApi.OWNER + "."))
            throw new ApiContractException(ApiContractException.Code.INVALID_OWNER,
                    deviceId, "device.modelId",
                    "modelId '" + normalized + "' is outside owner '" + owner
                            + "' (or the built-in '" + ChemicalApi.OWNER + "') namespace",
                    "name the model '" + owner + ".<model>' or reference a built-in '"
                            + ChemicalApi.OWNER + ".<model>' model");
        return normalized;
    }

    static String requireCapability(String capability, String field)
    {
        if (capability == null || !CAPABILITY.matcher(capability).matches())
            throw new ApiContractException(ApiContractException.Code.INVALID_DEFINITION,
                    capability, field,
                    "capability must match [a-z][a-z0-9_.:-]{0,95}",
                    "use a lower-case capability such as 'tick', 'heater' or 'mymod:controlled'");
        return capability;
    }

    static void requireAttribute(String key, String value, String field)
    {
        if (key == null || !ATTRIBUTE.matcher(key).matches())
            throw new ApiContractException(ApiContractException.Code.INVALID_DEFINITION,
                    key, field + ".key",
                    "attribute key must match [a-z][a-z0-9_.-]{0,63}",
                    "use a lower-case attribute key such as 'formula' or 'name_en'");
        if (value == null || value.isBlank())
            throw new ApiContractException(ApiContractException.Code.INVALID_DEFINITION,
                    key, field + ".value",
                    "attribute value must not be null or blank",
                    "provide a non-blank value for '" + key + "'");
    }

    static List<String> copyStringList(List<String> values, String field)
    {
        if (values == null)
            throw new ApiContractException(ApiContractException.Code.INVALID_DEFINITION,
                    "<null>", field, "list must not be null", "return an empty list instead of null");
        return List.copyOf(values);
    }

    static Set<String> copyCapabilities(Set<String> values, String field)
    {
        if (values == null)
            throw new ApiContractException(ApiContractException.Code.INVALID_DEFINITION,
                    "<null>", field, "capabilities must not be null", "return an empty set instead of null");
        java.util.LinkedHashSet<String> copy = new java.util.LinkedHashSet<>();
        for (String value : values)
        {
            requireCapability(value, field);
            copy.add(value);
        }
        return java.util.Collections.unmodifiableSet(copy);
    }

    /**
     * Validates {@code namespace:path} and that {@code owner} owns its
     * namespace, the rule shared by device, solver and substance declarations.
     */
    static NamespacedId requireOwnedId(String id, String owner, String fieldPrefix)
    {
        NamespacedId parsed = NamespacedId.parse(id);
        requireOwner(owner, fieldPrefix + ".owner");
        if (!parsed.ownedBy(owner))
            throw new ApiContractException(ApiContractException.Code.INVALID_OWNER,
                    parsed.toString(), fieldPrefix + ".owner",
                    "owner '" + owner + "' does not own namespace '" + parsed.namespace() + "'",
                    "register under '" + owner + ":<path>'; a mod may only own its own namespace");
        return parsed;
    }

    /** Validates and copies port declarations; names must be unique and non-blank. */
    static List<PortSpec> copyPorts(List<PortSpec> ports, String field)
    {
        if (ports == null)
            throw new ApiContractException(ApiContractException.Code.INVALID_DEFINITION,
                    "<null>", field, "ports list must not be null", "return an empty list instead of null");
        LinkedHashSet<String> names = new LinkedHashSet<>();
        for (PortSpec port : ports)
        {
            if (port == null)
                throw new ApiContractException(ApiContractException.Code.INVALID_DEFINITION,
                        "<null>", field, "port entry must not be null",
                        "remove the null entry or declare a PortSpec");
            if (!names.add(port.name()))
                throw new ApiContractException(ApiContractException.Code.INVALID_DEFINITION,
                        port.name(), field + "." + port.name(),
                        "duplicate port name '" + port.name() + "'",
                        "give every port of one device a unique name");
        }
        return List.copyOf(ports);
    }
}
