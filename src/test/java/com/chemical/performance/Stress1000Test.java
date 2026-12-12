package com.chemical.performance;

import com.chemical.api.Substance;
import com.chemical.api.SubstanceState;
import com.chemical.apparatus.network.ApparatusNetwork;
import com.chemical.apparatus.network.NetworkEdge;
import com.chemical.apparatus.network.NetworkNode;
import com.chemical.apparatus.network.NetworkPort;
import com.chemical.chemistry.SubstanceManager;
import com.chemical.container.IChemicalContainer;
import com.chemical.container.SimpleChemicalContainer;
import com.chemical.container.WaterTank;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.world.level.Level;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

import java.lang.management.GarbageCollectorMXBean;
import java.lang.management.ManagementFactory;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * V5.5 1000-device / 1000-pipe network stress probe (opt-in, evidence only).
 *
 * <p>Same measurement model as {@link Stress128Test}: the production
 * {@link ApparatusNetwork} data structure ({@code recomputeActive()} +
 * {@code tick()}), fake {@link NetworkNode}s, real
 * {@link SimpleChemicalContainer} / {@link WaterTank} buffers and the real
 * {@code FluidTransport} path. It does <b>not</b> run a Minecraft
 * {@code ServerLevel}: scheduler tick, unloaded-node scans, topology rebuild,
 * flowsheet fixed step and the block-entity workload are outside the measured
 * loop. The number is a lower bound for a real server tick, not an MSPT.</p>
 *
 * <p>Target scale: <b>1024 device nodes + 1024 pipe nodes</b>, matching the
 * V5.5 "1000+ devices" goal step. Structure per network: 16 components, each
 * a vessel + pump pair (32 device nodes), plus 32 pipe nodes (one inlet, two
 * pipes between components, one outlet) = 64 network nodes and 63 edges.
 * 32 such networks give 32 x 64 = 2048 network nodes, of which 1024 are
 * devices (512 vessels + 512 pumps) and 1024 are pipes; 512 components and
 * 2016 edges in total.</p>
 *
 * <p>Note on the requested "32 networks x 32 nodes": 32 x 32 nodes cannot
 * reach 1024 devices + 1024 pipes (it would only be 512 + 512). This probe
 * therefore resolves the layout to 32 networks x 32 <i>devices</i> + 32 pipes
 * per network, which is the only reading that satisfies all requested totals.
 * The 128-device probe used 8 networks x 16 devices + 16 pipes for the same
 * reason; per-network node count doubles (32 -&gt; 64), network count
 * quadruples (8 -&gt; 32), total node count grows 8x.</p>
 *
 * <p>Not part of the default suite (see the {@code excludeTestsMatching}
 * conditional in {@code build.gradle}). Run it explicitly with
 * {@code -Pstress1000}:</p>
 *
 * <pre>
 * .\gradlew.bat test --tests "com.chemical.performance.Stress1000Test" -Pstress1000
 * </pre>
 */
class Stress1000Test
{
    private static final int NETWORKS = 32;
    private static final int COMPONENTS_PER_NETWORK = 16;
    /** One vessel + one pump per component. */
    private static final int DEVICES_PER_NETWORK = COMPONENTS_PER_NETWORK * 2;
    /** Inlet (1) + two between components (15 x 2) + outlet (1). */
    private static final int PIPES_PER_NETWORK = 1 + (COMPONENTS_PER_NETWORK - 1) * 2 + 1;
    private static final int NODES_PER_NETWORK = DEVICES_PER_NETWORK + PIPES_PER_NETWORK;
    private static final int EDGES_PER_NETWORK = NODES_PER_NETWORK - 1;

    private static final int WARMUP_PASSES = 2400;
    private static final int SAMPLE_PASSES = 12000;

    /** {@code PipeBlockEntity.BUFFER_ML}. */
    private static final int PIPE_BUFFER_ML = 250;
    /**
     * Fake pumps are not {@code PumpBlockEntity}, so {@code ApparatusNetwork}
     * measures the hysteresis against the container capacity. Production uses
     * {@code PumpBlockEntity.PRIME_RESERVE_ML = 1000}, so a 1000 mL tank keeps
     * the same 0.4 fill rule (400 mL) and the same 50 mL/tick fallback budget.
     */
    private static final int PUMP_TANK_ML = 1000;
    /** {@code VesselBlockEntity} default container capacity. */
    private static final int VESSEL_ML = 500;
    private static final int Y = 64;
    private static final String WATER = "water";
    /**
     * Initial vessel charges per network, grams (= mL at density 1.0). With 16
     * components per network the pattern is applied twice, so each network
     * starts with 3100 g; pumps and pipes start empty.
     */
    private static final double[] VESSEL_CHARGE_G = {500, 300, 250, 200, 150, 100, 50, 0};

