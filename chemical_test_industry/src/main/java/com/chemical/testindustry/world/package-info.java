/**
 * Minimal third-party World Device SPI example of the independent
 * {@code chemical_test_industry} addon (ADR-001 D7, P4b-2b).
 *
 * <p>The example path is:</p>
 * <ul>
 *   <li>{@link com.chemical.testindustry.world.WorldDeviceExample}: ids,
 *       descriptor built from the addon's own Forge {@code RegistryObject}s and
 *       the idempotent declaration called during mod construction;</li>
 *   <li>{@link com.chemical.testindustry.world.WorldDeviceExampleBlock} and
 *       {@link com.chemical.testindustry.world.WorldDeviceExampleBlockEntity}:
 *       the addon's own block and block entity, extending the platform
 *       {@code WorldDeviceBlock} and {@code WorldDeviceBlockEntity};</li>
 *   <li>{@link com.chemical.testindustry.world.WorldDeviceExampleRuntime}: the
 *       add-on business callbacks (tick, save/load, action, menu-opened);</li>
 *   <li>{@link com.chemical.testindustry.world.WorldDeviceExampleActionCodec}:
 *       the one-byte {@code chemical_test_industry:set_level} action;</li>
 *   <li>{@link com.chemical.testindustry.world.WorldDeviceExampleMenu} and the
 *       client screen in {@code com.chemical.testindustry.client}: the
 *       addon-owned menu type/screen, opened through the platform menu helper.</li>
 * </ul>
 *
 * <p>All Forge objects are registered by the addon's own
 * {@code DeferredRegister}s in {@code TestIndustryRegistries}; the platform
 * only validates and binds the declared ids. Headless JUnit covers the logic
 * with a fake registry probe; the real Forge registration/binding/placement
 * path is the {@code -Ptestindustry} dev-server smoke in
 * {@code TestIndustrySmoke}, not the JUnit suite.</p>
 */
package com.chemical.testindustry.world;
