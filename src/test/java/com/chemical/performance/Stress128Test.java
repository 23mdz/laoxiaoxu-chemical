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
 * V5.5 128-device / 128-pipe network stress probe (opt-in, evidence only).
 *
 * <p>This is <b>not</b> a full server-tick benchmark and it is not part of the
 * default suite (see the conditional {@code excludeTestsMatching} in
 * {@code build.gradle}). Run it explicitly:</p>
 *
 * <pre>
 * .\gradlew.bat test --tests "com.chemical.performance.Stress128Test" -Pstress128
 * </pre>
 *
 * <p>Measured workload: the production {@link ApparatusNetwork} data structure
 * ({@code recomputeActive()} + {@code tick()}), built from fake
 * {@link NetworkNode}s, with the real {@link SimpleChemicalContainer} /
 * {@link WaterTank} buffers and the real {@code FluidTransport} path. It does
 * <b>not</b> run a Minecraft {@code ServerLevel}: {@code NetworkScheduler.tick},
 * {@code hasUnloadedNodes}, {@code stillValid}, topology rebuild,
 * {@code FlowsheetScheduler} and the node block-entity workload are outside the
 * measured loop. The network phase is therefore a lower bound for a real tick,
 * not an MSPT number.</p>
 *
 * <p>Structure per line: 8 components, each a vessel + pump pair (16 device
 * nodes), plus 16 pipe nodes: one inlet pipe, two pipes between components and
 * one outlet pipe. 8 lines give 128 device nodes + 128 pipe nodes = 256 network
 * nodes, 64 components and 31 edges per line (248 total). Node count matches
 * the repository's own definition (pipes are network nodes, compare
 * {@code NetworkSelfTest.scaleBudget}).</p>
 */
class Stress128Test
{
    private static final int LINES = 8;
    private static final int COMPONENTS_PER_LINE = 8;
    /** One vessel + one pump per component. */
    private static final int DEVICES_PER_LINE = COMPONENTS_PER_LINE * 2;
    /** Inlet (1) + two between components (7 x 2) + outlet (1). */
    private static final int PIPES_PER_LINE = 1 + (COMPONENTS_PER_LINE - 1) * 2 + 1;
    private static final int NODES_PER_LINE = DEVICES_PER_LINE + PIPES_PER_LINE;
    private static final int EDGES_PER_LINE = NODES_PER_LINE - 1;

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
    /** Initial vessel charges per line, grams (= mL at density 1.0). */
    private static final double[] VESSEL_CHARGE_G = {500, 300, 250, 200, 150, 100, 50, 0};

    private static final double MASS_TOLERANCE_G = 1.0e-4;

