package com.chemical.content;

import com.chemical.api.ApiContractException;
import com.chemical.api.ApiVersion;
import com.chemical.api.ChemicalApi;
import com.chemical.api.DeviceSpi;
import com.chemical.api.NamespacedId;
import com.chemical.api.SchemaVersion;
import com.chemical.api.SolverSpi;
import com.chemical.api.SubstanceOwnership;
import com.chemical.core.flowsheet.FlowsheetApi.PortDirection;
import com.chemical.core.flowsheet.FlowsheetApi.PortSpec;
import com.chemical.core.flowsheet.FlowsheetApi.PortType;
import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.InvalidPathException;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

/**
 * Loader and reference implementation for the read-only V17 example pack
 * (task 17-04) at {@code docs/developers/example-pack/}.
 *
 * <p>The example pack demonstrates the public mechanisms that a third-party
 * mod uses without editing Chemical:</p>
 * <ul>
 *   <li>{@code pack.json} declares the owner namespace, API version, content
 *       pack schema, content manifest, device descriptors and solver id;</li>
 *   <li>{@code content_pack.json} is an ordinary content-pack manifest
 *       (schema 3) read by the game's existing content-pack loader, so the
 *       same {@code substances.json} / {@code reactions.json} files work in
 *       game and through this API-level example;</li>
 *   <li>{@code devices.json} declares one {@link DeviceSpi.Descriptor};</li>
 *   <li>recipes are the content-pack reactions; their ids and every declared
 *       substance must be in the pack owner's namespace.</li>
 * </ul>
 *
 * <p>{@link #load(Path)} validates the versions ({@link ApiVersion} and
 * {@link SchemaVersion}), every owned id ({@link NamespacedId}), the
 * substance ownership declarations ({@link SubstanceOwnership}), the device
 * descriptor ({@link DeviceSpi}) and that the selected solver exists
 * ({@link SolverSpi}) before registering anything. Registrations are rolled
 * back if a later step fails, so a broken pack never leaves partial
 * ownership/device state behind. Recipes are returned as ids; their chemical
 * and stoichiometric validation remains the content-pack loader's job.</p>
 *
 * <p>The loader never edits files and never turns a data pack into a
 * gameplay guide; the bundled example contains no hazardous synthesis.</p>
 */
public final class ExamplePack
{
    private static final Set<String> STATES = Set.of("solid", "liquid", "gas");

    private ExamplePack()
    {
    }

    /**
     * Result of one successful example-pack load.
     *
     * @param packId           id from {@code pack.json}
     * @param owner            owner namespace; every declared id belongs to it
     * @param contentPackSchema normalized schema version, e.g. {@code CONTENT_PACK 1.2.0}
     * @param apiVersion       required API version, e.g. {@code 1.0.0}
     * @param substanceIds     registered base substance ids
     * @param deviceIds        registered device-type ids
     * @param recipeIds        validated reaction/recipe ids
     * @param solverId         selected solver id
     * @param warnings         non-fatal notes, e.g. a reference to a built-in substance
     */
    public record LoadedPack(String packId, String owner,
                             SchemaVersion.Version contentPackSchema,
                             ApiVersion.SemVer apiVersion,
                             List<String> substanceIds,
                             List<String> deviceIds,
                             List<String> recipeIds,
                             String solverId,
                             List<String> warnings)
    {
        public LoadedPack
        {
            if (packId == null || packId.isBlank())
                throw new ApiContractException(ApiContractException.Code.INVALID_PACK,
                        packId, "pack.pack_id", "pack_id must not be blank", "add a pack_id to pack.json");
            if (owner == null || !NamespacedId.isValidNamespace(owner))
                throw new ApiContractException(ApiContractException.Code.INVALID_OWNER,
                        owner, "pack.owner", "owner must be a Forge mod id",
                        "use the id of the mod that owns this pack");
            if (contentPackSchema == null || apiVersion == null || solverId == null)
                throw new ApiContractException(ApiContractException.Code.INVALID_PACK,
                        packId, "pack", "schema, API version and solver are required",
                        "fix pack.json and reload");
            substanceIds = List.copyOf(substanceIds == null ? List.of() : substanceIds);
            deviceIds = List.copyOf(deviceIds == null ? List.of() : deviceIds);
            recipeIds = List.copyOf(recipeIds == null ? List.of() : recipeIds);
            warnings = List.copyOf(warnings == null ? List.of() : warnings);
        }

        /** True when at least one non-fatal warning was recorded. */
        public boolean hasWarnings()
        {
            return !warnings.isEmpty();
        }
    }

