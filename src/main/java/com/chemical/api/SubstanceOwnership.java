package com.chemical.api;

import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;

/**
 * B-type ownership contract for substances (task 17-01): the registrant owns
 * the base definition, other mods may only extend it by explicit declaration,
 * and no operation silently overwrites or deletes somebody else's content.
 *
 * <h2>Rules</h2>
 * <ul>
 *   <li><b>Own namespace.</b> A base {@link Definition} needs a
 *       {@link NamespacedId}; its {@code owner} must be that id's namespace,
 *       otherwise construction fails with {@code INVALID_OWNER} and the
 *       definition never enters a registry. A mod therefore cannot even
 *       describe a base definition in another mod's namespace.</li>
 *   <li><b>No silent overwrite.</b> {@link Registry#register(Definition)}
 *       rejects an id that already exists with
 *       {@link ApiContractException.Code#DUPLICATE_ID}; the existing
 *       definition stays untouched.</li>
 *   <li><b>Only the owner mutates.</b> {@link Registry#update} and
 *       {@link Registry#remove} require the owning namespace. A different
 *       requester fails with {@code NOT_OWNED} and the base stays intact.</li>
 *   <li><b>Explicit extension.</b> Another mod adds attributes through
 *       {@link Registry#extend}: it names the existing base id and provides
 *       only attribute keys that are absent from the base and from every other
 *       extension. Writing an existing base key fails with
 *       {@code IMMUTABLE_BASE}; writing a key owned by another extension (or
 *       repeating your own) fails with {@code EXTENSION_CONFLICT}. The
 *       effective view is base attributes plus every extension.</li>
 *   <li><b>Unknown targets.</b> Updating, removing, extending or querying an
 *       unregistered id fails with {@code UNKNOWN_ID} and names the id; no
 *       placeholder definition is fabricated.</li>
 *   <li><b>Reserved built-ins.</b> The shipped 208 substances are owned by
 *       the base mod ({@code chemical}) and are pre-registered by
 *       {@link ChemicalApi}; the public {@link Registry#register(Definition)}
 *       rejects every {@code chemical:*} definition, because that namespace is
 *       reserved and owning a string is not proof of being the base mod. Other
 *       mods add attributes to a built-in only through the explicit
 *       {@link Registry#extend} path (for example
 *       {@code SubstanceOwnership.extend("chemical:water", "examplepack", ...)}).
 *       Built-in definitions are not imported from the JSON catalog by this
 *       class; the catalog stays the gameplay source of truth.</li>
 * </ul>
 *
 * <p>The registry is a contract layer: it records ownership and attribute
 * declarations, not Minecraft registries. The same id should be registered in
 * the game's runtime table through the public content-pack or runtime path;
 * the example in {@code design-docs/系统设计/V17-L3-开发者指南.md} shows both
 * steps. All methods are safe for concurrent use and return immutable
 * snapshots.</p>
 */
public final class SubstanceOwnership
{
    private SubstanceOwnership()
    {
    }

    /**
     * Explicitly extends a built-in or add-on definition in the shared
     * {@link ChemicalApi#substances()} registry.
     *
     * <p>This is the documented entry point for adding attributes to a
     * Chemical-owned id such as {@code chemical:water} without registering a
     * base definition (which is reserved to the base mod):</p>
     *
     * <pre>{@code
     * SubstanceOwnership.extend("chemical:water", "examplepack",
     *         Map.of("examplepack_grade", "reagent"));
     * }</pre>
     *
     * @param id         existing base id in {@code namespace:path} form
     * @param extender   mod id declaring the extension
     * @param attributes new attribute keys and non-blank values
     * @return the extension stored for {@code extender}
     * @throws ApiContractException {@code UNKNOWN_ID} for an absent base,
     *                              {@code IMMUTABLE_BASE} /
     *                              {@code EXTENSION_CONFLICT} for a rejected
     *                              attribute
     */
    public static Extension extend(String id, String extender, Map<String, String> attributes)
    {
        return ChemicalApi.substances().extend(NamespacedId.parse(id), extender, attributes);
    }