    private Stress128Test()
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
    void stress128DevicesAnd128Pipes()
    {
        List<ApparatusNetwork> networks = buildRig();
        int nodes = 0;
        int edges = 0;
        int vessels = 0;
        int pumps = 0;
        int pipes = 0;
        List<Device> devices = new ArrayList<>(LINES * NODES_PER_LINE);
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
        assertEquals(LINES, networks.size(), "networks");
        assertEquals(LINES * NODES_PER_LINE, nodes, "network nodes");
        assertEquals(LINES * EDGES_PER_LINE, edges, "network edges");
        assertEquals(LINES * DEVICES_PER_LINE, vessels + pumps, "device nodes");
        assertEquals(LINES * PIPES_PER_LINE, pipes, "pipe nodes");
        assertEquals(LINES * COMPONENTS_PER_LINE, components, "components");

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

        for (int i = 0; i < networks.size(); i++)
        {
            double mass = totalMass(networks.get(i));
            assertTrue(Double.isFinite(mass), "network " + i + " mass is not finite");
            assertEquals(initialMass[i], mass, MASS_TOLERANCE_G,
                    "network " + i + " water mass must be conserved");
        }
        for (Device device : devices)
        {
            double mass = device.mass();
            assertFalse(Double.isNaN(mass) || Double.isInfinite(mass),
                    "non-finite mass in " + device.kind + "@" + device.pos);
            assertTrue(mass >= -1.0e-9, "negative mass in " + device.kind + "@" + device.pos);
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
        double avgPerNetworkUs = avgUs / LINES;
        double p95PerNetworkUs = p95Us / LINES;
        double p99PerNetworkUs = p99Us / LINES;
        double allocationPassKiB = allocationBefore < 0
                ? -1.0
                : (allocationAfter - allocationBefore) / 1024.0 / SAMPLE_PASSES;
        double allocationNetworkTickBytes = allocationBefore < 0
                ? -1.0
                : (allocationAfter - allocationBefore) / (double) (SAMPLE_PASSES * LINES);

        System.out.printf(Locale.ROOT,
                "[stress-128] env: java=%s vm=%s os=%s/%s cpus=%d maxHeap=%d MiB%n",
                System.getProperty("java.version"), System.getProperty("java.vm.name"),
                System.getProperty("os.name"), System.getProperty("os.arch"),
                Runtime.getRuntime().availableProcessors(),
                Runtime.getRuntime().maxMemory() / (1024L * 1024L));
        System.out.printf(Locale.ROOT,
                "[stress-128] structure: networks=%d nodes=%d (devices=%d pipes=%d) edges=%d components=%d%n",
                networks.size(), nodes, vessels + pumps, pipes, edges, components);
        System.out.printf(Locale.ROOT,
                "[stress-128] workload: warmup=%d passes samples=%d passes ticks/network=%d network-ticks=%d%n",
                WARMUP_PASSES, SAMPLE_PASSES, ticks, ticks * networks.size());
        System.out.printf(Locale.ROOT,
                "[PERF] stress-128 network phase: avg=%.4f ms P50=%.4f ms P95=%.4f ms P99=%.4f ms max=%.4f ms%n",
                avgUs / 1000.0, p50Us / 1000.0, p95Us / 1000.0, p99Us / 1000.0, maxUs / 1000.0);
        System.out.printf(Locale.ROOT,
                "[PERF] stress-128 per network: avg=%.2f us P95=%.2f us P99=%.2f us (budget 2000 us)%n",
                avgPerNetworkUs, p95PerNetworkUs, p99PerNetworkUs);
        System.out.printf(Locale.ROOT,
                "[PERF] stress-128 budget share: %.3f ms of a 50 ms server tick (%.2f%%), "
                        + "avg network %.2f%% of the 2000 us network budget%n",
                avgUs / 1000.0, avgUs / 1000.0 / 50.0 * 100.0, avgPerNetworkUs / 2000.0 * 100.0);
        System.out.printf(Locale.ROOT,
                "[PERF] stress-128 memory: allocation=%.2f KiB/pass (%.1f B/network-tick), "
                        + "heap before=%d MiB after=%d MiB retained=%d MiB, GC collections=%d (%d ms)%n",
                allocationPassKiB, allocationNetworkTickBytes,
                heapBefore / (1024L * 1024L), heapAfter / (1024L * 1024L),
                heapRetained / (1024L * 1024L), gcCollections, gcTime);

        assertTrue(avgUs > 0.0, "the measured network phase must take time");
        assertTrue(Double.isFinite(avgUs), "average must be finite");
    }

    private static List<ApparatusNetwork> buildRig()
    {
        List<ApparatusNetwork> networks = new ArrayList<>(LINES);
        for (int line = 0; line < LINES; line++)
        {
            Map<BlockPos, NetworkNode> nodes = new LinkedHashMap<>();
            BlockPos[] pos = new BlockPos[NODES_PER_LINE];
            int vesselIndex = 0;
            for (int k = 0; k < NODES_PER_LINE; k++)
            {
                pos[k] = new BlockPos(k * 2, Y, line * 4);
                boolean pipe = k == 0 || k == NODES_PER_LINE - 1 || k % 4 == 3 || k % 4 == 0;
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
            for (int k = 0; k < NODES_PER_LINE - 1; k++)
                edges.add(NetworkEdge.of(pos[k], pos[k + 1], Direction.EAST, false));
            networks.add(new ApparatusNetwork(pos[0], nodes, edges));
        }
        return networks;
    }

    /** The scheduler's per-tick network phase, minus the level-dependent guards. */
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
