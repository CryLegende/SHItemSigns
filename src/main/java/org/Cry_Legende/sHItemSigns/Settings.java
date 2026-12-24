package org.Cry_Legende.sHItemSigns;

import org.Cry_Legende.socle.NomsJeu;
import org.bukkit.Location;
import org.bukkit.SoundCategory;
import org.bukkit.World;
import org.bukkit.configuration.file.FileConfiguration;

import java.util.logging.Logger;

/** Valeurs de config.yml, lues une fois à chaque chargement. */
final class Settings {

    /** view_range des objets : la distance de config.yml rapportée aux 64 blocs du jeu. */
    final float viewRange;
    /** Taille maximale d'un objet posé, en caractères de sa forme JSON (0 = pas de limite). */
    final int maxItemChars;
    final int maxItemKib;
    final Sound placeSound;
    final Sound takeSound;
    final Sound waxSound;
    final Sound unwaxSound;

    private Settings(FileConfiguration config, Logger log) {
        double distance = Math.max(1.0, Math.min(256.0, config.getDouble("distance-affichage", 32.0)));
        viewRange = (float) (distance / 64.0);
        maxItemKib = Math.max(0, config.getInt("taille-max-objet", 16));
        maxItemChars = maxItemKib * 1024;
        placeSound = Sound.read(config, "sons.poser", log);
        takeSound = Sound.read(config, "sons.reprendre", log);
        waxSound = Sound.read(config, "sons.cirer", log);
        unwaxSound = Sound.read(config, "sons.decirer", log);
    }

    static Settings load(FileConfiguration config, Logger log) {
        return new Settings(config, log);
    }

    /** Un son de config.yml ; {@code sound} null : aucun son (clé vide, « none », ou inconnue du jeu et signalée en console). */
    record Sound(org.bukkit.Sound sound, float volume, float pitch) {

        static Sound read(FileConfiguration config, String path, Logger log) {
            String name = config.getString(path + ".son", "").trim();
            return new Sound(name.equalsIgnoreCase("none") ? null : NomsJeu.son(name, log, "config.yml, " + path + ".son"),
                    (float) config.getDouble(path + ".volume", 1.0), (float) config.getDouble(path + ".hauteur", 1.0));
        }

        void play(World world, Location where) {
            if (sound != null) {
                world.playSound(where, sound, SoundCategory.BLOCKS, volume, pitch);
            }
        }
    }
}
