package com.chemical.telemetry;

import com.chemical.core.telemetry.TrendRecorder;
import com.chemical.network.ChemicalNetwork;
import net.minecraft.core.BlockPos;
import net.minecraft.resources.ResourceKey;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.level.Level;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.UUID;

/**
 * Server-side trend service: one recorder per subscribed device, sampled on the
 * server tick but stored only at the recorder interval (default 1 Hz, 600
 * samples = 10 min). Nothing is sampled unless a player (GUI) subscribes, so an
 * idle world pays no trend cost.
 *
 * <p>Wire protocol: the first subscription replays the existing window in
 * bounded chunks ({@value #MAX_SAMPLES_PER_PACKET} samples per packet, one
 * packet per tick); afterwards every new sample is pushed as an incremental
 * packet at most once per second. If a client stalls and falls more than
 * {@value #MAX_BACKLOG_SAMPLES} samples behind, the oldest samples are dropped
 * and the client receives the newest bounded window again (lossy by design,
 * documented in {@code docs/p3/p3.8-telemetry-pid.md}).</p>
 *
 * <p><b>Persistence policy:</b> trend history is deliberately <em>not</em>
 * persisted. Recorders live in memory, disappear when the last subscriber
 * leaves (or when the level unloads), and are never written to NBT or the save
 * file. Only the process controller's own recorder survives as long as the
 * controller block entity is loaded; it is recreated on load.</p>
 *
 * <p>All methods must be called from the server thread.</p>
 */
public final class TrendService
{
    /** One server tick in seconds (simulation time, no wall clock). */
    public static final double TICK_SECONDS = 0.05;
    /** How often the service samples subscribed devices (20 ticks = 1 Hz). */
    public static final int SAMPLE_INTERVAL_TICKS = 20;
    /** Samples per network packet (bounded payload). */
    public static final int MAX_SAMPLES_PER_PACKET = 200;
    /** Initial replay sends at most one packet per server tick. */
    public static final int MAX_INITIAL_PACKETS_PER_TICK = 1;
    /** Steady-state incremental packet spacing (20 ticks = 1 Hz). */
    public static final int INCREMENT_INTERVAL_TICKS = 20;
    /** A client further behind than this is re-synchronised to the newest window. */
    public static final int MAX_BACKLOG_SAMPLES = 400;

    /** Sends one trend packet; replaceable for headless tests / commands. */
    @FunctionalInterface
    public interface PacketSink
    {
        void send(ServerPlayer player, ChemicalNetwork.TrendDataS2C packet);
    }

    private static final Map<ResourceKey<Level>, TrendService> SERVICES = new HashMap<>();

    /** Per-level service, created lazily. */
    public static synchronized TrendService get(ServerLevel level)
    {
        return SERVICES.computeIfAbsent(level.dimension(), key -> new TrendService(level));
    }

    /** Ticks the service of that level, if one exists (called from the level tick hook). */
    public static synchronized void tick(ServerLevel level)
    {
        TrendService service = SERVICES.get(level.dimension());
        if (service != null) service.tick();
    }

    /** Drops all recorders/subscriptions of an unloaded level. */
    public static synchronized void unload(Level level)
    {
        if (level == null) return;
        SERVICES.remove(level.dimension());
    }

    /** Drops every per-level service (test isolation / server stop). */
    public static synchronized void unloadAll()
    {
        SERVICES.clear();
    }

    /** Every live service, e.g. for a save/logout hook. */
    public static synchronized java.util.Collection<TrendService> services()
    {
        return new ArrayList<>(SERVICES.values());
    }

    private final ServerLevel level;
    private final Map<BlockPos, Device> devices = new LinkedHashMap<>();
    private final Map<UUID, Subscription> subscriptions = new HashMap<>();
    private PacketSink sink = ChemicalNetwork::sendTrend;
    private long serviceTicks;
    private long packetsSent;

    private TrendService(ServerLevel level)
    {
        this.level = level;
    }

    // -------------------------------------------------------------- control ----

    /** Replaces the network sink (tests, future RCON/command dump). */
    public void setPacketSink(PacketSink sink)
    {
        this.sink = sink == null ? ChemicalNetwork::sendTrend : sink;
    }

    /**
     * Subscribes a player GUI to the device at {@code pos}.
     *
     * @return false when the block is not a trend-capable device
     */
    public boolean subscribe(ServerPlayer player, BlockPos pos)
    {
        if (player == null || pos == null) return false;
        TrendSource source = TrendSources.resolve(level, pos);
        if (source == null) return false;
        int channels = source.channelCount();
        if (channels < 1 || channels > TrendRecorder.MAX_CHANNELS) return false;
        unsubscribe(player);

        Device device = devices.get(pos);
        if (device == null)
        {
            device = new Device(pos, source);
            devices.put(pos, device);
        }
        else
        {
            device.refresh(source);
        }
        Subscription subscription = new Subscription(player, device);
        device.subscribers.put(player.getUUID(), subscription);
        subscriptions.put(player.getUUID(), subscription);
        return true;
    }

    /** Removes the player's subscription (menu closed / logout). */
    public void unsubscribe(ServerPlayer player)
    {
        if (player == null) return;
        Subscription subscription = subscriptions.remove(player.getUUID());
        if (subscription == null) return;
        subscription.device.subscribers.remove(player.getUUID());
        if (subscription.device.subscribers.isEmpty())
            devices.remove(subscription.device.pos);
    }