    /**
     * Base definition owned by the namespace in its id.
     *
     * @param id         namespaced substance id; namespace must equal owner
     * @param owner      mod id of the registrant
     * @param attributes base attributes, e.g. {@code formula}, {@code state};
     *                   keys are lower-case and values must not be blank
     */
    public record Definition(NamespacedId id, String owner, Map<String, String> attributes)
    {
        public Definition
        {
            if (id == null)
                throw new ApiContractException(ApiContractException.Code.INVALID_ID,
                        "<null>", "substance.id", "a base definition needs a namespaced id",
                        "use namespace:path, e.g. 'examplepack:demo_coolant'");
            ApiChecks.requireOwner(owner, "substance.owner");
            if (!id.ownedBy(owner))
                throw new ApiContractException(ApiContractException.Code.INVALID_OWNER,
                        id.toString(), "substance.owner",
                        "owner '" + owner + "' does not own namespace '" + id.namespace() + "'",
                        "register under the id '" + owner + ":<path>'; a mod may only own its own namespace");
            attributes = copyAttributes(attributes, "substance.attributes");
        }

        /** Convenience constructor that parses {@code id}. */
        public static Definition of(String id, String owner, Map<String, String> attributes)
        {
            return new Definition(NamespacedId.parse(id), owner, attributes);
        }

        /** One base attribute, or {@code null} when absent. */
        public String attribute(String key)
        {
            return attributes.get(key);
        }
    }

    /**
     * One mod's explicit extension of an existing base definition.
     *
     * @param owner      mod id that declared the extension
     * @param attributes attribute keys that do not exist in the base
     */
    public record Extension(String owner, Map<String, String> attributes)
    {
        public Extension
        {
            ApiChecks.requireOwner(owner, "substance.extension.owner");
            attributes = copyAttributes(attributes, "substance.extension.attributes");
        }
    }

    private static Map<String, String> copyAttributes(Map<String, String> attributes, String field)
    {
        if (attributes == null) return Map.of();
        Map<String, String> copy = new LinkedHashMap<>();
        for (Map.Entry<String, String> entry : attributes.entrySet())
        {
            ApiChecks.requireAttribute(entry.getKey(), entry.getValue(),
                    field + "." + (entry.getKey() == null ? "<null>" : entry.getKey()));
            copy.put(entry.getKey(), entry.getValue());
        }
        return Collections.unmodifiableMap(copy);
    }

    /**
     * Ownership registry for substances.
     *
     * <p>Create a private instance for tests or use the shared instance through
     * {@link ChemicalApi#substances()}. Registration order is preserved and all
     * read methods return immutable snapshots.</p>
     */
    public static final class Registry
    {
        private final Map<NamespacedId, Definition> definitions = new LinkedHashMap<>();
        private final Map<NamespacedId, Map<String, Extension>> extensions = new LinkedHashMap<>();

        /**
         * Registers a base definition. An existing id is never overwritten.
         *
         * @throws ApiContractException {@code DUPLICATE_ID} when the id already
         *                              exists; {@code INVALID_DEFINITION} for
         *                              a null definition
         */
        public synchronized Definition register(Definition definition)
        {
            if (definition == null)
                throw new ApiContractException(ApiContractException.Code.INVALID_DEFINITION,
                        "<null>", "substance.definition", "definition must not be null",
                        "pass a SubstanceOwnership.Definition");
            if (ChemicalApi.OWNER.equals(definition.owner()))
                throw new ApiContractException(ApiContractException.Code.NOT_OWNED,
                        definition.id().toString(), "substance.id",
                        "namespace '" + ChemicalApi.OWNER + "' is reserved to the base mod;"
                                + " add-ons cannot register a base definition there",
                        "use extend(...) to add attributes to a built-in id,"
                                + " or register under your own namespace");
            return registerInternal(definition);
        }

