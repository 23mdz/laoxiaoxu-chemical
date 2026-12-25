/**
 * Minecraft-facing World Device SPI (ADR-001 D7, P4a contracts, P4b-1
 * runtime base and P4b-2a menu helper).
 *
 * <p>This package is the contract layer of the world device SPI. It owns the
 * namespaced world-device id, the two-phase registry (declaration and binding
 * validation), the versioned NBT envelope and the action codec/envelope
 * contracts, plus the P4b-1 runtime base ({@link com.chemical.world.api.WorldDeviceBlock},
 * {@link com.chemical.world.api.WorldDeviceBlockEntity},
 * {@link com.chemical.world.api.WorldDeviceRuntime} and its transient context).
 * The base owns the server tick, lifecycle callbacks, exception isolation and
 * envelope persistence. {@link com.chemical.world.api.WorldDeviceMenus} adds
 * the P4b-2a menu path: it validates distance, {@code mayInteract}, online
 * state and device availability, opens an add-on-created menu and invokes
 * {@code onMenuOpened} only after a successful open. The add-on still registers
 * and owns its {@code MenuType} and client screen, and the platform still does
 * <em>not</em> register blocks, items, block entities or menus.</p>
 *
 * <p>The optional world-device action channel lives in
 * {@code com.chemical.world.network}
 * ({@link com.chemical.world.network.WorldDeviceActionNetwork}); it carries
 * bounded C2S action intents through the P4a envelope/codec checks and returns
 * only a minimal S2C acknowledgement/reject code. It deliberately does not
 * implement a full state broadcast or mirror, and the minimal add-on example
 * remains P4b-2.</p>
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