    /**
     * Loads the pack into the shared {@link ChemicalApi} registries.
     *
     * @param directory pack directory containing {@code pack.json}
     * @return the validated and registered pack
     * @throws ApiContractException with {@code INVALID_PACK}, {@code IO_FAILURE},
     *                              {@code UNSUPPORTED_SCHEMA},
     *                              {@code UNSUPPORTED_API_VERSION},
     *                              {@code INVALID_OWNER}, {@code DUPLICATE_ID},
     *                              {@code UNKNOWN_ID} or {@code INVALID_DEFINITION}
     */
    public static LoadedPack load(Path directory)
    {
        return load(directory, ChemicalApi.substances(), ChemicalApi.devices(),
                ChemicalApi.solvers());
    }

    /**
     * Loads the pack into explicit registries, useful for isolated tests and
     * for a mod that keeps its own tables.
     *
     * @param directory  pack directory containing {@code pack.json}
     * @param substances target ownership registry
     * @param devices    target device registry
     * @param solvers    registry used to resolve the declared solver
     */
    public static LoadedPack load(Path directory, SubstanceOwnership.Registry substances,
                                  DeviceSpi.Registry devices, SolverSpi.Registry solvers)
    {
        if (directory == null)
            throw new ApiContractException(ApiContractException.Code.INVALID_PACK,
                    "<null>", "pack.directory", "pack directory must not be null",
                    "pass docs/developers/example-pack or your pack directory");
        if (substances == null || devices == null || solvers == null)
            throw new ApiContractException(ApiContractException.Code.INVALID_DEFINITION,
                    "<null>", "registries", "substance/device/solver registries must not be null",
                    "pass ChemicalApi registries or fresh Registry instances");

        Path base = directory.toAbsolutePath().normalize();
        JsonObject manifest = readObject(base.resolve("pack.json"), "pack.json");
        String packId = requireText(manifest, "pack_id", "pack.json");
        String owner = requireText(manifest, "owner", "pack.json");
        requireOwner(owner, "pack.owner");
        ApiVersion.SemVer apiVersion = ApiVersion.requireCompatible(
                requireText(manifest, "api_version", "pack.json"));
        int legacySchema = requireInt(manifest, "schema_version", "pack.json");
        SchemaVersion.Version schema = SchemaVersion.contentPack(legacySchema);
        String contentPackName = requireText(manifest, "content_pack", "pack.json");
        List<String> deviceFiles = optionalStringList(manifest, "devices", "pack.json");
        String declaredSolver = optionalText(manifest, "solver", "pack.json");

        Path contentPackPath = resolveInside(base, contentPackName, "pack.json:content_pack");
        JsonObject contentPack = readObject(contentPackPath, contentPackName);
        int contentSchema = requireInt(contentPack, "schema_version", contentPackName);
        if (contentSchema != legacySchema)
            throw new ApiContractException(ApiContractException.Code.INVALID_PACK,
                    contentPackName, "pack.json:schema_version",
                    "pack.json declares schema " + legacySchema + " but " + contentPackName
                            + " declares " + contentSchema,
                    "keep both schema_version fields identical");
        if (contentPack.has("pack_id") && !contentPack.get("pack_id").isJsonNull())
        {
            JsonElement declaredElement = contentPack.get("pack_id");
            if (!declaredElement.isJsonPrimitive()
                    || !declaredElement.getAsJsonPrimitive().isString())
                throw new ApiContractException(ApiContractException.Code.INVALID_PACK,
                        contentPackName, contentPackName + ":pack_id",
                        "pack_id must be a string", "use a lowercase pack id such as 'chemical_examplepack'");
            String declared = declaredElement.getAsString();
            if (contentSchema < 4)
                throw new ApiContractException(ApiContractException.Code.INVALID_PACK,
                        declared, contentPackName + ":pack_id",
                        "pack_id requires content pack schema 4, got " + contentSchema,
                        "bump schema_version to 4 or remove pack_id");
            try
            {
                PackIdentity.of(declared, "0.0.0", PackIdentity.Source.CONFIG_PACK);
            }
            catch (IllegalArgumentException error)
            {
                throw new ApiContractException(ApiContractException.Code.INVALID_PACK,
                        declared, contentPackName + ":pack_id", error.getMessage(),
                        "use a lowercase pack id that is not a reserved id or prefix");
            }
            if (!declared.equals(packId))
                throw new ApiContractException(ApiContractException.Code.INVALID_PACK,
                        declared, contentPackName + ":pack_id",
                        "content pack pack_id '" + declared
                                + "' does not match pack.json pack_id '" + packId + "'",
                        "keep pack.json pack_id and the content manifest pack_id identical");
        }
        List<String> substanceFiles = contentStringList(contentPack, "substances", contentPackName);
        List<String> reactionFiles = contentStringList(contentPack, "reactions", contentPackName);

        List<SubstanceOwnership.Definition> definitions = parseSubstances(
                base, owner, substanceFiles);
        List<DeviceSpi.Descriptor> descriptors = parseDevices(base, owner, deviceFiles);
        ParsedRecipes recipes = parseRecipes(base, owner, reactionFiles);

        String solverId;
        SolverSpi selected;
        if (declaredSolver != null)
        {
            NamespacedId solverKey = parseId(declaredSolver, "pack.solver");
            try
            {
                selected = solvers.require(solverKey);
            }
            catch (ApiContractException error)
            {
                throw new ApiContractException(error.code(), error.identifier(), "pack.solver",
                        error.reason(), error.remedy());
            }
            solverId = solverKey.toString();
        }
        else
        {
            selected = solvers.defaultSolver().orElseThrow(() ->
                    new ApiContractException(ApiContractException.Code.UNKNOWN_ID,
                            "<default>", "pack.solver",
                            "pack declares no solver and no default is registered",
                            "declare \"solver\": \"chemical:sequential\" or register a default solver"));
            solverId = selected.id();
        }

        Set<String> substanceSet = new LinkedHashSet<>();
        for (SubstanceOwnership.Definition definition : definitions)
            substanceSet.add(definition.id().toString());
        List<String> warnings = new ArrayList<>();
        Set<String> warned = new LinkedHashSet<>();
        for (String reference : recipes.references)
            if (!substanceSet.contains(reference) && warned.add(reference))
                warnings.add("recipe references substance '" + reference
                        + "' that is not declared in this pack (a built-in or another pack must provide it)");

        List<NamespacedId> registeredSubstances = new ArrayList<>();
        List<NamespacedId> registeredDevices = new ArrayList<>();
        try
        {
            for (SubstanceOwnership.Definition definition : definitions)
            {
                if (substances.find(definition.id()).isPresent())
                    throw duplicate("substance.id", definition.id(), substances.find(definition.id()).get().owner());
                substances.register(definition);
                registeredSubstances.add(definition.id());
            }
            for (DeviceSpi.Descriptor descriptor : descriptors)
            {
                NamespacedId id = NamespacedId.parse(descriptor.id());
                if (devices.find(id).isPresent())
                    throw duplicate("device.id", id, devices.find(id).get().owner());
                devices.register(descriptor);
                registeredDevices.add(id);
            }
        }
        catch (RuntimeException error)
        {
            for (NamespacedId id : registeredDevices)
                try
                {
                    devices.unregister(id, owner);
                }
                catch (RuntimeException ignored)
                {
                }
            for (NamespacedId id : registeredSubstances)
                try
                {
                    substances.remove(id, owner);
                }
                catch (RuntimeException ignored)
                {
                }
            throw error;
        }

        List<String> substanceIds = new ArrayList<>();
        for (SubstanceOwnership.Definition definition : definitions)
            substanceIds.add(definition.id().toString());
        List<String> deviceIds = new ArrayList<>();
        for (DeviceSpi.Descriptor descriptor : descriptors)
            deviceIds.add(descriptor.id());
        return new LoadedPack(packId, owner, schema, apiVersion, substanceIds, deviceIds,
                recipes.ids, solverId, warnings);
    }