        /**
         * Registers a built-in base definition. Package-private: only the
         * base mod's {@link ChemicalApi} bootstrap can call it, which is what
         * makes the {@code chemical} reservation enforceable from the public
         * API.
         */
        synchronized Definition registerBuiltin(Definition definition)
        {
            if (definition == null)
                throw new ApiContractException(ApiContractException.Code.INVALID_DEFINITION,
                        "<null>", "substance.definition", "definition must not be null",
                        "pass a SubstanceOwnership.Definition");
            return registerInternal(definition);
        }

        private Definition registerInternal(Definition definition)
        {
            Definition existing = definitions.get(definition.id());
            if (existing != null)
                throw new ApiContractException(ApiContractException.Code.DUPLICATE_ID,
                        definition.id().toString(), "substance.id",
                        "already registered by owner '" + existing.owner()
                                + "'; registrations never overwrite",
                        "choose a new id or reuse the registered definition; the existing base is unchanged");
            definitions.put(definition.id(), definition);
            extensions.put(definition.id(), new LinkedHashMap<>());
            return definition;
        }

        /**
         * Replaces the base attributes of an id. Only the owning namespace may
         * call this; other requesters fail with {@code NOT_OWNED}.
         *
         * <p>An update may not introduce a key that an existing extension
         * already claims ({@code EXTENSION_CONFLICT}); that would silently
         * shadow another mod's explicit extension.</p>
         */
        public synchronized Definition update(NamespacedId id, String requester,
                                             Map<String, String> attributes)
        {
            Definition current = require(id);
            requireOwner(current, requester, "update");
            Definition updated = new Definition(id, current.owner(), attributes);
            for (Extension extension : extensions.get(id).values())
                for (String key : updated.attributes().keySet())
                    if (extension.attributes().containsKey(key))
                        throw new ApiContractException(ApiContractException.Code.EXTENSION_CONFLICT,
                                id.toString(), "substance.attributes." + key,
                                "key '" + key + "' is already claimed by extension of '"
                                        + extension.owner() + "'",
                                "do not redefine extension keys in the base; extend or update the extension instead");
            definitions.put(id, updated);
            return updated;
        }

        /**
         * Removes a base definition and its extensions. Only the owning
         * namespace may call this; other requesters fail with
         * {@code NOT_OWNED}.
         *
         * @return the removed definition
         */
        public synchronized Definition remove(NamespacedId id, String requester)
        {
            Definition current = require(id);
            requireOwner(current, requester, "remove");
            definitions.remove(id);
            extensions.remove(id);
            return current;
        }

        /**
         * Explicitly extends an existing base definition with new attributes.
         *
         * <p>The extender may be the base owner or any other valid mod id; it
         * can never overwrite a base key ({@code IMMUTABLE_BASE}) or a key
         * already claimed by an extension ({@code EXTENSION_CONFLICT}). An
         * empty extension is rejected.</p>
         *
         * @param id         existing base id
         * @param extender   mod id declaring the extension
         * @param attributes new attribute keys and non-blank values
         * @return the extension stored for {@code extender}
         */
        public synchronized Extension extend(NamespacedId id, String extender,
                                            Map<String, String> attributes)
        {
            Definition base = require(id);
            ApiChecks.requireOwner(extender, "substance.extension.owner");
            Map<String, String> clean = copyAttributes(attributes, "substance.extension.attributes");
            if (clean.isEmpty())
                throw new ApiContractException(ApiContractException.Code.INVALID_DEFINITION,
                        id.toString(), "substance.extension.attributes",
                        "an explicit extension must declare at least one attribute",
                        "pass the attributes you add, or do not call extend");
            Map<String, Extension> byOwner = extensions.get(id);
            for (Map.Entry<String, String> entry : clean.entrySet())
            {
                String key = entry.getKey();
                if (base.attributes().containsKey(key))
                    throw new ApiContractException(ApiContractException.Code.IMMUTABLE_BASE,
                            id.toString(), "substance.extension.attributes." + key,
                            "base definition of '" + base.owner() + "' already defines '" + key + "'",
                            "choose a new attribute key; base attributes are owned by '" + base.owner() + "'");
                for (Extension other : byOwner.values())
                    if (other.attributes().containsKey(key))
                        throw new ApiContractException(ApiContractException.Code.EXTENSION_CONFLICT,
                                id.toString(), "substance.extension.attributes." + key,
                                "key '" + key + "' is already claimed by extension of '" + other.owner() + "'",
                                "choose a different key or update the owning extension explicitly");
            }
            Map<String, String> merged = new LinkedHashMap<>();
            Extension previous = byOwner.get(extender);
            if (previous != null) merged.putAll(previous.attributes());
            merged.putAll(clean);
            Extension extension = new Extension(extender, merged);
            byOwner.put(extender, extension);
            return extension;
        }

