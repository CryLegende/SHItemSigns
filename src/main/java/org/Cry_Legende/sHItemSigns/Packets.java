package org.Cry_Legende.sHItemSigns;

import org.Cry_Legende.socle.PontServeur;
import org.bukkit.entity.Display;
import org.bukkit.entity.Entity;
import org.bukkit.entity.Player;

import java.util.List;
import java.util.UUID;

/**
 * Une entité montrée aux joueurs sans qu'elle existe sur le serveur : ses paquets, fabriqués par le serveur lui-même (voir
 * {@link PontServeur}). Sur un serveur où un rouage manque, la construction échoue : les objets ne sont plus dessinés, ils restent dans les panneaux.
 */
final class Packets {

    private final PontServeur server;

    Packets() throws ReflectiveOperationException {
        this.server = PontServeur.creer();
    }

    /**
     * Apparition d'une entité construite mais jamais ajoutée au monde : ajout puis toutes ses données qui diffèrent
     * des valeurs par défaut, en un seul paquet groupé (le client applique les deux dans la même image), sous le
     * numéro et l'UUID donnés.
     */
    Object spawn(Entity entity, int id, UUID uuid, double x, double y, double z, float yaw, float pitch) {
        Object handle = server.handle(entity);
        Object add = server.apparition(server.type(handle), id, uuid, x, y, z, pitch, yaw, 0, 0.0);
        Object data = server.donnees(id, server.valeurs(handle));
        return data == null ? add : server.lot(List.of(add, data));
    }

    /** Ce qui fait dessiner une entité jusqu'à cette portée (0 : plus du tout), pour {@link #data}. */
    List<?> range(Display model, float range) {
        return server.portee(model, range);
    }

    /** Ces données pour l'entité déjà montrée sous ce numéro. */
    Object data(int id, List<?> values) {
        return server.donnees(id, values);
    }

    /** Plusieurs paquets que le client applique dans la même image. */
    Object together(List<Object> packets) {
        return server.lot(packets);
    }

    /** Retrait chez le client. */
    Object remove(int id) {
        return server.retrait(id);
    }

    /** Envoie un paquet au joueur (sans effet s'il n'est plus connecté). */
    void send(Player player, Object packet) {
        server.envoyer(player, packet);
    }
}