    // ------------------------------------------------------------- parsing --

    private static List<SubstanceOwnership.Definition> parseSubstances(
            Path base, String owner, List<String> files)
    {
        List<SubstanceOwnership.Definition> definitions = new ArrayList<>();
        Set<NamespacedId> seen = new LinkedHashSet<>();
        for (String file : files)
        {
            String where = file + ":substances";
            JsonElement root = readJson(resolveInside(base, file, "content_pack.json:substances"), file);
            JsonArray entries = entries(root, "substances", where);
            for (int i = 0; i < entries.size(); i++)
            {
                String item = where + "[" + i + "]";
                if (!entries.get(i).isJsonObject())
                    throw invalidPack(item, "substance entry must be a JSON object",
                            "wrap each substance in a JSON object with an id and formula");
                JsonObject object = entries.get(i).getAsJsonObject();
                String rawId = requireText(object, "id", item);
                NamespacedId id = parseId(rawId, item + ".id");
                requirePackNamespace(id, owner, item + ".id");
                if (!seen.add(id))
                    throw duplicate("substance.id", id, owner);
                String formula = requireText(object, "formula", item);
                String state = requireText(object, "state", item);
                if (!STATES.contains(state))
                    throw invalidPack(item + ".state", "state must be solid, liquid or gas",
                            "use one of solid, liquid, gas");
                Map<String, String> attributes = new LinkedHashMap<>();
                attributes.put("formula", formula);
                attributes.put("state", state);
                String nameEn = optionalText(object, "name_en", item);
                String nameZh = optionalText(object, "name_zh", item);
                if (nameEn != null) attributes.put("name_en", nameEn);
                if (nameZh != null) attributes.put("name_zh", nameZh);
                definitions.add(new SubstanceOwnership.Definition(id, owner, attributes));
            }
        }
        return definitions;
    }