        /**
         * String-id convenience overload of
         * {@link #extend(NamespacedId, String, Map)}; handy for extending
         * pre-registered built-ins from code or scripts.
         */
        public Extension extend(String id, String extender, Map<String, String> attributes)
        {
            return extend(NamespacedId.parse(id), extender, attributes);
        }

        /** Base definition by id, or empty when not registered. */
        public synchronized Optional<Definition> find(NamespacedId id)
        {
            return Optional.ofNullable(definitions.get(id));
        }

        /**
         * Base definition by id.
         *
         * @throws ApiContractException {@code UNKNOWN_ID} when absent
         */
        public synchronized Definition require(NamespacedId id)
        {
            Definition definition = id == null ? null : definitions.get(id);
            if (definition == null)
                throw new ApiContractException(ApiContractException.Code.UNKNOWN_ID,
                        String.valueOf(id), "substance.id", "no base definition is registered",
                        "register the base definition before referencing, updating or extending it");
            return definition;
        }

        /** One mod's extension of a base, or empty when it has none. */
        public synchronized Optional<Extension> extension(NamespacedId id, String owner)
        {
            require(id);
            return Optional.ofNullable(extensions.get(id).get(owner));
        }

        /** All extensions of a base in registration order; empty when none. */
        public synchronized List<Extension> extensions(NamespacedId id)
        {
            require(id);
            return List.copyOf(extensions.get(id).values());
        }

        /**
         * Base attributes plus every extension attribute, in base-first order.
         * Keys never collide because the contract rejects the conflicting
         * declaration.
         */
        public synchronized Map<String, String> effectiveAttributes(NamespacedId id)
        {
            Definition base = require(id);
            Map<String, String> merged = new LinkedHashMap<>(base.attributes());
            for (Extension extension : extensions.get(id).values())
                merged.putAll(extension.attributes());
            return Collections.unmodifiableMap(merged);
        }

        /** All base definitions in registration order; immutable. */
        public synchronized List<Definition> definitions()
        {
            return List.copyOf(new ArrayList<>(definitions.values()));
        }

        /** Number of registered base definitions. */
        public synchronized int size()
        {
            return definitions.size();
        }

        /** Clears every definition and extension; intended for tests/reload. */
        public synchronized void clear()
        {
            definitions.clear();
            extensions.clear();
        }

        private static void requireOwner(Definition base, String requester, String operation)
        {
            if (requester == null || !base.owner().equals(requester))
                throw new ApiContractException(ApiContractException.Code.NOT_OWNED,
                        base.id().toString(), "requester",
                        "substance is owned by '" + base.owner() + "' and '" + requester
                                + "' may not " + operation + " it",
                        "only '" + base.owner() + "' may " + operation
                                + "; use extend(...) to add attributes explicitly");
        }
    }
}
