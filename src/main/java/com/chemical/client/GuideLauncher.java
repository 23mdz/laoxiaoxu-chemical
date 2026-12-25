package com.chemical.client;

import com.chemical.content.ContentPackGuide;
import com.chemical.content.ContentPackRuntime;
import net.minecraft.client.Minecraft;

import java.util.ArrayList;
import java.util.List;

/**
 * Chooses the client guide entry point for the lab-manual item.
 *
 * <p>P2a (ADR-001 D3 without server-authoritative progress): the old
 * hard-coded {@link GuideScreen} is only the legacy fallback for an environment
 * that never declared a guide system. When guides are installed, a guide
 * picker (or the single guide directly) opens; when the guide system is
 * present but nothing is usable, a clear empty/error screen opens instead of
 * the old manual. Explicit disable signals from a manifest's
 * {@code disabled}/{@code removed} list matching a guide id also produce the
 * empty state, never the legacy screen.</p>
 *
 * <p>The runtime guide list is populated by the common content-pack load. P2b
 * (ADR-001 D6): when a current server has sent its hello, the server state and
 * its matching guide set (id/version/page count/digest) override the local
 * view; a protocol mismatch shows ERROR instead of falling back to the old
 * screen. Without the optional guide channel (old server/legacy environment)
 * the P2a local behavior and {@link GuideProgressStore} remain active. A
 * pending hello or channel-less peer therefore never blocks opening guides.</p>
 *
 * <p>P3b-5a: when the local control plane disables
 * {@code chemical_official}, an explicit official-content disable wins over a
 * legacy server fallback: the launcher resolves to EMPTY and never opens the
 * old hard-coded official manual. Gameplay content itself is not synchronized
 * between client and server (D1).</p>
 */
public final class GuideLauncher
{
    /** Id of the built-in lab-manual guide declared by the mod's content pack. */
    public static final String MANUAL_GUIDE_ID = "chemical_lab_manual";

    /** Client entry state subset of the ADR-001 D3 state machine (P2a). */
    public enum State
    {
        AVAILABLE,
        EMPTY,
        DISABLED,
        ERROR,
        LEGACY_FALLBACK
    }

    private GuideLauncher()
    {
    }

    /** Current state derived from the loaded content packs. */
    public static State state()
    {
        State override = GuideClientSync.stateOverride();
        if (override != null)
        {
            if (override == State.AVAILABLE)
                return availableGuides().isEmpty() ? State.EMPTY : State.AVAILABLE;
            // Explicit disable still wins over a legacy server fallback
            // (ADR-001 D3 supplement: an explicit disable must never fall back
            // to the old GuideScreen). Other server states and an AVAILABLE
            // server remain authoritative and are handled here/above.
            if (override == State.LEGACY_FALLBACK
                    && (!ContentPackRuntime.guideSystemEnabled()
                    || ContentPackRuntime.guideDisabledSignal()))
                return State.DISABLED;
            // P3b-5a: disabling the official pack also disables the old
            // hard-coded official manual; an explicit official-content disable
            // must never fall back to it (ADR-001 D1/D3 "not the old manual").
            if (override == State.LEGACY_FALLBACK
                    && ContentPackRuntime.officialContentDisabled())
                return State.EMPTY;
            return override;
        }
        // A local control-plane guide disable is explicit and wins over content
        // errors and the legacy fallback, but only when no server state is known.
        if (!ContentPackRuntime.guideSystemEnabled()) return State.DISABLED;
        List<ContentPackGuide> guides;
        try
        {
            guides = availableGuides();
        }
        catch (RuntimeException e)
        {
            return State.ERROR;
        }
        try
        {
            return resolve(guides, ContentPackRuntime.guideDeclared(),
                    ContentPackRuntime.guideDisabledSignal(),
                    ContentPackRuntime.guideRejected(),
                    ContentPackRuntime.guideSystemEnabled());
        }
        catch (RuntimeException e)
        {
            return guides.isEmpty() ? State.ERROR : State.AVAILABLE;
        }
    }