    public boolean isSubscribed(ServerPlayer player)
    {
        return player != null && subscriptions.containsKey(player.getUUID());
    }

    public int subscriberCount(BlockPos pos)
    {
        Device device = devices.get(pos);
        return device == null ? 0 : device.subscribers.size();
    }

    /** Recorder of a subscribed device, or {@code null} when nobody subscribes. */
    public TrendRecorder recorder(BlockPos pos)
    {
        Device device = devices.get(pos);
        return device == null ? null : device.recorder();
    }

    public int deviceCount()
    {
        return devices.size();
    }

    public long serviceTicks()
    {
        return serviceTicks;
    }

    public long packetsSent()
    {
        return packetsSent;
    }

    // ----------------------------------------------------------------- tick ----

    /** One server tick: sample due devices, then push bounded packets. */
    public void tick()
    {
        serviceTicks++;
        double simulationSeconds = serviceTicks * TICK_SECONDS;
        for (Device device : new ArrayList<>(devices.values()))
        {
            if (device.subscribers.isEmpty())
            {
                devices.remove(device.pos);
                continue;
            }
            if (device.source.history() == null)
                device.sampleIfDue(simulationSeconds);
        }
        for (Subscription subscription : new ArrayList<>(subscriptions.values()))
            subscription.pump();
    }

    // ------------------------------------------------------------- internals ----

    private final class Device
    {
        final BlockPos pos;
        TrendSource source;
        /** Service-owned recorder; null when the source owns its history. */
        final TrendRecorder ownedRecorder;
        final double[] scratch;
        final Map<UUID, Subscription> subscribers = new HashMap<>();

        Device(BlockPos pos, TrendSource source)
        {
            this.pos = pos;
            this.source = source;
            this.scratch = new double[source.channelCount()];
            this.ownedRecorder = source.history() == null
                    ? new TrendRecorder(source.channelCount()) : null;
        }

        void refresh(TrendSource newSource)
        {
            if (newSource.sourceId().equals(source.sourceId())
                    && newSource.channelCount() == source.channelCount())
            {
                source = newSource;
                return;
            }
            // the block changed kind under the same position: drop the old data
            source = newSource;
            if (ownedRecorder != null && ownedRecorder.channelCount() == newSource.channelCount())
                ownedRecorder.clear();
            java.util.Arrays.fill(scratch, 0.0);
        }

        TrendRecorder recorder()
        {
            TrendRecorder history = source.history();
            return history != null ? history : ownedRecorder;
        }

        void sampleIfDue(double simulationSeconds)
        {
            TrendRecorder recorder = recorder();
            if (recorder.isDue(simulationSeconds) == false) return;
            if (!source.sample(scratch)) return;
            for (double value : scratch)
                if (!Double.isFinite(value)) return;
            recorder.sample(simulationSeconds, scratch);
        }
    }

    private final class Subscription
    {
        final ServerPlayer player;
        final Device device;
        long cursor;
        boolean initializing;
        boolean resetSent;
        long lastSendTick = -INCREMENT_INTERVAL_TICKS;
        int packets;

        Subscription(ServerPlayer player, Device device)
        {
            this.player = player;
            this.device = device;
            TrendRecorder recorder = device.recorder();
            this.cursor = recorder.oldestSequence();
            this.initializing = recorder.nextSequence() > cursor;
        }

        void pump()
        {
            TrendRecorder recorder = device.recorder();
            if (initializing)
            {
                if (serviceTicks - lastSendTick < MAX_INITIAL_PACKETS_PER_TICK) return;
                int sent = send(initializing);
                if (sent <= 0 || cursor >= recorder.nextSequence())
                {
                    initializing = false;
                    cursor = Math.max(cursor, recorder.nextSequence());
                }
                return;
            }
            if (serviceTicks - lastSendTick < INCREMENT_INTERVAL_TICKS) return;
            long next = recorder.nextSequence();
            if (next <= cursor) return;
            if (next - cursor > MAX_BACKLOG_SAMPLES)
            {
                // lossy re-sync: the client gets a coherent newest window instead
                // of an unbounded stream after a stall
                cursor = next - MAX_SAMPLES_PER_PACKET;
            }
            send(false);
        }

        private int send(boolean initialBatch)
        {
            TrendRecorder recorder = device.recorder();
            long start = Math.max(cursor, recorder.oldestSequence());
            long available = recorder.nextSequence() - start;
            if (available <= 0) return 0;
            int count = (int) Math.min(MAX_SAMPLES_PER_PACKET, available);
            int channels = recorder.channelCount();
            double[][] channelValues = new double[channels][count];
            double[] times = new double[count];
            int copied = recorder.readSince(start, channelValues, times);
            if (copied <= 0) return 0;

            float[] offsets = new float[copied];
            float[] flat = new float[copied * channels];
            double base = times[0];
            for (int sample = 0; sample < copied; sample++)
            {
                offsets[sample] = (float) (times[sample] - base);
                for (int channel = 0; channel < channels; channel++)
                    flat[sample * channels + channel] = (float) channelValues[channel][sample];
            }
            boolean reset = !resetSent;
            resetSent = true;
            ChemicalNetwork.TrendDataS2C packet = new ChemicalNetwork.TrendDataS2C(
                    device.pos, device.source.sourceId(), channels,
                    (float) recorder.intervalSeconds(), start, copied, reset, base,
                    offsets, flat);
            cursor = start + copied;
            lastSendTick = serviceTicks;
            packets++;
            packetsSent++;
            sink.send(player, packet);
            return copied;
        }
    }
}
