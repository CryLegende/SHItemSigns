package org.Cry_Legende.sHItemSigns;

import org.Cry_Legende.socle.Couleurs;
import org.bukkit.command.CommandSender;
import org.bukkit.configuration.file.YamlConfiguration;

/**
 * Textes de messages.yml (codes &amp; et couleurs &amp;#RRGGBB). Une clé absente du fichier prend le texte du jar, une clé vide
 * désactive le message.
 */
record Messages(YamlConfiguration texts) {

    /** Envoie le message de la clé s'il existe. Chaque paire de {@code pairs} remplace un {nom} par sa valeur. */
    void send(CommandSender to, String key, String... pairs) {
        // getString(key) seul : avec une valeur de repli, Bukkit ne regarde plus le texte du jar
        String text = texts.getString(key);
        if (text == null || text.isEmpty()) {
            return;
        }
        for (int i = 0; i + 1 < pairs.length; i += 2) {
            text = text.replace("{" + pairs[i] + "}", pairs[i + 1]);
        }
        to.sendMessage(Couleurs.composant(text));
    }
}