    private static final double MASS_TOLERANCE_G = 1.0e-4;

    private Stress1000Test()
    {
    }

    @BeforeAll
    static void registerWater()
    {
        if (SubstanceManager.get(WATER).isEmpty())
            SubstanceManager.register(new Substance(WATER, "H2O", "Water", "水",
                    SubstanceState.LIQUID, 0xFF3B6EA8, 1.0, 18.015, 0.0, 100.0, Set.of("solvent")));
    }

    /** Minimal node: a kind label plus the real production container class. */
    private static final class Device implements NetworkNode
    {
        private final BlockPos pos;
        private final String kind;
        private final SimpleChemicalContainer container;
        private int nodeTicks;

        Device(BlockPos pos, String kind, SimpleChemicalContainer container)
        {
            this.pos = pos;
            this.kind = kind;
            this.container = container;
        }

        double mass()
        {
            return container.getTotalMass();
        }

        @Override
        public BlockPos getNodePos()
        {
            return pos;
        }

        @Override
        public Level getNodeLevel()
        {
            return null;
        }

        @Override
        public String getNodeKind()
        {
            return kind;
        }

        @Override
        public List<NetworkPort> getPorts()
        {
            return List.of();
        }

        @Override
        public Map<String, String> getNodeState()
        {
            return Map.of();
        }

        @Override
        public boolean isNetworkActive()
        {
            return !container.isEmpty();
        }

        @Override
        public IChemicalContainer flowContainer()
        {
            return container;
        }

        @Override
        public void onNetworkTick(ApparatusNetwork network)
        {
            nodeTicks++;
        }
    }

