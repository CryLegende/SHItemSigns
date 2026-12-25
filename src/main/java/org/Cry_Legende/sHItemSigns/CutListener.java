package org.Cry_Legende.sHItemSigns;

import org.Cry_Legende.sHWorldEditJoueur.api.PlayerCutBlocksEvent;
import org.bukkit.World;
import org.bukkit.event.EventHandler;
import org.bukkit.event.Listener;

import java.util.List;

/**
 * Panneaux enlevés au BuildStick (SHWorldEditJoueur) : le bloc est déjà retiré, sans événement de casse. Les objets que
 * l'index connaissait pour lui disparaissent chez les joueurs et vont à celui qui a coupé, comme s'il avait cassé le
 * panneau. Enregistré seulement si SHWorldEditJoueur fournit l'événement.
 */
final class CutListener implements Listener {

    private final Displays displays;

    CutListener(Displays displays) {
        this.displays = displays;
    }

    @EventHandler
    public void onCut(PlayerCutBlocksEvent event) {
        World world = event.getWorld();
        for (PlayerCutBlocksEvent.CutBlock cut : event.getBlocks()) {
            if (!Layout.isSign(cut.material())) {
                continue;
            }
            List<SignItem> items = displays.removeAll(world, cut.x(), cut.y(), cut.z());
            for (SignItem item : items) {
                SignItems.give(event.getPlayer(), item.stack());
            }
        }
    }
}
