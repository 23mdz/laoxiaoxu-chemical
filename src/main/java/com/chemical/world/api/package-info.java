/**
 * Minecraft-facing World Device SPI (ADR-001 D7, P4a).
 *
 * <p>This package is the contract layer of the world device SPI. It owns the
 * namespaced world-device id, the two-phase registry (declaration and binding
 * validation), the versioned NBT envelope and the action codec/envelope
 * contracts. It deliberately does <em>not</em> register blocks, items, block
 * entities or menus, does not tick devices and does not send network packets;
 * those runtime pieces are P4b.</p>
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