    private static List<DeviceSpi.Descriptor> parseDevices(
            Path base, String owner, List<String> files)
    {
        List<DeviceSpi.Descriptor> descriptors = new ArrayList<>();
        Set<NamespacedId> seen = new LinkedHashSet<>();
        for (String file : files)
        {
            String where = file + ":devices";
            JsonElement root = readJson(resolveInside(base, file, "pack.json:devices"), file);
            JsonArray entries = entries(root, "devices", where);
            for (int i = 0; i < entries.size(); i++)
            {
                String item = where + "[" + i + "]";
                if (!entries.get(i).isJsonObject())
                    throw invalidPack(item, "device entry must be a JSON object",
                            "wrap each device in a JSON object with id, owner and ports");
                JsonObject object = entries.get(i).getAsJsonObject();
                NamespacedId id = parseId(requireText(object, "id", item), item + ".id");
                requirePackNamespace(id, owner, item + ".id");
                String declaredOwner = requireText(object, "owner", item);
                if (!declaredOwner.equals(owner))
                    throw new ApiContractException(ApiContractException.Code.INVALID_OWNER,
                            id.toString(), item + ".owner",
                            "device owner '" + declaredOwner + "' is not the pack owner '" + owner + "'",
                            "declare only ids owned by the pack owner '" + owner + "'");
                if (!seen.add(id))
                    throw duplicate("device.id", id, owner);
                List<PortSpec> ports = parsePorts(object, item);
                Set<String> capabilities = parseCapabilities(object, item);
                String modelId = optionalText(object, "model_id", item);
                descriptors.add(new DeviceSpi.Descriptor(id.toString(), owner, ports, capabilities,
                        modelId));
            }
        }
        return descriptors;
    }

