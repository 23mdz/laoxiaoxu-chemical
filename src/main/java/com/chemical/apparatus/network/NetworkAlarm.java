package com.chemical.apparatus.network;

import net.minecraft.core.BlockPos;
import net.minecraft.core.particles.DustParticleOptions;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.sounds.SoundEvents;
import net.minecraft.sounds.SoundSource;
import org.joml.Vector3f;

import java.util.HashMap;
import java.util.Map;
import java.util.WeakHashMap;

/**
 * P2.6: visible failure state of an apparatus network. A network is in alarm
 * when any node reports a failed / throttled / invalid / non-converged status
 * through {@link NetworkNode#getNodeState()} - the flowsheet devices already
 * publish their diagnostic code there, so no extra state has to be stored.
 *
 * <p>The alarm feedback is server side: red dust above the vessel and a low
 * bass note. Both are throttled to one pulse per {@value #PULSE_INTERVAL_TICKS}
 * ticks so a permanently failing network cannot spam particles or audio.</p>
 *
 * <p>This class deliberately keeps Minecraft types out of its static fields:
 * {@link #isAlarm(ApparatusNetwork)} is exercised by a plain JUnit test that
 * runs without the game bootstrap.</p>
 */
public final class NetworkAlarm
{
    /** Status fragments that turn a node into an alarm source. */
    private static final String[] ALARM_MARKERS = {
            "FAILED", "THROTTLED", "INVALID", "NO_CONVERGENCE"
    };
    /** At most one pulse per position and second (20 ticks). */
    public static final int PULSE_INTERVAL_TICKS = 20;
    /** 0xFF0000: pure red. */
    private static final int ALARM_COLOR = 0xFF0000;
    /** Kept small: the pulse is a warning, not a firework. */
    private static final int PULSE_PARTICLES = 6;

    /** Last pulse game time per level and position (server thread only). */
    private static final Map<ServerLevel, Map<BlockPos, Long>> LAST_PULSE =
            new WeakHashMap<>();

    private NetworkAlarm()
    {
    }

    /** True when any node of {@code network} reports a failure status. */
    public static boolean isAlarm(ApparatusNetwork network)
    {
        if (network == null) return false;
        for (NetworkNode node : network.nodes())
        {
            if (node == null) continue;
            if (isAlarmState(node.getNodeState())) return true;
        }
        return false;
    }

    /** Map-level rule of {@link #isAlarm(ApparatusNetwork)}: any value hits a marker. */
    static boolean isAlarmState(Map<String, String> nodeState)
    {
        if (nodeState == null || nodeState.isEmpty()) return false;
        for (String value : nodeState.values())
        {
            if (value == null) continue;
            for (String marker : ALARM_MARKERS)
                if (value.contains(marker)) return true;
        }
        return false;
    }

    /**
     * Server-side alarm pulse: red dust and a low bass note. Called from the
     * vessel ticker; repeated calls within {@value #PULSE_INTERVAL_TICKS} ticks
     * for the same position are ignored.
     */
    public static void pulse(ServerLevel level, BlockPos pos)
    {
        if (level == null || pos == null) return;
        long now = level.getGameTime();
        synchronized (LAST_PULSE)
        {
            Map<BlockPos, Long> pulses = LAST_PULSE.computeIfAbsent(level, l -> new HashMap<>());
            Long last = pulses.get(pos);
            if (last != null && now - last < PULSE_INTERVAL_TICKS) return;
            pulses.put(pos.immutable(), now);
            // drop stale entries so long-lived worlds do not accumulate a map
            // entry for every vessel that ever alarmed
            if (pulses.size() > 64)
                pulses.entrySet().removeIf(entry -> now - entry.getValue() >= PULSE_INTERVAL_TICKS);
        }

        float red = ((ALARM_COLOR >> 16) & 0xFF) / 255.0F;
        float green = ((ALARM_COLOR >> 8) & 0xFF) / 255.0F;
        float blue = (ALARM_COLOR & 0xFF) / 255.0F;
        DustParticleOptions dust = new DustParticleOptions(new Vector3f(red, green, blue), 1.25F);
        level.sendParticles(dust,
                pos.getX() + 0.5, pos.getY() + 1.05, pos.getZ() + 0.5,
                PULSE_PARTICLES, 0.3, 0.15, 0.3, 0.0);
        // NOTE_BLOCK_BASS is the lowest vanilla note-block voice; a pitch below
        // 1.0 makes it read as an alarm rumble rather than a musical note
        level.playSound(null, pos, SoundEvents.NOTE_BLOCK_BASS.get(), SoundSource.BLOCKS, 0.9F, 0.6F);
    }
}
