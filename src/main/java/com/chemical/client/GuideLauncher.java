package com.chemical.client;

import com.chemical.content.ContentPackGuide;
import com.chemical.content.ContentPackRuntime;
import net.minecraft.client.Minecraft;

import java.util.List;

/**
 * Chooses the client guide screen for the existing lab-manual entry points.
 *
 * <p>When a usable content-pack guide is installed (the built-in
 * {@code chemical_lab_manual} is preferred, otherwise the first usable guide),
 * the data-driven {@link ContentGuideScreen} opens. Missing, empty, broken or
 * unreadable guide data falls back to the legacy hard-coded {@link GuideScreen}
 * so the manual and the rest of the game stay usable. The runtime guide list is
 * populated by the common content-pack load, so no client network sync is
 * needed.</p>
 */
public final class GuideLauncher
{
    /** Id of the built-in lab-manual guide declared by the mod's content pack. */
    public static final String MANUAL_GUIDE_ID = "chemical_lab_manual";

    private GuideLauncher()
    {
    }

    /** Opens the best available guide screen from the lab-manual entry points. */
    public static void open()
    {
        try
        {
            ContentPackGuide guide = chooseGuide(ContentPackRuntime.guides());
            if (guide != null)
            {
                Minecraft.getInstance().setScreen(new ContentGuideScreen(guide));
                return;
            }
        }
        catch (RuntimeException e)
        {
            // Broken guide data must never block the manual: use the legacy screen.
        }
        Minecraft.getInstance().setScreen(new GuideScreen());
    }

    /**
     * Picks the built-in manual guide when present, otherwise the first usable
     * guide; returns null when the list has no usable guide.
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