    private static List<PortSpec> parsePorts(JsonObject device, String where)
    {
        if (!device.has("ports") || device.get("ports").isJsonNull()) return List.of();
        if (!device.get("ports").isJsonArray())
            throw invalidPack(where + ".ports", "ports must be a JSON array",
                    "declare ports as an array of {name,type,direction,capacity,has_valve}");
        JsonArray array = device.getAsJsonArray("ports");
        List<PortSpec> ports = new ArrayList<>();
        for (int i = 0; i < array.size(); i++)
        {
            String item = where + ".ports[" + i + "]";
            if (!array.get(i).isJsonObject())
                throw invalidPack(item, "port must be a JSON object",
                        "declare {name,type,direction,capacity,has_valve}");
            JsonObject port = array.get(i).getAsJsonObject();
            String name = requireText(port, "name", item);
            PortType type;
            PortDirection direction;
            try
            {
                type = PortType.valueOf(requireText(port, "type", item).toUpperCase(Locale.ROOT));
            }
            catch (IllegalArgumentException error)
            {
                throw invalidPack(item + ".type", "unknown port type",
                        "use LIQUID, GAS, SOLID, ENERGY or CONTROL");
            }
            try
            {
                direction = PortDirection.valueOf(
                        requireText(port, "direction", item).toUpperCase(Locale.ROOT));
            }
            catch (IllegalArgumentException error)
            {
                throw invalidPack(item + ".direction", "unknown port direction",
                        "use IN or OUT");
            }
            double capacity = requireDouble(port, "capacity", item);
            boolean valve = optionalBoolean(port, "has_valve", false, item);
            try
            {
                ports.add(new PortSpec(name, type, direction, capacity, valve));
            }
            catch (IllegalArgumentException error)
            {
                throw invalidPack(item, "invalid port: " + error.getMessage(),
                        "use a non-blank name and a finite capacity >= 0");
            }
        }
        return ports;
    }

    private static Set<String> parseCapabilities(JsonObject device, String where)
    {
        if (!device.has("capabilities") || device.get("capabilities").isJsonNull())
            return Set.of();
        if (!device.get("capabilities").isJsonArray())
            throw invalidPack(where + ".capabilities", "capabilities must be an array of strings",
                    "declare lower-case labels such as \"tick\" and \"heater\"");
        JsonArray array = device.getAsJsonArray("capabilities");
        Set<String> capabilities = new LinkedHashSet<>();
        for (int i = 0; i < array.size(); i++)
        {
            JsonElement element = array.get(i);
            if (!element.isJsonPrimitive() || !element.getAsJsonPrimitive().isString())
                throw invalidPack(where + ".capabilities[" + i + "]",
                        "capability must be a string", "use a lower-case label such as \"tick\"");
            String capability = element.getAsString();
            requireCapability(capability, where + ".capabilities[" + i + "]");
            capabilities.add(capability);
        }
        return capabilities;
    }

    private static final class ParsedRecipes
    {
        final List<String> ids = new ArrayList<>();
        final Set<String> references = new LinkedHashSet<>();
    }

    private static ParsedRecipes parseRecipes(Path base, String owner, List<String> files)
    {
        ParsedRecipes recipes = new ParsedRecipes();
        Set<NamespacedId> seen = new LinkedHashSet<>();
        for (String file : files)
        {
            String where = file + ":reactions";
            JsonElement root = readJson(resolveInside(base, file, "content_pack.json:reactions"), file);
            JsonArray entries = entries(root, "reactions", where);
            for (int i = 0; i < entries.size(); i++)
            {
                String item = where + "[" + i + "]";
                if (!entries.get(i).isJsonObject())
                    throw invalidPack(item, "reaction entry must be a JSON object",
                            "wrap each recipe in a JSON object with an id");
                JsonObject object = entries.get(i).getAsJsonObject();
                NamespacedId id = parseId(requireText(object, "id", item), item + ".id");
                requirePackNamespace(id, owner, item + ".id");
                if (!seen.add(id))
                    throw duplicate("recipe.id", id, owner);
                recipes.ids.add(id.toString());
                collectSubstanceReferences(object, recipes.references);
            }
        }
        return recipes;
    }

    private static void collectSubstanceReferences(JsonObject object, Set<String> references)
    {
        for (String key : List.of("inputs", "outputs", "catalysts"))
        {
            JsonElement array = object.get(key);
            if (array == null || !array.isJsonArray()) continue;
            for (JsonElement entry : array.getAsJsonArray())
            {
                if (!entry.isJsonObject()) continue;
                JsonElement id = entry.getAsJsonObject().get("id");
                if (id != null && id.isJsonPrimitive() && id.getAsJsonPrimitive().isString())
                    references.add(id.getAsString());
            }
        }
        JsonElement channels = object.get("channels");
        if (channels != null && channels.isJsonArray())
            for (JsonElement channel : channels.getAsJsonArray())
                if (channel.isJsonObject())
                    collectSubstanceReferences(channel.getAsJsonObject(), references);
    }

    // ------------------------------------------------------------- helpers --

