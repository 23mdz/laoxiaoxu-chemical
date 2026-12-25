/**
 * Minecraft-facing World Device SPI (ADR-001 D7, P4a contracts and P4b-1
 * runtime base).
 *
 * <p>This package is the contract layer of the world device SPI. It owns the
 * namespaced world-device id, the two-phase registry (declaration and binding
 * validation), the versioned NBT envelope and the action codec/envelope
 * contracts, plus the P4b-1 runtime base ({@link com.chemical.world.api.WorldDeviceBlock},
 * {@link com.chemical.world.api.WorldDeviceBlockEntity},
 * {@link com.chemical.world.api.WorldDeviceRuntime} and its transient context).
 * The base owns the server tick, lifecycle callbacks, exception isolation and
 * envelope persistence. The platform still does <em>not</em> register blocks,
 * items, block entities or menus, and does not send network packets; menus,
 * network actions and the minimal add-on example remain P4b-2.</p>
 *
 * <p>The base mod binds declared devices in common setup, after the Forge
 * registries freeze and before any world tick; add-ons declare their
 * descriptors during mod construction. A device whose binding fails stays
 * unavailable and never crashes the game.</p>
 *
 * <p>The older pure-Java {@code com.chemical.api.DeviceSpi} stays unchanged
 * and headless add-ons can keep using it. A world device may optionally bind
 * one registered {@code DeviceSpi} type through
 * {@link com.chemical.world.api.WorldDeviceSpi#deviceTypeId()}.</p>
 *
 * <h2>Dependency direction</h2>
 * <ul>
 *   <li>The public API and pure core packages must not depend on this
 *       package.</li>
 *   <li>This package may depend on Minecraft/Forge types and on
 *       {@code com.chemical.api}; it must not depend on Chemical's official
 *       content or client implementation packages.</li>
 *   <li>The registry, validation, binding-probe and action-codec classes are
 *       deliberately free of Minecraft/Forge imports so the ownership and
 *       binding rules run in a plain JUnit JVM. The Forge-specific binding
 *       adapter ({@link com.chemical.world.api.ForgeWorldDeviceBindingProbe})
 *       has no plain-JUnit coverage: it needs a bootstrapped, frozen Forge
 *       registry and is verified only in a real server context.</li>
 * </ul>
 */
package com.chemical.world.api;
