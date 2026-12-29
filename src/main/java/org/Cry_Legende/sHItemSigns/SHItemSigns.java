package org.Cry_Legende.sHItemSigns;

import org.Cry_Legende.socle.FichierConfig;
import org.Cry_Legende.socle.Socle;
import org.bukkit.Chunk;
import org.bukkit.World;
import org.bukkit.command.PluginCommand;
import org.bukkit.configuration.InvalidConfigurationException;
import org.bukkit.configuration.file.YamlConfiguration;
import org.bukkit.entity.ItemDisplay;
import org.bukkit.plugin.PluginManager;
import org.bukkit.plugin.java.JavaPlugin;

import java.io.IOException;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.util.logging.Level;

/**
 * SHItemSigns : objets posés sur les panneaux. Chaque objet est gardé dans les données du
 * panneau et dessiné chez les joueurs par un item_display qui n'existe que chez eux, envoyé avec le chunk. Les objets
 * posés avant 2.0 (vraies entités, de SHItemSigns 1.x ou d'InteractiveSigns) sont rangés dans leur panneau au
 * chargement de leur chunk. Les protections d'île (SuperiorSkyblock2) et de région (WorldGuard) sont facultatives.
 */
public final class SHItemSigns extends JavaPlugin {

    private volatile Settings settings;
    private volatile Messages messages;
    private Displays displays;

    @Override
    public void onEnable() {
        Socle.demarrer(this);
        PluginManager pm = getServer().getPluginManager();
        settings = Settings.load(startupFile("config.yml"), getLogger());
        messages = new Messages(startupFile("messages.yml"));

        RegionGuard regions = null;
        if (pm.isPluginEnabled("WorldGuard")) {
            try {
                regions = new RegionGuard();
            } catch (LinkageError e) {
                getLogger().warning("WorldGuard illisible, protection des régions désactivée : " + e);
            }
        }
        IslandGuard islands = null;
        if (pm.isPluginEnabled("SuperiorSkyblock2")) {
            try {
                islands = new IslandGuard();
            } catch (LinkageError e) {
                getLogger().warning("SuperiorSkyblock2 illisible, protection des îles désactivée : " + e);
            }
        }

        Packets packets = null;
        try {
            packets = new Packets();
        } catch (ReflectiveOperationException | RuntimeException | LinkageError e) {
            getLogger().log(Level.SEVERE, "Ce serveur ne permet pas d'envoyer les objets par paquets : ils restent dans "
                    + "les panneaux (pose, reprise et casse fonctionnent) mais ne sont plus dessinés.", e);
        }
        Displays displays = new Displays(this, packets, settings.viewRange);
        SignItems items = new SignItems(this, new SignStore(this), displays, islands, regions);
        pm.registerEvents(new SignListener(this, items, displays), this);
        boolean cut = false;
        if (pm.isPluginEnabled("SHWorldEditJoueur")) {
            try {
                Class.forName("org.Cry_Legende.sHWorldEditJoueur.api.PlayerCutBlocksEvent");
                pm.registerEvents(new CutListener(displays), this);
                cut = true;
            } catch (ClassNotFoundException | LinkageError e) {
                getLogger().warning("SHWorldEditJoueur sans PlayerCutBlocksEvent (1.4 demandé) : l'objet d'un panneau "
                        + "enlevé au BuildStick est perdu.");
            }
        }
        PluginCommand command = getCommand("shitemsigns");
        if (command != null) {
            AdminCommand executor = new AdminCommand(this, items);
            command.setExecutor(executor);
            command.setTabCompleter(executor);
        }

        // Chunks déjà chargés avant l'activation : ils n'auront pas d'événement de chargement
        int adopted = 0;
        for (World world : getServer().getWorlds()) {
            for (Chunk chunk : world.getLoadedChunks()) {
                items.index(chunk);
            }
            for (ItemDisplay display : world.getEntitiesByClass(ItemDisplay.class)) {
                SignItems.Adopted result = items.adopt(display);
                if (result == SignItems.Adopted.MOVED || result == SignItems.Adopted.MOVED_LEGACY) {
                    adopted++;
                }
            }
        }
        this.displays = displays;
        getServer().getScheduler().runTaskTimer(this, displays::tick, 1L, 1L);
        getLogger().info("SHItemSigns prêt (île : " + (islands != null ? "oui" : "non") + ", régions : "
                + (regions != null ? "oui" : "non") + ", BuildStick : " + (cut ? "oui" : "non") + ", objets dessinés : "
                + (packets != null ? "oui" : "NON") + ", faces occupées des chunks chargés : " + displays.size()
                + ", anciens objets rangés au démarrage : " + adopted + ").");
    }

    @Override
    public void onDisable() {
        if (displays != null) {
            displays.hideAll();
            displays = null;
        }
    }

    Settings settings() {
        return settings;
    }

    Messages messages() {
        return messages;
    }

    /**
     * Relit config.yml et messages.yml (et y ajoute les options nouvelles du jar). Les deux sont lus à part et ne
     * remplacent l'état en cours que s'ils sont valides ; sinon l'ancienne configuration reste active et l'exception
     * porte le fichier en cause.
     */
    void reload() throws ReloadException {
        YamlConfiguration config;
        try {
            config = FichierConfig.charger(this, "config.yml");
        } catch (IOException | InvalidConfigurationException e) {
            throw new ReloadException("config.yml", e);
        }
        YamlConfiguration texts;
        try {
            texts = FichierConfig.charger(this, "messages.yml");
        } catch (IOException | InvalidConfigurationException e) {
            throw new ReloadException("messages.yml", e);
        }
        settings = Settings.load(config, getLogger());
        messages = new Messages(texts);
        if (displays != null) {
            displays.setViewRange(settings.viewRange);
        }
    }

    /** Au démarrage : le fichier du serveur, ou celui du jar s'il est illisible (dit en console). */
    private YamlConfiguration startupFile(String name) {
        try {
            return FichierConfig.charger(this, name);
        } catch (IOException | InvalidConfigurationException e) {
            getLogger().warning(name + " illisible, celui du jar est utilisé : " + e.getMessage());
        }
        try (InputStream in = getResource(name)) {
            return in == null ? new YamlConfiguration()
                    : YamlConfiguration.loadConfiguration(new InputStreamReader(in, StandardCharsets.UTF_8));
        } catch (IOException e) {
            return new YamlConfiguration();
        }
    }

    /** Fichier de configuration illisible pendant un reload. */
    static final class ReloadException extends Exception {

        final String file;

        ReloadException(String file, Exception error) {
            super(problem(error), error);
            this.file = file;
        }

        /** Le problème seul : l'erreur nomme aussi le fichier, déjà donné à part. */
        private static String problem(Exception error) {
            Throwable shown = error.getCause() instanceof InvalidConfigurationException ? error.getCause() : error;
            return shown.getMessage() == null ? shown.toString() : shown.getMessage();
        }
    }
}