    private static void requireOwner(String owner, String field)
    {
        if (!NamespacedId.isValidNamespace(owner))
            throw new ApiContractException(ApiContractException.Code.INVALID_OWNER,
                    owner, field,
                    "owner must match [a-z][a-z0-9_]{1,63} (a Forge mod id)",
                    "use the id of the mod that owns the content, e.g. 'examplepack'");
    }

    private static void requireCapability(String capability, String field)
    {
        if (capability == null || !capability.matches("[a-z][a-z0-9_.:-]{0,95}"))
            throw new ApiContractException(ApiContractException.Code.INVALID_DEFINITION,
                    capability, field,
                    "capability must match [a-z][a-z0-9_.:-]{0,95}",
                    "use a lower-case capability such as 'tick' or 'mymod:controlled'");
    }

    private static NamespacedId parseId(String raw, String field)
    {
        try
        {
            return NamespacedId.parse(raw);
        }
        catch (ApiContractException error)
        {
            throw new ApiContractException(error.code(), raw, field, error.reason(), error.remedy());
        }
    }

    private static void requirePackNamespace(NamespacedId id, String owner, String field)
    {
        if (!id.ownedBy(owner))
            throw new ApiContractException(ApiContractException.Code.INVALID_OWNER,
                    id.toString(), field,
                    "id namespace '" + id.namespace() + "' is not the pack owner '" + owner + "'",
                    "declare ids as '" + owner + ":<path>'; a pack may only own its own namespace");
    }

    private static ApiContractException duplicate(String field, NamespacedId id, String owner)
    {
        return new ApiContractException(ApiContractException.Code.DUPLICATE_ID,
                id.toString(), field,
                "already registered by owner '" + owner + "' or duplicated inside the pack",
                "choose a new id; existing registrations are never overwritten");
    }

    private static ApiContractException invalidPack(String field, String reason, String remedy)
    {
        return new ApiContractException(ApiContractException.Code.INVALID_PACK,
                field, field, reason, remedy);
    }

    private static Path resolveInside(Path base, String relative, String field)
    {
        if (relative == null || relative.isBlank())
            throw invalidPack(field, "path must not be blank", "declare a relative path inside the pack");
        Path path;
        try
        {
            path = Path.of(relative);
        }
        catch (InvalidPathException error)
        {
            throw invalidPack(field, "path is invalid: " + error.getMessage(),
                    "use a relative path without control characters");
        }
        if (path.isAbsolute())
            throw invalidPack(field, "path must be relative to the pack directory",
                    "use a relative path such as substances.json");
        Path resolved = base.resolve(path).normalize();
        if (!resolved.startsWith(base))
            throw invalidPack(field, "path escapes the pack directory: " + relative,
                    "use a relative path without '..' segments");
        return resolved;
    }

    private static JsonElement readJson(Path path, String field)
    {
        String text;
        try
        {
            text = Files.readString(path, StandardCharsets.UTF_8);
        }
        catch (IOException error)
        {
            throw new ApiContractException(ApiContractException.Code.IO_FAILURE,
                    path.toString(), field, "cannot read file: " + error.getMessage(),
                    "check that the pack is complete and readable");
        }
        try
        {
            JsonElement root = JsonParser.parseString(text);
            if (root == null || root.isJsonNull())
                throw invalidPack(field, "file is empty", "provide a valid JSON document");
            return root;
        }
        catch (RuntimeException error)
        {
            if (error instanceof ApiContractException contract) throw contract;
            throw invalidPack(field, "invalid JSON: " + error.getMessage(),
                    "fix the JSON syntax");
        }
    }

    private static JsonObject readObject(Path path, String field)
    {
        JsonElement root = readJson(path, field);
        if (!root.isJsonObject())
            throw invalidPack(field, "root must be a JSON object",
                    "wrap the document in a JSON object");
        return root.getAsJsonObject();
    }

    /**
     * Returns the declared entry array. Both a bare array and an object with
     * the named array are accepted, matching the existing content-pack files.
     */
    private static JsonArray entries(JsonElement root, String key, String where)
    {
        if (root.isJsonArray()) return root.getAsJsonArray();
        if (root.isJsonObject() && root.getAsJsonObject().has(key)
                && root.getAsJsonObject().get(key).isJsonArray())
            return root.getAsJsonObject().getAsJsonArray(key);
        throw invalidPack(where, "expected a JSON array or an object with a '" + key + "' array",
                "declare '" + key + "' as a JSON array");
    }

