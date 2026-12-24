package org.Cry_Legende.sHItemSigns;

import org.Cry_Legende.socle.FichierConfig;
import org.bukkit.Chunk;
import org.bukkit.World;
import org.bukkit.command.PluginCommand;
import org.bukkit.configuration.InvalidConfigurationException;
import org.bukkit.configuration.file.YamlConfiguration;
import org.bukkit.entity.ItemDisplay;
import org.bukkit.permissions.Permission;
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
        // Un premier chargement à chaud n'enregistre pas les permissions du plugin.yml : les nœuds manquants sont ajoutés
        PluginManager pm = getServer().getPluginManager();
        for (Permission permission : getPluginMeta().getPermissions()) {
            if (pm.getPermission(permission.getName()) == null) {
                pm.addPermission(permission);
            }
        }
        // Les deux plugins ensemble poseraient et lâcheraient chaque objet deux fois : SHItemSigns s'efface
        if (pm.getPlugin("InteractiveSigns") != null) {
            getLogger().severe("InteractiveSigns est encore installé : SHItemSigns ne démarre pas. Retirer "
                    + "InteractiveSigns puis redémarrer (ses objets seront repris).");
            pm.disablePlugin(this);
            return;
        }
        YamlConfiguration config;
        try {
            config = FichierConfig.charger(this, "config.yml");
        } catch (IOException | InvalidConfigurationException e) {
            getLogger().warning("config.yml illisible, valeurs du jar utilisées : " + e.getMessage());
            config = jarConfig();
        }
        settings = Settings.load(config);
        try {
            messages = Messages.load(this);
        } catch (IOException | InvalidConfigurationException e) {
            getLogger().warning("messages.yml illisible, textes du jar utilisés : " + e.getMessage());
            messages = Messages.defaults(this);
        }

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
                        + "coupé par /cut est perdu.");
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
        getLogger().info("SHItemSigns prêt (île : " + (islands != null ? "oui" : "non") + ", régions : "
                + (regions != null ? "oui" : "non") + ", /cut : " + (cut ? "oui" : "non") + ", objets dessinés : "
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
        Messages loaded;
        try {
            loaded = Messages.load(this);
        } catch (IOException | InvalidConfigurationException e) {
            throw new ReloadException("messages.yml", e);
        }
        settings = Settings.load(config);
        messages = loaded;
        if (displays != null) {
            displays.setViewRange(settings.viewRange);
        }
    }

    /** config.yml du jar, quand celui du serveur est illisible au démarrage. */
    private YamlConfiguration jarConfig() {
        try (InputStream in = getResource("config.yml")) {
            return in == null ? new YamlConfiguration()
                    : YamlConfiguration.loadConfiguration(new InputStreamReader(in, StandardCharsets.UTF_8));
        } catch (IOException e) {
            return new YamlConfiguration();
        }
    }

    /** Fichier de configuration illisible pendant un reload. */
    static final class ReloadException extends Exception {

        final String file;

        ReloadException(String file, Throwable cause) {
            super(cause.getMessage() == null ? cause.toString() : cause.getMessage().lines().findFirst().orElse(""), cause);
            this.file = file;
        }
    }
}