    /**
     * Pure resolver used by the screen chooser and headless tests: usable
     * guides win; otherwise an explicit disable signal, then a guide-partition
     * error, then a declared-but-empty guide system; only a completely
     * undeclared environment falls back to the legacy screen.
     */
    static State resolve(List<ContentPackGuide> usableGuides, boolean guideDeclared,
                         boolean guideDisabled, boolean guideError)
    {
        return resolve(usableGuides, guideDeclared, guideDisabled, guideError, true);
    }

    /**
     * P3a extension of the pure resolver: a control-plane
     * {@code guide.enabled=false} always resolves to DISABLED (explicit disable
     * wins over every other state and over the legacy fallback).
     */
    static State resolve(List<ContentPackGuide> usableGuides, boolean guideDeclared,
                         boolean guideDisabled, boolean guideError, boolean guideSystemEnabled)
    {
        if (!guideSystemEnabled) return State.DISABLED;
        if (usableGuides != null && !usableGuides.isEmpty()) return State.AVAILABLE;
        if (guideDisabled) return State.DISABLED;
        if (guideError) return State.ERROR;
        if (guideDeclared) return State.EMPTY;
        return State.LEGACY_FALLBACK;
    }

    /** All installed guides that can be displayed, in runtime order. */
    public static List<ContentPackGuide> availableGuides()
    {
        // P3a: once a server guide state is known, the server's guide set is
        // authoritative; local control-plane guide switches must not hide a
        // guide the server announced as AVAILABLE. P2b's hello/digest matching
        // still filters this list.
        List<ContentPackGuide> guides = GuideClientSync.stateOverride() != null
                ? ContentPackRuntime.guidesIgnoringControlPlane()
                : ContentPackRuntime.guides();
        if (guides == null || guides.isEmpty()) return List.of();
        List<ContentPackGuide> usable = new ArrayList<>();
        for (ContentPackGuide guide : guides)
            if (usable(guide) && GuideClientSync.isAvailable(guide)) usable.add(guide);
        return List.copyOf(usable);
    }

    /** Opens the best available guide screen from the lab-manual entry points. */
    public static void open()
    {
        State state = state();
        if (state == State.LEGACY_FALLBACK)
        {
            Minecraft.getInstance().setScreen(new GuideScreen());
            return;
        }
        if (state == State.AVAILABLE)
        {
            List<ContentPackGuide> guides;
            try
            {
                guides = availableGuides();
            }
            catch (RuntimeException e)
            {
                Minecraft.getInstance().setScreen(new GuideEmptyScreen(State.ERROR));
                return;
            }
            if (guides.size() == 1)
            {
                Minecraft.getInstance().setScreen(new ContentGuideScreen(guides.get(0)));
                return;
            }
            if (!guides.isEmpty())
            {
                Minecraft.getInstance().setScreen(new GuidePickerScreen(guides));
                return;
            }
            Minecraft.getInstance().setScreen(new GuideEmptyScreen(State.EMPTY));
            return;
        }
        Minecraft.getInstance().setScreen(new GuideEmptyScreen(state));
    }

    /**
     * Picks the built-in manual guide when present, otherwise the first usable
     * guide; returns null when the list has no usable guide. Kept for callers
     * that open one selected guide; the picker is used whenever more than one
     * guide is installed so the built-in manual never shadows third-party
     * guides.
     */
    static ContentPackGuide chooseGuide(List<ContentPackGuide> guides)
    {
        if (guides == null || guides.isEmpty()) return null;
        for (ContentPackGuide guide : guides)
            if (guide != null && MANUAL_GUIDE_ID.equals(guide.id()) && usable(guide))
                return guide;
        for (ContentPackGuide guide : guides)
            if (usable(guide)) return guide;
        return null;
    }

    private static boolean usable(ContentPackGuide guide)
    {
        if (guide == null || guide.chapters().isEmpty()) return false;
        for (ContentPackGuide.Chapter chapter : guide.chapters())
        {
            if (chapter.pages().isEmpty()) return false;
            for (ContentPackGuide.Page page : chapter.pages())
                if (page.lineKeys().isEmpty()) return false;
        }
        return true;
    }
}