    @Test
    void stress1000DevicesAnd1000Pipes()
    {
        List<ApparatusNetwork> networks = buildRig();
        int nodes = 0;
        int edges = 0;
        int vessels = 0;
        int pumps = 0;
        int pipes = 0;
        List<Device> devices = new ArrayList<>(NETWORKS * NODES_PER_NETWORK);
        for (ApparatusNetwork network : networks)
        {
            nodes += network.nodeCount();
            edges += network.edgeCount();
            for (NetworkNode node : network.nodes())
            {
                Device device = (Device) node;
                devices.add(device);
                switch (device.kind)
                {
                    case "vessel" -> vessels++;
                    case "pump" -> pumps++;
                    default -> pipes++;
                }
            }
        }
        int components = vessels;
        assertEquals(NETWORKS, networks.size(), "networks");
        assertEquals(NETWORKS * NODES_PER_NETWORK, nodes, "network nodes");
        assertEquals(NETWORKS * EDGES_PER_NETWORK, edges, "network edges");
        assertEquals(NETWORKS * DEVICES_PER_NETWORK, vessels + pumps, "device nodes");
        assertEquals(NETWORKS * PIPES_PER_NETWORK, pipes, "pipe nodes");
        assertEquals(NETWORKS * COMPONENTS_PER_NETWORK, components, "components");
        assertEquals(1024, vessels + pumps, "device nodes must be 1024");
        assertEquals(1024, pipes, "pipe nodes must be 1024");
        assertEquals(2048, nodes, "network nodes must be 2048");

        double[] initialMass = new double[networks.size()];
        for (int i = 0; i < networks.size(); i++)
            initialMass[i] = totalMass(networks.get(i));

        for (int pass = 0; pass < WARMUP_PASSES; pass++)
            tickPass(networks);

        double pumpMass = 0;
        for (Device device : devices)
            if ("pump".equals(device.kind))
                pumpMass += device.mass();
        assertTrue(pumpMass > 1.0,
                "the flow pass must move water into the pumps during warmup, got " + pumpMass + " g");

        System.gc();
        sleep(100);
        long heapBefore = usedHeapBytes();
        long allocationBefore = threadAllocatedBytes();
        long gcCollectionsBefore = gcCollections();
        long gcTimeBefore = gcTimeMillis();

        long[] samples = new long[SAMPLE_PASSES];
        for (int i = 0; i < SAMPLE_PASSES; i++)
        {
            long start = System.nanoTime();
            tickPass(networks);
            samples[i] = System.nanoTime() - start;
        }

        long allocationAfter = threadAllocatedBytes();
        long gcCollections = gcCollections() - gcCollectionsBefore;
        long gcTime = gcTimeMillis() - gcTimeBefore;
        long heapAfter = usedHeapBytes();
        System.gc();
        sleep(100);
        long heapRetained = usedHeapBytes();

        int ticks = WARMUP_PASSES + SAMPLE_PASSES;
        for (ApparatusNetwork network : networks)
            assertEquals(ticks, network.tickCount(), "ticks per network");
        for (Device device : devices)
            assertEquals(ticks, device.nodeTicks, "node ticks for " + device.kind + "@" + device.pos);

        double maxMassDrift = 0;
        double totalFinalMass = 0;
        for (int i = 0; i < networks.size(); i++)
        {
            double mass = totalMass(networks.get(i));
            totalFinalMass += mass;
            double drift = Math.abs(mass - initialMass[i]);
            if (drift > maxMassDrift) maxMassDrift = drift;
            assertTrue(Double.isFinite(mass), "network " + i + " mass is not finite");
        }

        int nonFiniteDevices = 0;
        int negativeDevices = 0;
        double totalDeviceMass = 0;
        for (Device device : devices)
        {
            double mass = device.mass();
            totalDeviceMass += mass;
            if (!Double.isFinite(mass)) nonFiniteDevices++;
            if (mass < -1.0e-9) negativeDevices++;
        }

        double[] micros = new double[samples.length];
        for (int i = 0; i < samples.length; i++)
            micros[i] = samples[i] / 1000.0;
        Arrays.sort(micros);

        double totalUs = 0;
        for (double sample : micros) totalUs += sample;
        double avgUs = totalUs / micros.length;
        double p50Us = percentile(micros, 0.50);
        double p95Us = percentile(micros, 0.95);
        double p99Us = percentile(micros, 0.99);
        double maxUs = micros[micros.length - 1];
        double avgPerNetworkUs = avgUs / NETWORKS;
        double p95PerNetworkUs = p95Us / NETWORKS;
        double p99PerNetworkUs = p99Us / NETWORKS;
        double allocationPassKiB = allocationBefore < 0
                ? -1.0
                : (allocationAfter - allocationBefore) / 1024.0 / SAMPLE_PASSES;
        double allocationNetworkTickBytes = allocationBefore < 0
                ? -1.0
                : (allocationAfter - allocationBefore) / (double) (SAMPLE_PASSES * NETWORKS);

        System.out.printf(Locale.ROOT,
                "[PERF-1000] env: java=%s vm=%s os=%s/%s cpus=%d maxHeap=%d MiB%n",
                System.getProperty("java.version"), System.getProperty("java.vm.name"),
                System.getProperty("os.name"), System.getProperty("os.arch"),
                Runtime.getRuntime().availableProcessors(),
                Runtime.getRuntime().maxMemory() / (1024L * 1024L));
        System.out.printf(Locale.ROOT,
                "[PERF-1000] structure: networks=%d nodes=%d (devices=%d pipes=%d) "
                        + "edges=%d components=%d%n",
                networks.size(), nodes, vessels + pumps, pipes, edges, components);
        System.out.printf(Locale.ROOT,
                "[PERF-1000] workload: warmup=%d passes samples=%d passes ticks/network=%d "
                        + "network-ticks=%d%n",
                WARMUP_PASSES, SAMPLE_PASSES, ticks, ticks * networks.size());
        System.out.printf(Locale.ROOT,
                "[PERF-1000] network phase: avg=%.4f ms P50=%.4f ms P95=%.4f ms "
                        + "P99=%.4f ms max=%.4f ms%n",
                avgUs / 1000.0, p50Us / 1000.0, p95Us / 1000.0, p99Us / 1000.0, maxUs / 1000.0);
        System.out.printf(Locale.ROOT,
                "[PERF-1000] per network: avg=%.2f us P95=%.2f us P99=%.2f us "
                        + "(budget 2000 us)%n",
                avgPerNetworkUs, p95PerNetworkUs, p99PerNetworkUs);
        System.out.printf(Locale.ROOT,
                "[PERF-1000] budget share: %.3f ms of a 50 ms server tick (%.2f%%), "
                        + "avg network %.2f%% of the 2000 us network budget%n",
                avgUs / 1000.0, avgUs / 1000.0 / 50.0 * 100.0, avgPerNetworkUs / 2000.0 * 100.0);
        System.out.printf(Locale.ROOT,
                "[PERF-1000] memory: allocation=%.2f KiB/pass (%.1f B/network-tick), "
                        + "heap before=%d MiB after=%d MiB retained=%d MiB, "
                        + "GC collections=%d (%d ms)%n",
                allocationPassKiB, allocationNetworkTickBytes,
                heapBefore / (1024L * 1024L), heapAfter / (1024L * 1024L),
                heapRetained / (1024L * 1024L), gcCollections, gcTime);
        System.out.printf(Locale.ROOT,
                "[PERF-1000] conservation: final=%.3f g device-mass=%.3f g "
                        + "max-network-drift=%.6f g non-finite=%d negative=%d%n",
                totalFinalMass, totalDeviceMass, maxMassDrift, nonFiniteDevices, negativeDevices);

        for (int i = 0; i < networks.size(); i++)
        {
            assertEquals(initialMass[i], totalMass(networks.get(i)), MASS_TOLERANCE_G,
                    "network " + i + " water mass must be conserved");
        }
        for (Device device : devices)
        {
            double mass = device.mass();
            assertFalse(Double.isNaN(mass) || Double.isInfinite(mass),
                    "non-finite mass in " + device.kind + "@" + device.pos);
            assertTrue(mass >= -1.0e-9, "negative mass in " + device.kind + "@" + device.pos);
        }
        assertEquals(0, nonFiniteDevices, "non-finite device masses");
        assertEquals(0, negativeDevices, "negative device masses");

        assertTrue(avgUs > 0.0, "the measured network phase must take time");
        assertTrue(Double.isFinite(avgUs), "average must be finite");
    }

