package com.chemical.world.api;

import com.chemical.api.NamespacedId;

/**
 * Read-only probe used by the binding phase ({@link WorldDeviceRegistry#bind}).
 *
 * <p>Implementations answer questions about the frozen Forge registries; they
 * must not register, mutate or create anything. The pure registry only uses
 * the methods below, so binding failure isolation can be tested with a fake
 * probe. The Forge implementation is
 * {@link ForgeWorldDeviceBindingProbe}.</p>
 */
public interface WorldDeviceBindingProbe
{
    /** True when the block key exists in the frozen block registry. */
    boolean blockExists(NamespacedId block);

    /** True when the item key exists in the frozen item registry. */
    boolean itemExists(NamespacedId item);

    /** True when the block entity type key exists. */
    boolean blockEntityTypeExists(NamespacedId blockEntityType);

    /** True when the menu type key exists. */
    boolean menuTypeExists(NamespacedId menu);

    /**
     * True when the given block entity type is valid for the given block, i.e.
     * the block entity type was created with that block. This is the binding
     * relation between the block and its block entity.
     */
    boolean blockEntityTypeSupportsBlock(NamespacedId blockEntityType, NamespacedId block);

    /** True when the owning mod is loaded; defaults to true for pure fakes. */
    default boolean ownerLoaded(String owner)
    {
        return true;
    }
}