    private static List<String> contentStringList(JsonObject contentPack, String kind,
                                                  String contentPackName)
    {
        JsonElement contentElement = contentPack.get("content");
        if (contentElement == null || contentElement.isJsonNull()) return List.of();
        if (!contentElement.isJsonObject())
            throw invalidPack(contentPackName + ":content", "content must be a JSON object",
                    "declare {\"content\": {\"substances\": [...], \"reactions\": [...]}}");
        JsonObject content = contentElement.getAsJsonObject();
        return optionalStringList(content, kind, contentPackName + ":content");
    }

    private static JsonArray requireArray(JsonObject object, String key, String where)
    {
        JsonElement element = object.get(key);
        if (element == null || !element.isJsonArray())
            throw invalidPack(where + "." + key, "field '" + key + "' must be a JSON array",
                    "add a JSON array for '" + key + "'");
        return element.getAsJsonArray();
    }

    private static List<String> optionalStringList(JsonObject object, String key, String where)
    {
        if (!object.has(key) || object.get(key).isJsonNull()) return List.of();
        JsonArray array = requireArray(object, key, where);
        List<String> result = new ArrayList<>();
        for (int i = 0; i < array.size(); i++)
        {
            JsonElement element = array.get(i);
            if (!element.isJsonPrimitive() || !element.getAsJsonPrimitive().isString())
                throw invalidPack(where + "." + key + "[" + i + "]",
                        "entry must be a string", "use relative file paths as strings");
            result.add(element.getAsString());
        }
        return result;
    }

    private static String requireText(JsonObject object, String key, String where)
    {
        JsonElement element = object.get(key);
        if (element == null || element.isJsonNull() || !element.isJsonPrimitive()
                || !element.getAsJsonPrimitive().isString())
            throw invalidPack(where + "." + key, "field '" + key + "' must be a string",
                    "add a non-blank string for '" + key + "'");
        String value = element.getAsString();
        if (value.isBlank())
            throw invalidPack(where + "." + key, "field '" + key + "' must not be blank",
                    "add a non-blank string for '" + key + "'");
        return value;
    }

    private static String optionalText(JsonObject object, String key, String where)
    {
        JsonElement element = object.get(key);
        if (element == null || element.isJsonNull()) return null;
        if (!element.isJsonPrimitive() || !element.getAsJsonPrimitive().isString())
            throw invalidPack(where + "." + key, "field '" + key + "' must be a string",
                    "use a string for '" + key + "'");
        String value = element.getAsString();
        if (value.isBlank())
            throw invalidPack(where + "." + key, "field '" + key + "' must not be blank",
                    "use a non-blank string for '" + key + "'");
        return value;
    }

    private static int requireInt(JsonObject object, String key, String where)
    {
        JsonElement element = object.get(key);
        if (element == null || !element.isJsonPrimitive() || !element.getAsJsonPrimitive().isNumber())
            throw invalidPack(where + "." + key, "field '" + key + "' must be an integer",
                    "add an integer for '" + key + "'");
        try
        {
            return element.getAsInt();
        }
        catch (RuntimeException error)
        {
            throw invalidPack(where + "." + key, "field '" + key + "' must be an integer",
                    "add an integer for '" + key + "'");
        }
    }

    private static double requireDouble(JsonObject object, String key, String where)
    {
        JsonElement element = object.get(key);
        if (element == null || !element.isJsonPrimitive() || !element.getAsJsonPrimitive().isNumber())
            throw invalidPack(where + "." + key, "field '" + key + "' must be a number",
                    "add a finite number for '" + key + "'");
        try
        {
            return element.getAsDouble();
        }
        catch (RuntimeException error)
        {
            throw invalidPack(where + "." + key, "field '" + key + "' must be a number",
                    "add a finite number for '" + key + "'");
        }
    }

    private static boolean optionalBoolean(JsonObject object, String key, boolean fallback,
                                           String where)
    {
        JsonElement element = object.get(key);
        if (element == null || element.isJsonNull()) return fallback;
        if (!element.isJsonPrimitive() || !element.getAsJsonPrimitive().isBoolean())
            throw invalidPack(where + "." + key, "field '" + key + "' must be a boolean",
                    "use true or false for '" + key + "'");
        return element.getAsBoolean();
    }
}
