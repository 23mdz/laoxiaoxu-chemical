package com.chemical.client;

import com.chemical.command.GlossaryCommand;
import net.minecraft.client.Minecraft;
import net.minecraftforge.client.ClientCommandHandler;
import net.minecraftforge.client.event.RegisterClientCommandsEvent;
import net.minecraftforge.common.MinecraftForge;

import java.util.Locale;

/**
 * V3.3 client glue for the chemical glossary: registers
 * {@code /chemical glossary} on the Forge client command dispatcher and tells
 * the command which language the client is using.
 *
 * <p>A client command (like V3.2's {@code /chemical units}) is the right home:
 * the server never learns the player's locale, and the dictionary is a
 * read-only display feature. Clickable {@code RUN_COMMAND} links and the lab
 * manual entry both end up in {@link #openGlossary()}.</p>
 */
public final class GlossaryClient
{
    /** Entry point used by the lab manual hint. */
    public static final String OPEN_COMMAND = "chemical glossary";

    private static boolean installed;

    private GlossaryClient()
    {
    }

    /** Installs the client hooks once; called from the client setup path. */
    public static void install()
    {
        if (installed) return;
        installed = true;
        GlossaryCommand.setLanguageSupplier(GlossaryClient::currentLanguage);
        MinecraftForge.EVENT_BUS.addListener(GlossaryClient::onRegisterClientCommands);
    }

    private static void onRegisterClientCommands(RegisterClientCommandsEvent event)
    {
        GlossaryCommand.register(event.getDispatcher());
    }

    /**
     * The selected client language as "zh" or "en"; any other locale falls back
     * to English. A missing/unbootstrapped client also returns "en", which
     * keeps the command usable in a headless JVM.
     */
    static String currentLanguage()
    {
        try
        {
            Minecraft minecraft = Minecraft.getInstance();
            if (minecraft != null && minecraft.getLanguageManager() != null)
            {
                String selected = minecraft.getLanguageManager().getSelected();
                if (selected != null && selected.toLowerCase(Locale.ROOT).startsWith("zh")) return "zh";
            }
        }
        catch (RuntimeException ignored)
        {
            // not bootstrapped: use the English fallback
        }
        return "en";
    }

    /**
     * Runs {@code /chemical glossary} as a client command. Only meaningful in
     * game (a client command source needs a local player), so the guide calls
     * this after closing itself.
     */
    public static void openGlossary()
    {
        Minecraft minecraft = Minecraft.getInstance();
        if (minecraft == null || minecraft.player == null) return;
        ClientCommandHandler.runCommand(OPEN_COMMAND);
    }
}