    private static List<ApparatusNetwork> buildRig()
    {
        List<ApparatusNetwork> networks = new ArrayList<>(NETWORKS);
        for (int network = 0; network < NETWORKS; network++)
        {
            Map<BlockPos, NetworkNode> nodes = new LinkedHashMap<>();
            BlockPos[] pos = new BlockPos[NODES_PER_NETWORK];
            int vesselIndex = 0;
            for (int k = 0; k < NODES_PER_NETWORK; k++)
            {
                pos[k] = new BlockPos(k * 2, Y, network * 4);
                boolean pipe = k == 0 || k == NODES_PER_NETWORK - 1 || k % 4 == 3 || k % 4 == 0;
                if (pipe)
                {
                    nodes.put(pos[k], new Device(pos[k], "pipe", new SimpleChemicalContainer(PIPE_BUFFER_ML)));
                }
                else if (k % 4 == 1)
                {
                    SimpleChemicalContainer vessel = new SimpleChemicalContainer(VESSEL_ML);
                    double charge = VESSEL_CHARGE_G[vesselIndex++ % VESSEL_CHARGE_G.length];
                    if (charge > 0) vessel.insert(WATER, charge);
                    nodes.put(pos[k], new Device(pos[k], "vessel", vessel));
                }
                else
                {
                    nodes.put(pos[k], new Device(pos[k], "pump", new WaterTank(PUMP_TANK_ML)));
                }
            }

            Set<NetworkEdge> edges = new LinkedHashSet<>();
            for (int k = 0; k < NODES_PER_NETWORK - 1; k++)
                edges.add(NetworkEdge.of(pos[k], pos[k + 1], Direction.EAST, false));
            networks.add(new ApparatusNetwork(pos[0], nodes, edges));
        }
        return networks;
    }

    /** The scheduler's per-tick network phase, minus level-dependent guards. */
    private static void tickPass(List<ApparatusNetwork> networks)
    {
        for (ApparatusNetwork network : networks)
        {
            network.recomputeActive();
            if (network.active()) network.tick(null);
        }
    }

    private static double totalMass(ApparatusNetwork network)
    {
        double total = 0;
        for (NetworkNode node : network.nodes())
            total += ((Device) node).container.getTotalMass();
        return total;
    }

    private static double percentile(double[] sorted, double fraction)
    {
        int index = (int) Math.ceil(fraction * sorted.length) - 1;
        if (index < 0) index = 0;
        if (index >= sorted.length) index = sorted.length - 1;
        return sorted[index];
    }

    private static long usedHeapBytes()
    {
        Runtime runtime = Runtime.getRuntime();
        return runtime.totalMemory() - runtime.freeMemory();
    }

    private static long threadAllocatedBytes()
    {
        try
        {
            com.sun.management.ThreadMXBean bean =
                    (com.sun.management.ThreadMXBean) ManagementFactory.getThreadMXBean();
            return bean.getCurrentThreadAllocatedBytes();
        }
        catch (Throwable unavailable)
        {
            return -1L;
        }
    }

    private static long gcCollections()
    {
        long total = 0;
        for (GarbageCollectorMXBean bean : ManagementFactory.getGarbageCollectorMXBeans())
        {
            long count = bean.getCollectionCount();
            if (count > 0) total += count;
        }
        return total;
    }

    private static long gcTimeMillis()
    {
        long total = 0;
        for (GarbageCollectorMXBean bean : ManagementFactory.getGarbageCollectorMXBeans())
        {
            long time = bean.getCollectionTime();
            if (time > 0) total += time;
        }
        return total;
    }

    private static void sleep(long millis)
    {
        try
        {
            Thread.sleep(millis);
        }
        catch (InterruptedException e)
        {
            Thread.currentThread().interrupt();
        }
    }
}
